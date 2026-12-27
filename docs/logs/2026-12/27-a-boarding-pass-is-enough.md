---
type: Log Entry
title: "A boarding pass is enough for the card of a flight"
description: "The code of a pass gives flight, day, airports and seat; without a departure the card counts from boarding; the map opens the airport in the person's own maps app."
status: stable
kind: Fix
tags: [log, folders, trips, android, ios]
---

# A boarding pass is enough for the card of a flight

A trip folder with only the PDF of a boarding pass had a card without a time, and no card came on the day of the flight. A pass often prints only when boarding begins. The model took that for the departure, the check found no word for a departure beside it, and the date "28DEC" was not read as a day, so the booking stayed doubtful.

| Part | Now |
|---|---|
| Flight, day, airports, seat | From the code of the pass, read on the phone. It counts more than the words |
| Year | From the day the pass was made, so the pass of last year is no coming flight |
| Boarding near midnight | From 23:30 on it is the evening before the flight, and the card says to check the day |
| A departure that the person writes | Boarding, the gate and the landing stay beside it, on both phones by one rule |
| Time | "Boarding 11:00", and **Leave by** and the notice count from it and say so. A departure that a mail gives goes first |
| Day of the flight | The code and **Show boarding pass** come right after the time, and the short card on Chats has that button first |
| Bring | Only what a person takes along or does before leaving. A sentence about the law or personal data goes from the card, the notice, the ticket and the packing list, also when it was read before. The decision model looks once at the other lines that were read before |
| Notice of the evening before | "Tomorrow: flight to Lisbon", then boarding, airport, gate, seat and flight. An iPhone that hides previews says only "A flight tomorrow". A departure that comes later by mail rings no second time |
| Buttons | One for a paper that is a file |
| Map | The airport or station, in the person's own maps app on the iPhone too |
| Names | Towns not in capitals, each traveller once, and a trip is not named after the way home |

Caboose looks up no published timetable: the departure comes only from a mail or a paper.
