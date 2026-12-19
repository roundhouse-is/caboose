---
type: Design
title: A trip folder
description: Whether a trip is a folder kind of its own, like Your health and Your shopping, and how it sets itself up. The kind found from the line, the bookings or a tap; where and when worked out from the title, the booking mails and the calendar, and asked only when none of them says; the mail window and search words, the day plan, reminders, what shows first before, during and after, how it closes; how it fits generated folders and Plan the trip; moved dates, a second place, a cancelled booking and forwarded bookings. Three concepts, a recommendation and the questions that block.
status: draft
tags: [design, folder, trips, mail, calendar, setup]
---

# A trip folder

The owner, 19 December 2026, after a test on a real phone: should a trip folder be a kind of its own, the way the health and shopping folders are, so that Caboose asks or works out the destination and the dates and sets the folder up properly?

**Verdict.** Yes. A trip becomes a folder kind, `trip`, in the same `kind` column that Your health uses. Unlike health and shopping it is not one folder per person: each trip is its own folder. It is chosen mostly by itself, from the line the person typed or from the first bookings, and by a tap only when nothing says so. The kind gives the folder a **trip frame**: the places, the first and last day, and who travels. The frame is worked out from the title, the booking mails and the calendar, and Caboose asks only for what none of them says, after it has looked. The frame sets the mail window and the search words, the day plan, the reminders and what the page shows first. Nothing of it is built.

Every person, town, firm, number and date on this page and in the mock is invented. The mock is a single page with the three concepts, light and dark and the largest text. It is kept with the review, not in the tree, until the owner has read it.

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
| Reminders | `FolderRemind`: a booking at 18:00 the day before, a moved or cancelled booking when read | Kept. The frame adds one notice for the trip, see [Reminders](#reminders) |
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
| 3 | The folder holds two bookings that hold, with a day and a place: today's rule of `FolderTrip.of` | Kind `trip` from that reading on. Folders that show a trip today become trip folders at the update, with no question |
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
| 2. Where to look | Each mailbox, off until turned on. **Your calendar**, off until turned on, shown only when a calendar can be read. **Photos and files** | The switches. With one mailbox the button names it: **Look in Posteo** | Nothing is read before a switch is on |
| 2a. Where to? | Only when the line names no place | One field, "Where are you going?", and **Not sure yet** | Proposed: a town from the calendar in the coming 12 months that has an event of more than one day away from home. Only when the calendar is on |
| The look | The folder opens at once and reads, as for any folder | | The window and the words, see [The mail search](#the-mail-search) |
| 3. Your trip | A card on top of the page after the first look, only when a part is still open | Only the open parts: **When?** with a day range picker and **Not sure yet** | Each part shows its source, see below |

There is no **How far back** step for a trip. The trip sets the window, and a person cannot know how far back a booking lies.

### Each part of the frame

| Part | Where it comes from, first that holds | Asked when | Shown as |
|---|---|---|---|
| Places | The person's word; bookings: a stay's town, a rental's pick-up place, the arrival of a flight or train that leaves from home; the line; a calendar event | No source at all, as step 2a | "Selvhaven" and, with a second, "Selvhaven, then Kornmark" |
| First and last day | The person's word; the bookings' span: the first way out or pick up or check in, the last way back or return or check out; a calendar event of several days at the place; the month in the line | After the look, when only a month or nothing is known | "Wed 23 to Wed 30 Dec" or, from the line alone, "December 2026" |
| Who | The bookings' travellers, joined by name | Never | "You and Mia", from the flight. A booking with no name says nothing |
| From | Home town, see [Plan the trip](plan-the-trip.md#when-plan-the-trip-shows) | Never at setup. Plan the trip asks it once when it needs it | Not on the page. It decides the way there and the free nights |
| Mailboxes | The switches of step 2 | Step 2 | The status line of [Reading mail for a folder](mail-reading.md) |

Each part shows where it came from in one small line: "From the rental's mail of 2 Dec", "From your calendar", "From the folder name", "You set this". A tap on the frame opens **What is right?** with the three fields, as an entry's edit sheet does. What the person sets stays; later mail can only add to it, as for [any entry](../architecture/folders.md#what-the-person-says).

**Not sure yet** keeps the folder working: it searches with the place only, from 12 months back to today, and the card comes back once when a booking or a calendar event gives the days, with the days filled in: "Your rental gives Wed 23 to Wed 30 Dec." **Keep these** or **Change**.

## How the frame shapes the folder

### The mail search

| | Rule |
|---|---|
| From | 12 months before the first day: a booking is seldom made earlier. With only a month known, 12 months before its first day |
| Until | 30 days after the last day: invoices of the rental, refunds and receipts. Open while the folder is open |
| Words | The places as written and as the bookings name them (the airport code, the station, the hotel's town), each booking number found, and the senders of the bookings, as `FolderWork.look` does for any folder. No list of travel words |
| Outside | A mail about the place with a booking whose days lie wholly outside the frame and 3 days around it goes to **Not sure about**: "Another trip to Selvhaven, 4 to 8 May?" with **Start a folder for it** |
| Receipts | `receiptWindow` is the frame's days and the day after, not only the days of bookings |
| Calendar | Read once at the look, and when the page opens. Only events inside the frame, at a place of the frame or with one in the title. Nothing of the calendar becomes an entry by itself: an event shows on its day as "In your calendar", like a plan of the person |

The window and words follow the frame: when the frame changes, the next look searches the new span once.

### The day plan

The day view is `FolderTrip` as built. The frame adds:

| Addition | Rule |
|---|---|
| Every day of the frame | Days with nothing booked show as "Nothing planned" with **Add**. Before the first booking and after the last, still inside the frame |
| Days by place | A heading for each place the nights are spent: "Selvhaven, 23 to 27 Dec", "Kornmark, 27 to 30 Dec" |
| One booking is enough | A trip folder draws its days from one booking (`FolderTrip.of` with `least = 1`). A rental is two rows already |
| Nights without a stay | Only when home town is known and the place is 50 km or more away: "No stay in the folder for the nights of 27 and 28 Dec", once, with **I have a place** to hide it. A person who stays with friends taps it once |
| The way there | Same condition, and no booking leaves from near home on the first day: "No way there in the folder yet" with **Plan the way there**, which opens the [Plan the trip](plan-the-trip.md#the-sheet) sheet with When and Where filled from the frame |

### Reminders

The rules of `FolderRemind` stay. The frame adds one, and takes one away.

| When | Notice | Instead of |
|---|---|---|
| 18:00 the day before the first day | "Selvhaven trip tomorrow. First: pick up the rental car at 10:00, Selvhaven Airport." | The booking notice of that evening, which would say the same |
| 09:00, 7 days before the first day, only when something is open | "Selvhaven trip in a week. Still open: pay the rest of the flat, by Mon 21 Dec." An open step, a promise of the others, a missing way there | Nothing; no notice when nothing is open |
| 09:00 the day after the last day, only when receipts wait | "3 receipts from your Selvhaven trip to look at" | Nothing |

The public version on a locked phone names no place: "A trip from a folder is tomorrow."

### What shows first

| Phase | When | On top, in order |
|---|---|---|
| Before | Until the day before the first day | The frame line with "in 4 days"; **Your turn** when a step is open; **Next** (the first booking); **Not booked yet** (way there, nights); the days, folded after the first two |
| During | From the first day to the last, at the place's date | "Day 5 of 8, Sun 27 Dec"; **Next** with its address and **Map**; today's rows with their tickets; **Add an expense**; tomorrow folded; the days before folded |
| After | From the day after the last day | **Expenses** with the receipts to look at and the total; a refund still promised; then the days, all folded |

### How it ends

| Case | What happens |
|---|---|
| The trip is over and nothing is open | 14 days after the last day the folder closes by itself, with one line in Library: "Closed after the trip". **Open again** is in its menu. A closed folder stays readable, is not searched and has no reminders (recommended, not yet confirmed; today a folder never closes by itself) |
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
| Generated folders, a design not yet landed (`generated-folders.md` beside Your bills) | The trip kind is its built-in `trip` recipe: `summary` becomes the frame line, `section` by day of `row` booking, `totals` of expenses, `papers`. The frame is data of the kind, as medicines are of health; a recipe never holds it. `kind` on `folder` `start` already lists `trip` there, so a chat that says "keep track of my Selvhaven trip" starts the same kind |
| [Plan the trip](plan-the-trip.md) | **Keep this plan** makes a folder of kind `trip` with its frame filled from the sheet: When and Where, and From as home. Its plan of links, "Not booked", is a part of this folder. The other way round, **Plan the way there** on a trip folder opens the same sheet. One sheet, one frame, one folder |
| The found trip of today | A general folder with two bookings still shows the day view, as today; rule 3 above makes it a trip folder, so there is no second kind of trip page |
| Your health, Your shopping | The same column and step 1 rows. A trip is many folders, so its row never reads **Open ...** |

## When things change

| Change | What happens |
|---|---|
| A booking moves inside the frame | As today: the old time struck through, the notice of a moved booking |
| A booking moves outside the frame | The frame follows when its days came from bookings: "The trip now ends Fri 1 Jan, from the rental's mail of 20 Dec", with **Undo**. When the person set the days, the frame stays and the card asks once: "The rental now ends Fri 1 Jan, after your trip. Make the trip end then?" **Yes** or **No** |
| The whole trip moves | All bookings move together: the frame follows, the next look searches the new span. The name the person gave is never changed, also when it names the old month |
| A second place | A stay or rental in another town adds it to the places by itself, with the line "Kornmark added, from the hotel's mail". The search words take it at the next look. Days are grouped by place |
| A booking is cancelled | It stays, struck and marked cancelled, as today. When it gave the frame its first or last day, the frame shrinks to the rest. When all are cancelled: "All bookings of this trip are cancelled" with **Close folder**, and a refund the mail names keeps it open |
| A forwarded booking | `Fwd:` from the person's own address counts as the person's mail: in, when it holds a booking number of the trip or a place and a day inside the frame. A forward from someone else is a new sender, so **Not sure about**, as for any folder. The booking is read from the forwarded part; schema.org data is often lost in a forward, so `PlanCheck` on the words decides |
| A relayed booking | A travel agency, an employer's travel desk or a trip planning service: its own sender, its own booking number. It is a new sender, so the first one waits in **Not sure about** with "Booked through Travelhaus?" and **It belongs**; later mails of that sender are in |
| A booking for someone else | Travellers who do not include the person show "For Mia" on the row. Nothing is hidden |
| A booking of another trip to the same place | Outside the frame: **Not sure about** with **Start a folder for it** |

## Consent

| Action | Asks |
|---|---|
| Reading a mailbox for the folder | Each mailbox is off until turned on on step 2, as for every folder ([Reading mail for a folder](mail-reading.md)) |
| Reading the calendar for the frame | **Your calendar** on step 2, off until turned on. On the phone the system permission comes on that tap, the first time |
| The kind, the frame, a second place, the frame following a booking | No: changes to Caboose's own page, each with a receipt and **Undo** |
| Calendar holds, **Add the trip to your calendar** | The calendar's own ask, as today |
| Plan the way there | As in [Plan the trip](plan-the-trip.md#the-answer-to-the-owner): searching asks nothing, holds and sending ask |

The decision model gets the line only. The geocoder gets the place word only. The search services get nothing from this design.

## Screen reader, largest text, light and dark

- The frame line reads as one: "Trip to Selvhaven, Wednesday 23 to Wednesday 30 December, in 4 days. From the rental's mail of 2 December. Change, button."
- The setup card is one heading per open part, then its field. A part that is filled reads its value and its source.
- At the largest text the frame line wraps to as many lines as it needs, the day range shows as two lines (from, to), the setup buttons stack, and every button is 48 dp or 44 pt or more. Nothing is cut.
- Solid surfaces, theme colours only. A free day and a missing night use words and a lamp, never colour alone.

## Slices

| Slice | What the person gets |
|---|---|
| 1. The frame | A folder with bookings knows its places and days by itself, shows the frame line with its source, and **What is right?** changes it. `TripFrame.of(stated, bookings, line)` in code on both phones, shared cases `frames` in `trips.json` |
| 2. The kind | `kind = "trip"`, rules 1 to 3, **A trip** on step 1, **Not a trip**, one booking enough for the day view, folders with a trip today moved at the update |
| 3. Setup | Step 2 with **Your calendar**, step 2a, no **How far back**, the card after the first look; the place from the line checked by code and the geocoder |
| 4. The search | The window and words from the frame, other trips to **Not sure about**, receipts by the frame's days |
| 5. The page | Free days, places as headings, before, during and after, the reminders, closing after the trip |
| 6. Plan the trip | **Keep this plan** makes a trip folder; **Plan the way there** opens the sheet |

## Open for the owner

1. **Closing by itself.** A trip folder closes 14 days after the last day when nothing is open (recommended). Today's rule says a folder never closes by itself.
2. **Before or after recipes.** Build the trip kind now on today's trip page, and move it into a recipe when generated folders land (recommended), or wait for the recipe catalogue.
