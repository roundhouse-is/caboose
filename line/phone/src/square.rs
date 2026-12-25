//! What stands in the square, and what is wrong with it. All of it before anything is dialed.

use std::net::SocketAddr;

use link_core::crypto::device_id;
use link_core::pairing::PairingUri;

use crate::api::PairingFault;
use crate::{is_at_home, is_shared};

/// The library's link begins so. The square has a page before the `#` in its place.
const LINK: &str = "tendril://pair?";
/// The ways in that this app knows. The computer counts it up when an older phone cannot follow.
const WAY_IN: &str = "1";

/// Has the code, so it is never printed.
pub struct Square {
    pub link: PairingUri,
    /// All that may ever be called. Which of them now is said when they are.
    pub ways: Vec<SocketAddr>,
    pub languages: &'static [Language],
}

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Language {
    English,
    German,
}

impl Square {
    pub fn read(text: &str) -> Result<Self, PairingFault> {
        let (page, signed) = text.trim().split_once('#').ok_or(PairingFault::NotACode)?;
        let words = || {
            let query = page.split_once('?').map_or("", |(_, query)| query);
            query.split('&').filter_map(|word| word.split_once('='))
        };
        // First of all: a newer square may have another form behind the `#`. A missing one is 1.
        if words().any(|(name, value)| name == "w" && value != WAY_IN) {
            return Err(PairingFault::UpdatePhone);
        }
        let link = PairingUri::parse(&format!("{LINK}{signed}"));
        let link = link.map_err(|_| PairingFault::NotACode)?;
        // The library does not compare the two, and the name is only 64 bits of the key.
        if link.host_id.as_deref() != Some(&device_id(&link.host_static_pub)) {
            return Err(PairingFault::OtherComputer);
        }
        let ways = link.endpoints.iter();
        let ways = ways.filter_map(|way| way.strip_prefix("direct:")?.parse().ok());
        let ways: Vec<SocketAddr> = ways
            .filter(|way: &SocketAddr| is_at_home(way.ip()) || is_shared(way.ip()))
            .collect();
        if ways.is_empty() {
            return Err(PairingFault::NotReached);
        }
        // The language of the window is not signed. It decides only which words are shown, and
        // without one that is known both are.
        let languages = match words().find(|(name, _)| *name == "l") {
            Some((_, "en")) => &[Language::English][..],
            Some((_, "de")) => &[Language::German],
            _ => &[Language::English, Language::German],
        };
        Ok(Self {
            link,
            ways,
            languages,
        })
    }
}
