---
type: Log Entry
title: "What a paper commits you to"
description: "One shared design for reading conditions and terms across contracts, bookings, tickets, subscriptions, policies and purchases."
tags: [log, design, folder, terms, contracts, trips, bills, shopping, health]
kind: Creation
status: stable
---

[What a paper commits you to](../../design/terms.md) replaces the narrower draft for tickets. On 20 Dec 2026 the owner decided that reading conditions and terms applies to agreements in general: subscriptions, car rental, train and flight tickets, hotel bookings, event tickets, phone and internet contracts, insurance, leases, gym memberships, warranties and return rights on purchases.

The design defines one focused terms reader (`TermsRead`) run when a paper enters a folder (mail, PDF, photo or pass), one shared fact shape (`TermFact` in `FolderEntry` with `kind = "term"`, quote and source), and pure deterministic merging so add-ons, price changes and renewals update facts without erasing earlier extras. It covers the games-console incident where a checked bag printed in a two-language Swedish and English line on the boarding pass itself was missed on the first read while a failed step stayed hidden behind a step count, turns missing facts into "not found" rather than "not included", keeps failed reads visible, feeds every folder chat with checked sources (never an email address), fetches linked terms pages only with consent, and documents how trips, bills and subscriptions (moving Slice 6 without a second extraction), shopping (return window and warranty) and health (insurance under the folder lock) reuse the same reader.

Decided 20 Dec 2026: show the top 3 rows inline with **All rules (N)** (hidden when empty); run a separate focused `TermsRead` call on agreement mails and papers; mark an explicit contradiction (such as `0 checked bags` after an add-on receipt) as **Compare** naming both papers; read `Pass.fields` as plain text when added alone or when its mail left out fare or baggage terms; and save web-read terms as `effect = web` at lowest precedence for offline use. Built in small slices, starting with the shared reader plus trips.
