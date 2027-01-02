---
type: Design
title: Weather
description: The built-in weather tool and its card on both phones, with MET Norway's Locationforecast as the source, what its terms ask and how Caboose meets them, how the numbers become words and a card, and what leaves the phone.
status: stable
tags: [design, weather, tools, cards, location, privacy, android, ios]
---

# Weather

"What is the weather today?" took three steps before: find where you are, search the web, read a page. Now one built-in tool, `weather`, asks MET Norway for a forecast and hands the model a short forecast in words. The app draws a fixed card from the same numbers. The approved proposal and its mockups are in `design/weather/`. The owner replaced its source, Open-Meteo, with MET Norway on 21 December 2026; everything else on the page holds unless this page says otherwise. The approved longer-forecast update (Proposal A) adds honest rain chance and amount together, a three-way metric switch (`Temperature`, `Rain`, `Wind`), and inline single-open day timelines inside `Hours and 6 days` with MET Norway's real step cadence.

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
| Rain | Honest labels: chance and amount shown together when MET gives both (Nordic area), amount only when chance is omitted, chance only when amount is omitted, `Not given` when both are absent. Legacy saved cards without `amountMm` never show `0 mm` beside a chance |
| Expanded card | `Hours and 6 days` everywhere. Segmented switch (`Temperature` by default, `Rain`, `Wind`) over vertical rows with monochrome bars, and inline single-open day timelines labelled by MET's actual step cadence (`Hourly`, `Hourly, then every 6 hours`, or `Every 6 hours`) |
| Sky in words | From MET's symbol codes, by one table both phones carry |
| When MET fails | The tool takes the web route itself, so the model makes one call and gets one result, see [Sources](#sources). No error card |
| The step line | Left out when the weather is the only step; the card names its source and a tap on that line opens the step details |
| Tool block | A fixed description, the same bytes in every chat. The Open-Meteo address left the description of `web_search` |
| Decision model | The weather left the search question. A yes to the new weather question calls `weather` when the model answered without a tool |
| The base address | One internal setting, MET by default, so a weather address of one's own can come later beside the search services. No screen for it now |
| Out of scope (v1) | No C/F toggle (units follow the phone), no wind direction, no relative humidity, no generated prose in the card, no bottom sheet or day-chip layout, and no extra API calls or model tokens |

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
| A day's rain | The highest chance of its entries (when MET gives one), and the total amount (`amountMm`, each 1-hour or 6-hour block counted once; null when omitted). Amount is kept even when chance is present |
| A day's wind | The highest wind of its entries, and the highest gust (`gust`) when MET provides gusts |
| Step parsing | Emit a `Step` only when `next_1_hours` exists (`span = 1`), else when `next_6_hours` exists (`span = 6`). Skip `instant`-only tail entries (both missing) and `next_12_hours`-only entries. Store per-day ordered steps (`Day.steps` on both phones, plus top-level `todaySteps` on iPhone) |
| Next hours (tool text) | The 6 hours after now that have a next-hour forecast (unchanged in what the model reads) |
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

Drawn by the app from the numbers, never by the model. Warm coal and paper surfaces, 1px rules, monochrome neutral bars, and decorative 2px-stroke sky icons paired with words. No blue, yellow or purple chart hues; Caboose red stays reserved for primary action and Live, and lamp colours stay reserved for state.

### Collapsed card

| Row | Shows |
|---|---|
| Head | "Weather · Ostrelde", and "As of 10:02"; in an older chat "As of Mon 21 Dec, 10:02" |
| Now | The temperature in large type, a sky icon that is decoration only, the sky in words, "Feels like 1°" |
| Today | "High 6° · Low 1°" |
| Rain or Snow | Honest rain label: "70% chance · 2.4 mm" when both exist, "0.14 in" when amount only, "40% chance" when chance only, or "Not given" when both are absent |
| Wind | "14 km/h, gusts 25" (gusts omitted when absent) |
| Hours and 6 days | Toggle row labelled `Hours and 6 days` everywhere, on both today and focus cards |
| Foot | "Data from MET Norway". A tap opens the step details. Not in Live |

When `day` resolves to a future day `d` in the card's `days`, the card focuses on `d` (today's card is unchanged):

| Row | Shows (focus card) |
|---|---|
| Day label | `Tomorrow` when `d` is today + 1, else short English weekday and day number (`EEE d`, e.g. `Fri 25`). Used for the main row, the Live three-part row, and copied/shared lines |
| Head | Unchanged (`Weather · Ostrelde`, `As of 10:02`) |
| Main summary | High temperature in large type (`6°`), focus day's sky icon (or now sky only when there is no focus day), capitalised sky words (`Cloudy`), and `Low -1°` |
| Day row | Label is the day label (`Tomorrow` or `Fri 25`); value is `High 6° · Low -1°` |
| Rain or Snow | `Snow` when the focus day's sky has snow, else `Rain`; follows the [honest rain rules](#honest-rain-rules) |
| Wind | Highest wind of the focus day (`14 km/h`), no gusts on the collapsed focus summary |
| Hours and 6 days | Row reads `Hours and 6 days`. When opened, the separate top hours block is omitted and `focusDay` auto-expands inline inside `Coming days` so that day's real steps appear once, never duplicated |
| Saved card | Optional persisted `focus` (`YYYY-MM-DD`, default null) and `focusHours` (default empty, kept populated alongside `steps`). Older saved cards without them load as ordinary today cards |

### Honest rain rules

Outside the Nordic area (such as Lakemont, Illinois), MET `complete` omits `probability_of_precipitation` and gives only `precipitation_amount`. Inside the Nordic area (such as Ostrelde, Nordmark), it gives both. Never merge, substitute, hide, or invent either number.

| Case | Data available (`amountMm` on days, `Step.mm` on steps) | Collapsed row (`Rain` / `Snow`) | Expanded day row (Rain tab) | Timeline step (Rain tab) | Screen reader phrase |
|---|---|---|---|---|---|
| Both present (e.g. Ostrelde) | `chance = 70%`, `mm = 2.4` | `70% chance · 2.4 mm` | `70% chance` and `2.4 mm` | `20% chance · 0.1 mm` | `70 percent chance, 2.4 millimetres of rain` |
| Amount only (e.g. Lakemont) | `chance = null`, `mm = 3.6` | `0.14 in` | `0.14 in` (quiet caption once under switch: `Chance not given here.`) | `0.04 in` | `0.14 inches of rain` |
| Chance only | `chance = 40%`, `mm = null` | `40% chance` | `40% chance` (never invent `0 mm`) | `40% chance` | `40 percent chance of rain` |
| Dry, both present | `chance = 0%`, `mm = 0.0` | `0% chance · 0 mm` | `0% chance · 0 mm` (empty bar track) | `0% chance · 0 mm` | `0 percent chance, 0 millimetres of rain` |
| Dry, amount only | `chance = null`, `mm = 0.0` | `0 in` | `0 in` (empty bar track) | `0 in` | `0 inches of rain` |
| Missing both | `chance = null`, `mm = null` | `Not given` | `Not given` | `Not given` | `rain not given` |

- **Legacy v0.29 cards:** earlier parsers stored non-optional `mm = 0.0` whenever `chance` was present on a `Day`, discarding the real amount. When `amountMm == null` and `chance != null` (including `mm == 0.0`), treat amount as not stored and show chance only (for example `70% chance`), never `0 mm`. On legacy saved cards (no stored `steps` / `todaySteps`), fall back to `mm` only when both `amountMm` and `chance` are null; on new cards with stored steps, `amountMm == null && chance == null` displays `Not given`.
- **Snow vs Rain:** a sky code containing `snow` labels the row `Snow`; otherwise `Rain`. The metric switch always stays `Rain`, while row labels inside the Rain tab switch to `Snow` on snowy days (for example `Wed 23: Snow 60% chance · 3.1 mm`).

### Expanded card (Proposal A)

| Part | Behaviour |
|---|---|
| Metric switch | 3-option segmented control: `Temperature` (default), `Rain`, `Wind`. Reuses Android's `Segmented` (`2dp` `C.text` pill border, inverse solid `C.text` fill with `C.bg` text on active, uppercase stencil `T.label` with `1sp` tracking at normal scale, normal case `15sp` with zero tracking at `bigText()`, automatic `FlowRow` `Chip` wrap with `Role.Tab` when words do not fit, `min-height: 48dp`) and its SwiftUI twin on iPhone (`2pt` `Ink.text` pill border, chip wrap at `isAccessibilitySize` or tight widths, `min-height: 48pt`). Controls `Next hours` (when shown) and all 6 coming days together. Active metric persists while mounted and resets to `Temperature` on fresh open. Swap uses a `220ms` opacity/size transition under normal motion, instant under reduced motion |
| Next hours (Today cards only) | On Today cards (`focus == null`), `Next hours · Hourly` (from Android `today.steps` / iPhone `todaySteps`) stays visible across all three metrics as vertical rows with decorative sky icon, clock time, bar, and active metric value (no 6-column grid). On future-day focus cards (`focus != null`), the top hours block is omitted and `focusDay` starts open inline inside `Coming days`. No duplicate 7th `Today` row is added |
| Coming days (6 rows) | Each row is a `48dp / 48pt` minimum control with decorative sky icon, short day (`Tue 22`), sky word (`Rain` or `Snow` on Rain tab; sky words on Temperature and Wind), monochrome proportional bar across the 6 days, active metric readout, and a disclosure chevron only when stored steps exist for that day |
| Bar scaling | **Temperature:** range bar positioned within the 6-day `[min, max]` span. **Rain:** if any displayed entry has `chance`, scale `0%` to `100%` by `chance` (`0%` leaves an empty track); if amount-only, scale to `max(amount)` with minimum floors of `5 mm` / `0.20 in` (daily), `3 mm` / `0.12 in` (6-hour blocks), and `1 mm` / `0.04 in` (hourly steps). **Wind:** scale to 6-day max wind with a minimum floor of `20 km/h` / `12 mph` |
| Inline day timeline | Single-open accordion: tapping a day row with stored steps expands its timeline directly underneath and closes any previously open day (future-day focus cards start with `focusDay` open). Inherits the active metric; switching metrics keeps the open day open and updates its rows immediately |
| Timeline headers | Labelled honestly by real MET step cadence: `<Day> · Hourly`, `<Day> · Hourly, then every 6 hours`, or `<Day> · Every 6 hours` |
| Mixed transition divider | On mixed days, insert a quiet rule reading `Every 6 hours from <HH:mm>` (or 12-hour clock equivalent), taken from the first `span = 6` step's actual local start time (never hardcoded `06:00`, since a run can end hourly steps at `14:00` before an `18:00` 6-hour step) |
| 6-hour interval labels | Explicit ranges from `step.at` to `step.at + span hours` in `card.zone`: `00:00-06:00`, `06:00-12:00`, `12:00-18:00`, `18:00-00:00` (24-hour) or `12 AM-6 AM`, `6 AM-12 PM`, `12 PM-6 PM`, `6 PM-12 AM` (12-hour). One midnight end convention (`00:00` / `12 AM`), never `24:00` |
| Hourly day windowing | When `hourlyCount > 8`, show 8 consecutive daytime hours starting at `06:00` (`06:00` to `13:00`) plus a dynamic `Show all <N> hours` toggle (never hardcoded `24`, because MET runs can supply 22 or fewer hourly entries). When `hourlyCount <= 8`, show every step with no toggle |
| Close controls | Tapping the open day header collapses it. When windowed or when more than 8 step rows are visible, a `Collapse <Day>` button (`48dp / 48pt`) sits at the bottom of the timeline |
| Metric details in timelines | **Temperature:** instant value at `at`, plus the 6-hour block range (`0° to 2°`) when `low` and `high` exist and differ. **Rain:** honest chance and/or amount for that 1-hour or 6-hour block, with a quiet note (`>= 14sp / 14pt`) on 6-hour days stating each amount is the total for that 6-hour block; `Chance not given here.` appears once under the switch in amount-only regions. **Wind:** speed at `at`, plus `, gusts N` whenever MET provides gusts (omitted when absent; no wind direction in v1) |
| Old saved cards | Metric switch still works on the 6 day summaries and on saved `hours` / `focusHours` for `Temperature` and `Rain`. On `Wind`, legacy `hours` / `focusHours` (which store no wind or gust) are hidden behind the quiet note `Hourly wind was not saved in this older forecast.` Days without stored steps omit the chevron and are not tappable, with the note `Step timelines were not saved in this older forecast.` Legacy chance rows without `amountMm` never show `0 mm` |

### Large text and screen readers

At large text (`bigText()` > 130% on Android, `isAccessibilitySize` on iOS):

- **No sideways scrolling anywhere** (no horizontal chip strip, no 6-column hour grid).
- **Metric switch:** normal case (`15sp` on Android, zero letter spacing). `"Temperature" + "Rain" + "Wind"` is 19 characters (under `Segmented`'s 20-character limit), so it stays a weighted pill row when it fits and wraps automatically into `FlowRow` `Chip` pills (`Role.Tab`, `min-height: 48dp / 48pt`) when narrow or enlarged.
- **Type and touch floors:** labels stay `>= 12sp / 12pt`, sentence notes stay `>= 14sp / 14pt` (`T.small` / `.small`), and every interactive control (expand row, metric buttons, day rows, `Show all <N> hours`, `Collapse <Day>`, source foot) keeps `min-height: 48dp / 48pt`.
- **Stacking:** timestamp moves under `Weather · <Place>`, sky words and `Feels like` move under the large temperature. Day rows stack (1) sky icon (capped at 1.5x, max `30dp / 30pt`) + day name + value, (2) sky words, (3) full-width monochrome bar (`4dp / 4pt` tall), (4) explicit secondary lines (such as `Chance: 20%` and `Amount: 0.2 mm`) and expand cue/chevron. Timeline rows stack time/interval + value on line 1, sky/detail/bar on line 2, with explicit `Chance ... · Amount ...` labels when both exist.

Screen reader behaviour (TalkBack and VoiceOver):

| Element | Spoken output and semantics |
|---|---|
| Summary block | Single merged sentence (`clearAndSetSemantics` / `.accessibilityElement(children: .ignore)`), speaking both chance and amount when both exist: `"Weather for Ostrelde, as of 10:02. 4 degrees, light rain, feels like 1. Today high 6, low 1, 70 percent chance, 2.4 millimetres of rain. Wind 14 kilometres per hour, gusts 25."` Amount-only example (Lakemont): `"Weather for Lakemont, as of 9:00 AM. 34 degrees, cloudy, feels like 28. Today high 39, low 27, 0.08 inches of rain. Wind 11 miles per hour."` Focus cards omit gusts on the collapsed summary (for example, `"Weather for Ostrelde, as of 10:02. Tomorrow, partly cloudy, high 6, low minus 1, 20 percent chance, 0.2 millimetres of rain. Wind 14 kilometres per hour."`). On all cards, empty sky words omit their comma, and an empty place name starts with `"Weather where you are"` |
| Decorative sky icons | Hidden (`contentDescription = null` on Android, `.accessibilityHidden(true)` on iOS) |
| Expand toggle | `"Hours and 6 days, collapsed"` / `"Hours and 6 days, expanded"` |
| Metric switch | `selectableGroup()` with `Role.Tab` and `selected` on Android (`.isSelected` tab buttons in a segmented group on iOS). Native semantics announce selection and position (`1 of 3`); do not bake `"selected, 1 of 3"` into the label |
| Tappable day rows | Merged button with `stateDescription = "Expanded"` / `"Collapsed"`; let native button semantics announce the tap hint (do not bake `"Double tap to expand."` into the label). Examples: `"Tuesday 22, partly cloudy, high 6, low minus 1, hourly steps."`, `"Tuesday 22, rain 20 percent chance, 0.2 millimetres, hourly steps."`, `"Friday 25, cloudy, high 3, low minus 2, every 6 hours."` Old saved day rows without steps are static text with no button role or tap hint |
| Timeline header | Heading (`Section` / `.isHeader`), e.g. `"Tuesday 22, hourly"`, `"Wednesday 23, hourly, then every 6 hours"`, or `"Friday 25, every 6 hours"` |
| Timeline rows | Merged single line with time (or range), sky when present, and the **active metric only**. Temperature: `"09:00, light rain, 3 degrees."` / `"06:00 to 12:00, light rain, 2 degrees, range 0 to 3."` Rain: `"09:00, light rain, 20 percent chance, 0.1 millimetres."` / `"06:00 to 12:00, light rain, 40 percent chance, 0.5 millimetres."` Wind: `"09:00, light rain, wind 13 kilometres per hour."` (append `", gusts ..."` when present) |
| Collapse footer | `"Collapse Tuesday 22"`. Activating it returns focus to the `Tuesday 22` day row instead of jumping to the top of the thread |
| Focus stability | New cards, opening the card, and switching metrics never move focus away from the tapped control and never use an infinite live region |

### Placement and Live card

| Where | Placement |
|---|---|
| Chat | Under the answer. With other steps the step line stays as it is |
| Live | In place of the finished step list, [on the buttons](live-room.md). Live is dark on both phones, so the card is too. Collapsed Live stays compact: head says `MET Norway, 10:02` in one line, today, rain and wind share a 3-part row, and there is no foot. When both rain chance and amount exist, line 1 shows `70% chance` and a quieter second line (`T.small` / `C.text2` on Android, `.small` / `Ink.soft` on iPhone) shows `2.4 mm`. Expanding Live reuses the same metric switch and inline day timeline directly inside Live's scrolling area (no modal sheet over the turntable or End button). At the largest text each summary part takes its own row again |
| MET failed | No card: the answer comes from the web path inside the tool, and the step's details name the source |

## Data model and compatibility

Only optional fields are added; existing persisted fields stay untouched so old chats and backups decode cleanly.

| Field | Location | Type (Kotlin / Swift) | Default / Null | Purpose |
|---|---|---|---|---|
| `steps` / `todaySteps` | Android `Day` (covers `today` and `days`); iPhone `Day` plus top-level `todaySteps` on `WeatherCard` | `List<Step> = emptyList()` / `[Step]? = nil` | empty / `nil` | Ordered 1-hour and/or 6-hour steps for that local date (`next_1_hours` -> `span = 1`, else `next_6_hours` -> `span = 6`; skips `instant`-only tails and `next_12_hours`-only entries). Separate `todaySteps` is needed on iPhone because `WeatherCard` has no `today: Day` struct |
| `gust` | `Day` (iPhone already has top-level `gust` for today) | `Double? = null` / `Double? = nil` | `null` / `nil` | Max gust speed (m/s) for the day when MET provides gusts |
| `amountMm` | Android `Day` (covers `today` and `days`); iPhone `WeatherCard.Rain` (covers top-level `rain` and every `Day.rain`) | `Double? = null` / `Double? = nil` | `null` / `nil` | True total precipitation (mm), kept even when `chance != null`. Null distinguishes missing/unrecorded from `0.0` |
| `Step.at` | `Step` | `Long` / `Date` | required | Start instant of the step |
| `Step.span` | `Step` | `Int = 1` / `Int? = nil` | `1` | Step length in hours (`1` for `next_1_hours`, `6` for `next_6_hours`) |
| `Step.temp` | `Step` | `Double` / `Double` | required | Instant air temperature (°C) at `at` |
| `Step.high` / `low` | `Step` | `Double? = null` / `Double? = nil` | `null` / `nil` | Block min/max from `next_6_hours` when present |
| `Step.sky` | `Step` | `String? = null` / `String? = nil` | `null` / `nil` | MET symbol code for decorative icon and sky words |
| `Step.chance` | `Step` | `Int? = null` / `Int? = nil` | `null` / `nil` | Precipitation probability (%) when MET provides it |
| `Step.mm` | `Step` | `Double? = null` / `Double? = nil` | `null` / `nil` | Precipitation amount (mm) for this 1-hour or 6-hour block; null when omitted |
| `Step.wind` | `Step` | `Double? = null` / `Double? = nil` | `null` / `nil` | Wind speed (m/s) at `at` |
| `Step.gust` | `Step` | `Double? = null` / `Double? = nil` | `null` / `nil` | Wind gust speed (m/s) at `at` when MET provides it |

Backward-compatibility rules on both phones:

- **Android (`kotlinx.serialization`):** new properties carry default values so older saved JSON decodes cleanly; keep `ignoreUnknownKeys` safe on downgrade paths where supported.
- **iPhone (Swift `Codable`):** synthesized `Decodable` throws `keyNotFound` for non-optional properties even when they have Swift defaults (such as `var span: Int = 1`), so newly added properties on `WeatherCard`, `Day`, `Rain`, and `Hour` are optional (`?`) or decoded via explicit `decodeIfPresent`. Both phones carry unit tests decoding v1 fixtures from disk.
- **Transition fields:** `hours` and `focusHours` stay populated so callers outside the card view keep working; `day.steps` (plus Android `today.steps` / iPhone `todaySteps`) is the source of truth when present.
- **Legacy `Day.mm` / `Rain.mm`:** on legacy saved cards (no stored `steps` / `todaySteps`), when `amountMm == null`, fall back to `mm` only if `chance == null`. When `chance != null && amountMm == null` (including legacy `mm == 0.0`), display chance only. On new cards with stored steps, `amountMm == null && chance == null` displays `Not given`.
- **Legacy `Hour` wind gap:** existing `WeatherCard.Hour` stores no `wind` or `gust`; hide legacy hourly rows on `Wind` and show `Hourly wind was not saved in this older forecast.`

Shared test vectors in `android/app/src/test/resources/weather.json` cover Nordic chance + amount, US amount-only, mixed `1h -> 6h` transition days with dynamic divider start times, pure `6h` days using `18:00-00:00` / `6 PM-12 AM`, skipped `instant`-only tails, `<24h` tomorrow days using dynamic `Show all <N> hours`, chance-only and missing-both rain cases, and legacy v1 JSON without `steps` or `amountMm` (`chance != null, mm = 0.0`). Both phones share the same `halfUp` rounding, `Rain` / `Snow` switching, `Chance not given here.` caption, 12-hour/24-hour interval strings, and spoken sentences. Icons are monochrome outlines matching each platform's own set (`Ic.*` on Android, SF Symbols on iPhone), always decorative.

Cost and size (compact JSON measured on the invented 63-step Ostrelde forecast, without wind direction): stored JSON goes from ~1.4 KB (today, no `focusHours`) or ~3.2 KB (focus, 24 `focusHours`) to ~8.7 KB. Network calls stay at 1 MET request per question (cached by `Expires`), tool text and model tokens are unchanged (~900 characters), and the byte-stable system prefix is untouched.

## What leaves the phone

To MET Norway: a position rounded to about 1 km, or the coordinates of the place asked about, and the app's name and version. MET sees the phone's network address. A place name goes only to the phone's own geocoder, which is Google's or Apple's service, as for `location_read`. The privacy page says this in one sentence for both phones.
