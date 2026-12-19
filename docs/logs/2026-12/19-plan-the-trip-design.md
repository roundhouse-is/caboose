---
type: Log Entry
title: "A design for Plan the trip from a step"
description: "A draft design for a step that asks the person to be somewhere far from home: Plan the trip, finds on the web that open on the provider's site, a linked trip folder, calendar holds and the answer through Reply."
tags: [log, design, folders, trips, timetable]
kind: Update
status: stable
---

[Plan the trip from a step](../../design/plan-the-trip.md) is a new draft design. A folder step that asks the person to come somewhere on a day, 50 km or more from their home town, gets **Plan the trip** beside **Reply**. One sheet shows the day, the place, where they start, how they travel and the nights, each filled in by a rule or the last choice. Caboose searches the web for ways there and back and stays near the address, keeps only what stands on the page, sorts by arrival time and distance in code, and opens every row on the provider's site; it never books or pays. **Keep this plan** makes a trip folder linked to the original one, asks for calendar holds, and hands "I will be there" to Reply. The page notes that today's folder reading makes such an invitation an appointment and no step of the person, and fixes the reading in the first of six build slices for both phones. Edge cases cover a person who lives there, a trip in one day, no home town, a moved day, an employer who sends the tickets and no web search. Mock at `design/mocks/plan-the-trip.html`.
