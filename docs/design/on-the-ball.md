---
type: Design
title: On the ball
description: The next booking first in a trip folder, with its number, opening hours, what to bring, deposit, Call and Directions; which moment is next comes from the trip; passed deadlines in grey; folders with something today first on Chats; a notice opens at its booking; the steps not built yet.
status: draft
tags: [design, folder, trips, terms, moments, android, ios]
---

# On the ball

The approved design of 23 December 2026 (issue #133). All names, places, numbers and dates are invented. Mockups are in `design/on-the-ball/index.html`, built from the review page with invented data only.

## Why

At a rental desk the booking number and phone were far down the folder, a train taken the day before stood in red on top, and the folder of the day sat behind **All folders** on Chats. The folder knew the bookings but not what the person needed next.

## The next booking first

In a trip folder the next booking is the first thing, above the ticket code, the trip box and the terms.

| Line | What it shows | Left out when |
|---|---|---|
| Day and time | The day, the time in large type and whose clocks it is on | No mail gives the time |
| Title | "Pick up the car", "Return the car", "Check in", "Train R 41 to Kornmark", "Boarding", "Gate closes", "Lands" | Never |
| Flight or train | "Flight NV 210 to Oslo Airport" under "Boarding", "Gate closes" and "Lands" | The title says it |
| Place | Company or house in bold; then the branch, town, airport or station that the trip names; then the address, and where it was found when no mail gives it | Another line says it |
| Booking number | Large, in letters of one width | Not known |
| Bring, deposit, opening hours | From the mails and terms of this booking | Not known. A car that goes back has no Bring, which is for the pick-up |
| After that | The next other booking, with its day when it is another one | Nothing follows |

**Directions** is the main button when an address is known, never to a town alone. Where only a name is known, **Map** looks for it: the airport or station, or the company or house together with its branch or town, such as "Casa Azulina, Selvhaven". **Call** is next, and main without an address. Tickets have a button each. **Open the mail**, **Open the paper** or **Open the chat** is last and quiet, and main when there is neither an address nor a phone number. When nothing is next, the page says "Nothing more is booked for this trip." or "All bookings of this trip are cancelled." There is no closing button yet.

## Where it comes from

`FolderTrip` decides which moments there are, their order, when one begins and is over, its place and its date. `MomentCard.of` takes them as they are and adds what the trip does not know. The card and the trip therefore name the same thing as next. A landing stays until it has landed on the clocks of its airport, also when it is past midnight on the phone. The iPhone card is worked out again when the first open moment ends, and at midnight. A new mail or a correction while the page is open sets that time anew.

`MomentCard` has three rules of its own:

| Rule | Why the rule of the trip is not enough |
|---|---|
| Mails about one booking are one card. They are one with the same number, or without two different numbers at the same place; not with another flight or train, another place or, for a table or a visit, another name. Different words tell two visits apart only when a name is missing or the times differ too | The trip folds a correction into its booking, but not a second mail that tells of it again |
| A mail without the time decides neither the order nor the end when another mail of the booking has it | The trip puts a booking without a time at noon and keeps it all day |
| Two times for one booking are both shown, until the later one is over | The trip shows two lines, and neither says that they disagree |

The fuller mail is shown and takes what it lacks from the other, with the tickets of both. The address, its position and where it was found come from one place: one that a mail or paper gives stands before one that was looked up. When one mail names another place for the return, only the mails that name it give the place. An address that a mail names for the return goes first, also when both branches have one name, and the telephone number and the opening hours come only from the place whose address is shown. A mail without an address speaks of that place too, but for the return of a car only when the car was picked up there. A mail that names no branch leaves the address of its paper on the card. Nothing is deleted or joined in the store, and the person's own entries and corrections win.

What to bring and the deposit come only from the booking on the card: the same booking number, or without two numbers to compare one of its mails and the same kind, when that mail holds no other booking of that kind. The decision model says whether two lines about what to bring mean the same. Then they are one line. Without an answer the newest is shown and the rest stand under **All terms**.

## Red and ended terms

Red is only for something wrong that can still be acted on. A deadline that has passed is grey text, without a red lamp or red ground. A term counts as ended only when its booking is found in the trip and is over, also when the terms themselves name no date. Then it stands only under **All terms**. Without a booking that matches, the term stays.

## Chats and notices

On Chats a folder with something today comes first, before a folder with a missed step. Its line says how many things are today, for example "2 things today". The start and the end of a booking both count, so a return or a check-out today lifts the folder. A booking counts once a day, and what was replaced does not count.

A locked health folder shows "Your health, locked" and at most "1 thing today", also while its mails are read. When the lock closes, the row changes at once. Search and the row under an answer show no line. TalkBack and VoiceOver read what the screen shows and no more.

A notice that names a booking or an appointment opens the folder there: at the card when the card shows it, also when a newer mail has replaced it, else at its row.

## Not built yet

The later steps of the approved design remain open: the two notices and **Picked up** (step 2, #134), time to leave and the map (step 3, #135), cards for every kind such as parcels, bills, tables and appointments (step 4, #136), one list by day in Timetable, widget and Live (step 5, #137), and looking ahead with one question (step 6). The widget still shows only the next run; no map is drawn on the card yet.
