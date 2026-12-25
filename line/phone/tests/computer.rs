//! Our crate against an invented computer, over a real path on this machine.

use std::convert::Infallible;
use std::net::{IpAddr, SocketAddr, TcpListener};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use async_trait::async_trait;
use bytes::Bytes;
use caboose_line::{Ended, Fault, Line, Pulse, Session, words};
use caboose_phone_line::{
    Header, LineEvents, LineIs, LineState, Paired, PairingFault, PhoneKind, PhoneLine, Reply,
    RequestFault, Stop, WhyNot, look_at_square, pair,
};
use http_body_util::{BodyExt, Full};
use hyper::Response;
use hyper::body::Incoming;
use hyper::server::conn::http1;
use hyper::service::service_fn;
use hyper_util::rt::TokioIo;
use link_core::identity::EndpointIdentity;
use link_core::pairing::{
    IssueOptions, PairingCodeKind, PairingConfig, PairingManager, PairingPathKind,
};
use link_core::policy::ProviderId;
use link_core::roster::Roster;
use link_core::v2::V2PairOutcome;
use link_runtime::{
    DEFAULT_PRE_AUTH_TIMEOUT, DirectListener, PathListener, PathReader, PathStream, PathWriter,
    RuntimeError, V2ResponderState, V2SessionDriver, drive_v2_pake_pair_responder,
};

const PAGE: &str = "https://caboose.example/connect?l=en&w=1#";

fn now() -> u64 {
    let since = SystemTime::now().duration_since(UNIX_EPOCH);
    since.unwrap().as_secs()
}

/// Long enough for a busy machine. Only a test that fails waits for it.
async fn soon<T>(what: &str, work: impl Future<Output = T>) -> T {
    let done = tokio::time::timeout(Duration::from_secs(40), work).await;
    done.unwrap_or_else(|_| panic!("{what} takes too long"))
}

struct Computer {
    own: EndpointIdentity,
    codes: Arc<Mutex<PairingManager>>,
    roster: Arc<Mutex<Roster>>,
    door: DirectListener,
    state: V2ResponderState,
}

impl Computer {
    async fn new() -> Self {
        Self::at(0).await
    }

    async fn at(port: u16) -> Self {
        let door = DirectListener::bind(([127, 0, 0, 1], port).into(), None);
        Self {
            own: EndpointIdentity::generate().unwrap(),
            codes: Arc::new(Mutex::new(PairingManager::new(PairingConfig::default()))),
            roster: Arc::default(),
            door: door.await.unwrap(),
            state: V2ResponderState::new(),
        }
    }

    /// What stands behind the `#` of a square with this address.
    fn signed(&self, at: &str) -> String {
        let ways: Vec<_> = at.split(' ').map(|at| format!("direct:{at}")).collect();
        let mut roster = self.roster.lock().unwrap();
        let routes = PairingManager::announced_route_set(&self.own, &ways);
        let routes = roster.bump_local_routes(&routes, now()).unwrap();
        let options = IssueOptions {
            requested_kind: Some(PairingCodeKind::Remote3Group),
            ..IssueOptions::default()
        };
        let mut codes = self.codes.lock().unwrap();
        let link = codes.issue_pairing_uri(&self.own, "Caboose", &routes, options, now());
        link.unwrap()
            .uri
            .strip_prefix("tendril://pair?")
            .unwrap()
            .to_owned()
    }

    fn square(&self) -> String {
        format!("{PAGE}{}", self.signed(&self.door.local_addr().to_string()))
    }

    /// Lets phones pair until the work is done. Gives the check text when one came to it whole.
    async fn pairs<T>(&mut self, work: impl Future<Output = T>) -> (T, Option<String>) {
        let mut check = None;
        tokio::pin!(work);
        loop {
            tokio::select! {
                done = &mut work => return (done, check),
                came = self.lets_pair() => check = check.or(came),
            }
        }
    }

    async fn lets_pair(&mut self) -> Option<String> {
        let mut path = self.door.accept().await.unwrap();
        self.answers(path.as_mut()).await
    }

    async fn answers(&self, path: &mut dyn PathStream) -> Option<String> {
        let driven = drive_v2_pake_pair_responder(
            path,
            &self.own,
            &self.codes,
            &self.roster,
            PairingPathKind::Remote,
            now(),
            &self.state,
            None,
        );
        match driven.await.ok()?.outcome {
            V2PairOutcome::ResponderPending {
                device_id,
                pairing_sas,
                ..
            } => {
                let mut roster = self.roster.lock().unwrap();
                roster.confirm_peer(&device_id, Some(&pairing_sas)).unwrap();
                Some(pairing_sas)
            }
            _ => None,
        }
    }

    /// Other programs on this machine may knock at a new port and say nothing. They are passed over.
    async fn takes_a_line(&mut self) -> Line {
        loop {
            if let Some(line) = self.lets_in().await {
                return line;
            }
        }
    }

    /// Answers whoever comes until the work is done. Nobody may get in.
    async fn refuses<T>(&mut self, work: impl Future<Output = T>) -> T {
        tokio::select! {
            done = work => done,
            _ = self.takes_a_line() => panic!("somebody got in"),
        }
    }

    async fn lets_in(&mut self) -> Option<Line> {
        let path = self.door.accept().await.unwrap();
        let link = V2SessionDriver::accept_locked(
            path,
            &self.own,
            &self.roster,
            now(),
            &self.state,
            None,
            None,
            DEFAULT_PRE_AUTH_TIMEOUT,
        );
        let session = Session {
            link: link.await.ok()?.into_concurrent(),
            roster: self.roster.clone(),
            now: Arc::new(now),
        };
        let (line, mut streams) = Line::new(session, Pulse::default(), false);
        tokio::spawn(async move {
            while let Some(stream) = streams.recv().await {
                let served = http1::Builder::new()
                    .serve_connection(TokioIo::new(stream), service_fn(answers));
                tokio::spawn(served);
            }
        });
        Some(line)
    }

    async fn meets(&mut self) -> Arc<Paired> {
        let square = self.square();
        let (paired, check) = self
            .pairs(pair(square, PhoneKind::Android, false, None))
            .await;
        let paired = paired.unwrap_or_else(|e| panic!("{e}"));
        let three = words(&check.unwrap()).unwrap().map(|word| word.english);
        assert_eq!(paired.words(), [three]);
        paired
    }
}

/// `/back` gives back what came, `/never` nothing, `/half` a part and then nothing more.
async fn answers(request: hyper::Request<Incoming>) -> Result<Response<HalfBody>, Infallible> {
    let path = request.uri().path().to_owned();
    if path == "/never" {
        return std::future::pending().await;
    }
    let kind = request.headers().get("kind").cloned();
    let body = request.into_body().collect().await.unwrap().to_bytes();
    let mut answer = Response::new(if path == "/half" {
        HalfBody::Half(Some(Bytes::from_static(b"half")))
    } else {
        HalfBody::Whole(Full::new(body))
    });
    if let Some(kind) = kind {
        answer.headers_mut().insert("kind", kind);
    }
    Ok(answer)
}

enum HalfBody {
    Whole(Full<Bytes>),
    Half(Option<Bytes>),
}

impl hyper::body::Body for HalfBody {
    type Data = Bytes;
    type Error = Infallible;

    fn poll_frame(
        self: std::pin::Pin<&mut Self>,
        cx: &mut std::task::Context<'_>,
    ) -> std::task::Poll<Option<Result<hyper::body::Frame<Bytes>, Infallible>>> {
        match self.get_mut() {
            Self::Whole(body) => std::pin::Pin::new(body).poll_frame(cx),
            Self::Half(piece) => match piece.take() {
                Some(piece) => std::task::Poll::Ready(Some(Ok(hyper::body::Frame::data(piece)))),
                None => std::task::Poll::Pending,
            },
        }
    }
}

async fn get(line: &PhoneLine, path: &str, bound: u64) -> Result<Arc<Reply>, RequestFault> {
    line.request("GET".into(), path.into(), vec![], None, bound, None)
        .await
}

struct Heard(tokio::sync::mpsc::UnboundedSender<LineState>, bool);

impl LineEvents for Heard {
    fn changed(&self, state: LineState) {
        let _ = self.0.send(state);
    }
    fn has_tunnel(&self) -> bool {
        self.1
    }
}

struct Phone {
    line: Arc<PhoneLine>,
    heard: tokio::sync::mpsc::UnboundedReceiver<LineState>,
}

impl Phone {
    fn new(key: String) -> Self {
        let (tell, heard) = tokio::sync::mpsc::unbounded_channel();
        let line = PhoneLine::new(key, Arc::new(Heard(tell, false)));
        let line = line.unwrap_or_else(|e| panic!("{e}"));
        Self { line, heard }
    }

    /// The next time the line is like this.
    async fn is(&mut self, line: LineIs) -> LineState {
        let wait = async {
            loop {
                let state = self.heard.recv().await.unwrap();
                if state.line == line {
                    return state;
                }
            }
        };
        soon(&format!("{line:?}"), wait).await
    }
}

fn changed(square: &str, name: &str, to: Option<&str>) -> String {
    let (page, signed) = square.split_once('#').unwrap();
    let parts = signed
        .split('&')
        .filter_map(|part| match part.split_once('=') {
            Some((has, _)) if has == name => to.map(|to| format!("{name}={to}")),
            _ => Some(part.to_owned()),
        });
    format!("{page}#{}", parts.collect::<Vec<_>>().join("&"))
}

fn of<'a>(square: &'a str, name: &str) -> &'a str {
    let parts = square.split(['#', '&']);
    parts
        .filter_map(|part| part.split_once('='))
        .find(|(has, _)| *has == name)
        .unwrap()
        .1
}

fn unsigned(square: &str) -> String {
    changed(&changed(square, "rs", None), "rq", None)
}

#[tokio::test]
async fn what_is_wrong_with_a_square_is_known_before_anything_is_dialed() {
    let knocks = TcpListener::bind("127.0.0.1:0").unwrap();
    knocks.set_nonblocking(true).unwrap();
    let at = knocks.local_addr().unwrap().to_string();
    let (one, other) = (Computer::new().await, Computer::new().await);
    let good = format!("{PAGE}{}", one.signed(&at));
    let page = |words: &str| good.replace("l=en&w=1", words);
    for fits in [
        good.clone(),
        page("l=en"),
        page("w=1&l=fr&x=2"),
        page(""),
        unsigned(&good),
        format!("{PAGE}{}", other.signed("100.64.0.2:5186")),
        format!("{PAGE}{}", other.signed("[fd7a:115c:a1e0::2]:5186")),
    ] {
        assert_eq!(look_at_square(fits), Ok(()));
    }
    let theirs = other.square();
    let mixed = |name| changed(&unsigned(&good), name, Some(of(&theirs, name)));
    let update = PairingFault::UpdatePhone;
    let cases = [
        (page("w=2"), update),
        (page("w=0"), update),
        (page("w="), update),
        (page("w=one"), update),
        (page("w=1&w=2"), update),
        (
            "https://caboose.example/connect?w=2#v=9&all=new".into(),
            update,
        ),
        (
            "https://caboose.example/connect?w=1#v=9&all=new".into(),
            PairingFault::NotACode,
        ),
        (
            "https://caboose.example/connect".into(),
            PairingFault::NotACode,
        ),
        (String::new(), PairingFault::NotACode),
        (mixed("id"), PairingFault::OtherComputer),
        (mixed("k"), PairingFault::OtherComputer),
        (
            changed(&unsigned(&good), "id", None),
            PairingFault::OtherComputer,
        ),
        (
            format!("{PAGE}{}", one.signed("203.0.113.7:5186")),
            PairingFault::NotReached,
        ),
        (
            format!("{PAGE}{}", one.signed("[2001:db8::7]:5186")),
            PairingFault::NotReached,
        ),
    ];
    for (square, why) in cases {
        assert_eq!(look_at_square(square.clone()), Err(why));
        assert_eq!(
            pair(square, PhoneKind::Iphone, false, None).await.err(),
            Some(why)
        );
    }
    assert!(knocks.accept().is_err(), "somebody was dialed");
}

/// An address where nobody answers, not even with a no: whoever dials it waits.
struct Dead {
    door: tokio::net::TcpListener,
    _full: Vec<tokio::net::TcpStream>,
}

impl Dead {
    async fn new() -> Self {
        let door = tokio::net::TcpSocket::new_v4().unwrap();
        door.bind(([127, 0, 0, 1], 0).into()).unwrap();
        let door = door.listen(0).unwrap();
        let mut full = Vec::new();
        let at = door.local_addr().unwrap();
        while let Ok(Ok(one)) = tokio::time::timeout(
            Duration::from_millis(300),
            tokio::net::TcpStream::connect(at),
        )
        .await
        {
            full.push(one);
        }
        Self { door, _full: full }
    }
}

#[tokio::test]
async fn a_dead_address_costs_no_time() {
    let mut one = Computer::new().await;
    let dead = Dead::new().await;
    let (first, second) = (dead.door.local_addr().unwrap(), one.door.local_addr());
    let square = format!("{PAGE}{}", one.signed(&format!("{first} {second}")));
    let since = Instant::now();
    let (paired, _) = one
        .pairs(pair(square, PhoneKind::Android, false, None))
        .await;
    let paired = paired.unwrap_or_else(|e| panic!("{e}"));
    let phone = Phone::new(paired.key());
    phone.line.connect();
    soon("a line", one.takes_a_line()).await;
    // One after the other it would take 3 seconds, and that twice.
    assert!(since.elapsed() < Duration::from_secs(6));
}

/// Somebody who hangs up, or who takes everything and says nothing.
async fn stranger(hangs_up: bool) -> SocketAddr {
    let door = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let at = door.local_addr().unwrap();
    tokio::spawn(async move {
        let mut held = vec![];
        while let Ok((path, _)) = door.accept().await {
            if !hangs_up {
                held.push(path);
            }
        }
    });
    at
}

/// In a strange network anybody can have the address that the computer has at home. Which of the two
/// opens first is chance, so it is tried some times.
#[tokio::test]
async fn a_stranger_at_one_address_does_not_hide_the_computer_at_the_other() {
    for hangs_up in [true, true, true, true, true, true, false] {
        let mut one = Computer::new().await;
        let ways = format!("{} {}", stranger(hangs_up).await, one.door.local_addr());
        let square = format!("{PAGE}{}", one.signed(&ways));
        let pairs = one.pairs(pair(square, PhoneKind::Android, false, None));
        let paired = soon("a pairing", pairs).await.0;
        let paired = paired.unwrap_or_else(|e| panic!("{e}, hangs up: {hangs_up}"));
        let phone = Phone::new(paired.key());
        phone.line.connect();
        soon("a line", one.takes_a_line()).await;
    }
}

#[tokio::test]
async fn another_key_than_that_of_the_square_gets_no_words() {
    let (mut one, other) = (Computer::new().await, Computer::new().await);
    let square = unsigned(&one.square());
    let theirs = other.square();
    let square = ["k", "id", "sh"].iter().fold(square, |square, name| {
        changed(&square, name, Some(of(&theirs, name)))
    });
    let (paired, check) = one
        .pairs(pair(square, PhoneKind::Android, false, None))
        .await;
    assert_eq!(paired.err(), Some(PairingFault::OtherKey));
    assert_eq!(check, None);
}

#[tokio::test]
async fn a_code_works_once() {
    let mut one = Computer::new().await;
    let square = one.square();
    let (first, _) = one
        .pairs(pair(square.clone(), PhoneKind::Android, false, None))
        .await;
    assert!(first.is_ok());
    let (again, _) = one
        .pairs(pair(square.clone(), PhoneKind::Android, false, None))
        .await;
    // That somebody else was faster says the computer's own part, which `live.rs` asks.
    assert_eq!(again.err(), Some(PairingFault::CodeOver));
    drop(one);
    assert_eq!(
        pair(square, PhoneKind::Android, false, None).await.err(),
        Some(PairingFault::NotReached)
    );
}

/// Goes away in place of its last word.
struct GoesAway {
    path: Box<dyn PathStream>,
    said: bool,
}

#[async_trait]
impl PathStream for GoesAway {
    fn provider_id(&self) -> ProviderId {
        self.path.provider_id()
    }
    fn peer_ip(&self) -> Option<IpAddr> {
        self.path.peer_ip()
    }
    async fn send_chunk(&mut self, bytes: &[u8]) -> Result<(), RuntimeError> {
        if std::mem::replace(&mut self.said, true) {
            return Err(RuntimeError::Closed);
        }
        self.path.send_chunk(bytes).await
    }
    async fn recv_chunk(&mut self, buffer: &mut [u8]) -> Result<usize, RuntimeError> {
        self.path.recv_chunk(buffer).await
    }
    async fn close(&mut self) -> Result<(), RuntimeError> {
        self.path.close().await
    }
    fn into_split(self: Box<Self>) -> (Box<dyn PathReader>, Box<dyn PathWriter>) {
        self.path.into_split()
    }
}

#[tokio::test]
async fn a_pairing_without_its_last_word_is_not_an_old_code() {
    let mut one = Computer::new().await;
    let square = one.square();
    let paired = pair(square, PhoneKind::Android, false, None);
    tokio::pin!(paired);
    let paired = loop {
        tokio::select! {
            done = &mut paired => break done,
            path = one.door.accept() => {
                let path = path.unwrap();
                one.answers(&mut GoesAway { path, said: false }).await;
            }
        }
    };
    assert_eq!(paired.err(), Some(PairingFault::BrokeOff));
}

#[tokio::test]
async fn a_request_goes_out_and_comes_back_in_pieces() {
    let mut one = Computer::new().await;
    let paired = one.meets().await;
    let mut phone = Phone::new(paired.key());
    assert_eq!(phone.line.computer(), paired.computer());
    assert!(paired.computer().starts_with("dev-") && paired.computer_key().len() == 64);
    let no = get(&phone.line, "/back", 50).await;
    assert_eq!(
        no.err(),
        Some(RequestFault::NoLine),
        "nothing is dialed before the app says so"
    );
    phone.line.connect();
    let _line = soon("a line", one.takes_a_line()).await;
    assert_eq!(phone.is(LineIs::Open).await.lines, 1);

    let much = vec![7; 1_000_000];
    let kind = Header {
        name: "kind".into(),
        value: "file".into(),
    };
    let headers = vec![kind.clone()];
    let body = Some(much.clone());
    let reply = phone.line.request(
        "POST".into(),
        "/back?x=1".into(),
        headers,
        body,
        30_000,
        None,
    );
    let reply = reply.await.unwrap();
    assert_eq!(reply.status(), 200);
    assert!(reply.headers().contains(&kind));
    let mut back = Vec::new();
    while let Some(piece) = reply.next(Some(30_000)).await.unwrap() {
        back.extend(piece);
    }
    assert!(back == much);

    for path in ["https://other.example/", "back", "/a b", "/a\r\nx: y", ""] {
        let not = get(&phone.line, path, 5_000).await.err();
        assert_eq!(not, Some(RequestFault::NotARequest), "{path}");
    }
    for (bytes, why) in [(1, None), (0, Some(RequestFault::TooLarge))] {
        let body = Some(vec![0; 20 * 1024 * 1024 + 1 - bytes]);
        let line = &phone.line;
        let sent = line.request("POST".into(), "/back".into(), vec![], body, 30_000, None);
        assert_eq!(sent.await.err(), why);
    }
    let late = get(&phone.line, "/never", 200).await;
    assert_eq!(late.err(), Some(RequestFault::Broke));

    // More than a computer allows at once: the rest waits for a place and is not lost.
    let held: Vec<_> = futures(&phone, 40).await;
    assert!(held.iter().all(|status| *status == 200));
    assert_eq!(phone.line.state().lines, 1);
}

async fn futures(phone: &Phone, many: usize) -> Vec<u16> {
    let mut all = tokio::task::JoinSet::new();
    for _ in 0..many {
        let line = phone.line.clone();
        all.spawn(async move { get(&line, "/back", 30_000).await.unwrap().status() });
    }
    all.join_all().await
}

#[tokio::test]
async fn an_answer_that_is_cut_is_never_whole() {
    let mut one = Computer::new().await;
    let mut phone = Phone::new(one.meets().await.key());
    phone.line.connect();
    let line = soon("a line", one.takes_a_line()).await;
    phone.is(LineIs::Open).await;
    let reply = get(&phone.line, "/half", 30_000).await.unwrap();
    assert_eq!(reply.next(None).await, Ok(Some(b"half".to_vec())));
    assert_eq!(reply.next(Some(100)).await, Err(RequestFault::Broke));
    let reply = get(&phone.line, "/half", 30_000).await.unwrap();
    assert_eq!(reply.next(None).await, Ok(Some(b"half".to_vec())));
    drop(line);
    assert_eq!(
        soon("the end", reply.next(None)).await,
        Err(RequestFault::Broke)
    );
    assert_eq!(phone.is(LineIs::Waiting).await.why, WhyNot::ClosedThere);
}

#[tokio::test]
async fn only_a_revoked_key_is_over_for_good() {
    let mut one = Computer::new().await;
    let mut phone = Phone::new(one.meets().await.key());
    phone.line.connect();
    let ends = [
        (Ended::Removed, WhyNot::TakenOut),
        (Ended::Fault(Fault::Flood), WhyNot::TooMuch),
        (Ended::Here, WhyNot::ClosedThere),
    ];
    for (end, why) in ends {
        let line = soon("a line", one.takes_a_line()).await;
        phone.is(LineIs::Open).await;
        line.end(end);
        assert_eq!(phone.is(LineIs::Waiting).await.why, why);
    }
    let phones: Vec<String> = {
        let roster = one.roster.lock().unwrap();
        roster.entries().map(|(id, _)| id.clone()).collect()
    };
    for id in phones {
        one.roster
            .lock()
            .unwrap()
            .revoke_peer_at(&id, true, now())
            .unwrap();
    }
    one.refuses(phone.is(LineIs::Revoked)).await;
    phone.line.connect();
    phone.line.network_changed();
    let again = tokio::time::timeout(Duration::from_secs(2), phone.heard.recv()).await;
    assert!(again.is_err(), "a revoked phone goes on");
}

#[tokio::test]
async fn a_stranger_at_the_same_address_is_not_the_computer() {
    let mut one = Computer::new().await;
    let port = one.door.local_addr().port();
    let mut phone = Phone::new(one.meets().await.key());
    drop(one);
    let mut stranger = Computer::at(port).await;
    phone.line.connect();
    let state = stranger.refuses(phone.is(LineIs::Waiting)).await;
    assert!(
        state.why != WhyNot::TakenOut && state.lines == 0,
        "{state:?}"
    );
}

#[tokio::test]
async fn the_app_rests_and_comes_back() {
    let mut one = Computer::new().await;
    let mut phone = Phone::new(one.meets().await.key());
    phone.line.connect();
    let first = soon("a line", one.takes_a_line()).await;
    phone.is(LineIs::Open).await;
    phone.line.rest();
    phone.is(LineIs::Resting).await;
    // With its number, or without one when the way was closed first.
    soon("its end", first.wait_end()).await;
    phone.line.connect();
    let _second = soon("a line", one.takes_a_line()).await;
    assert_eq!(phone.is(LineIs::Open).await.lines, 2);
    phone.line.connect();
    phone.line.network_changed();
    let _third = soon("a line", one.takes_a_line()).await;
    assert_eq!(
        phone.is(LineIs::Open).await.lines,
        3,
        "an open line is left alone, a new network is not"
    );
}

type End = fn(&PhoneLine);

/// The live line waits without a bound, so it has to hear that its line is over, whoever ended that.
#[tokio::test]
async fn an_answer_that_waits_ends_with_its_line() {
    let mut one = Computer::new().await;
    let mut phone = Phone::new(one.meets().await.key());
    let ends: [(&str, End); 3] = [
        ("rest", PhoneLine::rest),
        ("another network", PhoneLine::network_changed),
        ("away and back at once", |line| {
            line.rest();
            line.connect();
        }),
    ];
    for (what, end) in ends {
        phone.line.connect();
        let _line = soon("a line", one.takes_a_line()).await;
        phone.is(LineIs::Open).await;
        let reply = get(&phone.line, "/half", 60_000).await.unwrap();
        assert_eq!(reply.next(None).await, Ok(Some(b"half".to_vec())));
        let ended = async { tokio::join!(reply.next(None), async { end(&phone.line) }).0 };
        assert_eq!(soon(what, ended).await, Err(RequestFault::Broke), "{what}");
    }
}

#[tokio::test]
async fn what_the_app_stops_ends_at_once_and_the_line_stays() {
    let mut one = Computer::new().await;
    let square = one.square();
    let stopped = Stop::new();
    stopped.stop();
    let paired = pair(square, PhoneKind::Android, false, Some(stopped)).await;
    assert_eq!(paired.err(), Some(PairingFault::Stopped));

    let mut phone = Phone::new(one.meets().await.key());
    let line = phone.line.clone();
    let asks = |path: &str, stop: &Arc<Stop>| {
        let (line, path, stop) = (line.clone(), path.to_owned(), stop.clone());
        async move {
            line.request("GET".into(), path, vec![], None, 60_000, Some(stop))
                .await
        }
    };
    let stop = Stop::new();
    let (ends, ()) = tokio::join!(asks("/back", &stop), async { stop.stop() });
    assert_eq!(ends.err(), Some(RequestFault::Stopped), "without a line");

    phone.line.connect();
    let _line = soon("a line", one.takes_a_line()).await;
    phone.is(LineIs::Open).await;
    let stop = Stop::new();
    let later = async {
        // Some answer in between, so that the first request has gone out.
        let other = asks("/back", &Stop::new()).await.unwrap();
        assert_eq!(other.status(), 200);
        stop.stop();
    };
    let (ends, ()) = soon("the end", async {
        tokio::join!(asks("/never", &stop), later)
    })
    .await;
    assert_eq!(ends.err(), Some(RequestFault::Stopped), "before the answer");

    let stop = Stop::new();
    let reply = asks("/half", &stop).await.unwrap();
    assert_eq!(reply.next(None).await, Ok(Some(b"half".to_vec())));
    let (ends, ()) = soon("the end", async {
        tokio::join!(reply.next(None), async { stop.stop() })
    })
    .await;
    assert_eq!(ends, Err(RequestFault::Stopped), "in the answer");
    assert_eq!(asks("/back", &Stop::new()).await.unwrap().status(), 200);
    assert_eq!(phone.line.state().lines, 1);
}
