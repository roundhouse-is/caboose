---
type: Design
title: On the ball
description: The next booking first in a trip folder, with its number, opening hours, what to bring, deposit, Call and Directions; which moment is next comes from the trip; passed deadlines in grey; folders with something today first on Chats; the notice of the evening before and the one when it is time to go, with what a locked phone shows; closing a booking with Picked up, Returned and so on; the steps not built yet.
status: draft
tags: [design, folder, trips, terms, moments, android, ios]
---

# On the ball

The approved design of 23 December 2026 (issues #133 and #134). All names, places, numbers and dates are invented. Mockups are in `design/on-the-ball/index.html`, built from the review page with invented data only.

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
| Fuel | How the car has to come back, from the terms | The card is not the return of a car, or no term says it |
| After that | The next other booking, with its day when it is another one | Nothing follows |

**Directions** is the main button when an address is known, never to a town alone. Where only a name is known, **Map** looks for it: the airport or station, or the company or house together with its branch or town, such as "Casa Azulina, Selvhaven". **Call** is next, and main without an address. Tickets have a button each. **Open the mail**, **Open the paper** or **Open the chat** is last and quiet, and main when there is neither an address nor a phone number. When nothing is next, the page says "Nothing more is booked for this trip." or "All bookings of this trip are cancelled." The button that [closes the booking](#closing-a-booking) stands after the main button, from the day of the booking on.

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

## Two notices

Everything booked has two notices, in every folder that is open and has its reminders on.

| Notice | When | Unlocked | Locked |
|---|---|---|---|
| The evening before | 18:00, one for the phone and all of tomorrow | "Tomorrow 11:30: pick up the car", then the place, what to bring and the next moments in the order of the day | The same first line, "Unlock to see where" |
| Time to go | 60 minutes before, a flight 3 hours before. Two within 30 minutes are one notice with two lines | "Pick up the car, 11:30", the place, the booking number, the closing button and **Directions** | "Pick-up at 11:30", "Unlock to see where" |
| Today, only for what neither of the two can say: it has no time, or it was read when both were over, and no evening named it | 07:00, or when it is read, until 22:00 | "Today: check out", then the place | "Today: check out", "Unlock to see where" |
| Any of them, from a health folder | As above | The details as well, unless the lock on health folders is on | "Tomorrow: appointment" or "Appointment, 09:20", "Unlock to see more" |

`Ahead` is pure and works both out from the moments of the trip and `MomentCard`, so a notice names the time, place and mail that the card names. Check-out and the return of a car count like every other moment. Only entries that are sure count. A door code is never in a notice. A booking without a time has no time to go.

| When a booking is read | What the person gets |
|---|---|
| For tomorrow, between 18:00 and 22:00 | The evening notice again, with a sound, also when it was swiped away. The same for a new time of a booking |
| For tomorrow, after 22:00 | A notice that stands is worded anew without a sound. The time to go rings, also in the night |
| For today, before its time to go | The time to go |
| For today, after its time to go and before it begins | The time to go, at once |
| When it has begun | Nothing. A notice that stands already stays until the booking is past |

Between 22:00 and 7:00 the time to go makes no sound when an evening notice named the booking aloud, else it rings.

An appointment that the card of a letter reminds of has its time to go here and is not in the evening notice: the notice of the letter comes at the same 18:00, and its card lists it.

They need no mailbox, server or model, do not count against the one notice a day of a folder, and opening the page does not silence them. The notice of a booking that was moved or cancelled, the one a week before a trip and the one about receipts are those of the [trip folder](trip-folder.md#reminders).

What stands is worked out again from the store each time, in one place on each phone: `AheadWatch.run` and `AheadBell`.

| What happens | What the person gets |
|---|---|
| A mail moves the time | The old notice goes, one for the new time stands |
| A booking is cancelled, taken out or closed | Its notice goes |
| **Undo** | The notices still to come are planned again. One that was already said does not come a second time |
| The phone starts again, the clock or the time zone changes, the app is updated | Planned again from the store. The moment is that of the place, so another time zone changes no notice's moment |
| The evening notice was swiped away | It stays away that evening, unless something new for tomorrow is read |
| Two bookings are one notice and it was swiped away | Both are over. The second does not come in its own time |
| Two bookings are one notice and one is closed, or **Directions** is tapped | What is still open stays, without a sound |

On the iPhone iOS shows what was planned when the app last ran. With the app closed, nothing can change a notice that iOS has already shown: it stays with its old words until the app runs. A locked iPhone shows the short text when it hides previews. With **Show Previews** set to **Always** it shows the full text.

Android shows the short text while its lock screen hides sensitive content, and the full text when it is set to show it.

Android rings at the exact minute where alarms are allowed, else it asks to ring 30 minutes earlier.

## Closing a booking

| Booking | Button |
|---|---|
| Pick-up of a car, its return | **Picked up**, **Returned** |
| Train, flight, bus, ferry | **On board** |
| Hotel or flat | **Checked in**, **Checked out** |
| A visit, an appointment, anything else | **Done** |
| A table | None. It is past two hours after its time |

The button is on the card and in the notice, with **Undo** after it. The word of the person is kept as an entry of the folder (`closed`), so it is in the backup and no new reading of a mail undoes it. On a locked phone the button in the notice asks to unlock first.

When nobody taps, a booking of today that is over is a grey row under **Earlier today**, never red, with the same button.

### The return of a car and the check-out of a stay

Both are something one goes and looks for, so they do not take the card for days. The table says it for the car. The check-out has the same rules with "11:00 Check out", and a stay of one night has it on the card at once.

| When | What the person sees |
|---|---|
| More than a day before it | The next other booking has the card. With none there is no card. The return is one quiet row on its own day, "17:00 Return the car", also behind **Show the other N days** |
| A tap on that row | What the card says: time, place, booking number, fuel, **Directions**, **Call** and **Open the mail**. So the telephone, to extend it, is two taps away |
| From the day before it, by the clock of its place | The return is the card |
| A rental of at most a day | The return is the card at once |

A question in the chat of the folder finds the bookings with time, place and telephone in what the folder adds to the newest message, so the start of the prompt does not change.

## Not built yet

The later steps of the approved design remain open: time to leave and the map (step 3, #135), cards for every kind such as parcels, bills, tables and appointments (step 4, #136), one list by day in Timetable, widget and Live (step 5, #137), and looking ahead with one question (step 6). The widget still shows only the next run; no map is drawn on the card yet.
