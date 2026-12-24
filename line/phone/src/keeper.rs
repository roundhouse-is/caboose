//! Keeps one line open while the app wants it: dials, waits longer after each failure, and dials at
//! once when the system names a new network.

use std::sync::{Arc, Mutex, mpsc};
use std::time::Duration;

use caboose_line::{Ended, Line, Pulse, Stream};
use tokio::runtime::Handle;
use tokio::sync::{OwnedSemaphorePermit, Semaphore, watch};
use tokio::time::{Instant, timeout};

use crate::api::{LineEvents, LineIs, LineState, WhyNot};
use crate::lock;
use crate::pairing::{Known, NoSession};

const FIRST_PAUSE: Duration = Duration::from_millis(500);
const LONGEST_PAUSE: Duration = Duration::from_secs(15);
/// A line that ended sooner counts as a failed dial, so that nothing dials without a pause.
const SOUND: Duration = Duration::from_secs(10);
/// For what was still being said when the app ends the line.
pub const LAST_WORD: Duration = Duration::from_secs(1);
/// The computer refuses more requests of one phone at once, so the next one waits here.
const REQUESTS: usize = 16;
/// The numbers with which a computer ends a line.
const TAKEN_OUT: u16 = 1008;
const TOO_MUCH: u16 = 1013;

/// What the app wants. `turn` grows when the line has to be dialed anew whatever its state.
#[derive(Clone, Copy, PartialEq, Eq)]
struct Wish {
    connect: bool,
    stop: bool,
    turn: u64,
}

pub struct Keeper {
    known: Known,
    wish: watch::Sender<Wish>,
    open: watch::Sender<Option<Arc<Line>>>,
    places: Arc<Semaphore>,
    state: Mutex<LineState>,
    tell: Mutex<mpsc::Sender<LineState>>,
}

impl Keeper {
    pub fn start(runtime: &Handle, known: Known, events: Arc<dyn LineEvents>) -> Arc<Self> {
        // The app may take its time, so it gets a thread of its own. It ends with the keeper.
        let (tell, heard) = mpsc::channel::<LineState>();
        std::thread::spawn(move || heard.into_iter().for_each(|state| events.changed(state)));
        let wish = Wish {
            connect: false,
            stop: false,
            turn: 0,
        };
        let state = LineState {
            line: LineIs::Resting,
            why: WhyNot::Nothing,
            lines: 0,
        };
        let keeper = Arc::new(Self {
            known,
            wish: watch::channel(wish).0,
            open: watch::channel(None).0,
            places: Arc::new(Semaphore::new(REQUESTS)),
            state: Mutex::new(state),
            tell: Mutex::new(tell),
        });
        runtime.spawn(keeper.clone().run());
        keeper
    }

    pub fn connect(&self) {
        let busy = matches!(self.state().line, LineIs::Open | LineIs::Dialing);
        self.wish.send_if_modified(|wish| {
            let new = !wish.connect || !busy;
            wish.connect = true;
            wish.turn += u64::from(new);
            new
        });
    }

    pub fn rest(&self) {
        self.wish.send_modify(|wish| wish.connect = false);
    }

    pub fn dial_again(&self) {
        self.wish.send_modify(|wish| wish.turn += 1);
    }

    pub fn stop(&self) {
        self.wish.send_modify(|wish| wish.stop = true);
    }

    pub fn state(&self) -> LineState {
        *lock(&self.state)
    }

    /// Waits for a line and for a place on it. Only the bound of the caller ends this.
    pub async fn stream(&self) -> (Stream, Arc<Line>, OwnedSemaphorePermit) {
        let mut open = self.open.subscribe();
        loop {
            let line = open.wait_for(Option::is_some).await;
            let line = line.ok().and_then(|line| line.clone());
            let place = self.places.clone().acquire_owned().await;
            // Both are closed only with the keeper, and that one is held by who asks.
            let (Some(line), Ok(place)) = (line, place) else {
                return std::future::pending().await;
            };
            if let Ok(stream) = line.open().await {
                return (stream, line, place);
            }
            drop(place);
            // This line is over. The next one has to come first.
            let gone =
                |now: &Option<Arc<Line>>| !now.as_ref().is_some_and(|now| Arc::ptr_eq(now, &line));
            let _ = open.wait_for(gone).await;
        }
    }

    fn set(&self, line: LineIs, why: WhyNot) {
        let mut state = lock(&self.state);
        state.lines += u32::from(line == LineIs::Open);
        (state.line, state.why) = (line, why);
        let _ = lock(&self.tell).send(*state);
    }

    async fn run(self: Arc<Self>) {
        let mut wish = self.wish.subscribe();
        let mut pause = FIRST_PAUSE;
        loop {
            let now = *wish.borrow_and_update();
            if now.stop {
                return;
            }
            if !now.connect {
                self.set(LineIs::Resting, WhyNot::Nothing);
                let _ = wish.changed().await;
                continue;
            }
            self.set(LineIs::Dialing, WhyNot::Nothing);
            let session = tokio::select! {
                session = self.known.session() => session,
                _ = wish.changed() => { pause = FIRST_PAUSE; continue }
            };
            let (why, sound) = match session {
                Ok(session) => {
                    let since = Instant::now();
                    // Nothing comes from the computer by itself, so its streams are dropped.
                    let line = Arc::new(Line::new(session, Pulse::default(), true).0);
                    self.open.send_replace(Some(line.clone()));
                    self.set(LineIs::Open, WhyNot::Nothing);
                    let ended = tokio::select! {
                        ended = line.wait_end() => Some(ended),
                        _ = wish.changed() => None,
                    };
                    self.open.send_replace(None);
                    let Some(ended) = ended else {
                        // A new network has no way for the last bytes.
                        let now = *wish.borrow();
                        if now.stop || !now.connect {
                            let _ = timeout(LAST_WORD, line.finish(Ended::Here)).await;
                        }
                        line.end(Ended::Here);
                        pause = FIRST_PAUSE;
                        continue;
                    };
                    (why(ended), since.elapsed() >= SOUND)
                }
                Err(NoSession::Not(why)) => (why, false),
                Err(NoSession::Revoked) => {
                    self.set(LineIs::Revoked, WhyNot::Nothing);
                    // Only the end of this object leads on from here.
                    let _ = wish.wait_for(|wish| wish.stop).await;
                    return;
                }
            };
            if sound && why != WhyNot::TooMuch {
                pause = FIRST_PAUSE;
            }
            self.set(LineIs::Waiting, why);
            tokio::select! {
                () = tokio::time::sleep(pause) => pause = (pause * 2).min(LONGEST_PAUSE),
                _ = wish.changed() => pause = FIRST_PAUSE,
            }
        }
    }
}

/// Every end means dial again, also a removal: the next line says in `hello` what became of this phone.
fn why(ended: Ended) -> WhyNot {
    match ended {
        Ended::There(TAKEN_OUT) => WhyNot::TakenOut,
        Ended::There(TOO_MUCH) => WhyNot::TooMuch,
        Ended::There(_) => WhyNot::ClosedThere,
        Ended::Silent => WhyNot::Silent,
        Ended::Here | Ended::Removed => WhyNot::ClosedHere,
        Ended::Path | Ended::Fault(_) => WhyNot::Broke,
    }
}
