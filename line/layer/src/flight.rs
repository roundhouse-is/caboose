//! What is under way on a line, and how much of a file may join it.

use std::collections::VecDeque;
use std::sync::Mutex;
use std::time::Duration;

use tokio::sync::Notify;
use tokio::time::{Instant, timeout};

use crate::lock;

/// How much waiting a file may add for everything else.
const QUEUE: Duration = Duration::from_millis(40);
/// The least of so many times in a row counts, so one lost packet is not taken for a queue.
const RECENT: usize = 4;
const WINDOW_LEAST: u64 = 32 * 1024;
const WINDOW_FIRST: u64 = 64 * 1024;
const WINDOW_MOST: u64 = 8 * 1024 * 1024;
/// Pings that nobody answered yet. The other side leaves some out when it has too much to say.
const MOST_MARKS: usize = 1024;

/// Bytes that were handed to the session and are not yet confirmed. The session keeps order, so the
/// pong of a ping confirms everything sent before that ping.
///
/// The window for files grows while the way is no slower than usual and shrinks when a queue builds
/// up, so a file leaves the queues of a slow path nearly empty for the others.
pub struct Flight {
    now: Mutex<Under>,
    changed: Notify,
}

struct Under {
    sent: u64,
    confirmed: u64,
    /// Given to files and not yet seen at the pipe.
    granted: u64,
    window: u64,
    marks: VecDeque<Mark>,
    usual: Usual,
    recent: VecDeque<Duration>,
}

struct Mark {
    cookie: u64,
    sent: u64,
    at: Instant,
}

/// The shortest time there and back of the last 30 to 60 s.
#[derive(Default)]
struct Usual {
    now: Option<(Instant, Duration)>,
    before: Option<Duration>,
}

impl Usual {
    fn take(&mut self, at: Instant, took: Duration) -> Duration {
        let least = match self.now {
            Some((since, least)) if at - since < Duration::from_secs(30) => {
                self.now = Some((since, least.min(took)));
                least.min(took)
            }
            last => {
                self.before = last.map(|(_, least)| least);
                self.now = Some((at, took));
                took
            }
        };
        self.before.map_or(least, |before| before.min(least))
    }
}

impl Under {
    fn open(&self) -> u64 {
        self.sent.saturating_sub(self.confirmed)
    }

    fn confirm(&mut self, mark: &Mark) {
        let at = Instant::now();
        let took = at - mark.at;
        let usual = self.usual.take(at, took);
        let arrived = mark.sent.saturating_sub(self.confirmed);
        self.confirmed = mark.sent;
        self.recent.push_back(took);
        if self.recent.len() > RECENT {
            self.recent.pop_front();
        }
        let least = self.recent.iter().min().copied().unwrap_or(took);
        let queue = least.saturating_sub(usual).as_secs_f64();
        // 1 with no queue, 0 at the most a file may add, never below -1.
        let off = (1.0 - queue / QUEUE.as_secs_f64()).max(-1.0);
        let window = self.window as f64 + off * arrived as f64 / 2.0;
        self.window = (window as u64).clamp(WINDOW_LEAST, WINDOW_MOST);
    }
}

impl Default for Flight {
    fn default() -> Self {
        Self {
            now: Mutex::new(Under {
                sent: 0,
                confirmed: 0,
                granted: 0,
                window: WINDOW_FIRST,
                marks: VecDeque::new(),
                usual: Usual::default(),
                recent: VecDeque::new(),
            }),
            changed: Notify::new(),
        }
    }
}

impl Flight {
    /// Waits until a file may send this many bytes more, and counts them as under way.
    pub async fn room(&self, bytes: u64) {
        loop {
            let changed = self.changed.notified();
            {
                let mut now = lock(&self.now);
                if now.open() + now.granted < now.window {
                    now.granted += bytes;
                    return;
                }
            }
            // Bytes for a stream whose reader rests never reach the pipe: do not wait for them.
            let late = timeout(Duration::from_millis(100), changed).await.is_err();
            let mut now = lock(&self.now);
            if late && now.open() == 0 {
                now.granted = 0;
            }
        }
    }

    pub fn sent(&self, bytes: u64) {
        let mut now = lock(&self.now);
        now.sent += bytes;
        now.granted = now.granted.saturating_sub(bytes);
    }

    /// A ping goes out behind everything sent so far.
    pub fn mark(&self, cookie: u64) {
        let mut now = lock(&self.now);
        if now.marks.len() == MOST_MARKS {
            now.marks.pop_front();
        }
        let (sent, at) = (now.sent, Instant::now());
        now.marks.push_back(Mark { cookie, sent, at });
    }

    /// The pong for this ping came. One that was never sent confirms nothing.
    pub fn confirmed(&self, cookie: u64) {
        {
            let mut now = lock(&self.now);
            let which = now.marks.iter().position(|mark| mark.cookie == cookie);
            let mark = which.and_then(|which| now.marks.drain(..=which).next_back());
            let Some(mark) = mark else {
                return;
            };
            now.confirm(&mark);
        }
        self.changed.notify_waiters();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// One ping there and back, with so many bytes before it.
    async fn round(flight: &Flight, cookie: u64, bytes: u64, took: Duration) {
        flight.sent(bytes);
        flight.mark(cookie);
        tokio::time::advance(took).await;
        flight.confirmed(cookie);
    }

    fn window(flight: &Flight) -> u64 {
        lock(&flight.now).window
    }

    #[tokio::test(start_paused = true)]
    async fn a_file_waits_for_room_until_its_bytes_arrived() {
        let flight = Flight::default();
        flight.room(WINDOW_FIRST).await;
        flight.sent(WINDOW_FIRST);
        flight.mark(1);
        let more = timeout(Duration::from_secs(5), flight.room(1)).await;
        assert!(more.is_err(), "nothing has arrived yet");
        flight.confirmed(1);
        flight.room(1).await;
    }

    #[tokio::test(start_paused = true)]
    async fn a_queue_makes_the_window_smaller_and_a_free_way_bigger() {
        let flight = Flight::default();
        for cookie in 0..8 {
            round(&flight, cookie, WINDOW_FIRST, Duration::from_millis(10)).await;
        }
        let free = window(&flight);
        assert!(free > WINDOW_FIRST);
        for cookie in 8..16 {
            round(&flight, cookie, WINDOW_FIRST, Duration::from_millis(200)).await;
        }
        assert!(window(&flight) < free);
    }

    #[tokio::test(start_paused = true)]
    async fn one_late_answer_is_no_queue() {
        let flight = Flight::default();
        for cookie in 0..4 {
            round(&flight, cookie, WINDOW_FIRST, Duration::from_millis(10)).await;
        }
        let before = window(&flight);
        round(&flight, 4, WINDOW_FIRST, Duration::from_millis(500)).await;
        assert!(window(&flight) >= before);
    }

    #[tokio::test(start_paused = true)]
    async fn an_answer_to_nothing_confirms_nothing() {
        let flight = Flight::default();
        flight.sent(100);
        flight.mark(1);
        flight.confirmed(7);
        assert_eq!(lock(&flight.now).open(), 100);
        flight.confirmed(1);
        assert_eq!(lock(&flight.now).open(), 0);
    }

    #[tokio::test(start_paused = true)]
    async fn pings_without_an_answer_fill_no_memory() {
        let flight = Flight::default();
        for cookie in 0..10_000 {
            flight.mark(cookie);
        }
        assert_eq!(lock(&flight.now).marks.len(), MOST_MARKS);
    }
}
