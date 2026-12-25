//! What the invented phones and computers of all tests share.

use std::sync::{Arc, Mutex};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use link_core::identity::EndpointIdentity;
use link_core::roster::Roster;

/// The library looks at the clock of the system itself, so this one has to agree with it.
pub fn now() -> u64 {
    let since = SystemTime::now().duration_since(UNIX_EPOCH);
    since.unwrap().as_secs()
}

/// Long enough for a busy computer. Only a test that fails waits for it.
pub async fn soon<T>(what: &str, work: impl Future<Output = T>) -> T {
    let done = tokio::time::timeout(Duration::from_secs(120), work).await;
    done.unwrap_or_else(|_| panic!("{what} takes too long"))
}

pub struct Side {
    pub key: EndpointIdentity,
    pub roster: Arc<Mutex<Roster>>,
}

impl Side {
    pub fn new(name: &str) -> Self {
        Self {
            key: EndpointIdentity::generate()
                .unwrap()
                .try_with_host_id(name)
                .unwrap(),
            roster: Arc::default(),
        }
    }
}
