---
type: Design
title: A trip folder
description: Whether a trip is a folder kind of its own, like Your health and Your shopping, and how it sets itself up. The kind found from the line, the bookings or a tap; where and when worked out from the title, the booking mails and the calendar, and asked only when none of them says; the mail window and search words, the day plan, reminders, what shows first before, during and after, how it closes; how it fits generated folders and Plan the trip; stops of a trip with several towns, legs and gaps between them; moved dates, a cancelled booking and forwarded bookings. Three concepts, the decisions of 20 Dec 2026 and slices to build.
status: draft
tags: [design, folder, trips, mail, calendar, setup]
---

# A trip folder

The owner, 19 December 2026, after a test on a real phone: should a trip folder be a kind of its own, the way the health and shopping folders are, so that Caboose asks or works out the destination and the dates and sets the folder up properly?

**Verdict.** Yes. A trip becomes a folder kind, `trip`, in the same `kind` column that Your health uses. Unlike health and shopping it is not one folder per person: each trip is its own folder. It is chosen mostly by itself, from the line the person typed or from the first bookings, and by a tap only when nothing says so. The kind gives the folder a **trip frame**: the places, the first and last day, and who travels. The frame is worked out from the title, the booking mails and the calendar, and Caboose asks only for what none of them says, after it has looked. The frame sets the mail window and the search words, the day plan, the reminders and what the page shows first. Nothing of it is built.

## Decided

The owner, 20 Dec 2026, on the review page:

| Point | Decision |
|---|---|
| Concept | B, a trip folder that sets itself up |
| Closing | A trip folder closes by itself 14 days after the last day, when nothing is open. **Open again** brings it back |
| Order of building | Build the trip kind now on today's trip page. Generated folders are a design only and far off; the trip's needs are written into that design so the kind can move into a recipe later |
| Several stops | A trip is an ordered list of stops, each with its own days, see [Stops](#stops) |

Every person, town, firm, number and date on this page and in the mock is invented. The mock is a single page with the three concepts, light and dark and the largest text. It is kept with the review, not in the tree, until the owner has read it.

## Numbers by booking

The owner, 21 Dec 2026, on the proposal page (mockups in `design/trip-numbers/`), took the recommended answers:

| Point | Decision |
|---|---|
| A mail with several bookings | The reading gives each number the booking it belongs to (`for`: the booking number, or the flight or train number), checked in code against the bookings of that mail. A number with no match goes to the booking of the company that sent it, never by a guess across companies, else under **Not tied to a booking** |
| The name | On a trip the part is **Numbers** |
| Other folders | They take the row changes now: the chip, the kind labels, no company or amount rows, and **N more** after three rows, as one group without a heading |

On a trip page **Numbers** has one group per booking, headed by the booking's title ("Train IC 2417 to Kornmark", "Rental car, Kestrel Cars", "Pension Lind") and one line: its days and "from" the company, or "Today 07:12" on its day. The heading has no menu: **Open the mail** and **Edit** stand below the booking in its day. A group shows at most three rows; the rest wait behind one row "2 more driver ID, branch phone", which opens to **Fewer**. A phone is named there by its own words, "emergency phone", so that it is found without opening each. Groups whose last day has passed, or that were cancelled, fold into one row "1 booking that is over". **Not tied to a booking** comes last of all, after that row: on 27 Dec 2026 it stood between the coming train and a rental that was over, and the phones of the rental read as those of the train. It says from whom its numbers are.

Which rows show is a fixed table in code, by the day of the booking:

| When | Shown |
|---|---|
| Before its day | The booking number |
| On its day, a flight or train | Seats, the booking number, the first phone |
| On the day a rental car is picked up or given back | The booking number, the branch phone |
| On the day of arrival at a stay | The booking number, the hotel phone |
| Any day | A number marked **Compare** |
| On its first day | A number of the kind **Other** that the decision model says the traveller needs that day |

A number of the kind **Other** is the one place the code knows nothing. The reading asks the decision model once per such number tied to a booking: "Will the traveller need this number to show, type or call on the day of this booking?" At 0.6 or more it is shown on the day; below that, or with no answer, it waits behind **N more**. No word list decides it.

Each number is a chip, as in an answer: a tap copies it, or calls a phone; a hold opens the tap to copy sheet with the folder's rows (**Open the mail**, **Edit**, **Take it out**) under a rule. Seats are one row "Coach 27, seats 64 and 65" with the names in small print, to look for and not to copy. A company is the group's heading, so it is no row; an amount is no number here. A phone that is the booking's own is labelled **Branch** for a car and **Hotel** for a stay. In the days the booking row keeps its booking number as a chip; the other numbers live in **Numbers** only.

## What happened on the phone

The person made a folder with the line "Selvhaven Trip December 2026" for the mails of a rental car.

| Seen | Why | In this design |
|---|---|---|
| The folder was renamed "Trip" and the mails were read badly | Bugs of naming and reading, fixed apart from this design | The name stays the person's line. The frame line says "Selvhaven, Wed 23 to Wed 30 Dec" under it |
| Nothing asked where or when the trip is | A folder has no place or dates. The only time it knows is **How far back**, counted back from today | The line already holds the place and the month. The rental's pick-up and return give the days |
| The search could not use the right dates and places | `FolderWork.begin` takes up to four words from the line and searches back from today. "Trip" and "December" are poor words; the trip days are ahead, not behind | The window is set around the trip, the words come from the frame and from each booking found |
| One rental booking showed no day view | `FolderTrip.of` needs two bookings with a day and a place | A trip folder shows its days from one booking. A rental car is two rows already: pick up and return |

## What is there already

| Part | Today | Used here for |
|---|---|---|
| Folder kinds | `folders.kind` (Room version 22), `"health"` for Your health; iPhone `Folder.kindName` | `"trip"`. No new column |
| Starting a folder | Three steps: the line, where to look (each mailbox off until turned on, [Reading mail for a folder](mail-reading.md)), how far back (`FolderSpan`). Your health and Your shopping are rows under the examples | Step 1 gets **A trip**. Step 3 is not shown for a trip: the frame sets the window |
| The day view | `FolderTrip.of`, `Stop`, `TripDay`, `Moment`, `next`, `current`, `over`, `tight` from `plan` entries (`Leg`) | The day plan, unchanged, fed with the frame's days |
| Bookings | `Bookings` reads schema.org reservations without a model, `PlanCheck` holds a booking read from words against the mail. `Leg.CAR` keeps `pickupTime`, `dropoffTime`, `pickupLocation`, `dropoffLocation` | The days and the place, read by code |
| Travellers | `Leg.people`, a `Rider` with a name and a seat | Who travels, never asked |
| Reminders | `FolderRemind`: a moved or cancelled booking when read. `Ahead`: the evening before and the time to go | Kept. The frame adds two notices for the trip, see [Reminders](#reminders) |
| Trip expenses | `FolderExpenses`, receipt offers from the trip days (`receiptWindow`) | The window of receipts is the frame's days |
| Home town | Designed in [Plan the trip](plan-the-trip.md#when-plan-the-trip-shows), not built: one place in Settings | Is the trip away from home, and the way there |
| Generated folders | Designed on its own branch, not landed: a `kind` on `folder` `start` from `bills`, `health`, `shopping`, `trip`, `general`, and a recipe of fixed blocks per kind | The trip kind is that recipe; see [One system](#one-system-with-generated-folders-and-plan-the-trip) |

## Concepts

| | A. Worked out, never asked | B. A trip folder that sets itself up (recommended) | C. Your trips, one folder |
|---|---|---|---|
| What it is | No kind. Any folder gets a frame by itself from its line and its bookings. A line on top shows it with **Not right?** | Kind `trip`. Found from the line or the bookings, or tapped. The frame is filled from the title, mails and calendar; one card asks only what is still missing, after the first look | One folder for all travel, like Your shopping. Every booking mail goes in; code splits them into trips by dates and places |
| How it is chosen | Never chosen | By itself from the line or two bookings; **A trip** on step 1 when the person wants to say so | A tap, once |
| What is asked | Nothing. A missing place or day stays missing | Where, only when the line names no place, before the search. When, only when no title, booking or calendar event gives it, after the search | Which mailboxes, once |
| Mail window and words | From the line and bookings, when they say enough; else as today | From the frame, see [The mail search](#the-mail-search) | All booking mails of the last 12 months and ahead |
| Days with nothing booked | Not shown | Shown as free days inside the frame | Not shown |
| Fails when | The line is "Trip" and the first mail is a newsletter: the folder never learns where or when | The person types nothing usable and skips the question: it works as A | Two trips overlap, a business trip and a holiday, or a booking is for someone else: the split is a guess. Reads far more mail than the person meant |
| Levers | None | One question at most, often none | None, but one big switch |
| Cost | A frame and its rules | A and a kind, a step 1 row, one card | A and a new place to learn, a split engine, a move between trips |

**Why B.** It is the only one that fixes what the owner saw without guessing. A asks nothing, so a folder with a poor line stays blind, which is today's failure. C reads every booking in every mailbox, a much larger yes than "my Selvhaven trip", and splitting trips by dates is the kind of guess the folders avoid elsewhere. B asks nothing either when the line or the mails say enough, and asks one short question when they do not, at the moment the answer is needed. It keeps one folder per matter, which is what [Plan the trip](plan-the-trip.md) makes and what Library shows.

## How a folder becomes a trip

The first row that fits decides. The person is never asked "Is this a trip?".

| Order | When | Result |
|---|---|---|
| 1 | The person tapped **A trip** on step 1, or the folder came from **Keep this plan** of Plan the trip | Kind `trip` |
| 2 | The line names a place and a time, read as in [The line](#what-the-line-gives), and the decision model says it is about travel, with 0.6 or more | Kind `trip` |
| 3 | The folder holds two bookings that hold, with a day and a place: today's rule of `FolderTrip.of`. An appointment that the person wrote in is none of them, unless a journey, a stay, a car or something over several days is there too. **This is a trip** in the menu makes one of them | Kind `trip` from that reading on. Folders that show a trip today become trip folders at the update, with no question |
| 4 | None of these | A general folder, as today |

The menu of a trip folder has **Not a trip**. It sets the kind back to general, keeps the day view if two bookings make one, and is never undone by a later reading. A folder can also become a trip from the menu, **This is a trip**, which shows the setup card.

Without a decision model, row 2 needs both a place and a month or day in the line. Without any model, rows 1 and 3 still work.

## Setup

### What the line gives

"Selvhaven Trip December 2026" holds the place and the month. Code and the model each read what they can check.

| Field | Read by | Checked by |
|---|---|---|
| Month, days, year | Code: `FolderDates` knows months and days in 13 languages; "December 2026", "23 to 30 Dec". A word such as "Christmas" is not read as a date | A day without a year is the next one from today |
| Place | `FolderWork.begin`, which already names the folder and picks its words, returns a `place` as well | It must stand in the line, sign by sign. The phone's geocoder (Android `Geocoder`, iPhone `MKGeocodingRequest`, at most 5 seconds) must find it as a town, region or country. A word that is not found is no place |
| Who | Nothing | Never read from the line |

### The steps

| Step | Shows | Asks | Filled in without asking |
|---|---|---|---|
| 1. The line | As today, with **A trip** under the examples beside **Your health** and **Your shopping** | The line | The kind, when it is found from the line |
| 2. Where to look | Each mailbox, off until turned on. The switch **Read your calendar for the trip's days**, off until turned on, with the note "Caboose reads only events inside the trip's days, on this phone.", shown only when a calendar can be read. **Photos and files** | The switches. With one mailbox the button names it: **Look in Posteo**. Otherwise the last button is **Find my bookings**, or **Make the folder** when no mailbox is on. Step 3 shows it only once a place is typed | Nothing is read before a switch is on |
| 2a. Where to? | Only when the line names no place | One field, "Where are you going?", and **Not sure yet** | Proposed: a town from the calendar in the coming 12 months that has an event of more than one day away from home. Only when the calendar is on |
| The look | The folder opens at once and reads, as for any folder | | The window and the words, see [The mail search](#the-mail-search) |
| 3. Your trip | A card on top of the page after the first look, only when a part is still open | Only the open parts: **When?** with a day range picker and **Not sure yet** | Each part shows its source, see below |

There is no **How far back** step for a trip. The trip sets the window, and a person cannot know how far back a booking lies.

### Each part of the frame

| Part | Where it comes from, first that holds | Asked when | Shown as |
|---|---|---|---|
| Stops | See [Stops](#stops): the person's word, the line, the bookings, a calendar event. A flight home after a stay adds none, also when the way out is in no mail | No source at all, as step 2a | "Selvhaven" and, with more, "Selvhaven, Kornmark, Tindvik" |
| First and last day | The person's word; the bookings' span: the first way out or pick up or check in, the last way back or return or check out; a calendar event of several days at the place; the month in the line | After the look, when only a month or nothing is known | "Wed 23 to Wed 30 Dec" or, from the line alone, "December 2026" |
| Who | The bookings' travellers, each once: "MUELLER/ANNA MRS" and "Anna Müller" are one, and two of one surname stay two (`Riders`) | Never | "You and Mia", from the flight. A booking with no name says nothing |
| From | Home town, see [Plan the trip](plan-the-trip.md#when-plan-the-trip-shows) | Never at setup. Plan the trip asks it once when it needs it | Not on the page. It decides the way there and the free nights |
| Mailboxes | The switches of step 2 | Step 2 | The status line of [Reading mail for a folder](mail-reading.md) |

Each part shows where it came from in one small line: "From the rental's mail of 2 Dec", "From your calendar", "From the folder name", "You set this". A tap on the frame opens **Change the trip** with the stops, the days and who, as an entry's edit sheet does. Each day there is a button that says it ("Arrive Wed 23 Dec", or "Set arrival" while it is not set). A new stop's last day starts at its first, and **Add** refuses a stop that leaves before it arrives, with a plain sentence. The same goes for the days of the trip: a last day before the first is not taken, and the sentence stands at the field. Where an older save or a backup has one, the trip is its first day alone. **Remove** asks first. What the person sets stays; later mail can only add to it, as for [any entry](../architecture/folders.md#what-the-person-says).

**Not sure yet** keeps the folder working: it searches with the place only, from 12 months back to today, and the card comes back once when a booking or a calendar event gives the days, with the days filled in: "Your rental gives Wed 23 to Wed 30 Dec." **Keep these** or **Change**.

### Stops

A trip is an ordered list of stops. A trip to one town has one stop. The owner asked how a trip with several works; this is the rule for all of them.

**What a stop is.** A town where the person spends at least one night, or one that the person or the line names. It has a place (the name as written, and where the geocoder put it), a first day, a last day, its source and its bookings. A change of train or plane in a town is no stop: it has no night there. A town visited twice with another between, Selvhaven, Kornmark, Selvhaven, is two stops.

| Where a stop comes from | Rule | Line on the page |
|---|---|---|
| The line | "Selvhaven, Kornmark and Tindvik in December": each place that the line names and the geocoder finds, in the order written, without days until something gives them | "From the folder name" |
| A stay | Its town, its nights from check-in to check-out | "Kornmark added, from Pension Lind's mail", with **Undo** |
| A rental car | The pick-up town, when no stay there gives a stop already | "From the rental's mail" |
| A way that ends a day | The arrival town of a flight, train, bus or boat that arrives after 18:00 or after which nothing leaves that day, when no stay says otherwise | "From the train's mail" |
| A calendar event | An event of a whole day or more at a town inside the frame, only with the calendar turned on | "From your calendar" |
| The person | **Add a stop** in **Change the trip**: a town and its nights | "You set this" |

**One place in a row.** Two stops in a row with the same place are one in the title and in the line of today, also when the person set both: "Kornmark, Olsund". Kornmark, Olsund, Kornmark stays three. **Change the trip** still lists each with its days.

**Order and days.** Stops are put in order by their first day, and the days of the stop come from its bookings: the first night to the morning it is left. A stop from the line without days takes its place in the order written until a booking gives it days. Two stops never share a night; when bookings say so, both stay and the day shows **Compare**: "Two stays on Sat 26 Dec: Hotel Brygga and Pension Lind."

**Legs between stops.** A way (flight, train, bus, boat) that leaves near one stop and arrives near the next is the leg of that hop, shown on its day between the two stops. A rental car whose days cover the hop day counts as the way for that hop: the person drives. "Near" is 30 km in a straight line, computed in the app, or the same town name.

**Gaps.** The app names what is missing, never what to book.

| Gap | Shown when | Words | Button |
|---|---|---|---|
| A night without a stay | A night inside a stop with no stay booking, the stop being 50 km or more from home (or home not known) | "No stay booked for Sun 27 Dec in Kornmark" | **I have a place**, which hides it for that night |
| A hop without a way | Two stops 50 km or more apart with no leg and no rental on the hop day | "No way from Kornmark to Tindvik yet, Mon 28 Dec" | **Plan the way there**, the [Plan the trip](plan-the-trip.md#the-sheet) sheet with From set to Kornmark, Where to Tindvik, When to that day |
| The way out or back | As for the first and last hop, from and to home | "No way there in the folder yet" | **Plan the way there** |

Each gap is said once in **Not booked yet** before the trip, and on its day during the trip. A gap the person hid stays hidden.

**Cancelled and booked again.** A cancelled booking stays under its stop, struck through. A new booking in the same town whose nights touch or overlap those of the cancelled one belongs to the same stop: the stop keeps its place in the list and its line, and the new booking stands above the struck one. A stop whose bookings are all cancelled, and which the line or the person did not name, shows "All bookings here are cancelled" and names no gaps; it goes from the list 7 days later unless a new booking comes. A stop the person or the line named stays.

**The frame line.** One stop: "Selvhaven, Wed 23 to Wed 30 Dec". Several: "Selvhaven, Kornmark, Tindvik" and the days under it. At the largest text each stop goes on its own line.

## How the frame shapes the folder

### The mail search

| | Rule |
|---|---|
| From | 12 months before the first day: a booking is seldom made earlier. With only a month known, 12 months before its first day |
| Until | 30 days after the last day: invoices of the rental, refunds and receipts. Open while the folder is open |
| Words | Every stop as written and as the bookings name it (the airport code, the station, the hotel's town), each booking number found, and the senders of the bookings, as `FolderWork.look` does for any folder. No list of travel words |
| Outside | A mail about the place with a booking whose days lie wholly outside the frame and 3 days around it goes to **Not sure about**: "Another trip to Selvhaven, 4 to 8 May?" with **Start a folder for it** |
| Receipts | `receiptWindow` is the frame's days and the day after, not only the days of bookings |
| Calendar | Read once at the look, and when the page opens. Only events inside the frame, at a place of the frame or with one in the title. Nothing of the calendar becomes an entry by itself: an event shows on its day as "In your calendar", like a plan of the person |

The window and words follow the frame: when the frame changes, the next look searches the new span once.

### The day plan

The day view is `FolderTrip` as built. The frame adds:

| Addition | Rule |
|---|---|
| Every day of the frame | Days with nothing booked show as "Nothing planned" with **Add**. Before the first booking and after the last, still inside the frame |
| Days by stop | A heading for each stop with its days: "Selvhaven, Wed 23 to Sat 26 Dec". The days of the stop under it. A hop day shows its leg as the first row under the next stop, "Train Selvhaven to Kornmark 11:04" |
| One booking is enough | A trip folder draws its days from one booking (`FolderTrip.of` with `least = 1`). A rental is two rows already |
| Gaps | Nights without a stay and hops without a way, as in [Stops](#stops). The way there counts only when home town is known and 50 km or more from the first stop |

### Reminders

The rules of `FolderRemind` stay: one notice a day, quiet hours, the public version. The frame adds these. The evening before a booking and the time to go have [two notices of their own](on-the-ball.md#two-notices), which also name the way home.

| When | Notice |
|---|---|
| 09:00, 7 days before the first day, only when something is open | "Selvhaven trip in a week. Still open: pay the rest of the flat, by Mon 21 Dec." An open step, a promise of the others, a missing way there No notice when nothing is open |
| 09:00 the day after the last day, only when receipts wait | "3 receipts from your Selvhaven trip to look at" |

The public version on a locked phone names no place.

### What shows first

The next booking card comes first, above the ticket code, the trip box and the terms. It takes the next moment of the trip and adds the booking number, opening hours, what to bring, the deposit, **Call** and **Directions**. See [On the ball](on-the-ball.md).

| Phase | When | On top, in order |
|---|---|---|
| Before | Until the day before the first day | The frame line with "Starts in 4 days"; **Your turn** when a step is open; **Next** (the first booking); **Not booked yet** (way there, nights); the days, folded after the first two |
| During | From the first day to the last, at the place's date | "Day 5 of 8, Sun 27 Dec" and the stop of today, or "Kornmark to Tindvik today" on a hop day; a gap of today first; **Next** with its address and **Map**; today's rows with their tickets; **Add an expense**; tomorrow folded; the days before folded |
| After | From the day after the last day | **Expenses** with the receipts to look at and the total; a refund still promised; then the days, all folded |

### How it ends

| Case | What happens |
|---|---|
| The trip is over and nothing is open | 14 days after the last day the folder closes by itself, with one line in Library: "Closed after the trip". **Open again** is in its menu. A closed folder stays readable, is not searched and has no reminders (decided 20 Dec 2026; other folders keep today's rule and never close by themselves) |
| A refund or a promise is still open | It stays open until it is answered, or until 30 days after its day, then closes as above |
| Receipts wait | It stays open until they are added or set aside |
| The person taps **Close folder** | As today, from the day after the last day |

## One system, with generated folders and Plan the trip

```mermaid
flowchart LR
    L[Line, tap or two bookings] --> K[kind trip]
    P[Plan the trip: Keep this plan] --> K
    K --> F[Trip frame: places, days, who]
    T[Title] --> F
    B[Bookings in mail] --> F
    C[Calendar, after its yes] --> F
    F --> W[Mail window and words]
    F --> D[Day plan, reminders, what shows first]
    D -->|No way there| P
```

| With | How it fits |
|---|---|
| Generated folders, a design not yet landed (`generated-folders.md` beside Your bills) | Built now as a kind with its page in code. Its section **Trip recipe requirements** lists what a later `trip` recipe must draw: the frame line, stops, legs, gaps, the reminders per travel day and the close after 14 days, with the new blocks `frame` and `stops`. The frame is data of the kind, as medicines are of health; a recipe never holds it. `kind` on `folder` `start` already lists `trip` there, so a chat that says "keep track of my Selvhaven trip" starts the same kind |
| [Plan the trip](plan-the-trip.md) | **Keep this plan** makes a folder of kind `trip` with its frame filled from the sheet: When and Where, and From as home. Its plan of links, "Not booked", is a part of this folder. The other way round, **Plan the way there** on a trip folder opens the same sheet. One sheet, one frame, one folder |
| The found trip of today | A general folder with two bookings still shows the day view, as today; rule 3 above makes it a trip folder, so there is no second kind of trip page |
| Your health, Your shopping | The same column and step 1 rows. A trip is many folders, so its row never reads **Open ...** |

## When things change

| Change | What happens |
|---|---|
| A booking moves inside the frame | As today: the old time struck through, the notice of a moved booking |
| A booking moves outside the frame | The frame follows when its days came from bookings: "The trip now ends Fri 1 Jan, from the rental's mail of 20 Dec", with **Undo**. When the person set the days, the frame stays and the card asks once: "The rental now ends Fri 1 Jan, after your trip. Make the trip end then?" **Yes** or **No** |
| The whole trip moves | All bookings move together: the frame follows, the next look searches the new span. The name the person gave is never changed, also when it names the old month |
| A new stop | A stay or rental in another town adds a stop by itself, as in [Stops](#stops), with **Undo**. The search words take it at the next look |
| A booking is cancelled | It stays, struck and marked cancelled, as today. A rebooking in the same town stays the same stop, see [Stops](#stops). When it gave the frame its first or last day, the frame shrinks to the rest. When all are cancelled: "All bookings of this trip are cancelled" with **Close folder**, and a refund the mail names keeps it open |
| Only its ticket is cancelled | The train goes with it: no Next card, notice, Timetable row, widget or time to go names it. Only when that is sure: a mail that names a train or a day means that one, a train that came with that mail or after it stays, and where it is open which of several is meant, all stay (`TicketCancel.lost`, cases in `ticket-next.json`) |
| A forwarded booking | `Fwd:` from the person's own address counts as the person's mail: in, when it holds a booking number of the trip or a place and a day inside the frame. A forward from someone else is a new sender, so **Not sure about**, as for any folder. The booking is read from the forwarded part; schema.org data is often lost in a forward, so `PlanCheck` on the words decides |
| A relayed booking | A travel agency, an employer's travel desk or a trip planning service: its own sender, its own booking number. It is a new sender, so the first one waits in **Not sure about** with "Booked through Travelhaus?" and **It belongs**; later mails of that sender are in |
| A booking for someone else | Travellers who do not include the person show "For Mia" on the row. Nothing is hidden |
| A booking of another trip to the same place | Outside the frame: **Not sure about** with **Start a folder for it** |

## Consent

| Action | Asks |
|---|---|
| Reading a mailbox for the folder | Each mailbox is off until turned on on step 2, as for every folder ([Reading mail for a folder](mail-reading.md)) |
| Reading the calendar for the frame | the calendar switch on step 2, off until turned on. On the phone the system permission comes on that tap, the first time |
| The kind, the frame, a new stop, the frame following a booking | No: changes to Caboose's own page, each with a receipt and **Undo** |
| Calendar holds, **Add the trip to your calendar** | The calendar's own ask, as today |
| Plan the way there | As in [Plan the trip](plan-the-trip.md#the-answer-to-the-owner): searching asks nothing, holds and sending ask |

The decision model gets the line only. The geocoder gets the place word only. The search services get nothing from this design.

## Screen reader, largest text, light and dark

- The frame line reads as one: "Trip to Selvhaven, Wednesday 23 to Wednesday 30 December, starts in 4 days. From the rental's mail of 2 December. Change the trip, button."
- The setup card is one heading per open part, then its field. A part that is filled reads its value and its source.
- At the largest text the frame line wraps to as many lines as it needs, the day range shows as two lines (from, to), the setup buttons stack, and every button is 48 dp or 44 pt or more. Nothing is cut.
- Solid surfaces, theme colours only. A free day and a missing night use words and a lamp, never colour alone.

## A rental car

The owner, 21 December 2026, on a real phone: a rental's mail named the company and the town, and the trip showed "Pick up: Car from Brightwater", "From Kestrel Infos's mail" and only **Open the mail**. Caboose should know the company, take the branch from the mail, look it up when the mail has none, and give directions to the branch, never to the town. Redrawn here with invented data.

| Part | Rule |
|---|---|
| Reading | A rental is a `plan` of type `car`. The reading model gives the company in `at`, the pick-up branch in `from` with `address` and `hours` (its opening hours), the return branch in `to` with `to_address`, the pick-up and return times and the booking number. Each is kept only when it stands in the mail, as for every booking. No word list reads the mail |
| What to bring | Read by the [terms reader](terms.md) as `bring` and shown once, in the terms card, not on the booking |
| Words | The row and **Next** say "Pick up the car at Kestrel Cars, 4 Harbour Road, 10:00" and "Return the car to Kestrel Cars, 4 Harbour Road by 18:00": the company and the street of the branch, else the branch's name or town as the mail gives it. Under it "Opening hours: Mon-Sat 08:00-18:00" when known. A return branch of its own is named on the return |
| Whose mail | "From Kestrel Cars' mail of 21 December": the company the booking names, not the team name that signs the mail |
| Actions | **Open the mail** on the left and **Directions** on the right, the main one on **Next**. **Directions** opens the map app with the way to the branch's address, or to the place the lookup found for it. With no address it is not shown: never directions to a town. **Call** joins them on the day of the pick-up or the return when the mail gives a phone; before that the phone is in **Numbers**. **Edit** comes last in the row of a day |
| The lookup | When a rental names its company and town but no branch address, and the server's chats can search the web, the app looks once per booking, in code (`RentalBranch`), with no model loop: it searches "company town country", the country from the phone's place lookup; reads at most two hits on the company's own site, told by the domain of its mail; asks the model to copy the branch's name, address and hours from that page; keeps the address only when the page gives it word for word and names the town; resolves it with the phone's place lookup. Else it takes a listing of the phone's map whose name holds the company's. Else nothing, and it does not look again for that booking. A later mail with an address takes its place |
| Marked as found | A found address always carries "Address found on kestrelcars.example on 21 December, not in the mail. Check before you go." or "found on the map". It is never shown as if the mail said it |
| Terms card | Named for the kind: "What your ticket allows" for a flight, train, bus, boat or event, "What to bring and the rules" for a rental, "What your booking allows" for a stay, "What this commits you to" elsewhere |
| The end told apart | A reminder or a contract that only says when the car goes back is read as a car that starts then. `RentalEnd` joins it with the rental that ends on that day at that place when another mail gives it the same booking number, and the return takes the time from whichever mail has it. It is worked out from the entries each time, so an older folder with both is put right with no new reading. Another booking number, company or place is another rental. Without the number, in one mail that lists both, or with a doubt it is not sure, since a real second car can start there then: the page says no "Pick up" and asks "Is this the return of your car?" with **It is the return** and **Another car**, both with **Undo** |
| Its notices | A return that a sure mail tells has its notices also when the rental is in doubt and while the question is open, see [On the ball](on-the-ball.md#the-return-of-a-rental) |
| No timetable words | "An" and "ab" beside a time tell departure from arrival only for a way. A rental has them beside any time ("Abholung an der Station um 10:00"), so there they put nothing in doubt |
| Shared cases | `rental-end.json`: the end in a second mail or paper, two real rentals that stay two, the question and its answers. `rental.json`: a branch in the mail, a return branch of its own, the town only, the town with a found branch; the lookup on the company's own page, a made-up address with a map listing, and nothing that holds; owned domains; the terms titles |

## What does not agree

A booking that does not agree with its paper says what differs. `BookingCompare`, pure, on both phones, holds the booking against its mail again and gives the words and the choices.

| Part | Rule |
|---|---|
| The words | "Compare the time", then "Caboose read: 08:05" and "Mail from Nordbahn, 4 Feb: 08:20". The mail's value stands as the mail writes it, such as "09/02/2027". A value that the mail does not have is "not there". A time that the check took out is "no sure time" |
| The choices | **Keep 08:05** and **Use 08:20**, up to three values of the mail, or **Leave it out** for what is not there. Each has **Undo**. When several things differ, one tap keeps all or takes all. A day that stands nowhere in the mail is a guess, so it cannot be kept. With nothing to use there is **Edit** |
| Where | The next booking card, the days of the trip and the sheet of a return have the choices. "After that", a return in the list and the full screen of a ticket have one line, "Compare the time: 08:05 or 08:20?". A closed folder has no choices |
| A seat | A later mail with a seat for nobody in particular shows both seats and no choice, since nobody can say whose it is |
| Two mails that disagree | The next booking card compares two times or two addresses of one booking, see [One question](on-the-ball.md#one-question) |
| Shared cases | `booking-compare.json`, and `day` in `boarding-passes.json` for a ticket |

## Trains of one line

Trains of a line have one number, "RE 5", on the way out, on the way back and after a change. Two trains of which one begins where the other ends are never one booking (`Leg.rank`, `Leg.once`), so the way out does not vanish behind the way back. Shared cases are in `trip-ways.json`.

## Boarding passes and travel tickets

A traveller who adds a boarding pass or ticket to a trip folder needs the code fast on travel day, without opening a file list or zooming a PDF.

| Part | Rule |
|---|---|
| Detection on the phone | When a PDF, image or `.pkpass` sits in a trip folder, Caboose finds any QR, Aztec or PDF417 code on the phone with no model call. **iPhone** uses Vision `VNDetectBarcodesRequest` revision 2 on the CPU compute device (`[.qr, .aztec, .pdf417]`): one production path on both device and simulator, with no simulator-only fallback (newer revisions fail with Vision Code=9 on simulator GPU and return no results on simulator CPU). **Android** uses ZXing `core` already bundled in the app: it runs offline without Google Play services, works on the sideload `full` flavor, adds zero library bytes to the APK, and runs directly in JVM unit tests |
| Original crop first | Caboose keeps a lossless PNG crop from the original page (2400 px long edge for PDFs, upright up to 2400 px for photos) plus the decoded value, format and the reader's raw payload bytes in an on-device cache cleared with `FolderFiles.tidy`. Old cached manifests without raw bytes are rebuilt. The original file stays in folder storage so crops rebuild offline. The original crop is shown by default; only when the crop is too blurry or too small and the reader gave raw bytes is it redrawn sharply from those bytes, and only when the same reader reads the redrawn picture back with exactly the same bytes, with the note "Redrawn from the code because the original was blurry." Codes with FNC1, ECI, QR Kanji mode, structured append (QR or Aztec) or another marker the byte parser does not reproduce give no raw bytes and are not redrawn. PDF417 is never redrawn and always shows the cut-out. Otherwise the original cut-out is shown, also when it is blurry, with **Open paper** beside it when the redraw did not happen. A `.pkpass` renders from `Pass.code()`, encoded with the pass's `messageEncoding` (ISO-8859-1 when it names none), falling back to ISO-8859-1 then UTF-8 when it cannot hold a character |
| Facts from the model, never a word list | Detection is image processing only. Which person, leg, departure time, gate/platform and seat a code belongs to come strictly from the model-read `Leg` entries linked to that paper (`FolderTrip`), never from a word list. Papers in **Not sure about** or taken out are excluded; known payment QR codes (`BCD\n`, `SPC\n`, `upi://`), stay/car/table/bill papers and cancelled legs are excluded. An unlinked paper added by hand with a non-payment code shows as "Ticket" (or "Boarding pass" for a `boardingPass` `.pkpass`) with no guessed details until the model reads it. Duplicate `(format, value)` codes across pages of one paper show once |
| The code of a flight | A boarding pass has flight, day, airports, seat and name in its code, in one form for all airlines (IATA Resolution 792). `BoardingCode` reads it on the phone and it counts more than the words of the pass, which a picture or a model can get wrong. The code has no time and no year. The year comes from the day the pass was made, which most codes have, else from the date with a year on the paper. Without either it is the last such day up to 60 days after the paper came, so an old pass in a folder is no coming flight. When the person writes the missing departure (`PlanTime`), boarding, the gate and the landing stay. With another time or day they go, unless the paper has them for that day, and after **No time** the boarding on the paper stands again. What the person wrote or confirmed stays. A pass that prints only when boarding begins has "Boarding 11:00" on the card, and **Leave by** and the notice count from that and say so, until a mail of the folder gives the departure. The times come from the words. Labels in one row over the values in the next are read by their columns, and boarding is read there when the model does not give it (`PassRows`). A time, gate or terminal of a doubtful reading that the pass does not explain stays and asks, and a seat that differs from the words is said, also on the card of the boarding. Where a column can be empty, a time has only half a clock ("2:10P"), or boarding would not be in the three hours before the departure, the row gives nothing. In a folder that is no trip only a paper with a flight is looked at for a code. The text of the code is kept with the paper on the phone and goes to no model and no log |
| What a ticket covers | One code keeps every train of its paper that it covers, in time order. `TicketMatch`, the one place on each phone that decides what a code is for, asks only what the paper of the code says itself: its trains and people, in its order and with its times. Several codes are a code each for the trains or for the persons only when every train and person of the paper is known and just one of the two has as many as there are codes. When the paper also gave a booking for a room, a car, a table or an event, one of its codes may be for that, so then several codes name nothing, and a single code keeps its trains. A train that only the mail of the paper gave, and whose day and time are not found in the words of the paper, may be missing from it, so then it is not clear. A paper that gave a booking for a room, a car, a table or an event, and no train, is no ticket: its code is not shown as the ticket for the train of its mail, unless the day and the time of that train stand in its words. When such a booking stands in the mail or in another file of it, a paper without a train of its own names one only when the day and the time of that train stand in its words. Nothing says how two codes go when a train was read once for each person. A code that is not clear names no train and nobody, and says "Compare: this code may be for something else." Only after that come the later facts: a moved train shows its new time and says Compare, a doubtful one says Compare, and the code of a train that was cancelled or taken out is left out. The newest seat of the same person counts; a new seat that names nobody says Compare. A train that the paper does not cover is on the ticket only as a sentence, "This ticket does not cover the 18:09 train to Tindvik. You need another one." A ticket is over two hours after its last covered train arrives, by the clock of that place, or without an arrival time at the end of that day |
| Name and people | "Way out, today", "Way back, Sun 14 Feb": the direction is what the terms of the ticket read, and without one there is only the day. One code for both ways has the direction only while its first train is the next one, also when both are on one day. A train on the day of the name has only its time below. Then "Mara Beispiel, 2 people, coach 23, seats 51 and 53", only what the booking has. Two papers for one train name the people that each says itself; one that says nobody has no name |
| A link is no ticket | On a paper with more than one code, a web address (http, https) gets no ticket and takes no part in matching codes to persons and trains. The full screen says "This paper also has a web link code.", above **Open paper**. When the link is the only code, it is the ticket |
| Which ticket belongs to a booking | `TicketDesk`, pure, on both phones, takes the bookings and the codes of a folder and no page. The next booking card shows the code of a covered journey itself, on white, with **Show ticket**, for a flight **Show boarding pass** ([On the ball](on-the-ball.md)). Each ticket stands in one place: the card below leaves out what the next card shows. A paper whose codes are not read yet, that gave none, or whose file is gone keeps the button that opens the paper. After a mail with a new time the old code says what differs, "Compare the time: 09:45 or 09:30?", also when it names no train, and a new ticket goes before it. On the next booking card both values stand with their source, and a tap keeps one, see [What does not agree](#what-does-not-agree). A booking that the person confirmed or wrote is not compared with its ticket again. A code that names no train, while nothing changed after its paper, has "Compare: this code may be for something else." On the next booking card these sentences are only about the train of the card |
| In the time to go | **Show ticket** takes the place of **Directions** when `TicketKept` finds the code of the journey among what a scan kept and the paper's file is there. It never scans, so that the notice does not wait. On iPhone the notices are planned again when the page is the first to read a code. The train of a ticket that a mail cancelled has no such notice. The button asks for the unlock, and its link holds the folder and the id of the ticket, which says nothing of the code. A locked phone says only what and when |
| Card and full-screen view | From the day before the first travel day until the last travel day ends, and until the last ticket is over, a card sits at the top of the trip page with the tickets that the next booking card does not show: "Boarding pass" (flight or `boardingPass` `.pkpass`) or "Ticket" (train, bus, boat or unlinked), the code first and large on white (full width minus a quiet margin), then its name, its trains and its people. At the largest text the words wrap below without pushing the code off the first screen. Several passes (two people, two legs) are swipeable in time order, opening on the first one that is not over by time. The arrows carry no "1 of 2"; a screen reader hears "Pass 1 of 2". What is in a code is never read out. The full screen holds on to the ticket and not to its place, so a new mail or midnight never turns it to another code, and it closes when the ticket is gone or the folder is locked. Under the words it has **Also have ready**: what the terms of this ticket ask one to bring, and the order number. Tapping the code or **Show full screen** opens a full-screen code view on pure white in both light and dark mode, also with the code first and large, with screen brightness at maximum and the screen kept awake while open (both restored when closed or backgrounded), working offline and staying open across rotation |
| Add to Wallet | Offered only where it is real. **iPhone** shows **Add to Wallet** only when the paper is a valid `.pkpass` and `PKAddPassesViewController.canAddPasses()` is true, opening Apple Wallet's add sheet. **Android** omits **Add to Wallet** because Google Wallet's Save API requires a server-signed issuer JWT (Caboose has no server component) and Google Wallet does not accept `.pkpass` or PDF boarding passes through an Android intent. Both phones offer **Open paper** in the full-screen view, and on the card beside a blurry cut-out that could not be redrawn |

## Slices

Each slice is whole on its own: its shared cases first, seen failing, then the code on both phones, its screens in light, dark and the largest text, and its docs. One worker per phone, from `origin/main`, in this order. The database takes the next free version number at the time of the build.

### Slice 1: the frame and stops

**What the person gets.** A folder with bookings knows its stops and days by itself, shows the frame line with its sources, and **Change the trip** changes them.

| Part | Rule |
|---|---|
| Code | `TripFrame.of(stated, bookings, line, calendar)`, pure, on both phones: stops, their days, who, the first and last day, each with its source. Android `folders/TripFrame.kt`, iPhone `Folders/TripFrame.swift` |
| Data | What the person set, and the stops from the line, are stored; the rest is worked out each time, as `FolderTrip` is. Android `folders.trip` TEXT NOT NULL DEFAULT '' (JSON: `stops` with `place`, `from`, `to`, `source`, `hidden` gaps), with a migration. iPhone `Folder.tripData: Data?`, lightweight. In the locked backup on both |
| Page | The frame line on top of any folder with a trip; **Change the trip** with **Add a stop**, days and who; receipts with **Undo** and the stop's name ("Undo Kornmark") |
| Shared cases | `trips.json`, new `frames`: one rental; a stay and a flight; three stops from stays; a line with three towns and no days; a town twice; a change of train with no night; two stays on one night; a rebooked stop; all of a stop cancelled; the person's days against a later booking |
| Seen failing | `frames` before `TripFrame` exists |

### Slice 2: the kind

**What the person gets.** A trip folder: found from the line or two bookings, or tapped, with its days from one booking.

| Part | Rule |
|---|---|
| Kind | `kind = "trip"` in the existing column; rules 1 to 3 of [How a folder becomes a trip](#how-a-folder-becomes-a-trip); **Not a trip** and **This is a trip** in the menu |
| Line | `FolderWork.begin` returns `place`; code checks it stands in the line; the geocoder checks it is a place. The decision model question for travel, 0.6 |
| Day view | `FolderTrip.of` with `least = 1` for a trip folder |
| Update | Folders that show a trip today get the kind at the first start after the update |
| Shared cases | `trips.json`, `kinds`: the owner's line, "Trip", a line with a town and no date, a repair with two bookings in it, **Not a trip** against a later reading |
| UI test | Both phones: step 1 shows **A trip to Selvhaven** for the owner's line |

### Slice 3: setup

**What the person gets.** Two steps and at most one question.

| Part | Rule |
|---|---|
| Steps | Step 1 with **A trip**; step 2 with the calendar switch off until turned on (the system permission on that tap); step 2a only without a place; no **How far back** |
| The card | After the first look, only for open parts, with **Not sure yet** and the card's one return |
| Calendar | Read only inside the frame and only with the switch on |
| UI test | Both phones: the owner's line, step 2, gather against a stand-in mail server, no card; "Trip", step 2a, the card asks When |

### Slice 4: the search

**What the person gets.** Mail found around the trip, for every stop.

| Part | Rule |
|---|---|
| Window | 12 months before the first day to 30 days after the last; a changed frame searches the new span once |
| Words | Every stop and the names the bookings give it, booking numbers, senders |
| Outside | Another trip to the same town goes to **Not sure about** with **Start a folder for it** |
| Receipts | `receiptWindow` from the frame |
| Shared cases | `trips.json`, `search`: the words and window for the three-stop trip, a booking of May to **Not sure about** |
| UI test | Both phones: a trip folder with a mail of another trip to its town shows **Start a folder for it**, and the tap starts a new trip with that place and those days |

### Slice 5: the page and its reminders

**What the person gets.** Days by stop, legs, gaps, what is first before, during and after, a notice before each travel day, and the close after the trip.

| Part | Rule |
|---|---|
| Page | Days by stop, free days, legs on hop days, gaps with **I have a place** and **Plan the way there** (the button shows from slice 6; before it, the gap has no button) |
| Phases | Before, during, after as in [What shows first](#what-shows-first) |
| Reminders | In `FolderRemind` on both phones: the notice before each travel day, the week before when something is open, the receipts after; iPhone plans them ahead with `FolderRemind.ahead` |
| Close | 14 days after the last day with nothing open; "Closed after the trip" in Library; **Open again** |
| Shared cases | `trips.json`, `gaps`, `phases`, `closes`; `folders.json`, `reminders` and `ahead` for the three-stop trip |
| UI test | Both phones: the seeded three-stop trip before and on a hop day, at the largest text |

Built as `TripPlan` and `TripClose` on both phones. The app reads no distances yet: two stops with other names are far apart, and a way is near a stop when it names that town. With no home town set, the way out and back is not asked about, and every night without a stay is named. Night gaps are said once each; a closed-after-the-trip folder carries `TripData.closed`, so **Open again** is for good.

### Slice 6: Plan the trip

**What the person gets.** A gap's **Plan the way there** opens the sheet for that hop; **Keep this plan** makes a trip folder.

| Part | Rule |
|---|---|
| Needs | Slices 2 and 3 of [Plan the trip](plan-the-trip.md#build) (home town, `TripRules`, the sheet) |
| From a gap | The sheet with From, Where and When of the hop |
| From a step | **Keep this plan** makes a folder of kind `trip` with one stop and its days |

## Open for the owner

None that blocks the build.
