//! The layer that the computer and the phone share. The files that stand in `SHA256SUMS` come from the
//! computer's own project as they are and are never changed here. This file only names them.

use std::sync::{Mutex, MutexGuard, PoisonError};

mod flight;
mod guard;
mod line;
mod pipe;
mod words;

pub use line::{Line, MAX_STREAMS, NoStream, Stream, WINDOW};
pub use pipe::{BYTES, CHUNK, Ended, Fault, PING, PONG, Pulse, Session};
pub use words::{Word, words};

/// What these locks guard is whole after every step, so a thread that broke while it held one
/// leaves nothing half done.
fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(PoisonError::into_inner)
}
