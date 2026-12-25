//! Pairing with the square, and dialing with what came of it. The key of the computer stands in the
//! square, and there is no way in here without it.

use std::net::{IpAddr, SocketAddr};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use async_trait::async_trait;
use caboose_line::{Session, words};
use data_encoding::HEXLOWER;
use link_core::RefusalReason;
use link_core::crypto::device_id;
use link_core::error::CoreError;
use link_core::identity::EndpointIdentity;
use link_core::policy::ProviderId;
use link_core::roster::{PeerState, Roster};
use link_core::routes::MAX_ROUTE_SET_ROUTES;
use link_core::v2::V2PairOutcome;
use link_runtime::{
    DirectDialer, PathReader, PathStream, PathWriter, RuntimeError, V2SessionDriver,
    deserialize_identity_json, drive_v2_pake_pair_initiator, serialize_identity_json,
};
use serde::{Deserialize, Serialize};
use tokio::task::JoinSet;
use tokio::time::{Instant, timeout, timeout_at};

use crate::api::{LineEvents, Paired, PairingFault, PhoneKind, WhyNot};
use crate::keeper::Dial;
use crate::square::{Language, Square};
use crate::{is_at_home, is_shared, now};

const CONNECT: Duration = Duration::from_secs(3);
const PAIRING: Duration = Duration::from_secs(20);
/// The most for one address while another may still open. In a strange network anything can stand at
/// the address that the computer has at home.
const ONE_OF_MORE: Duration = Duration::from_secs(8);
const SESSION: Duration = Duration::from_secs(10);
/// What the library says to a phone that proves a code which is not good any more.
const USED: &str = "unauthorized";

/// All that this phone needs to come back.
#[derive(Serialize, Deserialize)]
struct Kept {
    /// The whole key of the computer.
    computer: String,
    identity: String,
    roster: Roster,
    at: Vec<SocketAddr>,
}

/// `hello` names a computer like the library does, but with a dash.
fn name(key: &[u8; 32]) -> String {
    device_id(key).replace('_', "-")
}

pub async fn pair(square: &Square, kind: PhoneKind, tunnel: bool) -> Result<Paired, PairingFault> {
    let mut paths = Paths::dial(&square.ways, tunnel);
    let mut last = PairingFault::NotReached;
    let mut late = None;
    while let Some(path) = paths.next().await {
        let late = *late.get_or_insert_with(|| Instant::now() + PAIRING);
        let one = if paths.may_open() {
            late.min(Instant::now() + ONE_OF_MORE)
        } else {
            late
        };
        let mut path = Counted { path, sent: 0 };
        let paired = timeout_at(one, pair_over(&mut path, square, kind)).await;
        match paired.unwrap_or(Err(PairingFault::NotReached)) {
            // The second message holds the proof. From then on a missing word means that somebody
            // else may have got in with this code.
            Err(PairingFault::NotReached | PairingFault::CodeOver) if path.sent > 1 => {
                return Err(PairingFault::BrokeOff);
            }
            // Nothing of the code has gone out, so the next address may be the computer.
            Err(why) if path.sent < 2 && why != PairingFault::UsedByAnother => {
                if last == PairingFault::NotReached {
                    last = why;
                }
            }
            paired => return paired,
        }
    }
    Err(last)
}

async fn pair_over(
    path: &mut dyn PathStream,
    square: &Square,
    kind: PhoneKind,
) -> Result<Paired, PairingFault> {
    let failed = PairingFault::Failed;
    let identity = EndpointIdentity::generate().map_err(|_| failed)?;
    let (kind, called) = match kind {
        PhoneKind::Android => ("android", "Android phone"),
        PhoneKind::Iphone => ("iphone", "iPhone"),
    };
    let code = square.link.code.clone();
    let pinned = Some(square.link.to_pinned_host().into());
    let driven =
        drive_v2_pake_pair_initiator(path, &identity, called.into(), kind.into(), code, pinned);
    let outcome = driven.await.map_err(|e| fault(&e))?.outcome;
    let (host, check, verified) = match &outcome {
        V2PairOutcome::InitiatorPending {
            host_id,
            pairing_sas,
            host_pin_verified,
            ..
        } => (host_id, pairing_sas, *host_pin_verified),
        V2PairOutcome::Rejected { error, .. } if error == USED => {
            return Err(PairingFault::UsedByAnother);
        }
        _ => return Err(PairingFault::CodeOver),
    };
    // The library makes the key of the square optional, so its word for it is asked for once more.
    let key = square.link.host_static_pub;
    if !verified || *host != device_id(&key) {
        return Err(PairingFault::OtherKey);
    }
    let three = words(check).ok_or(failed)?;
    let row = |language: &Language| {
        let word = three.iter().map(|word| match language {
            Language::English => word.english.to_owned(),
            Language::German => word.german.to_owned(),
        });
        word.collect()
    };
    let words = square.languages.iter().map(row).collect();
    let mut roster = Roster::new();
    let taken = roster.apply_v2_pair_initiator_outcome(&outcome, "Computer", vec![]);
    taken.map_err(|_| failed)?;
    // The library knows it already, because its key was that of the square.
    if !roster
        .get(host)
        .is_some_and(|known| known.state == PeerState::Active)
    {
        return Err(failed);
    }
    let identity = serialize_identity_json(&identity).map_err(|_| failed)?;
    let kept = Kept {
        computer: HEXLOWER.encode(&key),
        identity: identity.to_string(),
        roster,
        at: square.ways.clone(),
    };
    Ok(Paired {
        computer: name(&key),
        computer_key: kept.computer.clone(),
        words,
        key: serde_json::to_string(&kept).map_err(|_| failed)?,
    })
}

fn may_call(way: IpAddr, tunnel: bool) -> bool {
    is_at_home(way) || tunnel && is_shared(way)
}

/// All addresses are dialed beside each other, so that a dead one holds nothing up.
struct Paths(JoinSet<Result<Box<dyn PathStream>, RuntimeError>>);

impl Paths {
    fn dial<'a>(ways: impl IntoIterator<Item = &'a SocketAddr>, tunnel: bool) -> Self {
        let dial = |way: SocketAddr| async move {
            let dialer = DirectDialer::new().with_connect_timeout(CONNECT);
            dialer.connect(way).await
        };
        let ways = ways.into_iter().filter(|way| may_call(way.ip(), tunnel));
        Self(ways.take(MAX_ROUTE_SET_ROUTES).copied().map(dial).collect())
    }

    fn may_open(&self) -> bool {
        !self.0.is_empty()
    }

    /// In the order in which they open. The rest is called off with this object.
    async fn next(&mut self) -> Option<Box<dyn PathStream>> {
        while let Some(dialed) = self.0.join_next().await {
            if let Ok(Ok(path)) = dialed {
                return Some(path);
            }
        }
        None
    }
}

fn fault(e: &RuntimeError) -> PairingFault {
    match e {
        RuntimeError::Core(
            CoreError::HostKeyUnverified | CoreError::RotationForkDetected { .. },
        ) => PairingFault::OtherKey,
        RuntimeError::Io(_) => PairingFault::NotReached,
        // The computer closes without a word when a code is wrong or has run out.
        _ => PairingFault::CodeOver,
    }
}

/// Counts what leaves the phone.
struct Counted {
    path: Box<dyn PathStream>,
    sent: usize,
}

#[async_trait]
impl PathStream for Counted {
    fn provider_id(&self) -> ProviderId {
        self.path.provider_id()
    }

    fn peer_ip(&self) -> Option<IpAddr> {
        self.path.peer_ip()
    }

    async fn send_chunk(&mut self, bytes: &[u8]) -> Result<(), RuntimeError> {
        self.sent += 1;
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

/// A computer that this phone has paired with.
pub struct Known {
    key: [u8; 32],
    identity: EndpointIdentity,
    roster: Arc<Mutex<Roster>>,
    at: Vec<SocketAddr>,
}

pub enum NoSession {
    /// The computer has proved that this phone was deleted there.
    Revoked,
    Not(WhyNot),
}

impl Known {
    pub fn read(key: &str) -> Option<Self> {
        let kept: Kept = serde_json::from_str(key).ok()?;
        let computer = HEXLOWER.decode(kept.computer.as_bytes()).ok()?;
        Some(Self {
            key: computer.try_into().ok()?,
            identity: deserialize_identity_json(&kept.identity).ok()?,
            roster: Arc::new(Mutex::new(kept.roster)),
            at: kept.at,
        })
    }

    pub fn name(&self) -> String {
        name(&self.key)
    }

    /// Each call is one try.
    pub fn dial(self, events: Arc<dyn LineEvents>) -> Dial {
        let known = Arc::new(self);
        Box::new(move || {
            let (known, events) = (known.clone(), events.clone());
            Box::pin(async move { known.session(events.has_tunnel()).await })
        })
    }

    async fn session(&self, tunnel: bool) -> Result<Session, NoSession> {
        let mut last = WhyNot::NotReached;
        let mut paths = Paths::dial(&self.at, tunnel);
        while let Some(path) = paths.next().await {
            let bound = if paths.may_open() {
                ONE_OF_MORE
            } else {
                SESSION
            };
            match timeout(bound, self.over(path)).await {
                Ok(Ok(Some(session))) => return Ok(session),
                Ok(Ok(None)) => last = WhyNot::OtherKeyOrClock,
                Ok(Err(e)) if e.refusal() == Some(RefusalReason::Revoked) => {
                    return Err(NoSession::Revoked);
                }
                Ok(Err(RuntimeError::Core(CoreError::HostKeyUnverified))) => {
                    last = WhyNot::OtherKeyOrClock;
                }
                Ok(Err(RuntimeError::Io(_))) | Err(_) => {}
                // Every other refusal says nothing about a removal.
                Ok(Err(_)) => last = WhyNot::Broke,
            }
        }
        Err(NoSession::Not(last))
    }

    /// Nothing when the line has another key than the one this phone has paired with.
    async fn over(&self, path: Box<dyn PathStream>) -> Result<Option<Session>, RuntimeError> {
        let host = device_id(&self.key);
        let link =
            V2SessionDriver::connect_locked(path, &self.identity, &host, None, &self.roster, now());
        let link = link.await?;
        let same = *link.peer_static_pub() == self.key;
        Ok(same.then(|| Session {
            link: link.into_concurrent(),
            roster: self.roster.clone(),
            now: Arc::new(now),
        }))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn what_some_providers_give_out_is_called_only_in_a_tunnel() {
        let [home, newer, shared, out] =
            ["192.168.1.20", "fd7a:115c:a1e0::2", "100.64.0.2", "8.8.8.8"]
                .map(|way| way.parse().unwrap());
        for tunnel in [false, true] {
            assert!(may_call(home, tunnel) && may_call(newer, tunnel));
            assert_eq!(may_call(shared, tunnel), tunnel);
            assert!(!may_call(out, tunnel));
        }
    }
}
