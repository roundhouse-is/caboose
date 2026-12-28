---
type: Log Entry
title: "Undo in any order"
description: "Several cards about one event can be taken back in any order, and a list of events says its year and what is gone, on both phones."
tags: [log, calendar, chat, android, ios]
kind: Fix
status: stable
---

- **Any order ends as it was**: an event that was added and taken out again came back for good when both cards were taken back, and the card said that the calendar was as it was. Undo now looks at all cards of the chat about the same event. See [Several cards about one event](../../architecture/calendar-events.md#several-cards-about-one-event).
- **What the person wrote stays**: a place, a note or an end that was changed by hand in an added event keeps it, as a title or a time did before.
- **Series on the phone**: Undo of a change to all days left a day twice when that day had been changed alone since, and said that the calendar was as before. It now stays and says so.
- **Reminders and settings**: Undo on an older card does not write its old time, model or switch over a later one, or over what the person set. After the later one is taken back, the older one can go too.
- **Orders said in two halves**: after Undo of the second half the event is still the one of the first, so "At four" changes it and adds no second one. Live says "This change is taken back" of a reminder that has its earlier words or time again, not that it is out. Both phones run the cases of `undo-halves.json`.
- **Lists of events**: the year where it is not clear, "Show 8 more", a way into the calendar for those that the card does not have, and "Taken out" at events that the chat took out since. See [Answers you can use](../../design/answer-cards.md#rules).
- **The time of several steps is gone**: it was the time inside the tools without that of the model, and read like the time of the whole answer. Each step in the list keeps its own.
