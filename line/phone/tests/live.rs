//! Our crate against the pretend program of the desktop project, which has the computer's own part of
//! the line: `PRETEND=<its window, ip:port> cargo test --test live -- --ignored`, with a program that
//! was just started with `--line 0`.

use std::io::{Read, Write};
use std::net::TcpStream;
use std::sync::Arc;
use std::time::{Duration, Instant};

use caboose_phone_line::{
    LineEvents, LineIs, LineState, Paired, PairingFault, PhoneKind, PhoneLine, RequestFault,
    WhyNot, pair,
};
use serde_json::{Value, json};

struct Window(String);

impl Window {
    fn asked(&self, first: &str, body: &str) -> String {
        let mut line = TcpStream::connect(&self.0).unwrap();
        let (at, long) = (&self.0, body.len());
        let head = format!("{first} HTTP/1.1\r\nhost: {at}\r\ncontent-type: application/json\r\n");
        write!(
            line,
            "{head}content-length: {long}\r\nconnection: close\r\n\r\n{body}"
        )
        .unwrap();
        let mut answer = String::new();
        line.read_to_string(&mut answer).unwrap();
        answer
    }

    fn does(&self, path: &str, what: Value) {
        let said = self.asked(&format!("POST /api/{path}"), &what.to_string());
        assert!(said.starts_with("HTTP/1.1 204"), "{what}");
    }

    fn view(&self) -> Value {
        let said = self.asked("GET /api/view", "");
        serde_json::from_str(said.split_once("\r\n\r\n").unwrap().1).unwrap()
    }

    async fn square(&self) -> String {
        self.does("intent", json!({"kind": "addPhone"}));
        let link = || {
            self.view()["flow"]["step"]["link"]
                .as_str()
                .map(str::to_owned)
        };
        soon("a square", || link().filter(|link| !link.is_empty())).await
    }

    async fn pairs(&self) -> Arc<Paired> {
        let paired = pair(self.square().await, PhoneKind::Android, false, None).await;
        let paired = paired.unwrap_or_else(|e| panic!("{e}"));
        let words = || self.view()["flow"]["step"]["words"].as_array().cloned();
        let words = soon("the words", words).await;
        assert!(
            paired.words().iter().any(|row| words == *row),
            "other words"
        );
        paired
    }
}

async fn soon<T>(what: &str, look: impl Fn() -> Option<T>) -> T {
    let since = Instant::now();
    loop {
        if let Some(it) = look() {
            return it;
        }
        assert!(
            since.elapsed() < Duration::from_secs(30),
            "{what} takes too long"
        );
        tokio::task::yield_now().await;
    }
}

struct Nobody;

impl LineEvents for Nobody {
    fn changed(&self, _: LineState) {}
    fn has_tunnel(&self) -> bool {
        false
    }
}

struct Phone(Arc<PhoneLine>);

impl Phone {
    fn new(paired: &Paired) -> Self {
        let line = PhoneLine::new(paired.key(), Arc::new(Nobody));
        let line = line.unwrap_or_else(|e| panic!("{e}"));
        line.connect();
        Self(line)
    }

    async fn is(&self, line: LineIs) -> LineState {
        let state = || Some(self.0.state()).filter(|state| state.line == line);
        soon(&format!("{line:?}"), state).await
    }

    async fn gets(&self, path: &str) -> Result<(u16, Value), RequestFault> {
        let path = format!("/caboose/{path}");
        let reply = self
            .0
            .request("GET".into(), path, vec![], None, 30_000, None)
            .await?;
        let mut all = Vec::new();
        while let Some(piece) = reply.next(Some(30_000)).await? {
            all.extend(piece);
        }
        Ok((reply.status(), serde_json::from_slice(&all).unwrap()))
    }

    async fn stands(&self, how: &str) -> Value {
        let since = Instant::now();
        loop {
            // A line that ends in the middle takes the request with it, and the next line is asked.
            let hello = self.gets("hello").await.map(|(_, hello)| hello);
            if let Ok(hello) = &hello
                && hello["standing"]["type"] == how
            {
                return hello.clone();
            }
            assert!(
                since.elapsed() < Duration::from_secs(30),
                "{how}: {hello:?}"
            );
        }
    }
}

#[tokio::test]
#[ignore = "needs a pretend computer"]
async fn a_phone_and_the_computers_own_part() {
    let window = Window(std::env::var("PRETEND").unwrap());

    // No is no, and the key opens nothing after it.
    let refused = window.pairs().await;
    let phone = Phone::new(&refused);
    phone.stands("waiting").await;
    window.does("intent", json!({"kind": "no"}));
    phone.is(LineIs::Revoked).await;

    let square = window.square().await;
    let paired = pair(square.clone(), PhoneKind::Android, false, None).await;
    let paired = paired.unwrap_or_else(|e| panic!("{e}"));
    let again = pair(square, PhoneKind::Iphone, false, None).await.err();
    assert_eq!(again, Some(PairingFault::UsedByAnother));
    let phone = Phone::new(&paired);
    assert_eq!(phone.stands("waiting").await["computer"], paired.computer());
    assert_eq!(phone.gets("3/state").await.unwrap().0, 403);
    window.does("intent", json!({"kind": "yes"}));
    assert_eq!(phone.stands("in").await["computer"], phone.0.computer());
    assert_eq!(phone.gets("3/state").await.unwrap().0, 200);

    // Lost and back, and the computer starts again.
    let lines = phone.0.state().lines;
    window.does("happen", json!({"kind": "lineBreaks"}));
    phone.is(LineIs::Waiting).await;
    window.does("happen", json!({"kind": "lineIsBack"}));
    assert!(phone.is(LineIs::Open).await.lines > lines);
    window.does("happen", json!({"kind": "restart"}));
    phone.stands("in").await;

    // Removed: the key stays, because the next line says until when. Deleted: over.
    let removed = window.view()["phones"][0]["id"].clone();
    window.does("intent", json!({"kind": "removePhone", "phone": removed}));
    window.does("intent", json!({"kind": "yes"}));
    let taken = || Some(phone.0.state()).filter(|state| state.why == WhyNot::TakenOut);
    soon("1008", taken).await;
    phone.stands("removed").await;
    window.does("happen", json!({"kind": "timePasses", "seconds": 604_801}));
    phone.is(LineIs::Revoked).await;
}
