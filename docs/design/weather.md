---
type: Design
title: Weather
description: The built-in weather tool and its card on both phones, with MET Norway's Locationforecast as the source, what its terms ask and how Caboose meets them, how the numbers become words and a card, and what leaves the phone.
status: stable
tags: [design, weather, tools, cards, location, privacy, android, ios]
---

# Weather

"What is the weather today?" took three steps before: find where you are, search the web, read a page. Now one built-in tool, `weather`, asks MET Norway for a forecast and hands the model a short forecast in words. The app draws a fixed card from the same numbers. The approved proposal and its mockups are in `design/weather/`. The owner replaced its source, Open-Meteo, with MET Norway on 21 December 2026; everything else on the page holds unless this page says otherwise.

The examples are invented: Ostrelde in Nordmark, Lakemont in Illinois, and every number.

## Decided

| Question | Decision |
|---|---|
| Source | MET Norway, Locationforecast 2.0, the `complete` answer, on both phones. No key, no account |
| The tool | `weather`, with two optional arguments: `place` and `day` (`today`, `tomorrow`, an English weekday such as `Friday` or `Fri`, or `YYYY-MM-DD`). Without `place` the tool reads the approximate position itself: one step. Without `day` it shows today |
| A place name | The phone's own geocoder: `Geocoder` on Android, `CLGeocoder` on iPhone. The first match is taken; the card and the words name its region |
| The position | Approximate is enough. Rounded to 2 decimals, about 1 km, before it leaves the phone |
| Scheduled runs | A place name only: a run has no position, see [Location](location.md) |
| Units | From the phone: the temperature unit and the measurement system of its region. Celsius and km/h for most, Fahrenheit and mph in the US, Celsius and mph in the UK. No setting |
| Feels like | Shown when MET gives `apparent_air_temperature`, which `complete` does. Never worked out by the app |
| High and low of a day | The highest and lowest of the hourly values of that day, with the 6-hour highs and lows MET gives for it |
| Rain | A chance where MET gives one (the Nordic area), else the amount in mm or inches |
| Sky in words | From MET's symbol codes, by one table both phones carry |
| When MET fails | The tool takes the web route itself, so the model makes one call and gets one result, see [Sources](#sources). No error card |
| The step line | Left out when the weather is the only step; the card names its source and a tap on that line opens the step details |
| Tool block | A fixed description, the same bytes in every chat. The Open-Meteo address left the description of `web_search` |
| Decision model | The weather left the search question. A yes to the new weather question calls `weather` when the model answered without a tool |
| The base address | One internal setting, MET by default, so a weather address of one's own can come later beside the search services. No screen for it now |

## MET Norway's terms, as verified

Read on 21 December 2026, before anything was built.

| Rule | Where | What Caboose does |
|---|---|---|
| Every request names the app, with a website or an email, in `User-Agent`. A missing or generic one gets 403 | [Terms of service](https://api.met.no/doc/TermsOfService), [How to](https://docs.api.met.no/doc/locationforecast/HowTO) | The app's own agent, as for every other service: `Caboose/<version> (Android app; https://caboose.roundhouse.is/)`, on iPhone `(iPhone app; ...)`. Their examples use either a website or an email; the website is how to reach the project |
| No more than 4 decimals in a coordinate; 5 or more can be refused | Terms, How to | 2 decimals |
| Never ask again before `Expires`; after it, send `If-Modified-Since` with the stored `Last-Modified`; a 304 means keep the stored data | Terms, How to | A cache per rounded position, in memory: a fresh answer is used without a request, an old one is asked again with `If-Modified-Since`, and a 304 keeps it with the new `Expires` |
| A mobile app must not fetch while it is not in use, and should not refresh on every small move | Terms | The tool runs only when a turn calls it. Nothing fetches in the background, apart from a scheduled run the person set up |
| Below 20 requests a second in total across all installs; more needs an agreement | Terms | One request per question at most, fewer with the cache |
| Apps should go through a caching proxy; low-volume apps may ask directly, and a lot of traffic requires a proxy | Terms | Caboose has no server of its own (a non-goal) and is low-volume, so it asks directly. If its traffic ever grows large, the base address setting points the tool at a proxy |
| A proxy is recommended so that users' addresses are not revealed | Terms | Said plainly on the privacy page: MET sees the phone's network address, as every site the app reads does |
| Data under CC BY 4.0 and NLOD 2.0; credit MET Norway as the source, for example "Data from MET Norway"; a link is welcome; do not suggest endorsement or look made by Yr, NRK or MET | [Licence](https://api.met.no/doc/License) | The card ends with "Data from MET Norway". A tap opens the step details with the link to api.met.no. The words are the app's own and say nothing of MET beyond the source |
| Use `compact` unless more is needed | How to | `complete`, for the feels-like value, gusts and the chance of rain, which `compact` lacks |
| 203 means a product being retired, 429 means too many requests | How to | A 203 answer is used, since its data is valid. A 429, like any other error, moves on to the next source; nothing retries MET by itself |

Five real requests were made by hand on 21 December to see the format, with an identifying agent: a `compact` and a `complete` answer for a town in Bavaria, a `complete` one for a town in Norway, one 304 with `If-Modified-Since`, and one for an icon legend that does not exist there. The legend of the symbol codes is MET's own, from its weathericons repository. Outside the Nordic area `complete` has no chance of rain and no gusts; in Norway it has both.

## The request

`GET <base>/weatherapi/locationforecast/2.0/complete?lat=<lat>&lon=<lon>`, with `lat` and `lon` rounded half up to 2 decimals, and `-0.00` written `0.00`. `<base>` is `https://api.met.no` unless the internal setting says otherwise.

## Sources

The tool asks its sources in order, behind one small interface, `WeatherSource`, which other built-in tools can follow later. The first that answers gives the result; the step stays one step, "Weather for Ostrelde", with the source in its details.

| Order | Source | Result |
|---|---|---|
| 1 | MET Norway | The words and the numbers, so a card |
| 2 | A weather address of one's own | Later, beside the search services |
| 3 | The chat's own web search and one page read, done by the tool | Text with the search results and the page, and the site named. A page drawn for browsers cannot be read reliably, so no card. Only when the chat has web search: nothing is offered that the server does not have |
| None answers | | One plain line: the forecast cannot be had now |

A place the phone's geocoder does not know cannot be asked of MET, which needs a position, but the web search can still look for it by name.

## From numbers to words

Both phones follow these rules, and the shared vectors in `android/app/src/test/resources/weather.json` check them on each.

| Part | Rule |
|---|---|
| Now | The first entry whose hour has not ended. Its temperature, feels like, wind and gusts; the sky of its next hour, else of its next 6 or 12 hours |
| Today | The local day of now, in the place's time zone. Only the hours from now on: late in the evening it is the rest of the day |
| A day's high and low | The highest and lowest of its hourly temperatures and of the 6-hour highs and lows of its entries |
| A day's sky | The entry nearest to noon with a 6-hour sky, else with any sky |
| A day's rain | The highest chance of its entries. Without any chance, the sum of the amounts, each hour or 6 hours counted once |
| A day's wind | The highest wind of its entries |
| Next hours | The 6 hours after now that have a next-hour forecast |
| Coming days | The 6 local days after today |
| Rounding | Temperatures, speeds and chances half up to whole numbers; mm to one decimal, inches to two |
| Sky words | MET's English legend in lower case, for each code without `_day`, `_night` or `_polartwilight`. Two codes MET spells with a double s are read too. An unknown code gives no words, never a guess |
| Rain or snow | A sky code with snow in it labels the row Snow, every other Rain |
| Time zone | iPhone: the zone of the place from `CLGeocoder`. Android's geocoder gives none: the phone's own zone when the place is within 2 hours of it by its longitude, else a fixed offset from the longitude. The words name the offset, so the model knows which clock it reads |
| Asked day (`day`) | Trimmed and lowercased, then resolved against `now` in the place's time zone only after the place and zone are known. `tomorrow` is today + 1; full or short English weekdays (`monday`/`mon` ... `sunday`/`sun`) resolve to today if matching today, else the next match within today + 6; `YYYY-MM-DD` is accepted when between today and today + 6. Empty, `today`, unknown, unparseable, out of range, or a day not in the card's `days` all fall back to today with no focus, no error, and no second forecast. Tool result text for the model stays unchanged |

What the model reads, for the invented example:

```
Weather for Ostrelde, Nordmark, from MET Norway. Local time Monday 21 December 2026, 10:02 (UTC+01:00).
Now: 4 °C, feels like 1 °C, light rain, wind 14 km/h, gusts 25 km/h.
Today: high 6 °C, low 1 °C, rain chance 70%.
Next hours: 11:00 5 °C light rain 60%; 12:00 5 °C light rain 40%; ...
Tuesday 22 December (tomorrow): cloudy, 6 °C / -1 °C, rain chance 20%, wind 14 km/h.
...
The person sees these numbers on a card under your answer. Answer in one or two sentences.
```

The last line is part of the tool result, not of the system prompt, so the prefix stays byte-stable. The result is kept with the chat, so "and tomorrow?" is answered from it.

## The card

Drawn by the app from the numbers, never by the model, in the order of the mockups:

| Row | Shows |
|---|---|
| Head | "Weather · Ostrelde", and "As of 10:02"; in an older chat "As of Mon 21 Dec, 10:02" |
| Now | The temperature in large type, a sky icon that is decoration only, the sky in words, "Feels like 1°" |
| Today | "High 6° · Low 1°" |
| Rain or Snow | "70% chance", or "2.4 mm" |
| Wind | "14 km/h, gusts 25" |
| Next hours and 6 days | One row that opens: six hours with temperature and rain, then one row per day |
| Foot | "Data from MET Norway". A tap opens the step details. Not in Live |

When `day` resolves to a future day `d` in the card's `days`, the card focuses on `d` (today's card is unchanged):

| Row | Shows (focus card) |
|---|---|
| Day label | `Tomorrow` when `d` is today + 1, else short English weekday and day number (`EEE d`, e.g. `Fri 25`). Used for the main row, the Live three-part row, and copied/shared lines |
| Head | Unchanged (`Weather · Ostrelde`, `As of 10:02`) |
| Main summary | High temperature in large type (`6°`), focus day's sky icon (or now sky only when there is no focus day), capitalised sky words (`Cloudy`), and `Low -1°` |
| Day row | Label is the day label (`Tomorrow` or `Fri 25`); value is `High 6° · Low -1°` |
| Rain or Snow | `Snow` when the focus day's sky has snow, else `Rain`; `20% chance` where MET gives one, else amount |
| Wind | Highest wind of the focus day (`14 km/h`), no gusts |
| Hours and 6 days | Row reads `Hours and 6 days`. When opened, hours show up to 24 hourly entries for that local date from the same MET answer (entries with temperature and next-1h data, in time order) under `<dayLabel> · rain chance` when non-empty and all have chance, else `<dayLabel> · rain`. Coming days are unchanged |
| Saved card | Two optional persisted fields at the end: `focus` (`YYYY-MM-DD`, default null) and `focusHours` (list of hourly entries, default empty). Older saved cards without them load as ordinary today cards |

For a focus card, the screen reader hears: "Weather for Ostrelde, as of 10:02. Tomorrow, cloudy, high 6, low -1, 20 percent chance of rain. Wind 14 kilometres per hour." When sky words are empty, the sky and its comma are omitted; gusts are omitted; empty place names still begin with "Weather where you are".

At the largest text the sky moves under the temperature, the labels go above their values and the hours become rows; no strip scrolls sideways. A screen reader reads the card as one sentence, "Weather for Ostrelde, as of 10:02. 4 degrees, light rain, feels like 1. Today high 6, low 1, 70 percent chance of rain. Wind 14 kilometres per hour, gusts 25.", then the row that opens. A new card takes no focus.

| Where | Placement |
|---|---|
| Chat | Under the answer. With other steps the step line stays as it is |
| Live | In place of the finished step list, [on the buttons](live-room.md). Live is dark on both phones, so the card is too. The head says "MET Norway, 10:02" in one line, today, rain and wind share a row, and there is no foot, so the card is about a third lower. At the largest text each has its own row again |
| MET failed | No card: the answer comes from the web path inside the tool, and the step's details name the source |

## What leaves the phone

To MET Norway: a position rounded to about 1 km, or the coordinates of the place asked about, and the app's name and version. MET sees the phone's network address. A place name goes only to the phone's own geocoder, which is Google's or Apple's service, as for `location_read`. The privacy page says this in one sentence for both phones.
