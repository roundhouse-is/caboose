//! What Kotlin and Swift call.

use std::sync::Arc;
use std::time::Duration;

use crate::ask::{self, Answer};
use crate::keeper::Keeper;
use crate::pairing::{self, Known};
use crate::square::Square;
use crate::{on_ours, runtime};

/// Ends what was started with it. Swift does not say in Rust that a task was cancelled, so the app says it here.
#[derive(uniffi::Object)]
pub struct Stop(tokio::sync::watch::Sender<bool>);

#[uniffi::export]
impl Stop {
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> {
        Arc::new(Self(tokio::sync::watch::Sender::new(false)))
    }

    /// At once and for good, also when nothing was started yet.
    pub fn stop(&self) {
        self.0.send_replace(true);
    }
}

impl Stop {
    pub(crate) fn is_stopped(&self) -> bool {
        *self.0.borrow()
    }

    pub(crate) async fn stopped(&self) {
        // It cannot fail: what it waits for is in this very object.
        drop(self.0.subscribe().wait_for(|stopped| *stopped).await);
    }
}

#[derive(uniffi::Enum, Clone, Copy, PartialEq, Eq, Debug)]
pub enum PhoneKind {
    Android,
    Iphone,
}

/// What came of a pairing. An object and not a record, because a record prints itself in Kotlin, and
/// `key` is all that somebody needs to be this phone.
#[derive(uniffi::Object)]
pub struct Paired {
    pub(crate) computer: String,
    pub(crate) computer_key: String,
    pub(crate) words: Vec<Vec<String>>,
    pub(crate) key: String,
}

#[uniffi::export]
impl Paired {
    /// As `hello` names it. Worked out from the key, not taken from what the computer says.
    pub fn computer(&self) -> String {
        self.computer.clone()
    }

    /// The whole key of the computer as hex. A computer is kept under this one.
    pub fn computer_key(&self) -> String {
        self.computer_key.clone()
    }

    /// Three words for a person to compare, in the language of the window at the computer, or a row
    /// for each language when the square does not say it.
    pub fn words(&self) -> Vec<Vec<String>> {
        self.words.clone()
    }

    /// Of this phone for this computer. The app seals it.
    pub fn key(&self) -> String {
        self.key.clone()
    }
}

#[derive(uniffi::Error, Clone, Copy, PartialEq, Eq, Debug)]
pub enum PairingFault {
    /// Not the text of a square.
    NotACode,
    /// The square is of a way in that this app does not know. Nothing was dialed.
    UpdatePhone,
    /// The name and the key in the square belong to two computers. Nothing was dialed.
    OtherComputer,
    NotReached,
    /// Not the computer that showed the square. Nothing that names this phone has gone out.
    OtherKey,
    /// Somebody else was faster with this code. Nobody may say yes at the computer.
    UsedByAnother,
    /// Wrong, run out or taken back.
    CodeOver,
    /// It ended after this phone had proved the code. Somebody else may have been faster.
    BrokeOff,
    Stopped,
    Failed,
}

impl std::fmt::Display for PairingFault {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "{self:?}")
    }
}

/// Whether a square can be used, without dialing.
#[uniffi::export]
pub fn look_at_square(text: String) -> Result<(), PairingFault> {
    Square::read(&text).map(|_| ())
}

/// Ends by itself after about 30 seconds, and at once with `stop`. `tunnel` as in
/// [`LineEvents::has_tunnel`].
#[uniffi::export]
pub async fn pair(
    text: String,
    kind: PhoneKind,
    tunnel: bool,
    stop: Option<Arc<Stop>>,
) -> Result<Arc<Paired>, PairingFault> {
    let square = Square::read(&text)?;
    let stop = stop.unwrap_or_else(Stop::new);
    let paired = on_ours(async move {
        tokio::select! {
            biased;
            () = stop.stopped() => Err(PairingFault::Stopped),
            paired = pairing::pair(&square, kind, tunnel) => paired,
        }
    })
    .await;
    paired.unwrap_or(Err(PairingFault::Failed)).map(Arc::new)
}

#[derive(uniffi::Enum, Clone, Copy, PartialEq, Eq, Debug)]
pub enum LineIs {
    Resting,
    Dialing,
    /// Open is not enough for the app: the line counts once `hello` has answered on it.
    Open,
    /// Tries again by itself.
    Waiting,
    /// The computer has proved that this phone was deleted there. Only now its key may be forgotten,
    /// and nothing is dialed any more.
    Revoked,
}

/// Why there is no line. Only `TakenOut` and `LineIs::Revoked` mean that somebody removed the phone.
#[derive(uniffi::Enum, Clone, Copy, PartialEq, Eq, Debug)]
pub enum WhyNot {
    Nothing,
    NotReached,
    /// Another key, or a clock that is off by more than 5 minutes. Nobody can tell them apart.
    OtherKeyOrClock,
    Silent,
    Broke,
    /// The number 1008. The key stays: `hello` on the next line says until when the phone may come back.
    TakenOut,
    /// The number 1013: too much was sent. The pauses grow.
    TooMuch,
    ClosedThere,
    ClosedHere,
}

#[derive(uniffi::Record, Clone, Copy, PartialEq, Eq, Debug)]
pub struct LineState {
    pub line: LineIs,
    pub why: WhyNot,
    /// Lines so far, so that a new one can be told from the old one.
    pub lines: u32,
}

#[uniffi::export(with_foreign)]
pub trait LineEvents: Send + Sync {
    /// Comes on a thread of its own, one call at a time and in order.
    fn changed(&self, state: LineState);
    /// Asked before each try: whether this phone is in a private network such as Tailscale now. Only
    /// then an address in 100.64.0.0/10 is called.
    fn has_tunnel(&self) -> bool;
}

#[derive(uniffi::Record, Clone, PartialEq, Eq)]
pub struct Header {
    pub name: String,
    pub value: String,
}

#[derive(uniffi::Error, Clone, Copy, PartialEq, Eq, Debug)]
pub enum RequestFault {
    /// There was no line in time. The computer has nothing of it.
    NoLine,
    /// The line ended or the answer did not come in time. The computer may have had it.
    Broke,
    /// The app ended it. The computer may have had it.
    Stopped,
    /// The app made a request that is none.
    NotARequest,
    /// The body has more than 20 MB. Nothing was sent.
    TooLarge,
}

impl std::fmt::Display for RequestFault {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "{self:?}")
    }
}

/// The line to one computer. It is dialed only after `connect`, and ends when this is dropped.
#[derive(uniffi::Object)]
pub struct PhoneLine {
    keeper: Arc<Keeper>,
    computer: String,
}

#[uniffi::export]
impl PhoneLine {
    /// Dials nothing. `key` as [`pair`] gave it.
    #[uniffi::constructor]
    pub fn new(key: String, events: Arc<dyn LineEvents>) -> Result<Arc<Self>, PairingFault> {
        let known = Known::read(&key).ok_or(PairingFault::Failed)?;
        let runtime = runtime().ok_or(PairingFault::Failed)?;
        let computer = known.name();
        let keeper = Keeper::start(runtime.handle(), known.dial(events.clone()), events);
        Ok(Arc::new(Self { keeper, computer }))
    }

    /// The name of the computer, worked out from the key that every line of this has to have. The
    /// one in `hello` has to be the same.
    pub fn computer(&self) -> String {
        self.computer.clone()
    }

    pub fn state(&self) -> LineState {
        self.keeper.state()
    }

    /// Leaves an open line as it is. Without one it dials now and not after the pause.
    pub fn connect(&self) {
        self.keeper.connect();
    }

    /// Ends the line and dials no more until `connect`, such as when the app goes to the back.
    pub fn rest(&self) {
        self.keeper.rest();
    }

    /// The old line has no way any more, so a new one is dialed at once.
    pub fn network_changed(&self) {
        self.keeper.dial_again();
    }

    /// `path` with its query, such as `/caboose/hello`. Waits for a line and for the head of the
    /// answer, both together at most `bound_ms`. `stop` ends the request at the
    /// computer too, also while its answer is read.
    pub async fn request(
        &self,
        method: String,
        path: String,
        headers: Vec<Header>,
        body: Option<Vec<u8>>,
        bound_ms: u64,
        stop: Option<Arc<Stop>>,
    ) -> Result<Arc<Reply>, RequestFault> {
        let request = ask::made(&method, &path, headers, body)?;
        let keeper = self.keeper.clone();
        let bound = Duration::from_millis(bound_ms);
        let stop = stop.unwrap_or_else(Stop::new);
        let answer = on_ours(async move { ask::ask(&keeper, request, bound, stop).await }).await;
        let (status, headers, answer) = answer.unwrap_or(Err(RequestFault::Broke))?;
        Ok(Arc::new(Reply {
            status,
            headers,
            answer: Arc::new(tokio::sync::Mutex::new(answer)),
        }))
    }
}

impl Drop for PhoneLine {
    fn drop(&mut self) {
        self.keeper.stop();
    }
}

/// An answer whose body comes piece by piece. Dropping it ends the request at the computer too.
#[derive(uniffi::Object)]
pub struct Reply {
    status: u16,
    headers: Vec<Header>,
    answer: Arc<tokio::sync::Mutex<Answer>>,
}

#[uniffi::export]
impl Reply {
    pub fn status(&self) -> u16 {
        self.status
    }

    /// Names in small letters.
    pub fn headers(&self) -> Vec<Header> {
        self.headers.clone()
    }

    /// Nothing at the whole end. A line that is lost in the middle is a fault, never an end. Without
    /// `bound_ms` it waits as long as the line has signs of life.
    pub async fn next(&self, bound_ms: Option<u64>) -> Result<Option<Vec<u8>>, RequestFault> {
        let answer = self.answer.clone();
        let bound = bound_ms.map(Duration::from_millis);
        let piece = on_ours(async move { answer.lock().await.next(bound).await }).await;
        piece.unwrap_or(Err(RequestFault::Broke))
    }
}
