//! Many streams over one real session, both ways.

mod common;
#[path = "common/pair.rs"]
mod pair;

use std::io::ErrorKind;
use std::net::IpAddr;
use std::time::{Duration, Instant};

use async_trait::async_trait;
use caboose_line::{BYTES, Ended, Fault, Line, MAX_STREAMS, NoStream, PING, PONG, Pulse};
use common::soon;
use link_core::policy::ProviderId;
use link_runtime::{PathReader, PathStream, PathWriter, RuntimeError, SessionEvent};
use pair::Pair;
use serde_json::Value;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::sync::watch;

const VECTORS: &str = include_str!("../vectors/streams.json");

fn vectors() -> Value {
    serde_json::from_str(VECTORS).unwrap()
}

fn bytes(hex: &Value) -> Vec<u8> {
    let hex = hex.as_str().unwrap();
    let pair = |at| u8::from_str_radix(&hex[at..at + 2], 16).unwrap();
    (0..hex.len()).step_by(2).map(pair).collect()
}

fn payload(vectors: &Value, name: &str) -> Vec<u8> {
    let all = vectors["payloads"].as_array().unwrap();
    let one = all.iter().find(|one| one["name"] == name);
    bytes(&one.unwrap()["payload_hex"])
}

#[tokio::test]
async fn both_sides_open_streams_and_big_bodies_arrive_whole() {
    let mut pair = Pair::new().await;
    let mut lines = pair.lines().await;
    let body: Vec<u8> = (0..1_000_000_u32).map(|at| (at % 251) as u8).collect();
    for (from, to) in [
        (&lines.phone, &mut lines.to_computer),
        (&lines.computer, &mut lines.to_phone),
    ] {
        let send = async {
            let mut stream = from.open().await.unwrap();
            stream.write_all(&body).await.unwrap();
            stream.shutdown().await.unwrap();
            let mut answer = Vec::new();
            stream.read_to_end(&mut answer).await.unwrap();
            answer
        };
        let answer = async {
            let mut stream = to.recv().await.unwrap();
            let mut got = Vec::new();
            stream.read_to_end(&mut got).await.unwrap();
            stream.write_all(&got).await.unwrap();
            stream.shutdown().await.unwrap();
        };
        let (got, ()) = soon("a big body", async { tokio::join!(send, answer) }).await;
        assert!(got == body, "the body came back changed");
    }
}

#[tokio::test]
async fn a_stream_that_nobody_reads_does_not_stop_the_others() {
    let mut pair = Pair::new().await;
    let mut lines = pair.lines().await;
    let mut full = lines.phone.open().await.unwrap();
    let piece = vec![1; 64 * 1024];
    let fill = async { while full.write_all(&piece).await.is_ok() {} };
    let other = async {
        let _unread = lines.to_computer.recv().await.unwrap();
        for _ in 0..20 {
            let mut small = lines.phone.open().await.unwrap();
            small.write_all(b"hello").await.unwrap();
            small.flush().await.unwrap();
            let mut there = lines.to_computer.recv().await.unwrap();
            let mut got = [0; 5];
            there.read_exact(&mut got).await.unwrap();
            assert_eq!(&got, b"hello");
        }
    };
    tokio::select! {
        () = fill => panic!("the line broke"),
        () = soon("a small word", other) => {}
    }
}

#[tokio::test]
async fn one_stream_too_many_is_refused_on_the_side_that_asks_and_the_line_stays() {
    let mut pair = Pair::new().await;
    let mut lines = pair.lines().await;
    let mut open = Vec::new();
    for _ in 0..MAX_STREAMS {
        open.push(lines.phone.open().await.unwrap());
    }
    let refused = soon("an answer", lines.phone.open()).await;
    assert_eq!(refused.unwrap_err(), NoStream);
    open.clear();
    let mut again = soon("a stream", lines.phone.open()).await.unwrap();
    again.write_all(b"hello").await.unwrap();
    again.flush().await.unwrap();
    let there = soon("the stream there", lines.to_computer.recv()).await;
    assert!(there.is_some());
}

#[tokio::test]
async fn a_phone_that_opens_too_many_loses_those_and_keeps_the_line() {
    let mut pair = Pair::new().await;
    let mut lines = pair.lines().await;
    // Streams that this side has not finished with, while the phone gave them up already.
    let mut held = Vec::new();
    for _ in 0..MAX_STREAMS {
        let mut stream = lines.phone.open().await.unwrap();
        stream.write_all(b"hello").await.unwrap();
        stream.flush().await.unwrap();
        held.push(soon("a stream", lines.to_computer.recv()).await.unwrap());
    }
    let mut more = soon("a stream", lines.phone.open()).await.unwrap();
    more.write_all(b"hello").await.unwrap();
    more.flush().await.unwrap();
    let mut rest = Vec::new();
    let refused = soon("a reset", more.read_to_end(&mut rest)).await;
    assert!(refused.is_err() || rest.is_empty());
    assert!(lines.to_computer.try_recv().is_err());
    held.clear();
    let mut last = soon("a stream", lines.phone.open()).await.unwrap();
    last.write_all(b"hello").await.unwrap();
    last.flush().await.unwrap();
    assert!(soon("room again", lines.to_computer.recv()).await.is_some());
}

#[tokio::test]
async fn ending_a_line_ends_every_stream_and_the_other_side_hears_it() {
    let mut pair = Pair::new().await;
    let mut lines = pair.lines().await;
    let mut stream = lines.phone.open().await.unwrap();
    stream.write_all(b"hello").await.unwrap();
    stream.flush().await.unwrap();
    let mut there = lines.to_computer.recv().await.unwrap();
    there.read_exact(&mut [0; 5]).await.unwrap();

    lines.computer.end(Ended::Removed);
    let mut rest = Vec::new();
    let _ = soon("the end here", there.read_to_end(&mut rest)).await;
    let _ = soon("the end there", stream.read_to_end(&mut rest)).await;
    assert!(rest.is_empty());
    let why = soon("the word", lines.phone.wait_end()).await;
    assert_eq!(why, Ended::There(1008));
    assert_eq!(lines.computer.wait_end().await, Ended::Removed);
    assert_eq!(lines.computer.open().await.unwrap_err(), NoStream);
}

/// A phone that was removed still hears the answer that says so.
#[tokio::test]
async fn what_was_said_arrives_before_a_line_is_finished() {
    let mut lines = Pair::new().await.lines().await;
    let mut asks = lines.phone.open().await.unwrap();
    asks.write_all(b"?").await.unwrap();
    asks.flush().await.unwrap();
    let mut answers = soon("a stream", lines.to_computer.recv()).await.unwrap();
    let said = vec![7; 200_000];
    answers.write_all(&said).await.unwrap();
    answers.shutdown().await.unwrap();
    lines.computer.finish(Ended::Removed).await;
    let mut heard = Vec::new();
    asks.read_to_end(&mut heard).await.unwrap();
    assert!(heard == said, "{} bytes", heard.len());
    assert_eq!(
        soon("the end", lines.phone.wait_end()).await,
        Ended::There(1008)
    );
}

#[tokio::test]
async fn a_dropped_line_is_a_closed_one() {
    let mut pair = Pair::new().await;
    let lines = pair.lines().await;
    drop(lines.phone);
    let why = soon("the word", lines.computer.wait_end()).await;
    assert_eq!(why, Ended::There(1000));
}

#[tokio::test]
async fn without_a_sign_of_life_a_line_ends_after_the_time_that_is_set() {
    let mut pair = Pair::new().await;
    // Holds its session open and says nothing.
    let (_silent, here) = pair.sessions().await;
    let pulse = Pulse {
        ask_every: Duration::from_millis(50),
        dead_after: Duration::from_millis(400),
    };
    let start = Instant::now();
    let (line, _streams) = Line::new(here, pulse, false);
    assert_eq!(soon("the end", line.wait_end()).await, Ended::Silent);
    assert!(start.elapsed() >= pulse.dead_after);
}

#[tokio::test]
async fn a_quiet_line_lives_on() {
    let mut pair = Pair::new().await;
    let (there, here) = pair.sessions().await;
    let pulse = Pulse {
        ask_every: Duration::from_millis(50),
        dead_after: Duration::from_millis(500),
    };
    let (phone, _a) = Line::new(there, pulse, true);
    let (computer, _b) = Line::new(here, pulse, false);
    // The rule is about time, so this one waits: three times as long as a dead line would live.
    let ended = async {
        tokio::select! {
            why = phone.wait_end() => why,
            why = computer.wait_end() => why,
        }
    };
    let ended = tokio::time::timeout(pulse.dead_after * 3, ended).await;
    assert!(ended.is_err(), "it ended: {ended:?}");
}

#[tokio::test]
async fn the_messages_are_those_both_phones_know() {
    let vectors = vectors();
    assert_eq!(vectors["chunk_most"], caboose_line::CHUNK);
    assert_eq!(vectors["streams_most"], MAX_STREAMS);
    assert_eq!(vectors["window"], caboose_line::WINDOW);

    let mut pair = Pair::new().await;
    let (there, here) = pair.sessions().await;
    let (_line, mut streams) = Line::new(here, Pulse::default(), false);
    let heard = async |kind: u8| loop {
        let event = there.link.next_event_locked_now(&there.roster).await;
        match event.unwrap() {
            Some(SessionEvent::AppData(message)) if message[0] == kind => return message,
            Some(_) => {}
            None => panic!("the line ended"),
        }
    };
    let ping = payload(&vectors, "ping");
    assert_eq!(ping[0], PING);
    there.link.send_data(&ping).await.unwrap();
    let pong = soon("a pong", heard(PONG)).await;
    assert_eq!(pong, payload(&vectors, "pong for it"));

    let name = "request on stream 1 of the dialing side, then the end of its half";
    let request = payload(&vectors, name);
    assert_eq!(request[0], BYTES);
    there.link.send_data(&request).await.unwrap();
    let mut stream = soon("a stream", streams.recv()).await.unwrap();
    let mut got = Vec::new();
    soon("a request", stream.read_to_end(&mut got))
        .await
        .unwrap();
    let all = vectors["payloads"].as_array().unwrap();
    let whole = all.iter().find(|one| one["name"] == name).unwrap();
    assert_eq!(got, bytes(&whole["bytes_hex"]));
}

/// The streams are never opened, so nobody ever reads what comes for them.
#[tokio::test]
async fn bytes_for_streams_that_nobody_opened_are_a_flood() {
    let mut pair = Pair::new().await;
    let (there, here) = pair.sessions().await;
    let (line, _streams) = Line::new(here, Pulse::default(), false);
    let one = |stream: u32| {
        // A frame of data without a flag, one byte long.
        let mut frame = vec![0; 4];
        frame.extend(stream.to_be_bytes());
        frame.extend([0, 0, 0, 1, 7]);
        frame
    };
    let mut message = vec![BYTES];
    message.extend((0..1000).flat_map(|n| one(1_000_001 + 2 * n)));
    there.link.send_data(&message).await.unwrap();
    let why = soon("the end", line.wait_end()).await;
    assert_eq!(why, Ended::Fault(Fault::Flood));
    // Not the number that means "removed".
    let heard = async {
        while let Ok(Some(event)) = there.link.next_event_locked_now(&there.roster).await {
            if let SessionEvent::Closed { code, .. } = event {
                return Some(code);
            }
        }
        None
    };
    assert_eq!(soon("the word", heard).await, Some(1013));
}

#[tokio::test]
async fn what_is_not_of_this_layer_ends_the_line() {
    let vectors = vectors();
    let mut pair = Pair::new().await;
    for refused in vectors["refused"].as_array().unwrap() {
        let (there, here) = pair.sessions().await;
        let (line, _streams) = Line::new(here, Pulse::default(), false);
        let message = bytes(&refused["payload_hex"]);
        there.link.send_data(&message).await.unwrap();
        let why = soon("the end", line.wait_end()).await;
        let fault = matches!(why, Ended::Fault(Fault::Message | Fault::Streams));
        assert!(fault, "{}: {why:?}", refused["name"]);
    }
}

#[derive(Clone, Copy, PartialEq)]
enum Writes {
    Arrive,
    Hang,
    Fail,
}

/// The way from the computer to the phone. The way back always works.
struct Way {
    path: Box<dyn PathStream>,
    writes: watch::Receiver<Writes>,
    /// Somebody has tried to write since they do not arrive.
    tried: watch::Sender<bool>,
}

struct WayThere {
    path: Box<dyn PathWriter>,
    writes: watch::Receiver<Writes>,
    tried: watch::Sender<bool>,
}

#[async_trait]
impl PathStream for Way {
    fn provider_id(&self) -> ProviderId {
        self.path.provider_id()
    }

    fn peer_ip(&self) -> Option<IpAddr> {
        self.path.peer_ip()
    }

    async fn send_chunk(&mut self, bytes: &[u8]) -> Result<(), RuntimeError> {
        self.path.send_chunk(bytes).await
    }

    async fn recv_chunk(&mut self, buffer: &mut [u8]) -> Result<usize, RuntimeError> {
        self.path.recv_chunk(buffer).await
    }

    async fn close(&mut self) -> Result<(), RuntimeError> {
        self.path.close().await
    }

    fn into_split(self: Box<Self>) -> (Box<dyn PathReader>, Box<dyn PathWriter>) {
        let (reads, path) = self.path.into_split();
        let there = WayThere {
            path,
            writes: self.writes,
            tried: self.tried,
        };
        (reads, Box::new(there))
    }
}

#[async_trait]
impl PathWriter for WayThere {
    async fn send_chunk(&mut self, bytes: &[u8]) -> Result<(), RuntimeError> {
        let writes = *self.writes.borrow();
        if writes != Writes::Arrive {
            self.tried.send_replace(true);
        }
        match writes {
            Writes::Arrive => self.path.send_chunk(bytes).await,
            Writes::Hang => std::future::pending().await,
            Writes::Fail => Err(RuntimeError::Io(ErrorKind::BrokenPipe.into())),
        }
    }

    async fn close(&mut self) -> Result<(), RuntimeError> {
        self.path.close().await
    }
}

/// The phone's end, and the line of the computer whose writes do not arrive.
async fn writes(writes: Writes, pulse: Pulse) -> (caboose_line::Session, Line) {
    let (says, how) = watch::channel(Writes::Arrive);
    let (tried, mut is_tried) = watch::channel(false);
    let mut pair = Pair::new().await;
    let way = |path| -> Box<dyn PathStream> {
        Box::new(Way {
            path,
            writes: how,
            tried,
        })
    };
    let (there, here) = pair.sessions_over(way).await;
    let (line, _) = Line::new(here, pulse, false);
    says.send_replace(writes);
    // The line asks for a sign of life by itself.
    let _ = soon("a write", is_tried.wait_for(|tried| *tried)).await;
    (there, line)
}

/// The library would wait 30 seconds for the write.
const NOT_BY_THE_LIBRARY: Duration = Duration::from_secs(15);

/// Until the computer has let go of the path.
async fn is_let_go(there: &caboose_line::Session) {
    let gone =
        async { while let Ok(Some(_)) = there.link.next_event_locked_now(&there.roster).await {} };
    soon("the end of the path", gone).await;
}

#[tokio::test]
async fn a_write_that_hangs_does_not_hold_up_the_end_of_a_silent_line() {
    let pulse = Pulse {
        ask_every: Duration::from_millis(50),
        dead_after: Duration::from_millis(400),
    };
    let (there, line) = writes(Writes::Hang, pulse).await;
    let start = Instant::now();
    assert_eq!(soon("the end", line.wait_end()).await, Ended::Silent);
    is_let_go(&there).await;
    assert!(start.elapsed() < NOT_BY_THE_LIBRARY);
}

/// The phone still speaks, so only the removal ends the line.
#[tokio::test]
async fn a_write_that_hangs_does_not_hold_up_a_removal() {
    let pulse = Pulse {
        ask_every: Duration::from_millis(50),
        dead_after: Duration::from_secs(120),
    };
    let (there, line) = writes(Writes::Hang, pulse).await;
    let start = Instant::now();
    line.end(Ended::Removed);
    assert_eq!(line.wait_end().await, Ended::Removed);
    assert_eq!(line.open().await.unwrap_err(), NoStream);
    is_let_go(&there).await;
    assert!(start.elapsed() < NOT_BY_THE_LIBRARY);
}

/// The library reports it like a word of the other side, with the number 1011.
#[tokio::test]
async fn a_write_that_fails_here_is_no_word_of_the_other_side() {
    let pulse = Pulse {
        ask_every: Duration::from_millis(50),
        ..Pulse::default()
    };
    let (there, line) = writes(Writes::Fail, pulse).await;
    // The phone is gone without a word.
    drop(there);
    assert_eq!(soon("the end", line.wait_end()).await, Ended::Path);
}
