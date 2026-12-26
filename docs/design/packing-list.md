---
type: Design
title: Packing list
description: One list on a trip, with papers, medicines counted from Your health, clothes by the forecast in coarse lines, and the things of Always pack in About me. What code decides, what is stored, the words, and what is sent. The list, the medicines and the clothes are built on both phones.
status: draft
tags: [design, folder, trips, packing, weather, health, memory]
---

# Packing list

Proposed and accepted on 26 December 2026. The list, the medicines and the clothes are built on both phones. What is marked with (not built) is not. Every name, place and day is invented.

**Each trip gets one short list. Caboose works it out from what it knows already, and stores only what the person did: ticks, own things, what was taken out.** No model writes a line of it.

Builds on [A trip folder](trip-folder.md), [On the ball](on-the-ball.md), [Weather](weather.md), [Your health](health-folder.md) and [About me](about-me.md).

## Where it is

A row "Packing list" on the trip page, under **Next** and what is not booked yet, above the days. It comes by itself 9 days before the first day, or earlier with **Add**. From the second day of the trip it stands under the days. **Take the list off this trip** removes it, and **Add** brings it back with its ticks. There is no notice of its own: the notice of the evening before gets the line "Still to pack: 4 things" when something is open.

The order is what is hardest to buy on the way: papers, medicines, clothes, own things. The whole row is the tick. A ticked line keeps its place.

## Rules

Pure code, the same on both phones (`Packing`), with the cases in `packing.json`.

### Which lines there are

| Case | On the list | Not on it | Why |
|---|---|---|---|
| A stop in another country than the region of the phone, or a flight | "Passport or ID card" | Which of the two, a visa, how long it must still be valid | No official source was found that covers every nationality. A guess here can cost the trip |
| A rental car | What its terms say to bring, with the source. When they say nothing: "Driving licence" | An international licence | Same reason |
| Terms of any booking say what to bring | Each line once, joined by the rule of `BringLines` | Terms of a cancelled booking | It is read already for the next booking card |
| A journey with a ticket code kept in the folder | Not to tick. "1 ticket is on this phone" opens it |  | A digital ticket needs no packing. The mark is the kept code, not a guess from the mail |
| A journey without a code | Named in the same row under "Not here yet" | A line "print it" | Only when the terms say that it has to be printed is it a line to tick, from the row above |
| A trip in the own country without a flight | Nothing about ID |  | It would be there each time and help nobody |
| A thing under Always pack, **Always** | On every trip |  | The person said so |
| The same, **When it fits** | Under "Maybe for this trip" |  | Nothing is guessed from words. With the decision model: at 0.5 or more among your things, else under "Not on this trip" (not built) |
| The same, **Never** |  | On no list. It stands under Not for me | As everywhere in About me |
| Sockets differ (not built) | "Plug adapter" with both types, when a type of the home country does not fit there | When either country is not in the table | Home is the region of the phone. Types E and F count as fitting each other for the common plug |

### Medicine

| Case | The line | Why |
|---|---|---|
| 1 a day, Mon 12 to Mon 19 Apr | "Ramipril 5 mg: 10", "1 a day for 8 days, and 2 days extra" | First and last day both count. (8 + 2) x 1 |
| Half a day, 8 days | 10 x 0.5 = 5 | Always rounded up to a whole one |
| 1.5 a day, 4 days | 6 x 1.5 = 9 | The most a day that Your health holds, so a dose of "1 or 2" counts as 2 |
| Only when needed | The name, "Only when needed, so not counted" | Nobody knows how many. The last pack is no measure either |
| How many a day is not known, or is taken weekly | The name, "How many a day is not in Your health". A tap on the words opens the medicine, and only the box is the tick | No number rather than a wrong one |
| The unit | Only the number, never "tablets" | Your health holds a number, not whether it is a tablet, a drop or a capsule |
| It lasts until 2 days after the trip or longer | Nothing about the pack | Quiet when all is well |
| It runs out on Sat 17 Apr, practice needs 5 working days | "Order by Mon 5 Apr" in place of Mon 12 Apr | The usual order day would be the day of leaving. `orderBy` is asked for the day before leaving |
| It lasts, but its usual order day falls on the trip | The order day moves before the trip | Nobody orders from a beach |
| That day has passed | "Order today. It may not be there before you leave." | The person can call the practice |
| Ordered and not collected yet | "Collect it before Mon 12 Apr" | The step that is open |
| The trip moves or is taken away | The order day is worked out again | It is never stored, only `earliest` of a reminder that was already given |
| Health folder of somebody else | Not on the list, and no trip moves its order days | Only Your health is looked at. A trip is taken as one of the person |
| Flight on the trip | The heading says "in the hand luggage" | The US health authority CDC: "Pack medications in a carry on in case your luggage is lost or delayed" [1] |
| Time zones | Nothing | When to take a dose is advice for a doctor. The 2 extra days cover the count |
| Abroad, phone region is GB, DE or US | One row "Taking medicine abroad" to the official page [2][3][1] | Caboose cannot tell which medicine falls under it, so the row names none. In other regions there is no row |

### Clothes

| Case | The line | Why |
|---|---|---|
| Highest of the day under 0° | "Very warm clothes for 2 days" | The limits 0, 12 and 22 are not from a source. They were tried on ten invented trips |
| 0 to 11° | "Warm clothes for 3 days" |  |
| 12 to 21° | "Clothes for 2 mild days" |  |
| 22° and more | "Light clothes for 2 days" |  |
| Light days only, and the lowest of one is under 14° | "Something warm for the evenings" | With warm or mild days on the list there is something warm in the bag |
| Two places in one band | One line, both names | One bag, not one for each stop |
| Rain chance 50% or more, or 1 mm or more where no chance is given | "Rain jacket", with up to 3 days, else "Rain on 5 days" | Where MET gives no chance, the amount decides |
| The same with snow on one of the days | "Waterproof jacket and shoes", with "Snow on ..." and the days of rain | A rain jacket alone is no help in snow. It is a line of its own, so a ticked rain jacket is no tick for it |
| A day on the move | Counts for the place of the night | One day, one band |
| The last day | Counts for the last place | The person is still there in the morning |
| A day without a forecast | Named in the small line, in no band | The answer of MET decides which days it holds. One asked for on 26 Dec 2026 went to 5 Jan 2027, so 9 full days after today |
| No day has a forecast | "No forecast yet. It reaches your trip from Sat 3 Apr." | First day less 9 |
| A place that is not found | "No forecast for Tindvik" | Named, not left out |
| More than 7 days | The days are still counted, nothing about washing | Whether one washes on the way is the person's own thing |

### When something changes

| Change | What happens |
|---|---|
| New dates | Medicine and clothes are counted again. Ticks and own things stay. A medicine that was ticked at 10 and now needs 13 loses its tick and says "You packed 10" |
| One more stop | New bands and papers come unticked. Nothing else moves |
| Forecast changes, line not ticked | New words, no notice, no mark |
| Forecast changes, line ticked | The tick stays. From 2 days more on: "It was 3 days when you packed them." |
| The reason for a line goes, not ticked | The line goes |
| The same, ticked | It stays with its last words, for it is in the bag |
| Taken out by the person | Stays out for this trip, also when the forecast changes. It stands under "Not on this trip", where one tap brings it back |
| A thing leaves Always pack | It leaves the lists where it is not ticked |
| Taken out on one trip | Always pack is not touched |
| The trip is cancelled, closed or over | The row goes from the page. The list stays readable under the days |

Usual weather for the month was looked at and left out. The free service of NASA (POWER) needs no key [5]. For a town by the sea, Bergen, it answers for a square of land at 319 m on average and gives -12° as the average lowest of January. Packing by that would be wrong. Open-Meteo was replaced by the owner before. So until the forecast reaches the trip, the list says so and nothing else.

## Always pack

A part of About me under Travel, with its own page and **Add**. "Pack this every time" on a line of a trip puts it there. Always, When it fits and Never mean: on every list, on the list when it fits, on no list. Taking a thing out on a trip does not change About me.

## By words (not built)

The `folder` tool gains one action, `pack`, in its fixed text, with the things as a list. It adds to the trip that is named, else the one of the chat, else the next one. The result is a card with **Undo** and **Open the list**. Live uses the same tool. A medicine named in a chat is written down as an own thing and is not looked up in Your health.

## What is stored

| Field | Meaning |
|---|---|
| `folders.trip`, new `pack` | One object in the JSON that holds what the person set of a trip. No change of the database |
| `pack.on` | `yes` when the person added the list, `no` when they took it away, empty when Caboose decides by the day |
| `pack.ticks` | For each key the number it was ticked with: days for clothes, count for a medicine, else 1 |
| `pack.words` | The last words of a ticked line that has no reason any more. Never for a medicine |
| `pack.out` | Keys the person took out of this trip |
| `pack.own` | `{id, text}` of what was added by hand or in a chat. At most 200 signs each |
| Keys | `wear:warm`, `wear:rain`, `wear:snow`, `paper:id`, `bring:<entry>`, `med:<entry>`, `me:<memory>`, `own:<id>`. A key of a medicine holds its number in Your health, never its name |
| `memories`, topic `pack` | A thing of Always pack is a row of About me with this topic. `pinned` is Always, `never` is Never. No new field |
| Forecast | A file of the cache for each place, rounded to 2 decimals, with the time it was read. A day that is over keeps what was said of it. Not in a backup |
| Where a town is, and which two lines of a booking mean the same | A file of the cache, at most 80 of each. The country finds out whether it is abroad |

- Everything on the list is worked out each time from the trip, Your health, About me and the kept forecast. Only what the person did is stored.
- A backup carries `pack` with the trip. On the iPhone a restore can give other numbers, so the keys go by the numbers of the file. A tick whose thing is not in the file is dropped, never put on another thing. A file without folders leaves the trips, and their ticks go along to the things of Always pack with the same words. On the iPhone a new Your health numbers its medicines on from those that a trip still knows.
- An older version ignores `pack`, and loses it when it writes the trip. It shows things of Always pack under **Other** in About me.
- Things of Always pack do **not** go into the fixed start of a chat, also when they are set to Always. Else each chat would begin with a charger. They go along when a question is about packing.

## Words

| Where | Words |
|---|---|
| Trip page, the row | "Packing list", "12 to pack" or "4 of 12 still to pack" or "All packed": the lines that the list shows. While Your health is locked its medicines are one line on the list and count as one. Until the forecast was read once: "8 to pack, and clothes", "All packed but the clothes" |
| Trip page, Add | "Packing list", "What to take on this trip" |
| Headings | "Papers", "Medicines" or "Medicines, in the hand luggage", "Clothes", "Your things", "Maybe for this trip". The last row, "Not on this trip", holds what does not fit and what was taken out |
| Tickets | "2 tickets are on this phone", "Not here yet: boarding pass for Flight NV 210" |
| Locked | "Your health is locked", "Unlock it to see what to pack", **Unlock** |
| Pack runs out | "Ramipril 5 mg runs out on the trip", "On Sat 17 Apr. Order by Mon 5 Apr, then the new pack is there before you leave.", **I ordered**, **Order now** |
| Forecast, small line | "Data from MET Norway, today 17:38". "No forecast yet for Mon 19 Apr." "You are offline. This is the forecast of Thu 8 Apr, from MET Norway." "The forecast cannot be had now." |
| Add | "What do you want to pack?", "One thing on each line.", "Pack every time", "Also on your next trips", **Cancel**, **Add** |
| Dots of an own thing | "Pack this every time", "Change", "Take it out" |
| Dots of a thing of About me | "Change in About me", "Take it out" with "Only of this trip" |
| Dots of a line from a booking | "Open the mail", "Take it out" |
| Dots of a medicine | "Open in Your health", "Take it out" |
| Dots at the top | "Untick everything" with "For the way home", "Take the list off this trip" |
| After it | "Tripod is on every trip from now on.", "Taken out of this trip.", "The list is off this trip.", each with **Undo**. It takes back that one step, and what was ticked since then stays |
| About me | "Always pack", "These are on the packing list of your trips.", "When is it on the list?" |
| What the three words say there | Always: "On the list of every trip." When it fits: "On the list of each trip under Maybe for this trip. You decide each time." Never: "On no list." |
| Notice of the evening before, phone open | One more line: "Still to pack: 4 things", and **Open the list**. Where that notice asks a question, its answers come first. A locked phone shows what it shows today |
| Screen reader | "Ramipril 5 milligrams, pack 10. One a day for 8 days, and 2 days extra. Not packed. Checkbox." |

## What is sent

| To | What | When |
|---|---|---|
| MET Norway | The coordinates of each stop, rounded to about 1 km, and the name and version of the app | When you open the list and a day of the trip is within reach. Never in the background, their terms do not allow it [4] |
| Address lookup of the phone | The names of the stops | As today for the trip page |
| Your server | Two lines of what a booking says to bring, to tell whether they mean the same | Once for each two lines |
| Nobody | Medicines, doses, counts, ticks |  |

## Limits

| Limit | What the person loses | Why |
|---|---|---|
| Names of medicines hide while Your health is locked | One unlock | Somebody who sees the trip on your phone learns what you take. This lock exists already, and it can be turned off |
| No forecast in the background | The row and the notice go by the last time you opened the list | A rule of the weather service, not ours |
| Nothing about visas and entry rules | You look that up yourself | No official source for every nationality was found. A wrong word can cost the trip |

## When something is missing

| Missing | What happens |
|---|---|
| Weather service | The last forecast with its day. If there is none: "The forecast cannot be had now." |
| Offline | All else works: papers, medicines, your things, ticks |
| Medicines | No heading and no offer to add some |
| Any model | Two bookings that ask for the same thing in other words both stand there |
| Days of the trip | Papers and your things. The rest comes with the days |
| Bookings | Same |
| About me turned off | Your things of every trip stay away, own things of this trip stay |

## Tests

- `packing.json`, read by both phones: the rows of the tables above as cases, and ten invented trips for the limits of the clothes.
- With the store on each phone: a tick over new dates and Undo, a backup that is restored, the lock, and one request for each place, none before it runs out and none without the open list.
- The fixed start of a chat is the same before and after a thing is on Always pack.

## Not built

| Part | Holds |
|---|---|
| By words | "Put the tripod on the list" in a chat and by Live, the lines of the list in a chat about the trip, and **When it fits** chosen by itself |
| Extras | Plug adapter from a table of sockets in the app, the day your passport runs out (only the date, typed by the person), Share, where medicines have no names |

## Not in it

Pieces counted one by one, washing on the way, cabin or checked bag, printing, a list for each person, visas and entry rules, when to take a dose.

## What the owner decided

On 26 December 2026: 2 extra days of medicine, the row comes by itself on every trip, and the day a passport runs out may be kept.

## Sources

Read on 26 December 2026.

1. Centers for Disease Control and Prevention, Traveling Abroad with Medicine: https://wwwnc.cdc.gov/travel/page/travel-abroad-with-medicine
2. GOV.UK, Take medicine in or out of the UK (controlled drugs): https://www.gov.uk/take-medicine-in-or-out-uk
3. BfArM, Reisen mit Betäubungsmitteln: https://www.bfarm.de/DE/Bundesopiumstelle/Betaeubungsmittel/Reisen-mit-Betaeubungsmitteln/_node.html
4. MET Norway, terms of service, and one answer of Locationforecast 2.0 asked for by hand: https://api.met.no/doc/TermsOfService
5. NASA POWER, climatology API: https://power.larc.nasa.gov/docs/services/api/
