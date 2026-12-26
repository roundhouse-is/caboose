---
type: Log Entry
title: "A chat changes what is in the calendar"
description: "Events are changed, moved and taken out after one OK, an event is complete at the first try, and a map link gives its place, on both phones."
tags: [log, calendar, android, ios]
kind: Feature
status: stable
---

| New or repaired | What it is |
|---|---|
| [Change, move and take out](../../architecture/calendar-events.md#change-move-and-take-out) | `calendar_change`, for events of the phone and of an account, several with one card and one Undo |
| An account's event keeps what it had | A change wrote a whole new event over the old one, without its people, repeats and alarms. Now only the lines that change are written, under the ETag |
| [Complete at the first try](../../architecture/calendar-events.md#complete-at-the-first-try) | The place was missing because the model saw only the found part of a mail, or looked only in the saved chats. Both are told now |
| The same event again | Taken as a change, or as nothing new. It was a failed step |
| [Map links](../../architecture/page-reading.md#map-links) | Name, address and point from the link, without a page |
| The card at the largest text | On Android it showed one line of the events. Now all of it can be read |
