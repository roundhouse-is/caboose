---
type: Log Entry
title: "Undo in any order"
description: "Several cards about one event can be taken back in any order, on both phones."
tags: [log, calendar, chat, android, ios]
kind: Fix
status: stable
---

- **Any order ends as it was**: an event that was added and taken out again came back for good when both cards were taken back, and the card said that the calendar was as it was. Undo now looks at all cards of the chat about the same event. See [Several cards about one event](../../architecture/calendar-events.md#several-cards-about-one-event).
- **What the person wrote stays**: a place, a note or an end that was changed by hand in an added event keeps it, as a title or a time did before.
