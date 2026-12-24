//! Many streams over one pipe, with fixed windows and a limit for each side.

use std::pin::Pin;
use std::sync::Arc;
use std::task::{Context, Poll};
use std::{fmt, future, io};

use tokio::io::{AsyncRead, AsyncWrite, ReadBuf};
use tokio::sync::{OwnedSemaphorePermit, Semaphore, mpsc, oneshot};
use tokio::time::timeout;
use tokio_util::compat::{Compat, FuturesAsyncReadCompatExt};
use yamux::{Config, Connection, ConnectionError, Mode};

use crate::pipe::{self, Ended, Fault, LAST_WORD, Pipe, Pulse, Session, Shared};

/// Streams of both sides together. One more is refused, and the line stays.
pub const MAX_STREAMS: usize = 64;
/// Where yamux itself stops. It ends the whole line then, also when this side asked for the stream,
/// and it counts a dropped stream until it has worked again. So our own limit has to come first.
const HARD_LIMIT: usize = 2 * MAX_STREAMS;
/// How much of a stream may arrive before somebody reads it.
pub const WINDOW: usize = 256 * 1024;

/// One line. It lives until somebody ends it, this is dropped, or the path breaks.
pub struct Line {
    wanted: mpsc::Sender<Wanted>,
    last: mpsc::Sender<Ended>,
    shared: Arc<Shared>,
}

type Wanted = oneshot::Sender<Stream>;

/// One request and its answer.
pub struct Stream {
    io: Compat<yamux::Stream>,
    _place: OwnedSemaphorePermit,
}

/// No stream more: there are too many, or the line is over.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct NoStream;

impl Line {
    /// `dialed` on the side that opened the session. Streams of the other side arrive at the
    /// receiver. Has to run inside a runtime.
    pub fn new(session: Session, pulse: Pulse, dialed: bool) -> (Self, mpsc::Receiver<Stream>) {
        let (pipe, shared) = pipe::open(session, pulse);
        let mut config = Config::default();
        config.set_max_num_streams(HARD_LIMIT);
        // Equal to the sum of the first windows, so that no window grows: a bigger window only
        // fills the queues of a slow path.
        config.set_max_connection_receive_window(Some(HARD_LIMIT * WINDOW));
        let mode = if dialed { Mode::Client } else { Mode::Server };
        let streams = Connection::new(pipe, config, mode);
        let (wanted, asked) = mpsc::channel(MAX_STREAMS);
        let (arrived, arriving) = mpsc::channel(MAX_STREAMS);
        let (last, finishes) = mpsc::channel(1);
        tokio::spawn(drive(streams, asked, finishes, arrived, shared.clone()));
        let line = Self {
            wanted,
            last,
            shared,
        };
        (line, arriving)
    }

    pub async fn open(&self) -> Result<Stream, NoStream> {
        let (give, take) = oneshot::channel();
        self.wanted.send(give).await.map_err(|_| NoStream)?;
        take.await.map_err(|_| NoStream)
    }

    /// Ends every stream at once. The other side hears why, if it still listens.
    pub fn end(&self, why: Ended) {
        self.shared.end(why);
    }

    /// Ends every stream after what was written to them has left. Only a bound of the caller ends
    /// this when the path is stuck.
    pub async fn finish(&self, why: Ended) {
        // It is full when somebody else finishes the line already.
        let _ = self.last.try_send(why);
        self.wait_end().await;
    }

    pub async fn wait_end(&self) -> Ended {
        self.shared.wait_end().await
    }

    /// Waits until a file may send this many bytes more. Answers and sound never ask: they go
    /// first, and a file leaves them the way free.
    pub async fn room(&self, bytes: u64) {
        self.shared.flight.room(bytes).await;
    }
}

impl Drop for Line {
    fn drop(&mut self) {
        self.shared.end(Ended::Here);
    }
}

async fn drive(
    streams: Connection<Pipe>,
    asked: mpsc::Receiver<Wanted>,
    finishes: mpsc::Receiver<Ended>,
    arrived: mpsc::Sender<Stream>,
    shared: Arc<Shared>,
) {
    let why = tokio::select! {
        biased;
        _ = shared.wait_end() => return,
        why = work(streams, asked, finishes, arrived) => why,
    };
    let Some(why) = why else {
        // The other side has finished. Its word follows right behind.
        let word = timeout(LAST_WORD, shared.wait_nothing_more()).await;
        return shared.end(word.unwrap_or(Ended::Here));
    };
    shared.end(why);
}

/// Nothing when no stream goes on because of the other side.
async fn work(
    mut streams: Connection<Pipe>,
    mut asked: mpsc::Receiver<Wanted>,
    mut finishes: mpsc::Receiver<Ended>,
    arrived: mpsc::Sender<Stream>,
) -> Option<Ended> {
    let places = Arc::new(Semaphore::new(MAX_STREAMS));
    let with_place = |stream: yamux::Stream, place| Stream {
        io: stream.compat(),
        _place: place,
    };
    let mut waits: Option<Wanted> = None;
    let mut last = None;
    future::poll_fn(|cx| {
        if last.is_none()
            && let Poll::Ready(why) = finishes.poll_recv(cx)
        {
            last = why;
        }
        if let Some(why) = last {
            return streams.poll_close(cx).map(|_| Some(why));
        }
        loop {
            if waits.is_none()
                && let Poll::Ready(next) = asked.poll_recv(cx)
            {
                waits = next;
            }
            if waits.is_some() {
                let Ok(place) = places.clone().try_acquire_owned() else {
                    // Whoever asked hears it.
                    waits = None;
                    continue;
                };
                match streams.poll_new_outbound(cx) {
                    Poll::Ready(Ok(stream)) => {
                        if let Some(give) = waits.take() {
                            let _ = give.send(with_place(stream, place));
                        }
                        continue;
                    }
                    Poll::Ready(Err(error)) => return Poll::Ready(fault(&error)),
                    Poll::Pending => {}
                }
            }
            match streams.poll_next_inbound(cx) {
                // Dropping a stream resets it.
                Poll::Ready(Some(Ok(stream))) => {
                    if let Ok(place) = places.clone().try_acquire_owned() {
                        let _ = arrived.try_send(with_place(stream, place));
                    }
                }
                Poll::Ready(Some(Err(error))) => return Poll::Ready(fault(&error)),
                Poll::Ready(None) => return Poll::Ready(None),
                Poll::Pending => return Poll::Pending,
            }
        }
    })
    .await
}

/// Nothing for a pipe that ended: there somebody else knows why.
fn fault(error: &ConnectionError) -> Option<Ended> {
    let of_the_pipe = matches!(error, ConnectionError::Io(_) | ConnectionError::Closed);
    (!of_the_pipe).then_some(Ended::Fault(Fault::Streams))
}

impl fmt::Debug for Stream {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str("Stream")
    }
}

impl AsyncRead for Stream {
    fn poll_read(
        mut self: Pin<&mut Self>,
        cx: &mut Context<'_>,
        buffer: &mut ReadBuf<'_>,
    ) -> Poll<io::Result<()>> {
        Pin::new(&mut self.io).poll_read(cx, buffer)
    }
}

impl AsyncWrite for Stream {
    fn poll_write(
        mut self: Pin<&mut Self>,
        cx: &mut Context<'_>,
        bytes: &[u8],
    ) -> Poll<io::Result<usize>> {
        Pin::new(&mut self.io).poll_write(cx, bytes)
    }

    fn poll_flush(mut self: Pin<&mut Self>, cx: &mut Context<'_>) -> Poll<io::Result<()>> {
        Pin::new(&mut self.io).poll_flush(cx)
    }

    fn poll_shutdown(mut self: Pin<&mut Self>, cx: &mut Context<'_>) -> Poll<io::Result<()>> {
        Pin::new(&mut self.io).poll_shutdown(cx)
    }
}
