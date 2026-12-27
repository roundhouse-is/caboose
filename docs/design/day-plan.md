---
type: Design
title: A plan for a day of a trip
description: Places that the person plans to go to, between the bookings of a trip day, with their order, the ways and the day in the maps app. A plan made on request, whose places, hours and times code checks. The first card on the day, rain, a booking that moves, and what a plan goes by. Built on both phones, by voice proposed.
status: draft
tags: [design, folder, trips, planning, travel, preferences]
---

# A plan for a day of a trip

Proposed and accepted on 25 December 2026. Built on both phones, but for the talk [by voice](#where-one-talks-about-it). Every name, place and time is invented.

**The plan is not a new thing beside the trip. It is stops marked "Planned" on the day of the trip page, between those marked "Booked". The person puts them there, or Caboose makes a plan when asked, and the person takes it or not.**

Builds on [A trip folder](trip-folder.md), [On the ball](on-the-ball.md), [Questions fold into Work](folder-work.md), [Location](location.md) and [Weather](weather.md).

## What the owner decided

On 25 December 2026:

- A planned stop does not ring.
- Charging: nothing is mapped out and nothing is asked. One quiet line stands on a day with a long drive when the car is electric. It opens the charging points in the maps app.

## Booked and planned

| | Booked | Planned |
|---|---|---|
| Comes from | A mail, a paper, the person | The person, or a plan they took |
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

A planned stop has **Directions** and **Edit**, which opens its page:

| On the page | What it does |
|---|---|
| **Earlier**, **Later** | With a time: half an hour. Without one: past the line before or after it. The button says what comes out, as in "About 10:40" or "After Hotel Brygga" |
| The form | The form that added it, filled in: name, address, day and time. The day is one of the trip. On another day it keeps its time, and without one it finds its place there anew. Without a time on the same day it stays where it stands |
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
| Clocks | Those a booking gives for the place, else those of the lookup of its address. Apple gives a time zone for each place. Android gives only the country. That says the time where all of the country has one, and where only islands have another (`Zones.at`: Portugal, Spain, New Zealand, Ecuador). In a country like the USA there is no sunset until a booking says the zone. "Passed" goes by the same clocks, and by those of the phone while none are known |

For stops put there by hand no travel service is asked. Where an address is, the phone's own lookup says, as for the bookings: Google on most Android phones, Apple on an iPhone. Each address is asked at most once while the page is open, and kept on the phone. A name without an address is looked for in the town of that day.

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

### Planned, and booked later

A booking of the same day at the same address, or with the same name, takes the place of the planned stop: the place stands once, as "Booked". The stop stays stored, so it stands there again when the booking is cancelled.

## Making a plan

**Plan this day** stands on a day of the trip that has 3 free hours or more, with what is free under it. The hours count without the way to the next booking and the time that one is there before it. A sentence in the message box or in a chat does the same. No plan comes by itself, and none has a notice.

1. **The wish.** One field, which may stay empty. Below it what a plan goes by, each line with its source and **Change**, see [Preferences](#preferences).
2. **The call.** The tap makes the call of the `folder` tool itself, with the action `plan`, the day and the wish. So no model can miss it. In a chat that shows a plan the app makes the call too, when the decision model is sure that the message asks for a change of it: a model that said "is on the card" once can say it again without a change. Else the model calls it. The action stands in the fixed text of the tool, and the day in the message (invariant 1).
3. **What the words ask for.** The model turns them into at most three searches, one for each thing that is wanted, and says which of them is for a meal. It also reads places by name, a time to begin or to be done, a way of getting about. Code takes only a name that the person wrote, and a time only when its hour is in their words, in digits or as "ab halb zehn".
4. **Places.** `DayFinder` reads two or three pages of each search, each page for the words of its own search and not for the whole wish: a page of museums has no walk by the canal. Pages and places are read three at a time. A place counts only when its name stands on a page that was read and the phone's place lookup finds it near the town: within 25 km, by car 80 km. When the first restaurant is not on the map, the next one of that search is looked up. For a meal only a place to eat counts, so a tourist office is no lunch. The lookup of an Android phone answers a name with the house at which the place stands, and with the town where it knows none, so a house to a question without a number counts. What is booked on that day is not planned as well, also under another name: `PlaceAlike` goes by street and number, by the spot on the map and by the name without words for a kind of place, and where that does not settle it the decision model says whether the two are one. Two places in one house stay two. A place that the person named and the map does not know is searched for once, since a page can have its other name; a search or a name that brings nothing is named on the card, and so is a thing that was found but does not fit. When nothing was found, or all of it is closed on that day, it looks once more in general.
5. **Hours.** Word by word from the page of the place, with its host: "Open 11:30 to 21:00, fiskebrygga.example". `OpenHours` reads them for the day. They count only when they are those of the place itself: the decision model sees what stands before them on the page, and hours of the toilets there are none. Where the page calls the day closed, the place is not planned, also when the rest cannot be read, unless the person named it. What it does not understand in full stands there in the words of the page, and the stop is not put before the first or after the last time in them. Without any: "Opening hours not found. Look before you go." What the page says of holidays counts on a holiday of that country (`Holidays.near`, 13 countries of Europe). Where it says nothing of them, one line on the card says that hours can differ, only on a holiday and the day beside it. The address on the page goes through the phone's lookup: more than 2 km from the place on the map it is another place of the same name, and its hours are dropped. Without an address they stay, and the card names the page.
6. **Order and times.** `DayMaker` tries the orders: length of stay, ways, hours, 15 minutes between stops, half an hour before a booking, the way to the booking, dark for a place outside. A place outside goes into the rain only when no order with as many stops is dry. One of each thing that the person wants comes before a second one of the same. In a change the stops of the plan stay before all others, and what was left out comes in only where there is room. At most four stops, six when asked. What does not fit is named with the reason under "Left out".
   The day begins at 9:30, or when the person says. After a journey over night, and on the day of the first journey of a trip, it begins where that comes in, with an hour for the way out of an airport, half an hour from a boat and a quarter from a train or a bus. The card says "You land at 13:00, so the day begins after that."
7. **The last check.** `DayMaker.faults` goes over the finished plan again. One with a stop at a closed hour, with a way that does not fit or over a booking is not shown.
8. **The proposal** is a card in the sheet of the message box: **Not this**, **Use this plan**, or other words below it. Nothing is on the day before **Use this plan**. After it the card has **Undo**.
9. **What the chat says** is written by code from the card: what changed, what was asked for and did not come about, and which booking stays where it is. The turn ends there. When the person asked for something else too, the model answers that after it.

| Change | What happens |
|---|---|
| Other words before it is used ("start later") | A new card with what changed on top. The old one says "A newer plan took its place" |
| Words about a plan in use | The day is changed at once, and the new card has **Undo**. The card of the plan before says "A newer plan took its place" and has none, since there is nothing that it could take back |
| By hand | As with a stop of one's own, and **Clear the plan of Tuesday** with **Undo**. What the person put there stays |
| Again on the same day | A new plan takes the place of the old one, never of the person's own stops. After **Undo** or **Not this** the wish from before still counts |
| "Take the plan back" | The model gives the day with the undo, so only the plan of that day comes off. A note about a person that came after it stays |

Measured on 26 December 2026 with two small models (Qwen 35B and `gemma-4-26b-a4b-it`) on 8 days of invented trips to Bamberg on Ascension Day, Ghent on a Sunday, Bologna with a diet, Bergen in the rain, Ålesund, Freiburg, Porto and York, with real pages:

| | Qwen 35B | Gemma 26B |
|---|---|---|
| Things that the person asked for | 20 | 20 |
| On the plan | 19 | 18 |
| Named on the card as not found | 1 | 2 |
| Clash with a booking, an hour or a way | 0 | 0 |
| Stops | 29 | 29 |
| Without hours, and the card says so | 16 | 19 |
| Seconds for a plan, pages from a file at the speed of the first visit | 18 to 51, median 31 | 19 to 73, median 38 |

Searches and pages take a few seconds of it. The rest is the model, and it changes with how busy the server is. What nobody found was indoor things to do for a child in York, where every page of the search turned the reader away, and beer in Ghent with one of the models. While it works the chat says what it does, such as "Searching: coast walks Kornmark".

## On the day

| On the page | When |
|---|---|
| The first card says "Next, planned" with the time, when to leave, the hours and **Directions** and **Skip it** | A planned stop with a time comes before the next booking. **Booked next** stands in the same card and opens the booking |
| "Rain from 10:00 at Grenna Point", with an order that keeps the stop dry | The day is today or one of the next two, and a stop outside is in an hour of rain. **Change the plan** takes it, with **Undo**. **Leave it** lets it be |
| "The plan does not fit any more", with each stop and the reason | A booking moved onto the plan, or its way no longer fits. **Plan it again** |

The rain comes from MET Norway while the page is open. MET forbids fetching while the app is not in use [5], so no notice speaks of rain.

The chat about the folder, and the lookup of a day ("what is on Tuesday?"), name the planned stops with "planned by the user, not booked".

## Where one talks about it

The message box of the trip page. Not a chat for each day (the plan would be in two places), not one long thread (the whole history goes along each time, see [folder-work](folder-work.md)). A new question does not know the words of the morning, only the plan and the notes, so what counts is one of the two.

A talk in Live can ask for a plan, and points to the card in the chat. Using and changing it by voice is proposed.

## Getting about

| Way | Known | Not said |
|---|---|---|
| Rental car | Times, branch and fuel rule from the booking and its terms. Driving time by estimate or travel service. One line when a drive is over 140 km by the estimate, with no stop on it | Parking, tolls and zones, unless a mail, a paper or the page of the place says it |
| Electric car | That the booking says the car is electric. On a day with a long drive one quiet line, which opens the charging points in the maps app | A range, a free point, a plug, a price. Nothing is asked |
| Public transport | Minutes from Transitous (Android) or Apple Maps (iPhone), as in [When to leave](on-the-ball.md#when-to-leave) | Line, platform, delay: today only the minutes are read |
| On foot | Up to 1.5 km at a time, unless the person said they go on foot | |
| Taxi, bike, ferry | Taxi as a car without a price, bike as an estimate, ferry when booked or on its own page | |

### Requests to the travel service

While one looks at a proposal, ways by car and on foot are estimates of `Leave.estimate`. After **Use this plan** each way is asked once, on Android within the ten a day of `TransitousBook`. Public transport is asked in the proposal, at most four ways. The iPhone asks Apple Maps and never Transitous. Transitous names 720 `/plan` requests in 24 hours as the point from which projects should talk to them, wants open source and no commercial use, and shows its sources [4]. The owner writes to them before the app is in the public App Store.

## Preferences

One home, no second place for likes. The sheet of **Plan this day** shows what a plan goes by under "Caboose plans with this":

| Line | Comes from |
|---|---|
| How one gets about | The rental car of that day, else the way taken last, else on foot and by public transport |
| Likes, pace, diet | [About me](about-me.md): what is set to Always, and of the rest what is about travel and food. Their own words come first. Of what Caboose counted only when they take their trains. Nothing set to Never |
| Something for this trip | A note in the folder |

**Change** and **Add something** ask for how long it counts: **Only for this day**, **For this trip**, **For every trip**. The last one is kept in About me.

Food in About me and the diagnoses in **Your health** count for a restaurant, also while the lock is shut. A diagnosis goes to the model that picks among the places to eat on a page and nowhere else: not into a search, not on the card, not into the chat. What About me says of food, such as vegetarian or an allergy, may be part of the search for a restaurant, since it finds the right kitchen. No source proves a kitchen safe, so the first place to eat says "Say there what you cannot eat."

## When something is missing

| Missing | What happens |
|---|---|
| Connection | The stops, addresses and estimates are on the phone. Changes by hand work |
| Web search | Also when the search turned the phone away and only Wikipedia answered. The card says that Caboose cannot look for places now, and has a way to the settings of the web search. **Add** still works; order and ways still come |
| A place that fits | The card says why: nothing found, closed on this day, or no room between the bookings |
| A model that can use tools | **Plan this day** is not offered |
| Location | The plan does not need it |
| Weather | No line |

## Safety

Nothing sent on the way wants typing. The driver uses the maps app. Caboose does not claim to know who drives.

## Slices

| Slice | Holds | State |
|---|---|---|
| 1 Your own stops | Planned places by hand, order, ways, sunset, the day in Maps | Built |
| 2 Make a plan | Wish, proposal, changes in the message box, hours with source | Built |
| 3 On the day | First card, rain, a booking that moved | Built. Running late is told in words, as "start later" |
| 4 Preferences | Only this day, this trip, every trip | Built |
| 5 Electric car | The one quiet line on a day with a long drive | Built |
| 6 By voice | Live from the message box | Proposed |

The evening notice of [On the ball](on-the-ball.md) does not name planned stops.

## Sources

Read on 25 December 2026.

1. https://developer.apple.com/documentation/mapkit/unified-map-urls
2. https://developers.google.com/maps/documentation/urls/get-started
3. https://gml.noaa.gov/grad/solcalc/calcdetails.html (the equations; the results were compared with PyEphem and Astral)
4. https://transitous.org/api/
5. https://api.met.no/doc/TermsOfService
