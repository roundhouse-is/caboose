---
type: Log Entry
title: "Trips told by several mails"
description: "One rental from two mails, one stop for one place, what differs in a comparison, and no lost train of a line, on both phones."
tags: [log, folders, trips, android, ios]
kind: Fix
status: stable
---

| Seen | Cause | Now |
|---|---|---|
| The return of a rental, told by a second mail, was a second car with "Pick up" | The reading gives such a mail as a car that starts then. A flag in the reading prompt was tried on two models and set in too few answers | `RentalEnd` joins the two by the booking number, also in older folders. Without it the page asks, since it can be a second car. The notices come in both cases, at the earlier of two times |
| A rental lost its time and said Compare although its paper had the time | "An" and "ab" were read as words of a timetable | They count only for a flight, train, bus or boat |
| "Kornmark, Kornmark" in the title and in the line of today | Each stop had its name there | Two stops in a row with one place are one |
| "Compare: it does not agree with its paper." | The page did not say what | `BookingCompare` gives both values, their source and a tap that keeps one |
| The train of the day was missing | All trains of a line have one number. The way back, or the next train after a change, took the place of the way out | Two trains of which one begins where the other ends are never one booking |

See [Trip folder](../../design/trip-folder.md).
