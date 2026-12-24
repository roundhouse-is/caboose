//! One request on one stream of the line.

use std::pin::pin;
use std::sync::Arc;
use std::time::Duration;

use bytes::Bytes;
use caboose_line::Ended;
use http_body_util::{BodyExt, Full};
use hyper::body::Incoming;
use hyper::client::conn::http1;
use hyper::header::{HOST, HeaderName, HeaderValue};
use hyper::{Method, Uri};
use hyper_util::rt::TokioIo;
use tokio::sync::OwnedSemaphorePermit;
use tokio::time::timeout;

use crate::Task;
use crate::api::{Header, RequestFault, Stop};
use crate::keeper::{Keeper, LAST_WORD};

/// A body lies in memory, once here and once in the app. No computer takes a longer one.
const MOST_BODY: usize = 20 * 1024 * 1024;

pub type Made = hyper::Request<Full<Bytes>>;

/// What is still to come of an answer. The stream ends with it.
pub struct Answer {
    body: Incoming,
    stop: Arc<Stop>,
    _stream: Task<()>,
    _place: OwnedSemaphorePermit,
}

pub async fn ask(
    keeper: &Keeper,
    request: Made,
    bound: Duration,
    stop: Arc<Stop>,
) -> Result<(u16, Vec<Header>, Answer), RequestFault> {
    let until = tokio::time::Instant::now() + bound;
    let opened = tokio::select! {
        biased;
        () = stop.stopped() => return Err(RequestFault::Stopped),
        opened = tokio::time::timeout_at(until, keeper.stream()) => opened,
    };
    let (stream, line, place) = opened.map_err(|_| RequestFault::NoLine)?;
    let answered = async {
        let (mut send, connection) = http1::handshake(TokioIo::new(stream)).await?;
        let stops = stop.clone();
        // Nothing comes on a stream that is gone, so this also ends whoever waits for the answer.
        let stream = Task(tokio::spawn(async move {
            let mut connection = pin!(connection);
            let end = tokio::select! {
                () = stops.stopped() => return,
                _ = &mut connection => return,
                end = line.wait_end() => end,
            };
            // The streams of a line that this side ended hear nothing of it. When the computer ended
            // it, its last bytes may still be on the way through them.
            if let Ended::There(_) = end {
                let _ = timeout(LAST_WORD, connection).await;
            }
        }));
        let answer = send.send_request(request).await?;
        Ok::<_, hyper::Error>((answer, stream))
    };
    let answered = tokio::time::timeout_at(until, answered).await;
    let Ok(Ok((answer, stream))) = answered else {
        return Err(broke(&stop));
    };
    let (head, body) = answer.into_parts();
    let headers = head.headers.iter().filter_map(|(name, value)| {
        Some(Header {
            name: name.as_str().to_owned(),
            value: value.to_str().ok()?.to_owned(),
        })
    });
    let answer = Answer {
        body,
        stop,
        _stream: stream,
        _place: place,
    };
    Ok((head.status.as_u16(), headers.collect(), answer))
}

fn broke(stop: &Stop) -> RequestFault {
    match stop.is_stopped() {
        true => RequestFault::Stopped,
        false => RequestFault::Broke,
    }
}

/// Knows what is no request before there is a line.
pub fn made(
    method: &str,
    path: &str,
    headers: Vec<Header>,
    body: Option<Vec<u8>>,
) -> Result<Made, RequestFault> {
    let not = RequestFault::NotARequest;
    let method = Method::from_bytes(method.as_bytes()).map_err(|_| not)?;
    let uri: Uri = path.parse().map_err(|_| not)?;
    // Only what stands on this line: no address of anybody else.
    if !path.starts_with('/') || uri.authority().is_some() {
        return Err(not);
    }
    let body = body.unwrap_or_default();
    if body.len() > MOST_BODY {
        return Err(RequestFault::TooLarge);
    }
    let body = Full::new(Bytes::from(body));
    let mut made = hyper::Request::new(body);
    *made.method_mut() = method;
    *made.uri_mut() = uri;
    for header in headers {
        let name = HeaderName::from_bytes(header.name.as_bytes()).map_err(|_| not)?;
        let value = HeaderValue::from_str(&header.value).map_err(|_| not)?;
        made.headers_mut().append(name, value);
    }
    let host = HeaderValue::from_static("caboose");
    made.headers_mut().insert(HOST, host);
    Ok(made)
}

impl Answer {
    pub async fn next(&mut self, bound: Option<Duration>) -> Result<Option<Vec<u8>>, RequestFault> {
        loop {
            let frame = self.body.frame();
            let frame = match bound {
                Some(bound) => timeout(bound, frame)
                    .await
                    .map_err(|_| RequestFault::Broke)?,
                None => frame.await,
            };
            match frame {
                None => return Ok(None),
                Some(Err(_)) => return Err(broke(&self.stop)),
                Some(Ok(frame)) => {
                    // What is not data is a trailer, and nobody asks for one.
                    if let Ok(data) = frame.into_data()
                        && !data.is_empty()
                    {
                        return Ok(Some(data.into()));
                    }
                }
            }
        }
    }
}
