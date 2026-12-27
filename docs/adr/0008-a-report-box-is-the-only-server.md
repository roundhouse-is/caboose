---
type: Decision
title: A report box is the only server
description: Caboose has no server component, with one exception. A box takes the sealed reports that a person chose to send.
status: draft
tags: [adr, server, reports, privacy]
---

# A report box is the only server

## Context

A report of a problem or a wish goes out as a mail. That needs a mail app, shows us the mail address of the person, and leaves an answer to a thread of mails. A report without a name, with an answer inside the app, needs a place where it can wait.

## Decision

No server component, with one exception: a box that takes reports a person chose to send. No other feature may use it, and the app works fully without it.

The box holds only what it cannot read. The phone seals the report for a key whose private half is only at our desk, and the desk seals the answer for a key of the phone. The box runs as a Cloudflare Worker with a D1 database in the EU. See [Report box contract](../reference/report-box.md).

## Consequences

- Nothing else goes through the box: no chat, no memory, no count of use.
- A build without the address of a box, or without a key, sends reports by mail as before.
- The sealed report leaves the box when our desk has it, after 30 days at the latest. Its number, state and answer stay 180 days, so that an answer reaches the person and a report can be taken back.
- Our desk has to run at least once in 30 days. A report that it missed is shown to the person as lost.
- Without the private key, all reports that wait are lost. A copy lies in a safe place.
- The privacy policy, the answers for the stores and the non-goals in `AGENTS.md` change before either app sends to the box.
- Deleted reports stay, sealed, in the history of D1: 7 days on the free plan, 30 days on the paid one. The privacy policy has to say so.
