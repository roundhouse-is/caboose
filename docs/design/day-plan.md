---
type: Design
title: A plan for a day of a trip
description: Places that the person plans to go to, between the bookings of a trip day, with their order, the ways, the sunset and the day in the maps app (slice 1, built on both phones). Then a plan made on request and checked by code, the first card on the day, preferences and electric cars (proposed).
status: draft
tags: [design, folder, trips, planning, travel, preferences]
---

# A plan for a day of a trip

Proposed on 25 December 2026. [Slice 1](#your-own-stops-as-built) is built on both phones, everything after it is not. Every name, place and time is invented.

**The plan is not a new thing beside the trip. It is stops marked "Planned" on the day of the trip page, between those marked "Booked". The person puts them there. In a later slice Caboose makes a plan when asked, and the person takes it or not.**

Builds on [A trip folder](trip-folder.md), [On the ball](on-the-ball.md), [Questions fold into Work](folder-work.md), [Location](location.md) and [Weather](weather.md).

## What the owner decided

On 25 December 2026:

- A planned stop does not ring.
- Charging: nothing is mapped out and nothing is asked. A later slice shows one quiet line on a day with a long drive when the car is electric. The line opens the charging points in the maps app.

## Booked and planned

| | Booked | Planned |
|---|---|---|
| Comes from | A mail, a paper, the person | The person, or later a plan they took |
| Time | Fixed | "about", or none |
| Notices | The two of On the ball | None |
| When its time has passed | As today | Grey, no tick asked, never red |
| Moves | Only by its mail or the person | By the person, with Undo |
| Counts for the days of the trip, mail search, receipts, calendar, Your turn | Yes | No |

## Your own stops, as built

**Add** on a day of the trip asks which of the two it is, in words that say what happens:

| Choice | Under it | Then |
|---|---|---|
| **A place to go** | Planned, with no notice. The time can be open. | Name, and if wanted an address and a time |
| **A booking or an appointment** | It is fixed, so a notice comes before it. | The form of an event, as before |

A planned stop has **Directions** and a menu:

| In the menu | What it does |
|---|---|
| **Earlier**, **Later** | With a time: half an hour. Without one: past the line before or after it. The menu says what comes out, as in "About 10:40" or "After Hotel Brygga" |
| **Change** | The form that added it, filled in: name, address, day and time. The day is one of the trip. On another day it keeps its time, and without one it finds its place there anew. Without a time on the same day it stays where it stands |
| **Take it out** | Takes it off the day |

Each of them has **Undo**. All of it works offline and without a model.

"Booked" and "Planned" stand on the lines of a day only when something on it is planned. A trip folder shows its days as soon as they are known, also before anything is booked. A planned stop on a day that the trip does not have any more stands under "Outside the days of the trip", so it is never lost.

### Order and ways

The rules are pure code, the same on both phones (`TripStops`), and both read `stops.json`.

| | Rule |
|---|---|
| Order | A stop with a time stands at that time. One without stands where the person put it, else where it makes the way of the day the shortest, else at the end |
| Way to the next line | `Leave.estimate` from the distance, as "About 40 min by car". Nothing under 300 m or over 4 hours. Only on a day with a planned stop |
| By what | A rental car while the person has it. Else the way they chose last. Else on foot up to 1.5 km and public transport beyond it |
| Passed | An hour after "about". Without a time, when the day is over |
| Sunset | From the place where the day ends and the clocks there, by the equations of the NOAA solar calculator [3]. No line where the sun does not set, or where the place or its clocks are not known |
| Clocks | Those a booking gives for the place, else those of the lookup of its address. Apple gives a time zone for each place. Android gives only the country, which counts when all of it has one time (`Zones.country`), so a day in Portugal or Spain shows no sunset there until a booking says the zone. "Passed" goes by the same clocks, and by those of the phone while none are known |

No travel service is asked in this slice. Where an address is, the phone's own lookup says, as for the bookings: Google on most Android phones, Apple on an iPhone. Each address is asked at most once while the page is open, and kept on the phone. A name without an address is looked for in the town of that day.

### The day in the maps app

**Open the day in Maps** hands over what is left of the day, in order. A train or a flight splits it, and so does the limit of the app. Then each part has its button, as "Open places 1 to 4 in Maps".

| App | Places between the start and the end |
|---|---|
| Google Maps on the phone | 9 [2] |
| Google Maps in a browser on a phone | 3 [2] |
| Apple Maps | Several, from iOS 18.4 [1]. Apple names no limit; Caboose stops at 13 |

### How it is stored

A planned stop is an entry of the folder of the kind `number` with the label `address`, as **A place** makes it. Its `plan` holds the day, the time and the order: `{"on":"2027-04-13","about":"11:10"}`. There is no change of the database, and a backup carries it to the other phone.

The kind is chosen for older versions. Version 0.20.0 does not know the mark. Tested there with a restored backup:

| Stored as | What 0.20.0 does |
|---|---|
| A `number` with the mark | Shows "Tarn Lighthouse: 9 Cliff Road, Tarn" in Numbers. No day, no notice, and the mark stays for the newer version |
| A booking (`Leg`) with `planned: true` | Takes it for a booking: it makes a trip day and rings the evening before |

So the second form is not used. `FolderPapers.counted` leaves planned stops out of everything that follows from entries. Only the days of the trip read them.

### Not in this slice

- **Plan this day**, a plan by the model, opening hours, weather
- The message box and the tools of a chat do not know the planned stops
- A booking for the same place does not take the place of the planned stop

## Making a plan

Proposed. Starts with **Plan this day** on a day of the trip with a free gap of 3 hours or more, or with a sentence in a chat. Never by itself, and without a notice of its own.

1. **The wish.** One field, may stay empty. Below it what is taken for granted, each with its source and **Change**: how one gets about, how far on foot, diet.
2. **The frame, by code.** Bookings with a time, check-in and check-out, return of the car, sunset, weather while the page is open.
3. **Places, by the model.** From web search. A place counts only when a page that was read names it and the phone's place lookup finds it.
4. **Checks, by code.** Opening hours only word by word from the page of the place, with the day they were read, by the rule of `RentalBranch`. Else "Opening hours not found. Look before you go."
5. **Order and times, by code.** Length of stay, ways, hours, 15 minutes of slack between stops, half an hour before a booking. What does not fit is named with the reason.
6. **The proposal** stands in the sheet of the message box: **Not this**, **Use this plan**, or words below it.

The `folder` tool gains one action, `plan`, in its fixed text. The day asked about goes to the tail of the newest message (invariant 1).

| Change | What happens |
|---|---|
| The person says it ("we only leave at 13:25") | Applied at once, before and after shown, **Undo** |
| Caboose has an idea (rain at an outside stop) | One line on the day with one tap. Nothing changes before it |
| A booking moves by mail | The day says what no longer fits |
| By hand | As in slice 1, and **Clear the plan of Tuesday** |

## On the day

Proposed. The first card takes the next thing in time, also when it is planned, in a plain frame instead of amber. **Booked next** always stands in it. Main button **Directions**, second **Skip it**. Below it today's rows.

## Where one talks about it

Proposed. The message box of the trip page. Not a chat for each day (the plan would be in two places), not one long thread (the whole history goes along each time, see [folder-work](folder-work.md)). Live is the same talk by voice and comes with slice 4 of that page. Weak side: a new question does not know the words of the morning, only the plan and the notes. So what counts must become one of the two.

## Getting about

| Way | Known | Not said |
|---|---|---|
| Rental car | Times, branch and fuel rule from the booking and its terms. Driving time by estimate or travel service. One line when a drive is over 2 hours without a stop | Parking, tolls and zones, unless a mail, a paper or the page of the place says it |
| Electric car | That the booking says the car is electric. On a day with a long drive one quiet line, which opens the charging points in the maps app | A range, a free point, a plug, a price. Nothing is asked |
| Public transport | Minutes from Transitous (Android) or Apple Maps (iPhone), as in [When to leave](on-the-ball.md#when-to-leave) | Line, platform, delay: today only the minutes are read |
| On foot | Up to the person's own limit at a time, starting with 2 km | |
| Taxi, bike, ferry | Taxi as a car without a price, bike as an estimate, ferry when booked or on its own page | |

### Requests to the travel service

While one looks at a proposal, ways by car and on foot are estimates of `Leave.estimate`. After **Use this plan** each way is asked once, within the ten a day of `TransitousBook`. Public transport is asked in the proposal, at most four ways. Transitous names 720 `/plan` requests in 24 hours as the point from which projects should talk to them, wants open source and no commercial use, and shows its sources [4]. **Before slice 2: write to them, with the owner's yes.**

## Preferences

Proposed. One home, no form. Lasting ones live in **About me** (proposed; whether diet lives there is a question on that page): getting about, walking, pace, early or late, diet. A wish for one trip is a note in its folder. **Change** asks: only today, this trip, all trips. The plan only reads.

Allergies stay in **Your health** behind the lock. They do not choose a place, since no source can prove a kitchen safe. A planned meal says "Ask at the place" after the unlock. They are not on the day, in a notice, in what is shared or in a search.

## When something is missing

| Missing | What happens |
|---|---|
| Connection | The stops, addresses and estimates are on the phone. Changes by hand work |
| Web search | No places are proposed. **Add** still works; order and ways still come |
| A model that can fill the form | As without web search |
| Location | The plan does not need it |
| Weather | No line. MET Norway forbids fetching while the app is not in use [5], so no notice speaks of rain |

## Safety

Nothing sent on the way wants typing. The driver uses the maps app. Caboose does not claim to know who drives.

## Slices

| Slice | Holds | State |
|---|---|---|
| 1 Your own stops | Planned places by hand, order, ways, sunset, the day in Maps | Built |
| 2 Make a plan | Wish, proposal, changes in the message box, hours with source | Proposed |
| 3 On the day | First card, rain, running late | Proposed |
| 4 Preferences | Only today, this trip, all trips | Proposed |
| 5 Electric car | The one quiet line on a day with a long drive | Decided, not built |
| 6 By voice | Live from the message box | Proposed |

## Sources

Read on 25 December 2026.

1. https://developer.apple.com/documentation/mapkit/unified-map-urls
2. https://developers.google.com/maps/documentation/urls/get-started
3. https://gml.noaa.gov/grad/solcalc/calcdetails.html (the equations; the results were compared with PyEphem and Astral)
4. https://transitous.org/api/
5. https://api.met.no/doc/TermsOfService
