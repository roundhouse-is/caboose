---
type: Design
title: On the ball
description: The next booking first in a trip folder, with its number, opening hours, what to bring, deposit, Call and Directions; which moment is next comes from the trip; passed deadlines in grey; folders with something today first on Chats; the notice of the evening before and the one when it is time to go, with what a locked phone shows; closing a booking with Picked up, Returned and so on; when to leave, from which start and whose travel time, with the limits of the travel service; one card for every kind of booking; the steps not built yet.
status: draft
tags: [design, folder, trips, terms, moments, android, ios]
---

# On the ball

The approved design of 23 December 2026 (issues #133, #134 and #135). All names, places, numbers and dates are invented. Mockups are in `design/on-the-ball/index.html`, built from the review page with invented data only.

## Why

At a rental desk the booking number and phone were far down the folder, a train taken the day before stood in red on top, and the folder of the day sat behind **All folders** on Chats. The folder knew the bookings but not what the person needed next.

## The next booking first

In a trip folder the next booking is the first thing, above the ticket code, the trip box and the terms.

| Line | What it shows | Left out when |
|---|---|---|
| Day and time | The day, the time in large type and whose clocks it is on. "Boarding 11:00" when a boarding pass says only that | No mail gives the time |
| Title | "Pick up the car", "Return the car", "Check in", "Train R 41 to Kornmark", "Boarding", "Gate closes", "Lands" | Never |
| Flight or train | "Flight NV 210 to Oslo Airport" under "Boarding", "Gate closes" and "Lands" | The title says it |
| Place | Company or house in bold; then the branch, town, airport or station that the trip names; then the address, and where it was found when no mail gives it | Another line says it |
| Booking number | Large, in letters of one width | Not known |
| Ticket | The code itself on white with who is on it and **Show ticket**, for a flight **Show boarding pass**, which opens it full screen. On the day of the journey, and at the largest text, it comes right after the title | The booking is no journey, its ticket does not cover it, or no code was read. Then the button of the paper stays |
| Bring, deposit, opening hours | From the mails and terms of this booking. Bring has only what a person takes along or does before leaving: the reading is told so, and the decision model looks at each line once and in doubt keeps it. What a law asks of an airline and what is done with data goes from every page and notice at once, also when it was read before (`BringSame.task`). A page for every traveller, often in two languages, gives "Passport or ID card" once. A visa is there only when a paper says that this trip needs one. Another line stays in all terms, and what the person wrote or confirmed stays as it is | Not known. A car that goes back has no Bring, which is for the pick-up |
| Fuel | How the car has to come back, from the terms | The card is not the return of a car, or no term says it |
| After that | The next other booking, with its day when it is another one | Nothing follows |

**Directions** is the main button when an address is known, never to a town alone. Where only a name is known, **Map** looks for it: the airport or station that the journey leaves from, with its code and terminal ("Bergen airport BGO terminal 1"), or the company or house together with its branch or town, such as "Casa Azulina, Selvhaven". Both open the person's own maps app: Android asks for it by itself, and the iPhone takes the navigation app chosen in iOS where that can be chosen, then Google Maps, then Apple Maps, and a page in the browser only when none of them is there. **Call** is next, and main without an address. With a ticket on the card **Show ticket** is the main button, from the day before the trip until the arrival, and the others are outlined ([tickets](trip-folder.md#boarding-passes-and-travel-tickets)). A ticket without a code on the card has a button of its own. A paper that is a file has one button, **Open PDF**. **Open the mail**, **Open the paper** or **Open the chat** is last and quiet, and main when there is neither an address nor a phone number. When nothing is next, the page says "Nothing more is booked for this trip." or "All bookings of this trip are cancelled." The button that [closes the booking](#closing-a-booking) stands after the main button, from the day of the booking on.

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

A locked health folder shows "Your health, locked" and at most "1 thing today", also while its mails are read. When the lock closes, the row changes at once. What is to do in it stands on top of Chats as [one row of the same words](actions.md#order). Search and the row under an answer show no line. TalkBack and VoiceOver read what the screen shows and no more.

A notice that names a booking or an appointment opens the folder there: at the card when the card shows it, also when a newer mail has replaced it, else at its row.

## Two notices

Everything booked has two notices, in every folder that is open and has its reminders on.

| Notice | When | Unlocked | Locked |
|---|---|---|---|
| The evening before | 18:00, one for the phone and all of tomorrow | "Tomorrow 11:30: pick up the car", then the place, what to bring and the next moments in the order of the day | The same first line, "Unlock to see where" |
| Time to go | 60 minutes before, a flight 3 hours before. Two within 30 minutes are one notice with two lines | "Pick up the car, 11:30", the place, the booking number, the closing button and **Directions**, or **Show ticket** for a journey whose code is kept | "Pick-up at 11:30", "Unlock to see where" |
| Today, only for what neither of the two can say: it has no time, or it was read when both were over, and no evening named it | 07:00, or when it is read, until 22:00 | "Today: check out", then the place | "Today: check out", "Unlock to see where" |
| Any of them, from a health folder | As above | The details as well, unless the lock on health folders is on | "Tomorrow: appointment" or "Appointment, 09:20", "Unlock to see more" |

The evening notice of a journey has first what one needs then: when and where to be, the seat, and **Leave by** when it is known. A flight whose departure nobody knows is "Tomorrow: flight to Lisbon", then "Boarding 11:00 at Bergen (BGO), Terminal 1, Gate B12. Seat 14C. Flight NV 0482." With no time known it says none and asks for none. A notice of iOS has one title for the open and the locked phone. That of a flight names the town, so where previews are hidden iOS shows no title for it, only "A flight tomorrow". A locked Android phone shows only "a flight" too.

A pass has the day of the flight and not of the boarding. Boarding from 23:30 on is the evening before that day, and the card, **Leave by** and the notices go by that evening. From 22:30 on the day stays, because the flight can still leave that night. Both say so and ask to check the day on the pass. When the code of the pass and its words name two days near each other, the day of the code holds and the card names both. When both boarding and the departure are known, the card and the notice have both, and **Leave by** counts from the one that needs the person sooner. A departure before boarding is no line of the trip: the card says "Boarding is at 11:00 and the flight leaves at 10:30. Check the times." When a mail brings the departure after a notice, the notice changes in silence and does not ring again.

`Ahead` is pure and works both out from the moments of the trip and `MomentCard`, so a notice names the time, place and mail that the card names. Check-out and the return of a car count like every other moment. Only entries that are sure count, but for [the return of a rental](#the-return-of-a-rental) that another mail is sure of. A door code is never in a notice. A booking without a time has no time to go.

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
| Two bookings are one notice and one is closed, or **Directions** or **Show ticket** is tapped | What is still open stays, without a sound |

On the iPhone iOS shows what was planned when the app last ran. With the app closed, nothing can change a notice that iOS has already shown: it stays with its old words until the app runs. A locked iPhone shows the short text when it hides previews. With **Show Previews** set to **Always** it shows the full text.

Android shows the short text while its lock screen hides sensitive content, and the full text when it is set to show it.

Android rings at the exact minute where alarms are allowed, else it asks to ring 30 minutes earlier.

### One question

When a mail leaves something open, the evening notice asks for it, and the answer is given in the notice. A booking has one question at most, and there is one question at a time: the next one stands there when the first has its answer.

| Open | The question | The answer |
|---|---|---|
| No time, for a table, a car, a journey or a visit | "At what time is it?" | **Enter the time**: "19:30", "7.30 pm", "1930" or "19 Uhr" |
| A mail and its paper, or two mails, tell two times | "Which time is right?" | A button for each time |
| They tell two addresses for one booking number | "Two places are told: 4 Harbour Road and 9 Station Square. Which place is right?" | A button for each street |
| The end of a rental can be its return or another car | The title asks | **It is the return**, **Another car** |

- A room and a ticket without an hour, such as for a museum or a day pass, are not asked about. A concert whose ticket has no time is not either: its mail mostly has one, and the look finds it.
- After midnight the question stands until the notice goes at 07:00, and a later answer from the notice still counts for its day. It never brings the notice of the next evening.
- Nothing else is asked for: never a telephone or a deposit, and never what the person wrote.
- An answer counts as a correction on the page. "Set to 17:00" stands for 2 minutes with **Undo**, and the time to go is planned for the new time without a second ring.
- Without an answer the card shows both under **Compare the time** or **Compare the place**, each with its mail, and the same buttons. The time to go then comes for the first of the two: too early is a wait, too late is a fee.
- The buttons need the phone unlocked, and a locked phone shows no question. The question about an appointment of a locked health folder names nothing.

`AheadAsk` finds the question and `BookingCompare.card` the two values. Both are pure, so nothing is remembered: a question ends when its answer stands in the folder. Shared cases are in `ahead-ask.json`.

### The look before it

Nobody is asked what a mail already says. From 48 hours before a booking, the regular look for mail also looks through the folder for what the booking lacks: its time, address, number or telephone. The server gets the mails and papers about this booking, those it comes from and those that name its number, or its name and day. Code keeps only a value that stands in the sentence the server names, in that mail, for that day. Two mails that disagree give nothing. A number that the mail calls the person's own ("Your number in our book", "Ihre Telefonnummer") is neither the booking number nor the telephone of the place, a billing address is not where to go, and opening hours are not the start (`AheadLook.fits`, shared cases in `ahead-look.json`). The check-in time of a hotel is.

It is done once for a booking, and again only when a new mail about it is there (`FolderTold.looked`). While the server is away, a missing time is asked only when no mail about the booking has a time of day at all. Two times or places are seen by code, with or without a server.

### The return of a rental

A second mail can tell when a rental ends, see [A rental car](trip-folder.md#a-rental-car). Its moment is never lost to a doubt or a question.

| Case | Notice |
|---|---|
| The page still asks whether it is the return | "Tomorrow 08:00: your rental car, return or pick-up?", then "Open to say which.", and at the time to go "Your rental car, 08:00, return or pick-up?". It has no closing button |
| It is the return, and the rental itself is in doubt | The notices of a return, "Tomorrow by 08:00: return the car" |
| The mails tell two times | One notice, at the earlier time, with "Two times are told: 08:00 and 23:00." A time that the person wrote is the one time |

Shared cases are the `notices` in `rental-end.json`.

## When to leave

The card and the notice of the time to go say "Leave by 10:53", with the travel time and the start: "24 min by public transport from Hotel Brygga". It moves the one notice and changes its words. It adds no notice.

`Leave` is pure and the same on both phones. Leave by is the start of the booking, less a margin, less the way.

| Booking | Be there before |
|---|---|
| Flight | 2 hours, or 45 minutes before the gate closes when that is sooner. 90 minutes before boarding when that is sooner or only that is known, and the card says so |
| Ferry, return of a car | 30 minutes |
| Train, bus, pick-up of a car, visit, anything else | 10 minutes |
| Table | 5 minutes |
| Check-in and check-out | No time to leave: nobody has to hurry |

A return can be done before its time. When something else is booked within 3 hours after it, the time to leave also leaves 15 minutes at the desk and the way to the next place. The notice then has a line such as "Then 17:40: Train R 41 to Selvhaven." A booking at a fixed time never moves for the next one.

### The start

The start is always named. A wrong start is worse than none, so the first of these that is known counts:

| Start | When | Words |
|---|---|---|
| A position | Read that day with the page open, and no other booking between. Up to 30 minutes old | "from where you are" |
| The booking before | It ended at most 4 hours before, and its place is known. A journey ends at its arrival. When its place is not known, there is no start at all | "from Kestrel Cars" |
| The stay of that night | Its days hold the booking, and no journey began since on that day | "from Hotel Brygga" |
| How far an older position was | Up to 4 hours old, and none of the others is known. Always with "About" | "About 25 min ... from where you were at 09:12" |

Without a start, or with a way of more than 4 hours, nothing is said of leaving, and the notice is the one of [Two notices](#two-notices) at its time. A start within 300 m of the place, by a position of the last 30 minutes, says "You are there".

| Rule for the notice | Why |
|---|---|
| It comes 10 minutes before leaving, or at the time it had without a way when that is sooner | It is never later than before |
| Once it came, a new travel time changes its words without a sound | It does not ring twice |
| A locked phone shows what it showed before: "Pick-up at 11:30", "Unlock to see where" | The start and the place are not for others |
| From a health folder with the lock on, the way moves the time and nothing says so | The place never shows while it is locked |

"Leave by" is written on the clocks of the place of the booking, like the hour of the booking itself. The place is named when the phone shows another hour, or when the trip changes zones: "Leave by 13:15 Lisbon time". So a notice that is planned before a flight is right after it.

### The travel time

| | Android | iPhone |
|---|---|---|
| Who gives it | [Transitous](https://transitous.org/api/), run by volunteers, named on the card with its sources and OpenStreetMap | Apple Maps, the time only |
| How to go | By car while the rental is the person's, else the way they chose last, else on foot up to 1.5 km and public transport beyond. A tap on the travel time changes it | The same |
| Asked by itself | Once for each booking: 3 hours before it, or 1 hour before the estimated time to leave, at a minute that differs from phone to phone | Once when the app runs in the 30 hours before, and once more in the last 3 hours |
| Asked again | When the time or place of the booking changed, or the person taps the travel time. Not twice in 10 minutes for one booking | The same |
| The person starts from another place now | The answer is for the place it was asked from. There is an estimate with "About", and one more request in all | The same, and it asks for each new place, not twice in 10 minutes |
| The last way there goes more than 4 hours before | No time to leave. The card says "No good connection by public transport", and a tap on it gives the other ways. A way the person chose that takes longer than that says "Over 4 h on foot" | The same |
| No answer | "About 25 min", worked out from the distance and always on the long side. No error is shown | The same |

The limits for Transitous are kept in a file that is written before a request is sent, so they hold when the app is killed, starts again or is updated: at most ten requests a day for the phone, one at a time, 8 seconds each, no repeat after an error, and no request while the service asks for a pause. When it names no length the pause is an hour, and doubles to a day. A file that cannot be read counts as a full day, and a day later it asks again. A request holds two points rounded to about 100 m, the time and how the person goes.

| What | Where it is |
|---|---|
| The position | In memory. It goes to the travel service, rounded to about 100 m, and nowhere else: no server of the person, model, prompt, log, backup or file |
| Kept for a booking until 3 days after it | The travel time, when the position was read, and how far it was in steps of 100 m |
| Where an answer was asked from | In memory, to tell whether the person is still there |
| Where an address is | Looked up once by the phone, and kept |

A position less sharp than 500 m is not sent, and makes the estimate longer.

### The location

The first card that needs a start asks for the location, once: "Tell you when to leave?" with **Allow location** and **Not now**. It asks only when no other start is known, and only for while the app is in use. **Not now** is final; on Android the Tools tab has the switch. The position is read only with the page of the folder open, on the day of the booking, at most every 10 minutes.

### Directions and arrival

**Directions** opens the maps app for the way the person goes. After that the phone says "You are there" once. Arrival never marks a booking as done.

| | Android | iPhone |
|---|---|---|
| Begins with | **Directions** on the card or in the notice, on the day of the booking, with the precise location allowed | The same |
| Who watches | Caboose, with a notice that stands all the time and has **Stop**. It asks for a position every 2 minutes, from the network. The satellites are on only where the phone has no such position, or for one sharp look near the place | iOS, 200 m around the place, also with the app closed. Caboose gets no position |
| Ends | There, 30 minutes after the booking began, after 2 hours, or when the booking is closed or cancelled, whichever is first | The same. iOS knows no end for it, so Caboose takes it back when it runs next. Until then iOS can still say it |
| A health folder with the lock on | "On the way to your appointment", also when the lock is turned on later. "You are close to your appointment" stays until that booking changes | "You are there" and no place, also when the lock is turned on later |

## One card for every kind

Every booking is drawn by the same card, in its folder, on Chats and on the Timetable. What is large and what the button does depends on the kind. `booking-kinds.json` has a case for each row, which both apps read.

| Kind | What the card adds | When it is not so plain |
|---|---|---|
| Rental car | Two times when mails disagree | A mail that may tell the return is the pick-up asks "Your rental car, return or pick-up?" and gives both times |
| Train, bus, ferry | Platform, seats, who travels | A change is said on the card: "Platform 9, was 4" |
| Flight | Boarding, gate, when the gate closes | The same, for gate and time |
| Hotel, flat | Check-in, then check-out | Checked in and out by its own days |
| Table, event | How many people | Out of the way two hours after its time |
| Visit, appointment | What to bring | In Your health only "An appointment", behind the lock |
| Cancelled | Red, its words struck through, above the next card. **Other trains** and **Done** | From the mail that says so until its old time |

A bill on its last day and a parcel to collect are lines of the [list by day](actions.md#order), with **Pay** or their own button. They have no card.

On Chats the next booking of today is a small card above the folders, with the button **Directions** or **Show ticket**. A tap opens the folder at that booking.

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

A map on the card (step 3, #135) remains open. So do a door code or Wi-Fi password typed in by hand (#95, #97, #103).
