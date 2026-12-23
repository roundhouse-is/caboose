---
type: Log Entry
title: "On the ball step 1: the next booking first"
description: "Both phones show the next booking first in a trip folder, with its booking number, opening hours, what to bring, the deposit, Call and Directions; a passed deadline is grey, terms of an ended journey stand under All terms, folders with something today come first on Chats, and a booking notice opens at its booking."
tags: [log, folders, trips, terms, moments, chats, android, ios]
kind: Update
status: stable
---

This is the first step of [On the ball](../../design/on-the-ball.md) (issue #133), on Android and iPhone.

| Part | Now |
|---|---|
| Next booking | The top card of a trip folder. Which moments there are, their order, when one is over, its place and its date come from the trip as before. The card adds the booking number in large type, opening hours, what to bring, the deposit, **Call** and **Directions**, and joins the mails about one booking |
| Two mails, one booking | The fuller one is shown and takes what it lacks from the other, with the tickets and terms of both. Two visits under one order number stay two. Two times for one booking are both shown |
| Terms | A passed deadline is grey text. Terms of a booking that is over stand only under **All terms** |
| Chats | A folder with a booking that starts or ends today comes first and says how many things are today |
| Health lock | A locked health folder says "1 thing today" at most, also while its mails are read, and says no more again as soon as the lock closes |
| Notices | A notice about a booking or an appointment opens the folder at that booking, or at the card when the card shows it |

Shared cases for both phones are in `next-cards.json` and `folder-shelf.json`.
