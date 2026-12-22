---
type: Log Entry
title: "Waiting work, slice 1: keep first, read later"
description: "Receipts are kept on the phone first and read from a small waiting list with 1 hour and 1 day retries, the Android and iPhone order look follows arrival with a two-day overlap and one word list, and a bad mail no longer ends or empties a look."
tags: [log, design, shop, shopping, mail, receipts, waiting, android, ios]
kind: Feature
status: stable
---

# Waiting work, slice 1: keep first, read later

[Waiting work](../../design/waiting-work.md) describes the design. Slice 1 adds it to both phones: a picked receipt file is stored in its row at once and read later from one waiting list, with the result written together with taking the entry off; Android mails a look starts two days before the last look by arrival and no longer drops list-header mails; one bad mail does not end or empty a look; iPhone looks for new orders without notification permission and does not mark a failed mail done; one shared word list includes "Paket". Shared cases are in `shopping.json` and mockups are in `design/waiting-work/`.
