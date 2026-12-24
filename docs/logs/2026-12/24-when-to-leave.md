---
type: Log Entry
title: "On the ball step 3: when to leave"
description: "The card of the next booking and its notice say when to leave, from a start that is always named, with a travel time of Transitous on Android and Apple Maps on the iPhone, or an estimate; the location is asked for once."
tags: [log, folders, trips, notices, location, android, ios]
kind: Update
status: stable
---

This is the third step of [On the ball](../../design/on-the-ball.md#when-to-leave) (issue #135), on Android and iPhone, without the map.

| Part | Now |
|---|---|
| When to leave | "Leave by 10:53" on the card and in the notice: the booking, less a margin, less the way |
| Start | The position of that day, the booking before or the stay of that night, always named. Without one the notice is the one of before |
| Travel time | Transitous on Android, once for each booking and at most ten times a day; Apple Maps on the iPhone. Else "about", from the distance |
| Location | Asked once, on the first card that needs it. The position is in memory and goes only to the travel service, rounded to about 100 m |
| Arrival | After **Directions** the phone says "You are there". Nothing is marked as done |

A review found faults that are repaired: an old travel time was used from a new place, "Leave by" after a flight was in the wrong clock, the card of the iPhone began again and again at a hotel, and Android looked for the position every 5 seconds after **Directions**. It is every 2 minutes now. A position older than 30 minutes counts only where no other start is known.

Shared cases for both phones are in `leave.json`.
