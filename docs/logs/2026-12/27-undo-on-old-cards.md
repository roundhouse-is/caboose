---
type: Log Entry
title: "Undo on an old card keeps what is yours"
description: "Undo on a card of an earlier version no longer deletes an event that was only changed, and Undo of a move keeps what came into the folders since."
tags: [log, calendar, folders, android, ios]
kind: Fix
status: stable
---

| Repaired | What it was |
|---|---|
| [A changed event of an account](../../architecture/calendar-events.md#cards-from-before-0210) | A card of 0.20.0 said "Added" also for a change. Undo on it deleted the event, a series with guests as well. Now it takes out only what Caboose added |
| An added event that grew | An event on the phone with guests or repeats by now stays. A server that gives no ETag after a write is asked for it |
| [Undo of a move between folders](../../usage/folders.md) | It deleted every mail, file and note that came in after the move, and put back what the person had corrected since. Both stay |
| Undo of a change without an ETag | It wrote over what somebody had changed on the server since. That is left alone now |
