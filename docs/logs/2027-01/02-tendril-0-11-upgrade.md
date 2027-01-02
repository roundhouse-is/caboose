---
type: Log Entry
title: "Tendril 0.11.0 phone line upgrade."
description: "The phone line crate pins Tendril 0.11.0 as a maintenance upgrade from 0.8.0."
tags: [log, rust, tendril, upgrade, line]
kind: Update
status: stable
---

- Upgraded `link-core` and `link-runtime` in `line/Cargo.toml`, `line/Cargo.lock` and `line/LICENCES.txt` from Tendril `0.8.0` (`1f5d20fb76e55b71a5fe2ecc66cc2d1a0d270262`) to `0.11.0` (`5c80fe7f8143e8e0a5394a23545feb2653353c33`).
- `line/layer`, `line/phone/src` and Kotlin/Swift binding signatures needed no changes; `line/Cargo.lock` changed only `tendril-core`, `tendril-relay` (adding `sha2`, already locked) and `tendril-runtime`.
- Recorded the upgrade notes in [The line to a computer](../../contribution/computer-line.md#upgrading-to-tendril-0110): no breaking changes across `0.9.0` to `0.11.0`, wire-compatible with `0.8.0` peers while `include_exp` stays off, includes the Wire v2 `msg3` pairing lock fix, CRL check on explicit relay drop and runtime close/`p2p`/relay drain fixes, enables no new relay or feature, and moves together with the desktop pin.
