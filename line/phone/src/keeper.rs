//! Keeps one line open while the app wants it: dials, waits longer after each failure, and dials at
//! once when the system names a new network.

use std::pin::Pin;
use std::sync::{Arc, Mutex, mpsc};
use std::time::Duration;

use caboose_line::{Ended, Line, Pulse, Session, Stream};
use tokio::runtime::Handle;
use tokio::sync::mpsc::Receiver;
use tokio::sync::{OwnedSemaphorePermit, Semaphore, watch};
use tokio::time::{Instant, timeout};

use crate::api::{LineEvents, LineIs, LineState, WhyNot};
use crate::pairing::NoSession;
use crate::{Task, lock};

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

type Dialed = Pin<Box<dyn Future<Output = Result<Session, NoSession>> + Send>>;
/// One try to reach the computer.
pub type Dial = Box<dyn Fn() -> Dialed + Send + Sync>;

pub struct Keeper {
    dial: Dial,
    wish: watch::Sender<Wish>,
    open: watch::Sender<Option<Arc<Line>>>,
    places: Arc<Semaphore>,
    state: Mutex<LineState>,
    tell: Mutex<mpsc::Sender<LineState>>,
}

impl Keeper {
    pub fn start(runtime: &Handle, dial: Dial, events: Arc<dyn LineEvents>) -> Arc<Self> {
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
            dial,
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
                session = dialed(&self.dial) => {
                    session.unwrap_or(Err(NoSession::Not(WhyNot::Broke)))
                }
                _ = wish.changed() => { pause = FIRST_PAUSE; continue }
            };
            let (why, sound) = match session {
                Ok(session) => {
                    let since = Instant::now();
                    let (line, mut streams) = Line::new(session, Pulse::default(), true);
                    let line = Arc::new(line);
                    self.open.send_replace(Some(line.clone()));
                    self.set(LineIs::Open, WhyNot::Nothing);
                    let ended = tokio::select! {
                        ended = over(&line, &mut streams) => Some(ended),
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

/// Nothing when the library broke down. It has a task of its own, so that this ends the try alone.
async fn dialed(dial: &Dial) -> Option<Result<Session, NoSession>> {
    Task(tokio::spawn(dial())).ended().await
}

/// Why the line is over. When the task that drives it breaks down nobody says so, and the only sign
/// is that no stream can come any more.
async fn over(line: &Line, streams: &mut Receiver<Stream>) -> Ended {
    // Nothing comes from the computer by itself, so its streams are dropped.
    let broke = async { while streams.recv().await.is_some() {} };
    tokio::select! {
        ended = line.wait_end() => return ended,
        () = broke => {}
    }
    // The last word of the computer may be right behind the end of its streams. A wish of the app
    // does not wait for it. The line says that this side ended it when that word never came.
    match timeout(LAST_WORD, line.wait_end()).await {
        Ok(ended) if ended != Ended::Here => ended,
        _ => {
            line.end(Ended::Path);
            Ended::Path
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

#[cfg(test)]
mod tests {
    use std::pin::pin;
    use std::task::{Context, Wake, Waker};

    use super::*;
    use crate::pair::Pair;

    struct Tells(mpsc::Sender<LineState>);

    impl LineEvents for Tells {
        fn changed(&self, state: LineState) {
            let _ = self.0.send(state);
        }
        fn has_tunnel(&self) -> bool {
            false
        }
    }

    const DIALING: (LineIs, WhyNot) = (LineIs::Dialing, WhyNot::Nothing);
    const WAITING: (LineIs, WhyNot) = (LineIs::Waiting, WhyNot::Broke);

    /// The first states after it was told to connect. Fewer when no more come.
    async fn first(heard: mpsc::Receiver<LineState>, many: usize) -> Vec<(LineIs, WhyNot)> {
        let states = tokio::task::spawn_blocking(move || {
            let mut states = vec![];
            // Only a test that fails waits so long.
            while states.len() < many
                && let Ok(state) = heard.recv_timeout(Duration::from_secs(10))
            {
                // It may have rested before it was told to connect.
                if state.line != LineIs::Resting {
                    states.push((state.line, state.why));
                }
            }
            states
        });
        states.await.unwrap()
    }

    /// A fault in the library is a line that did not come. The app then says so and tries again.
    #[tokio::test]
    async fn a_dial_that_breaks_down_is_tried_again() {
        let (tell, heard) = mpsc::channel();
        let dial = || -> Dialed { Box::pin(async { panic!("a fault that this test plays") }) };
        let events = Arc::new(Tells(tell));
        let keeper = Keeper::start(&Handle::current(), Box::new(dial), events);
        keeper.connect();
        let states = first(heard, 4).await;
        assert_eq!(states, [DIALING, WAITING, DIALING, WAITING]);
        keeper.stop();
    }

    /// A computer that has ended all of its streams, and has not said why yet.
    struct Leaving {
        keeper: Arc<Keeper>,
        heard: mpsc::Receiver<LineState>,
        computer: Session,
    }

    impl Leaving {
        async fn new() -> Self {
            let (there, computer) = Pair::new().await.sessions().await;
            let there = Mutex::new(Some(there));
            // There is one line. Who dials again waits.
            let dial = move || -> Dialed {
                let session = lock(&there).take();
                Box::pin(async {
                    match session {
                        Some(session) => Ok(session),
                        None => std::future::pending().await,
                    }
                })
            };
            let (tell, heard) = mpsc::channel();
            let events = Arc::new(Tells(tell));
            let keeper = Keeper::start(&Handle::current(), Box::new(dial), events);
            keeper.connect();
            let mut open = keeper.open.subscribe();
            let line = open.wait_for(Option::is_some).await.unwrap().clone();
            // The kind of message for bytes of streams, and the frame of yamux that says goodbye.
            let mut goodbye = [0; 13];
            (goodbye[0], goodbye[2]) = (caboose_line::BYTES, 3);
            computer.link.send_data(&goodbye).await.unwrap();
            let line = line.unwrap();
            let gone = async { while line.open().await.is_ok() {} };
            timeout(Duration::from_secs(10), gone).await.unwrap();
            Self {
                keeper,
                heard,
                computer,
            }
        }
    }

    const OPEN: (LineIs, WhyNot) = (LineIs::Open, WhyNot::Nothing);

    #[tokio::test]
    async fn the_last_word_counts_when_it_comes_after_the_end_of_the_streams() {
        for (number, why) in [
            (TAKEN_OUT, WhyNot::TakenOut),
            (TOO_MUCH, WhyNot::TooMuch),
            (1000, WhyNot::ClosedThere),
        ] {
            let leaving = Leaving::new().await;
            tokio::time::sleep(Duration::from_millis(200)).await;
            let said = leaving.computer.link.send_close(number, "a word").await;
            said.unwrap();
            let states = first(leaving.heard, 3).await;
            assert_eq!(states, [DIALING, OPEN, (LineIs::Waiting, why)]);
            leaving.keeper.stop();
        }
    }

    #[tokio::test]
    async fn without_a_last_word_the_line_is_broken_soon() {
        let leaving = Leaving::new().await;
        let since = Instant::now();
        let states = first(leaving.heard, 3).await;
        assert_eq!(states, [DIALING, OPEN, WAITING]);
        // Some time more for a busy machine. Without any bound it would be silent after 5 seconds.
        assert!(since.elapsed() < LAST_WORD * 3);
        leaving.keeper.stop();
    }

    /// It would be broken first if anything waited for the word.
    #[tokio::test]
    async fn nothing_that_the_app_wants_waits_for_the_last_word() {
        let leaving = Leaving::new().await;
        leaving.keeper.dial_again();
        let states = first(leaving.heard, 3).await;
        assert_eq!(states, [DIALING, OPEN, DIALING]);
        leaving.keeper.stop();

        let leaving = Leaving::new().await;
        leaving.keeper.rest();
        let resting = tokio::task::spawn_blocking(move || {
            let states = leaving.heard.iter().map(|state| (state.line, state.why));
            let states = states.skip_while(|state| *state != OPEN).skip(1);
            states.take(1).collect::<Vec<_>>()
        });
        let resting = timeout(Duration::from_secs(10), resting).await;
        assert_eq!(
            resting.unwrap().unwrap(),
            [(LineIs::Resting, WhyNot::Nothing)]
        );
        leaving.keeper.stop();
    }

    struct Breaks;

    impl Wake for Breaks {
        fn wake(self: Arc<Self>) {
            panic!("a fault that this test plays");
        }
    }

    /// The same while a line is open. Nobody else would say that it is over.
    #[tokio::test]
    async fn an_open_line_that_breaks_down_is_dialed_again() {
        let (there, here) = Pair::new().await.sessions().await;
        let _computer = Line::new(here, Pulse::default(), false);
        let there = Mutex::new(Some(there));
        let dial = move || -> Dialed {
            let session = lock(&there).take();
            Box::pin(async { session.ok_or(NoSession::Not(WhyNot::Broke)) })
        };
        let (tell, heard) = mpsc::channel();
        let events = Arc::new(Tells(tell));
        let keeper = Keeper::start(&Handle::current(), Box::new(dial), events);
        keeper.connect();
        let mut open = keeper.open.subscribe();
        let line = open.wait_for(Option::is_some).await.unwrap().clone();
        let line = line.unwrap();
        // The task that drives the line wakes whoever asked for a stream, and breaks down over it.
        let waker = Waker::from(Arc::new(Breaks));
        let mut asks = pin!(line.open());
        let asked = asks.as_mut().poll(&mut Context::from_waker(&waker));
        assert!(asked.is_pending());
        let states = first(heard, 4).await;
        assert_eq!(states, [DIALING, OPEN, WAITING, DIALING]);
        keeper.stop();
    }
}
