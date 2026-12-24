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
use tokio::time::timeout;

use crate::api::{Paired, PairingFault, PhoneKind, WhyNot};
use crate::keeper::Dial;
use crate::square::{Language, Square};
use crate::{is_at_home, now};

const CONNECT: Duration = Duration::from_secs(3);
const PAIRING: Duration = Duration::from_secs(20);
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

pub async fn pair(square: &Square, kind: PhoneKind) -> Result<Paired, PairingFault> {
    // Nothing of the code has gone out before a path is open, so all addresses may be tried.
    let path = Paths::dial(&square.ways).next().await;
    let path = path.ok_or(PairingFault::NotReached)?;
    let mut path = Counted { path, sent: 0 };
    let paired = timeout(PAIRING, pair_over(&mut path, square, kind)).await;
    match paired.unwrap_or(Err(PairingFault::NotReached)) {
        // The second message holds the proof. From then on a missing word means that somebody else
        // may have got in with this code.
        Err(PairingFault::NotReached | PairingFault::CodeOver) if path.sent > 1 => {
            Err(PairingFault::BrokeOff)
        }
        paired => paired,
    }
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

/// All addresses are dialed beside each other, so that a dead one holds nothing up.
struct Paths(JoinSet<Result<Box<dyn PathStream>, RuntimeError>>);

impl Paths {
    fn dial<'a>(ways: impl IntoIterator<Item = &'a SocketAddr>) -> Self {
        let dial = |way: SocketAddr| async move {
            let dialer = DirectDialer::new().with_connect_timeout(CONNECT);
            dialer.connect(way).await
        };
        let ways = ways.into_iter().filter(|way| is_at_home(way.ip()));
        Self(ways.take(MAX_ROUTE_SET_ROUTES).copied().map(dial).collect())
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
    pub fn dial(self) -> Dial {
        let known = Arc::new(self);
        Box::new(move || {
            let known = known.clone();
            Box::pin(async move { known.session().await })
        })
    }

    async fn session(&self) -> Result<Session, NoSession> {
        let mut last = WhyNot::NotReached;
        let mut paths = Paths::dial(&self.at);
        while let Some(path) = paths.next().await {
            match timeout(SESSION, self.over(path)).await {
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
