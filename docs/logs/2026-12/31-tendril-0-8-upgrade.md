---
type: Log Entry
title: "Tendril 0.8.0 phone line upgrade."
description: "The phone line crate pins Tendril 0.8.0 and records its upgrade and rollout rules."
tags: [log, rust, tendril, upgrade, line]
kind: Update
status: stable
---

- Upgraded `link-core` and `link-runtime` in `line/Cargo.toml`, `line/Cargo.lock`, and `line/LICENCES.txt` from Tendril `0.7.1` to `0.8.0` (`1f5d20fb76e55b71a5fe2ecc66cc2d1a0d270262`).
- Synced `line/layer` with `make line/take`; no shared layer files or checksums changed, and Kotlin/Swift binding signatures are unchanged.
- Recorded the `0.8.0` rollout rules in [The line to a computer](../../contribution/computer-line.md#upgrading-to-tendril-080): both ends upgrade together, unrotated pairings keep working, pre-`0.8.0` rotated identities fail to load and need a fresh pairing, single-frame `HostHello.rotation` chains cap at 3, and the `0.8.0` `p2p-iroh` DNS fallback switch does not apply to the phones.
