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

impl<T> Task<T> {
    /// Nothing when the work broke.
    async fn ended(mut self) -> Option<T> {
        (&mut self.0).await.ok()
    }
}

impl<T> Drop for Task<T> {
    fn drop(&mut self) {
        self.0.abort();
    }
}

/// Runs the work on our own threads. Nothing when there are none or the work broke.
async fn on_ours<T: Send + 'static>(work: impl Future<Output = T> + Send + 'static) -> Option<T> {
    Task(runtime()?.spawn(work)).ended().await
}

/// Seconds since 1970.
fn now() -> u64 {
    let since = SystemTime::now().duration_since(UNIX_EPOCH);
    since.map_or(0, |since| since.as_secs())
}

/// Addresses that no router brings to the internet. The computer takes phones only from these, and
/// the phone dials no other one, whatever stands in a square. At a loopback address any app of this
/// phone may listen.
fn is_at_home(address: IpAddr) -> bool {
    match address.to_canonical() {
        own if own.is_loopback() => cfg!(feature = "loopback"),
        IpAddr::V4(v4) => v4.is_private() || v4.is_link_local(),
        IpAddr::V6(v6) => v6.is_unique_local() || v6.is_unicast_link_local(),
    }
}

/// Addresses of the kind that a private network such as Tailscale gives out. Some mobile providers
/// give them to their customers too, so they are called only while a tunnel is on.
fn is_shared(address: IpAddr) -> bool {
    match address.to_canonical() {
        IpAddr::V4(v4) => v4.octets()[0] == 100 && v4.octets()[1] & 0b1100_0000 == 64,
        IpAddr::V6(_) => false,
    }
}

/// What these locks guard is whole after every step.
fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(PoisonError::into_inner)
}

// The invented phone and computer of the layer's own tests.
#[cfg(test)]
#[allow(dead_code)]
#[path = "../../layer/tests/common/mod.rs"]
mod common;
#[cfg(test)]
#[allow(dead_code)]
#[path = "../../layer/tests/common/pair.rs"]
mod pair;

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_addresses_of_a_home_network_are_called() {
        for home in [
            "10.0.2.2",
            "172.16.4.1",
            "192.168.1.7",
            "169.254.3.4",
            "fd12::1",
            "fe80::1",
            "fd7a:115c:a1e0::2",
        ] {
            assert!(is_at_home(home.parse().unwrap()), "{home}");
        }
        for out in [
            "8.8.8.8",
            "100.64.0.1",
            "0.0.0.0",
            "172.32.0.1",
            "::",
            "2001:db8::1",
        ] {
            assert!(!is_at_home(out.parse().unwrap()), "{out}");
        }
        for shared in ["100.64.0.0", "100.127.255.255", "::ffff:100.64.0.2"] {
            assert!(is_shared(shared.parse().unwrap()), "{shared}");
        }
        for not in [
            "100.63.255.255",
            "100.128.0.0",
            "101.64.0.1",
            "8.8.8.8",
            "2001:db8::1",
        ] {
            assert!(!is_shared(not.parse().unwrap()), "{not}");
        }
        // This phone itself. Another app may listen there.
        for own in ["127.0.0.1", "127.8.9.1", "::1", "::ffff:127.0.0.1"] {
            let called = is_at_home(own.parse().unwrap());
            assert_eq!(called, cfg!(feature = "loopback"), "{own}");
        }
    }
}
