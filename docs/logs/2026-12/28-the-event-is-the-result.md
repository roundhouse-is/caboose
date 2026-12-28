---
type: Log Entry
title: "The event is the result"
description: "An event or reminder is checked before it is written, and the answer shows the event itself with one Undo, on both phones."
tags: [log, calendar, chat, android, ios]
kind: Feature
status: stable
---

- **Checked first**: a lesson was added three times on one day, twice with the times of older lessons. A day, a time or a double that does not fit the message or the mail now goes back to the model before anything is written. See [Acts are checked before they are written](../../architecture/self-check.md).
- **One card, the event itself**: the answer shows the event as it stands in the calendar, and a tap changes a part of it. One **Undo** takes back the last step. See [The result is the event](../../architecture/calendar-events.md#the-result-is-the-event).
- **Lists only as the answer**: what was looked up for something that the answer did is in the steps.
- **A wrong day asks**, also in auto mode, when the model stays with it. See [where auto mode asks](../../adr/0003-approvals-are-the-users-to-set.md#where-auto-mode-asks).
