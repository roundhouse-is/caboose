---
type: Log Entry
title: "Plan this day"
description: "A plan for a day of a trip on request, with places from pages and the map, hours word by word, and order and times checked by code, on both phones."
tags: [log, folders, trips, planning, android, ios]
kind: Feature
status: stable
---

| Now | How |
|---|---|
| **Plan this day** makes a proposal of a few places between the bookings | `DayFinder` finds them, `DayMaker` orders them and checks the plan again, `OpenHours` reads the hours. The same shared cases on both phones |
| The chat says of a change only what happened | Code writes the sentence from the card. The model answers what else was asked |
| A booking is found under another name, and hours count only when they are those of the place | `PlaceAlike`, the map and the decision model |
| The person uses it, changes it in words, or leaves it | A card in the chat. Nothing is on the day before **Use this plan**, and it can be undone |
| The first card shows the next planned place, with what is booked next | Planned stops still never ring |
| The day begins where a journey over night comes in, with time to get out. What is booked is not planned as well | `TripStops.landing`, `DayMaker.frame` |
| Each page is read for the words of its own search, three at a time | Reading each page for the whole wish left most pages without a place |
| A place of the same name elsewhere gives no hours, and holidays count | The address on the page is looked up. `Holidays` knows 13 countries |
| Rain, a booking that moves onto the plan, a long drive in an electric car | One line on the day, each with one tap |
| A plan goes by About me, the notes of the trip and the rental car | No second place for likes |
| A chat knows what is planned | In the page of the folder and in the lookup of a day |
| A place that was planned and is booked later stands once | By its address or its name |
| On Android a day on the Azores, Madeira, the Canary Islands or the Galápagos has its sunset | `Zones.at` |
| On the iPhone the day of a planned place is a menu, and long hints in the Add forms are not cut | |

Measured with two small models on 8 invented days in real towns: 18 and 19 of 20 things that were asked for stand on the plan, the rest is named on the card, and no plan has a clash. For more than half of the 29 stops no page gave hours, and the card says so. The numbers are in the design.

See [A plan for a day of a trip](../../design/day-plan.md).
