//! An invented phone and an invented computer, made of the link library alone and joined on this
//! computer. What they do wrong they do on purpose.

use std::sync::{Arc, Mutex};

use caboose_line::{Line, Pulse, Session, Stream};
use link_core::pairing::{PairingCodeKind, PairingConfig, PairingManager, PairingPathKind};
use link_core::v2::V2PairOutcome;
use link_runtime::{
    ConcurrentV2Session, DEFAULT_PRE_AUTH_TIMEOUT, DirectDialer, DirectListener, PathListener,
    PathStream, V2ResponderState, V2SessionDriver, drive_v2_pake_pair_initiator,
    drive_v2_pake_pair_responder,
};
use tokio::sync::mpsc;

use crate::common::{Side, now};

fn session(side: &Side, link: ConcurrentV2Session) -> Session {
    Session {
        link,
        roster: side.roster.clone(),
        now: Arc::new(now),
    }
}

/// Two that have paired already.
pub struct Pair {
    pub phone: Side,
    pub computer: Side,
    /// The name the phone knows the computer by.
    host: String,
    door: DirectListener,
    state: V2ResponderState,
}

impl Pair {
    pub async fn new() -> Self {
        let phone = Side::new("invented-phone");
        let computer = Side::new("invented-computer");
        let mut door = DirectListener::bind(([127, 0, 0, 1], 0).into(), None)
            .await
            .unwrap();
        let state = V2ResponderState::new();
        let codes = Arc::new(Mutex::new(PairingManager::new(PairingConfig::default())));
        let code = codes
            .lock()
            .unwrap()
            .issue_code(PairingCodeKind::Remote3Group, now())
            .unwrap();
        let (mut there, mut here) = joined(&mut door).await;
        let (name, kind) = ("Priya's phone".to_owned(), "phone".to_owned());
        let (asked, let_in) = tokio::join!(
            drive_v2_pake_pair_initiator(there.as_mut(), &phone.key, name, kind, code, None),
            drive_v2_pake_pair_responder(
                here.as_mut(),
                &computer.key,
                &codes,
                &computer.roster,
                PairingPathKind::Remote,
                now(),
                &state,
                None,
            ),
        );
        let asked = asked.unwrap().outcome;
        let V2PairOutcome::InitiatorPending {
            host_id,
            pairing_sas,
            ..
        } = &asked
        else {
            panic!("the phone did not pair");
        };
        {
            let mut roster = phone.roster.lock().unwrap();
            roster
                .apply_v2_pair_initiator_outcome(&asked, "Computer", vec![])
                .unwrap();
            roster.confirm_peer(host_id, Some(pairing_sas)).unwrap();
        }
        let host = host_id.clone();
        let V2PairOutcome::ResponderPending {
            device_id,
            pairing_sas,
            ..
        } = let_in.unwrap().outcome
        else {
            panic!("the computer did not pair");
        };
        computer
            .roster
            .lock()
            .unwrap()
            .confirm_peer(&device_id, Some(&pairing_sas))
            .unwrap();
        Self {
            phone,
            computer,
            host,
            door,
            state,
        }
    }

    /// The phone's end first.
    pub async fn sessions(&mut self) -> (Session, Session) {
        self.sessions_over(|here| here).await
    }

    /// The same, with another path at the end of the computer.
    pub async fn sessions_over(
        &mut self,
        path: impl FnOnce(Box<dyn PathStream>) -> Box<dyn PathStream>,
    ) -> (Session, Session) {
        let (there, here) = joined(&mut self.door).await;
        let here = path(here);
        let (phone, computer) = (&self.phone, &self.computer);
        let host = &self.host;
        let (there, here) = tokio::join!(
            V2SessionDriver::connect_locked(there, &phone.key, host, None, &phone.roster, now()),
            V2SessionDriver::accept_locked(
                here,
                &computer.key,
                &computer.roster,
                now(),
                &self.state,
                None,
                None,
                DEFAULT_PRE_AUTH_TIMEOUT,
            ),
        );
        (
            session(phone, there.unwrap().into_concurrent()),
            session(computer, here.unwrap().into_concurrent()),
        )
    }

    pub async fn lines(&mut self) -> Lines {
        let (there, here) = self.sessions().await;
        let (phone, to_phone) = Line::new(there, Pulse::default(), true);
        let (computer, to_computer) = Line::new(here, Pulse::default(), false);
        Lines {
            phone,
            to_phone,
            computer,
            to_computer,
        }
    }
}

pub struct Lines {
    pub phone: Line,
    pub to_phone: mpsc::Receiver<Stream>,
    pub computer: Line,
    pub to_computer: mpsc::Receiver<Stream>,
}

async fn joined(door: &mut DirectListener) -> (Box<dyn PathStream>, Box<dyn PathStream>) {
    let at = door.local_addr();
    let dialer = DirectDialer::new();
    let (there, here) = tokio::join!(dialer.connect(at), door.accept());
    (there.unwrap(), here.unwrap())
}
