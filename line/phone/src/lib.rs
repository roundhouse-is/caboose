//! The phone's end of the line to a computer. Both apps call it, nothing starts by itself, and it
//! opens no port: a request goes from the app straight onto a stream of the line.
//!
//! Nothing here prints. A key, a code or the three words never stand in an error or in `Debug`.

use std::net::IpAddr;
use std::sync::{Mutex, MutexGuard, OnceLock, PoisonError};
use std::time::{SystemTime, UNIX_EPOCH};

use tokio::runtime::{Builder, Runtime};
use tokio::task::JoinHandle;

mod api;
mod ask;
mod keeper;
mod pairing;
mod square;

pub use api::*;

uniffi::setup_scaffolding!();

/// Begins with the first call, so an app that never calls has no thread of it.
fn runtime() -> Option<&'static Runtime> {
    static RUNTIME: OnceLock<Option<Runtime>> = OnceLock::new();
    let begin = || {
        let mut builder = Builder::new_multi_thread();
        builder.worker_threads(2).thread_name("computer-line");
        builder.enable_all().build().ok()
    };
    RUNTIME.get_or_init(begin).as_ref()
}

/// Ends its task when it is dropped, such as when the app cancels a call.
struct Task<T>(JoinHandle<T>);

impl<T> Drop for Task<T> {
    fn drop(&mut self) {
        self.0.abort();
    }
}

/// Runs the work on our own threads. Nothing when there are none or the work broke.
async fn on_ours<T: Send + 'static>(work: impl Future<Output = T> + Send + 'static) -> Option<T> {
    let mut task = Task(runtime()?.spawn(work));
    (&mut task.0).await.ok()
}

/// Seconds since 1970.
fn now() -> u64 {
    let since = SystemTime::now().duration_since(UNIX_EPOCH);
    since.map_or(0, |since| since.as_secs())
}

/// Addresses that no router brings to the internet. The computer takes phones only from these, and
/// the phone dials no other one, whatever stands in a square.
fn is_at_home(address: IpAddr) -> bool {
    match address.to_canonical() {
        IpAddr::V4(v4) => v4.is_private() || v4.is_loopback() || v4.is_link_local(),
        IpAddr::V6(v6) => v6.is_loopback() || v6.is_unique_local() || v6.is_unicast_link_local(),
    }
}

/// What these locks guard is whole after every step.
fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(PoisonError::into_inner)
}
