//! One session as an ordered pipe of bytes, with the rules it needs: never cancel a send, always
//! read, end the line on any error, ask for a sign of life.

use std::io;
use std::pin::Pin;
use std::sync::atomic::{AtomicU64, Ordering::Relaxed};
use std::sync::{Arc, Mutex};
use std::task::{Context, Poll, ready};
use std::time::Duration;

use futures_io::{AsyncRead, AsyncWrite};
use link_core::roster::Roster;
use link_runtime::{ConcurrentV2Session, SessionEvent};
use tokio::runtime::Handle;
use tokio::sync::{mpsc, watch};
use tokio::time::{Instant, sleep, timeout};
use tokio_util::sync::PollSender;

use crate::flight::Flight;
use crate::guard::Guard;

/// Stream bytes in one message. With the kind in front and what the session adds it fills the size
/// of 16 KiB that a big message is padded to.
pub const CHUNK: usize = 16_379;

/// The first byte of each message. Ping and pong are our own: every phone speaks them, and a pong
/// says which bytes have arrived.
pub const BYTES: u8 = 0;
pub const PING: u8 = 1;
pub const PONG: u8 = 2;

/// A ping goes out behind so many bytes, so that files learn soon what has arrived.
const PING_AFTER: usize = 16 * 1024;
/// How long the last word to the other side may take.
pub const LAST_WORD: Duration = Duration::from_secs(1);

const CLOSED: u16 = 1000;
const NOT_UNDERSTOOD: u16 = 1002;
const NOT_WELCOME: u16 = 1008;
const TRY_LATER: u16 = 1013;

/// How often a line asks for a sign of life, and how long it goes without one.
#[derive(Debug, Clone, Copy)]
pub struct Pulse {
    pub ask_every: Duration,
    /// Dead when nothing at all came for so long.
    pub dead_after: Duration,
}

impl Default for Pulse {
    fn default() -> Self {
        Self {
            ask_every: Duration::from_secs(1),
            dead_after: Duration::from_secs(5),
        }
    }
}

/// Why a line is over.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Ended {
    Here,
    /// The phone may not come any more. Only this one is said with 1008.
    Removed,
    /// The other side ended it, with this number.
    There(u16),
    /// Nothing came for too long.
    Silent,
    /// The path broke, or a message on it did.
    Path,
    /// The other side does not keep to the rules.
    Fault(Fault),
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Fault {
    /// Not a message of this layer.
    Message,
    /// Not frames of streams, or more streams than there may be.
    Streams,
    Flood,
}

impl Ended {
    /// What the other side hears, if there is any use in telling it.
    fn word(self) -> Option<(u16, &'static str)> {
        match self {
            Self::Here => Some((CLOSED, "closed")),
            Self::Removed => Some((NOT_WELCOME, "removed")),
            Self::Fault(Fault::Flood) => Some((TRY_LATER, "too much")),
            Self::Fault(_) => Some((NOT_UNDERSTOOD, "not understood")),
            Self::There(_) | Self::Silent | Self::Path => None,
        }
    }
}

/// A session of the library that both sides have opened, and what it needs to go on.
pub struct Session {
    pub link: ConcurrentV2Session,
    pub roster: Arc<Mutex<Roster>>,
    /// Seconds since 1970, as the library counts them.
    pub now: Arc<dyn Fn() -> u64 + Send + Sync>,
}

/// What everything that belongs to a line shares.
pub struct Shared {
    session: Session,
    pub flight: Flight,
    ended: watch::Sender<Option<Ended>>,
    /// Why nothing arrives any more. What came before it may still be on its way to a stream.
    nothing_more: watch::Sender<Option<Ended>>,
    runtime: Handle,
}

impl Shared {
    /// Ends the line here at once. The word to the other side goes out behind it.
    pub fn end(self: &Arc<Self>, why: Ended) {
        let first = self.ended.send_if_modified(|ended| {
            let first = ended.is_none();
            ended.get_or_insert(why);
            first
        });
        if !first {
            return;
        }
        let me = Arc::clone(self);
        self.runtime.spawn(async move {
            if let Some((code, word)) = why.word() {
                let _ = timeout(LAST_WORD, me.session.link.send_close(code, word)).await;
            }
            me.session.link.shutdown();
        });
    }

    fn is_over(&self) -> bool {
        self.ended.borrow().is_some()
    }

    /// Nothing leaves any more. When the other side has ended the line, its word is on the way.
    async fn broke(self: &Arc<Self>) {
        if timeout(LAST_WORD, self.wait_end()).await.is_err() {
            self.end(Ended::Path);
        }
    }

    pub async fn wait_end(&self) -> Ended {
        reason(&self.ended).await
    }

    pub async fn wait_nothing_more(&self) -> Ended {
        reason(&self.nothing_more).await
    }
}

async fn reason(said: &watch::Sender<Option<Ended>>) -> Ended {
    let mut said = said.subscribe();
    // The sender is borrowed here, so it cannot go before the word is said.
    let why = said.wait_for(Option::is_some).await;
    why.ok().and_then(|why| *why).unwrap_or(Ended::Path)
}

fn over() -> io::Error {
    io::Error::new(io::ErrorKind::BrokenPipe, "the line ended")
}

/// The bytes of all streams together.
pub struct Pipe {
    arriving: mpsc::Receiver<Vec<u8>>,
    current: Vec<u8>,
    read: usize,
    leaving: PollSender<Vec<u8>>,
    next: Vec<u8>,
    closing: bool,
    guard: Guard,
    shared: Arc<Shared>,
}

/// Has to run inside a runtime. Everything it starts ends with the line.
pub fn open(session: Session, pulse: Pulse) -> (Pipe, Arc<Shared>) {
    let shared = Arc::new(Shared {
        session,
        flight: Flight::default(),
        ended: watch::Sender::new(None),
        nothing_more: watch::Sender::new(None),
        runtime: Handle::current(),
    });
    let (arrived, arriving) = mpsc::channel(32);
    // Pings and pongs go before the bytes of streams. When this is full a pong is left out: a later
    // one confirms the same bytes.
    let (words, words_out) = mpsc::channel(64);
    // One message waits while one is written: whatever is queued deeper delays a small word.
    let (leaving, bytes_out) = mpsc::channel(1);
    let life = Arc::new(Life::new());

    let line = || shared.clone();
    tokio::spawn(read(line(), life.clone(), arrived, words.clone()));
    tokio::spawn(write(line(), life.clone(), words_out, bytes_out));
    tokio::spawn(watch_life(line(), life, pulse, words));
    tokio::spawn(renew_keys(line(), pulse.ask_every));

    let pipe = Pipe {
        arriving,
        current: Vec::new(),
        read: 0,
        leaving: PollSender::new(leaving),
        next: empty(),
        closing: false,
        guard: Guard::default(),
        shared: shared.clone(),
    };
    (pipe, shared)
}

struct Life {
    start: Instant,
    /// In milliseconds since the start.
    heard: AtomicU64,
    cookies: AtomicU64,
}

impl Life {
    fn new() -> Self {
        Self {
            start: Instant::now(),
            heard: AtomicU64::new(0),
            cookies: AtomicU64::new(1),
        }
    }

    fn heard_now(&self) {
        let now = self.start.elapsed().as_millis() as u64;
        self.heard.store(now, Relaxed);
    }

    fn quiet_for(&self) -> Duration {
        let heard = Duration::from_millis(self.heard.load(Relaxed));
        self.start.elapsed().saturating_sub(heard)
    }

    fn ping(&self) -> Word {
        Word::Ping(self.cookies.fetch_add(1, Relaxed))
    }
}

#[derive(Clone, Copy)]
enum Word {
    Ping(u64),
    Pong(u64),
}

impl Word {
    fn message(self) -> [u8; 9] {
        let (kind, cookie) = match self {
            Self::Ping(cookie) => (PING, cookie),
            Self::Pong(cookie) => (PONG, cookie),
        };
        let mut message = [kind; 9];
        message[1..].copy_from_slice(&cookie.to_be_bytes());
        message
    }
}

enum Message {
    Bytes(Vec<u8>),
    Word(Word),
}

fn understand(message: Vec<u8>) -> Option<Message> {
    let (kind, rest) = message.split_first()?;
    let cookie = || rest.try_into().ok().map(u64::from_be_bytes);
    match *kind {
        BYTES => Some(Message::Bytes(message)),
        PING => Some(Message::Word(Word::Ping(cookie()?))),
        PONG => Some(Message::Word(Word::Pong(cookie()?))),
        _ => None,
    }
}

/// Reads all the time, so the other side never waits for this one. `shutdown` of the library wakes
/// this.
async fn read(
    line: Arc<Shared>,
    life: Arc<Life>,
    arrived: mpsc::Sender<Vec<u8>>,
    words: mpsc::Sender<Word>,
) {
    let session = &line.session;
    let why = loop {
        let event = session.link.next_event_locked_now(&session.roster).await;
        life.heard_now();
        match event {
            Ok(Some(SessionEvent::AppData(message))) => match understand(message) {
                Some(Message::Bytes(bytes)) => {
                    if arrived.send(bytes).await.is_err() {
                        // Whoever let go of the streams knows why, and says it.
                        break line.wait_end().await;
                    }
                }
                Some(Message::Word(Word::Ping(cookie))) => {
                    let _ = words.try_send(Word::Pong(cookie));
                }
                Some(Message::Word(Word::Pong(cookie))) => line.flight.confirmed(cookie),
                None => break Ended::Fault(Fault::Message),
            },
            // The library's own word for a write that failed here.
            Ok(Some(SessionEvent::Closed { code: 1011, reason })) if reason == "write failed" => {
                break Ended::Path;
            }
            Ok(Some(SessionEvent::Closed { code, .. })) => break Ended::There(code),
            Ok(Some(_)) => {}
            Ok(None) | Err(_) => break Ended::Path,
        }
    };
    // Whoever takes the bytes ends the line after the last one, so that no answer is lost.
    line.nothing_more.send_replace(Some(why));
    drop(arrived);
    if timeout(LAST_WORD, line.wait_end()).await.is_err() {
        line.end(why);
    }
}

async fn write(
    line: Arc<Shared>,
    life: Arc<Life>,
    mut words: mpsc::Receiver<Word>,
    mut bytes: mpsc::Receiver<Vec<u8>>,
) {
    let link = &line.session.link;
    let say = async |word: Word| {
        if let Word::Ping(cookie) = word {
            line.flight.mark(cookie);
        }
        link.send_data(&word.message()).await
    };
    let mut since_ping = 0;
    loop {
        let sent = tokio::select! {
            biased;
            _ = line.wait_end() => return,
            Some(word) = words.recv() => say(word).await,
            Some(piece) = bytes.recv() => {
                // Nothing to say: it only shows that the one before it is out.
                if piece.len() == 1 {
                    continue;
                }
                line.flight.sent(piece.len() as u64);
                since_ping += piece.len();
                let sent = link.send_data(&piece).await;
                if sent.is_ok() && since_ping >= PING_AFTER {
                    since_ping = 0;
                    say(life.ping()).await
                } else {
                    sent
                }
            }
            else => return,
        };
        if sent.is_err() {
            return line.broke().await;
        }
    }
}

async fn watch_life(line: Arc<Shared>, life: Arc<Life>, pulse: Pulse, words: mpsc::Sender<Word>) {
    let mut asked = Instant::now();
    loop {
        let left = pulse.dead_after.saturating_sub(life.quiet_for());
        if left.is_zero() {
            return line.end(Ended::Silent);
        }
        let ask_in = pulse.ask_every.saturating_sub(asked.elapsed());
        tokio::select! {
            _ = line.wait_end() => return,
            () = sleep(left.min(ask_in)) => {}
        }
        if asked.elapsed() >= pulse.ask_every {
            asked = Instant::now();
            let _ = words.try_send(life.ping());
        }
    }
}

/// The library wants to be woken from time to time, and then takes new keys each 15 minutes.
async fn renew_keys(line: Arc<Shared>, every: Duration) {
    let session = &line.session;
    loop {
        tokio::select! {
            _ = line.wait_end() => return,
            () = sleep(every) => {}
        }
        let now = (session.now)();
        let renewed = session.link.tick_locked(now, &session.roster).await;
        if renewed.is_err() {
            return line.broke().await;
        }
    }
}

fn empty() -> Vec<u8> {
    let mut message = Vec::with_capacity(CHUNK + 1);
    message.push(BYTES);
    message
}

impl AsyncRead for Pipe {
    fn poll_read(
        mut self: Pin<&mut Self>,
        cx: &mut Context<'_>,
        buffer: &mut [u8],
    ) -> Poll<io::Result<usize>> {
        // A message without bytes is not the end.
        while self.read == self.current.len() {
            let Some(message) = ready!(self.arriving.poll_recv(cx)) else {
                return Poll::Ready(Ok(0));
            };
            if let Err(fault) = self.guard.arrives(&message[1..]) {
                self.shared.end(Ended::Fault(fault));
                return Poll::Ready(Err(over()));
            }
            self.current = message;
            self.read = 1;
        }
        let rest = &self.current[self.read..];
        let bytes = buffer.len().min(rest.len());
        buffer[..bytes].copy_from_slice(&rest[..bytes]);
        self.read += bytes;
        Poll::Ready(Ok(bytes))
    }
}

impl Pipe {
    fn poll_push(&mut self, cx: &mut Context<'_>) -> Poll<io::Result<()>> {
        if self.next.len() == 1 {
            return Poll::Ready(Ok(()));
        }
        if ready!(self.leaving.poll_reserve(cx)).is_err() {
            return Poll::Ready(Err(over()));
        }
        let message = std::mem::replace(&mut self.next, empty());
        self.guard.leaves(&message[1..]);
        Poll::Ready(self.leaving.send_item(message).map_err(|_| over()))
    }
}

impl AsyncWrite for Pipe {
    fn poll_write(
        mut self: Pin<&mut Self>,
        cx: &mut Context<'_>,
        bytes: &[u8],
    ) -> Poll<io::Result<usize>> {
        if self.shared.is_over() {
            return Poll::Ready(Err(over()));
        }
        if self.next.len() > CHUNK {
            ready!(self.poll_push(cx))?;
        }
        let taken = bytes.len().min(CHUNK + 1 - self.next.len());
        self.next.extend_from_slice(&bytes[..taken]);
        Poll::Ready(Ok(taken))
    }

    fn poll_flush(mut self: Pin<&mut Self>, cx: &mut Context<'_>) -> Poll<io::Result<()>> {
        self.poll_push(cx)
    }

    fn poll_close(mut self: Pin<&mut Self>, cx: &mut Context<'_>) -> Poll<io::Result<()>> {
        ready!(self.poll_push(cx))?;
        if !self.closing {
            if ready!(self.leaving.poll_reserve(cx)).is_err() {
                return Poll::Ready(Err(over()));
            }
            self.leaving.send_item(empty()).map_err(|_| over())?;
            self.closing = true;
        }
        // Room again means that the empty one was taken, and so the one before it is out.
        Poll::Ready(ready!(self.leaving.poll_reserve(cx)).map_err(|_| over()))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A phone that hears 1008 asks whether it was removed.
    #[test]
    fn only_a_removal_is_said_as_one() {
        let faults = [Fault::Message, Fault::Streams, Fault::Flood].map(Ended::Fault);
        let others = [Ended::Here, Ended::There(1008), Ended::Silent, Ended::Path];
        for why in others.into_iter().chain(faults) {
            assert!(!matches!(why.word(), Some((NOT_WELCOME, _))), "{why:?}");
        }
        assert_eq!(Ended::Removed.word(), Some((1008, "removed")));
        assert_eq!(Ended::Fault(Fault::Flood).word(), Some((1013, "too much")));
    }
}
