---
type: Log Entry
title: "A missing time can be added, and Edit is a word"
description: "A booking without its time says so and asks for it with one button; the dots beside a booking of a trip are the word Edit."
status: stable
kind: Feature
tags: [log, folders, trips, android, ios]
---

# A missing time can be added, and Edit is a word

A flight without a departure time showed no time and gave no hint that one was missing. The way to add it was behind three dots that look like those of the page, and a tester pressed the wrong ones.

| Part | Now |
|---|---|
| A missing time | "No departure time yet" for a flight, train, bus or boat, "No time yet" for a table or a rental car, with **Add the time** under it. A stay and a day ticket say nothing |
| Where | In the day, on the first card of the trip and on the card on Chats |
| The clock | Names the booking, its day and whose time it is |
| After it | "Leaves at 09:50" with **Undo**, and "09:50 Munich time" with "You wrote the time" on the booking. The time to leave, the notices and the Timetable count from it, and a later mail does not change it by itself |
| Only boarding is known | "Boarding 11:00" stands in the place of the time, and **Add the time** is a plain word |
| Two times to pick from | The buttons of the comparison stand there, and no second question |
| **Edit** | The last word under a booking and a planned stop. **Add to your calendar** is on its page |
| Rental car | **Call** on its day, before that in **Numbers** |
| The three dots | Once on the page. Lists of mails, papers, chats and files keep theirs |

Both apps follow one rule (`MissingTime`) and read `missing-time.json`.
