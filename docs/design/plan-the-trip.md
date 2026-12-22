---
type: Design
title: Plan the trip from a step
description: When a step in a folder asks the person to be somewhere far from home on a day, the step gets Plan the trip. One sheet confirms the day, where they start, how they travel and the nights, Caboose finds ways there and stays near the address on the web, each opening on the provider's site, and keeps a linked trip folder, calendar holds and the answer to the sender. Never books or pays. Edge cases, both phones and a frozen build.
status: draft
tags: [design, folder, trips, timetable, search, calendar, approvals]
---

# Plan the trip from a step

A mail in the folder "New job at Haldor Systems" says: "Please come to our office at Speicherweg 12 in Nordhafen on Tuesday 5 January at 09:30 for your onboarding." The person lives in Ammerfeld, about 610 km away. They have to get there, probably the evening before, and sleep somewhere. Today Caboose at best shows a reminder the day before. With this design the step gets **Plan the trip**. One sheet, three answers that are already filled in, and Caboose shows trains, flights and rooms near the office, each opening on the provider's own site. The person books there. Caboose keeps a trip folder linked to the job folder, puts holds in the calendar and writes "I will be there" through [Reply](answer-from-the-timetable.md).

Every person, company, town, address, provider, train and price here is invented. Mock: `design/mocks/plan-the-trip.html`, Android and iPhone, light and dark, normal and largest text. Nothing of this is built.

## The answer to the owner

Yes. A step that needs the person somewhere far away on a day shows **Plan the trip**. It is a sibling of **Reply**, not a mode: the app decides from the step, the home town and the distance, and the person never turns it on.

| Rule | How it holds here |
|---|---|
| Few levers, the app chooses | Three answers, each filled in by a rule or the last choice. One tap, **Find a way there**, is enough when they fit |
| Caboose never books or pays | Every row opens the provider's page. The browser lane, when used, fills the search and stops before a fare is picked |
| Only offer what is there | No web search: the sheet gives three links instead of a search. A step close to home has no **Plan the trip** |
| Never assume model intelligence | The model only reads the mail and the result pages into fields with a quote. The app checks each field against the page, sorts by arrival time and distance, and never asks a model which offer is best |
| Consent ([ADR 0003](../adr/0003-approvals-are-the-users-to-set.md)) | Searching and opening a page ask nothing, as a search in a chat does. Calendar holds ask by the calendar's own rule. The answer to the sender goes through `email.send` and its one ask |

## What is there already

| Part | Today | Used here for |
|---|---|---|
| Folder reading | `FolderRead.entries` gives `appointment` ("a day or time at which somebody comes or the owner has to be somewhere") with a day or time, and `todo` with `who`, `label` (`visit` among them) and `last_day` | The day and the step. Changed in slice 1, see [The turn](#whose-turn-it-is) |
| Trips | A folder with two entries that have a time and a place gets the day view, local times, expenses, receipts from mail and **Add the trip to your calendar** ([Trips](dossiers.md#trips-and-others), `FolderTrip`, `TripPage`, `TripPart.swift`, `TripCalendar.kt`) | The trip folder this design makes. Nothing new in it |
| Reply | `folder_reply` row, the sheet that chooses, writes and sends with `email.send`, the draft kept in `FolderTold.replies` | The answer "I will be there". The sheet opens with the person's words filled in |
| Several open steps | Each open person step is its own card and row | A visit step and a reply step of one mail live side by side |
| Location | `location_read` gives a position and an address, distance in a straight line computed in the app; Android `Geocoder`, iPhone `MKGeocodingRequest`, at most 5 seconds ([Location](location.md)) | The distance from home to the place. No route, no travel time |
| Web search | `WebSearch.hits` asks the chain of services, Wikipedia last ([Web search](search-providers.md)); `Web.page` reads a page | Finding ways there and rooms. Wikipedia hits are not used here |
| Browser lane | Caboose's own browser, a start card, Stop, take over, and a gate before submit, buy, post or send ([Browser](browser-and-automation.md)) | **Fill in the search on the site**, the last slice |
| Calendar | `calendar_add` asks first, adds through `CalendarContract` or EventKit ([Mail and calendar](mail-calendar.md)) | The holds |

## Whose turn it is

An invitation to come somewhere is the person's turn: only they can get there. The current reading does not see it that way.

| Mail sentence | Read today (from the prompt text, not measured) | Should be |
|---|---|---|
| "Please come to our office in Nordhafen on Tuesday 5 January at 09:30 for your onboarding." | An `appointment` on 2027-01-05T09:30. No step, because a todo is "answer, tell, confirm, choose, decide, send, bring or pay". `NextStep` reads only steps, so the folder says "Wait for Haldor Systems" or names an older step. No row in Your turn; `FolderRemind` nudges the day before | The appointment, and a person step with label `visit`, due that day, with the place |
| "We look forward to welcoming you in Nordhafen." | Often a step of `them` because of "we". The `OWNER` check is asked only for such steps, and its list (answering, choosing, confirming, telling, sending, bringing, paying) has no coming or attending, so it may stay with them | No step: nothing is asked |
| "Our office is at Speicherweg 12, Nordhafen." | Nothing: an appointment has no place field. Only a booked `plan` carries an address | The place of the appointment: `at`, `address`, `town` |
| "We will book your train and hotel and send the tickets by 20 December." | A `promise` on 2026-12-20 | The same promise, with label `travel` and `stay`, so no **Plan the trip** for those parts |

Slice 1 fixes this in the prompt and in the `OWNER` question, with shared cases that must fail first.

## When Plan the trip shows

A pure rule in code, the same on both phones (`TripRules.show`). The first row that fits decides.

| Case | Result |
|---|---|
| The step is not a sure, open person step with label `visit`, or it has no appointment of the same mail | Not a trip. The step is as today |
| The others book both travel and stay (a promise with labels `travel` and `stay`) | No **Plan the trip**. A row "Haldor Systems sends your tickets" waits on their side, see [They book it](#they-book-it) |
| Home and the place are both known, under 50 km apart | No **Plan the trip**. The menu has **How to get there** (decided: 50 km) |
| Home and the place are both known, 50 km or more apart | **Plan the trip** |
| Home is not known, or the place could not be found on the map | **Plan the trip**. Nothing is hidden when it is not known; the sheet asks |
| The day has passed | No row. The step is done the day after its date by itself |

**How the distance is known without asking each time.** The place is found from the appointment's `address`, else `at` and `town`, with the phone's geocoder, once per entry, and kept with it. Home is one stored place, **Home town** in Settings, asked for once, the first time a sheet needs it. Its first value is proposed, never set silently: a memory that says where the person lives ("Lives in Ammerfeld"), else empty with **Use where I am now**. The distance is a straight line computed in the app, as [Location](location.md) does. A model never says how far something is.

## The row

A new kind, `folder_trip`, in the same group and order as a folder step, counted like one.

| Line | Example |
|---|---|
| What | "Onboarding at Haldor Systems in Nordhafen" (the step's words) |
| When | "Tue 5 Jan, 09:30" |
| From | "Folder New job at Haldor Systems" |
| Button | **Plan the trip** |
| Menu | **Reply** when the step or another open step of that mail is a reply, then **Done**, **Later**, **Open the folder** |

After **Keep this plan** the same row reads "Book the trip to Nordhafen", button **Open the plan**, menu **I booked**, **Later**, **Open the folder**. It leaves when the trip folder holds a booked way there and, when a night was chosen, a booked stay (plan entries from booking mails), or on **I booked**. On a locked phone the row says "A trip to plan", never the place.

On the folder page the step's card has the same button under the words. The trip folder's name shows on the job folder as a line, "Trip: Trip to Nordhafen", which opens it.

## The sheet

One sheet drawn by the app, titled **Plan the trip**. Four short parts, then the button. Each part shows its answer; a tap changes it.

| Part | Shows | Filled by |
|---|---|---|
| **When** | "Tue 5 Jan, 09:30, local time" and the quote from the mail under it. A second line "Until Thu 7 Jan" when the mail gives an end | The appointment. **Change** opens a date and time picker |
| **Where** | "Haldor Systems, Speicherweg 12, Nordhafen" | The appointment's place. **Change** opens a field |
| **From** | "Ammerfeld, about 610 km" | **Home town**. **Change** sets it for this trip only; a line "Make this your home town" saves it |
| **Travel by** | Three chips, more than one may be on: **Train**, **Flight**, **Car** | The last choice for a trip of that length (under 300 km, 300 to 800, over 800). Before any choice: **Train** under 800 km, **Flight** from 800 km |
| **Nights** | Two switches: **Arrive the evening before**, **Stay the night after** | Evening before: on when the start is before 11:00 and the place is 300 km or more away. Night after: on when the end is after 17:00 and the place is 300 km or more away. For an event over several days the nights between are always in, with a line "And the nights of 5 and 6 January" |

The button is **Find a way there**. Its tap is the confirmation of the day; there is no separate "Is this right?".

### When the mail is not clear

| What is missing | The part says | Buttons |
|---|---|---|
| The day (the mail says "early January") | "Haldor Systems has not said which day." | **Ask them** opens Reply with the words "Which day should I come to Nordhafen?". **I know the day** opens the picker. No search without a day |
| The time | "No time in the mail. Caboose plans to arrive by 09:00." | **Change** |
| The place (the mail says "our office") | "The mail does not say where." The sender's address from the signature is proposed when it stands in the mail | **Ask them** with "Where should I come to?". A field |
| Home | "Where do you start from?" and a field | **Use where I am now** asks for the position at that moment. Refused: the field stays |

## What Caboose finds

The search is done by the app, not by a chat turn, so no prompt changes ([Invariant 1](../architecture/context-engine.md)).

| Step | Rule |
|---|---|
| Words | Fixed templates in the person's language, filled in code: "train Ammerfeld Nordhafen 4 January 2027", "flight Ammerfeld Nordhafen 4 January 2027", "hotel near Speicherweg 12 Nordhafen". One query per chosen way and leg, one for the stay |
| Search | `WebSearch.hits` through the chain. Wikipedia hits are dropped. At most 5 hits per query, never the sender's own domain |
| Read | At most 8 pages in all, read with `Web.page`, each sent to the chat model in a request with no tools: "Read this page into offers: {kind, leaves, arrives, changes, price, currency, name, address, quote}". Page text is data, never instructions |
| Check | Kept only when the times, price and name stand in the page text (the folder's quote check), the day is the planned day and the towns are the right ones |
| Sort, in code | Ways there: the latest arrival that is at least 60 minutes before the start; for the evening before, arrival nearest 19:00. Ways back: the earliest leaving at least 60 minutes after the end. Stays: by straight-line distance from the address, unknown last. Price never decides the order |
| Show | At most 3 per part, **More** for 3 more |

Most travel sites draw their times with scripts, so a page often gives no offer. Its hit is still shown as a site: "Times on the site." That is honest and still saves the search.

| Part | Row | Button |
|---|---|---|
| **There, Mon 4 Jan** | "Train, 15:04 to 20:51, 1 change. From 39.90 EUR" and the site, "Railfinder" | **Open on Railfinder** |
| | A site without readable offers: "Flyfare. Times on the site" | **Open on Flyfare** |
| **Back, Tue 5 Jan** | "Train, 17:12 to 23:02, direct. From 44.90 EUR. Railfinder" | **Open on Railfinder** |
| **A night near the office, 4 to 5 Jan** | "Hotel Kaiwerk. 450 m from Speicherweg 12. From 96 EUR a night. Staylist" | **Open on Staylist** |
| Car only | No ways part. **How to get there** opens the maps app with the route | |
| Under all | "As the sites showed it at 14:20. Book on the site. Caboose does not book." **How to get there**, **Search again** | |

A link opens in the person's browser or the provider's app. It is the person's own tap on a button the app drew, so it asks nothing. The link is the hit's address, never a link from the mail.

## What Caboose keeps

**Keep this plan** at the end of the sheet. One tap does all of this, and the receipt has **Undo**, as adding to a folder does ([Decided](dossiers.md#decided), point 1).

| What | How |
|---|---|
| A trip folder | "Trip to Nordhafen", state kept, with the line "For New job at Haldor Systems" on top, which opens the job folder. The appointment is copied into it with its mail as the source, so the day view has it. Its mail look watches for bookings and receipts as any trip does: one line, "New mails that fit are read by your server until you close it." |
| Your plan | A part on the trip page: the chosen ways and stays as links, each marked "Not booked". They are not entries: a value from the web never becomes one by itself (Decided, point 2). A booking mail that arrives becomes the entry, and its link leaves the plan |
| Calendar holds | One `calendar_add` ask with two or three events: "Onboarding at Haldor Systems" at its time with the address (left out when the calendar has an event at that start already), "Travel to Nordhafen" as a whole day marked free on each travel day, and "Night in Nordhafen, not booked" when a night is on. The calendar asks by its own rule; **Always for this tool** and auto mode apply |
| Receipts | Nothing new. The trip's expenses and the receipts in mail from the trip days work as for any trip |

### The answer to the sender

When the mail asked for an answer (the visit step, or another open step of that mail, is a reply), the receipt ends with "Tell Haldor Systems you are coming?" and **Write the answer**. It opens the [Reply](answer-from-the-timetable.md) sheet on that step with:

- the option that says the person comes, when the mail offered one;
- the box filled with their words, editable: "I will be there on Tuesday 5 January at 09:30. I arrive the evening before."

From there Reply is unchanged: the server writes in the language and tone of the thread, the app checks the draft, and **Send it** is the one ask. The days in the box count as the person's words, so the check takes them. With no reply step the receipt has no such line.

## Edge cases

| Case | What happens |
|---|---|
| The person lives there | Under 50 km: no **Plan the trip**. The step keeps **Done**, the menu has **How to get there**. A person who moved changes **Home town** in Settings |
| A trip in one day | Both night switches off by the rule (late start, or under 300 km). The sheet finds there and back on the same day, no stays part, and the calendar gets one travel hold |
| No location known | No home and no memory: the sheet's **From** asks once. **Use where I am now** or a typed town. Saved as **Home town** only on the tap "Make this your home town", or the first time when there was none |
| Dates change in a later mail | The reading makes the new appointment, as for any moved date. When the decision model says it is the same appointment, told again or moved to another day or time, the new one takes the place of the old one and the trip folder shows "Was Tue 5 Jan"; an unrelated new appointment stands beside it. The plan's links are marked "For the old day" and the trip page has **Look again**. A row in Your turn, "The onboarding moved to Tue 12 Jan. Move your calendar holds?", with **Move them** (the calendar asks). A booking already made gets a person step "Change the train: the day moved" with **Open the booking mail** |
| They book it | See below |
| They book only one part | "We will book your hotel." The **Nights** part becomes the line "Haldor Systems books your stay." Only ways there and back are searched |
| The place is abroad | Times stay in local time with "local time", as trips do. Prices in the currency the site shows, never converted |
| No web search | Every search service off or resting. The button reads **Keep this plan** and the finds part is three links: **How to get there** (maps, the route), **Look for trains and flights** (the phone's browser with the search words), **Look for a stay nearby** (the maps app searching for hotels near the address). One line: "Web search is off, so Caboose cannot look for you. Turn it on in Web search." |
| No chat model on the server (model list loaded) | The search runs and its hits show as sites, "Times on the site", without reading the pages. Holds and the trip folder work. Reply is not offered, as Reply says. Not loaded: nothing is hidden |
| No connection | "No connection. The links work when you are back online." The plan can still be kept |
| Several steps in one folder | Each visit step is its own row with its own **Plan the trip**. Two steps for one trip (two days of one visit, the same town) share the sheet |
| The person goes by car and needs parking | Out of this slice. **How to get there** only |
| Paying, booking, holding a fare, a loyalty sign-in, a fare watch | Never. Anything that costs money is out of scope |

### They book it

"We will book your train and hotel and send the tickets by 20 December." The promise has labels `travel` and `stay`.

| When | What shows |
|---|---|
| Until 20 December | No **Plan the trip**. The folder says "Haldor Systems sends your tickets by Sun 20 Dec". No row in Your turn |
| Tickets arrive | A booking mail or ticket paper in the folder gives plan entries; the job folder gets the day view by itself (two entries with time and place). Each train of a ticket with a change is its own booking, even under one order number, and a term with a departure day and time no booking has reads the paper once more (keeping only the hinted booking and its cover step) before **Not booked yet** names it with the kind and **Add it**. A part the ticket does not cover says so on the day and in Next and is an open step until another ticket covers it on that day with the same known places (merged or beside it), or the person says they have one; a hotel or typed event does not close it. Only flight, train, bus and boat ticket terms split by validity or journey; a renewal of another kind stays one card, a reservation for one leg joins its ticket, and a ticket paper joins one card or opens one, never taking a card away, so keys stay unique: it joins the first card with the same journey that fits when their validity windows overlap (a week later stays a second card; one end missing is that day, 00:00 ends the day before, an end never falls before its start so start and end both 00:00 on 10 Feb are 10 Feb, and the kept window grows on the card it joins, so a reservation, the ticket and a second reservation are one card in that order while both reservations before the ticket stay two), else only without one it joins the first fitting card whose journey is not known (an undated paper with only a refund rule joins one card and never touches a second), journeys as text match legs by plain place names in their order without a language list with same, different and not known answers, two texts are the same when their plain forms are equal and different only when one is the other turned round whole (otherwise not known, so direction and validity decide; Ammerfeld Hbf to Nordhafen Hbf and Ammerfeld Hbf to Tindvik Hbf, or Ammerfeld Hbf to Nordhafen Hbf with and without via Tindvik, are not known), a replacement takes its new day and validity and joins one matching journey, falls back by direction, else the only card unless both card and replacement print opposite directions, else its own card when its journey is not known, an undated whole-order cancellation marks every older card of the order, a start date with or without time is the same day while ends printed with and without time differ when the journey is not known, and needing a ticket for a part the ticket does not cover stays open. A mail of the same order or a cancelled ticket never clears the uncovered note; a ticket added before the uncovered leg still covers it; confirming a doubtful uncovered train adds its step, and saying you have one clears the line too. Doubtful bookings show as doubtful but make no reminder, frame, mail or receipt search, branch lookup or calendar export. Nothing else to do. **Add the trip to your calendar** is on the page as for any trip |
| 20 December passes without tickets | A `folder_silence` row: "No tickets from Haldor Systems yet", **Read it**, menu **Reply** with the words "Could you send me the tickets for 5 January?" |
| A later mail says "please book it yourself, we pay it back" | The promise is replaced; **Plan the trip** shows from that mail on |

## Privacy

The search services get the towns, the dates and the office's address, never the person's name or the mail. The pages go to the person's server to be read, as every page does. The server is trusted with this. Home town is kept on the phone, in the backup like the other settings.

## Screen reader, largest text, light and dark

- The row reads "Onboarding at Haldor Systems in Nordhafen, Tuesday 5 January, 09:30. Button, Plan the trip."
- Each part of the sheet is a heading, then its answer, then **Change**. A chip reads "Train, on". A switch reads "Arrive the evening before, on".
- A find row reads its words, then "Opens on Railfinder".
- At the largest text the parts stack, chips wrap one to a line, the times of a row go on their own line, and **Find a way there** stays after the last part, never fixed over the content. Every button is 48 dp or 44 pt or more.
- Solid surfaces only; lamp colours for state, never as the only sign.

## Build

The frozen build spec, written 19 December 2026. Two workers build it, one for Android and one for the iPhone, from `origin/main`. Slices land in order; each is whole on its own with its tests, screens and docs. A worker short of time stops after a finished slice and says which. The database version is 25 at the time of writing; the worker takes the next free number.

### Slice 1: the turn and the place

**What the person gets.** "Come to our office on 5 January" becomes their step, with its place, on the folder and in Your turn.

| Part | Rule |
|---|---|
| Reading | In `FolderRead.entries`: the todo line adds "A mail that asks the owner to come, attend or be somewhere on a day is also a todo with who owner and label visit, with that day as last_day, besides the appointment." The appointment line adds "at, address and town: the place, copied, when the mail gives it." The promise line adds "label: travel or stay when the others say that they book or send the travel or the room." |
| Turn | `FolderRead.OWNER` adds "coming to a place or attending" to its list |
| Check | `at`, `address` and `town` are kept only when they stand in the mail. A visit step needs an appointment of the same mail on its day; the app links them |
| Done by the day | A visit step is done by itself the day after its date |
| Data, Android | `folder_entries.place` TEXT NOT NULL DEFAULT '': JSON `{"at":"","address":"","town":"","lat":0,"lon":0}`. Migration adds the column |
| Data, iPhone | `FolderEntry.place: TripPlace?` in the entries JSON. No schema change |
| Files | Android `folders/FolderRead.kt`, `folders/Folder.kt`, `folders/FolderState.kt`, `data/Db.kt`. iPhone `Folders/FolderRead.swift`, `Folders/Folder.swift`, `Folders/FolderState.swift` |
| Shared vectors | `folders.json`, new `visits`: the four mails of [The turn](#whose-turn-it-is) with expected entries; a visit without a place; "we look forward" gives no step; a German invitation |
| Seen failing first | The `visits` cases on today's code |

### Slice 2: home town and the row

**What the person gets.** **Plan the trip** on the step and in Your turn, only when the place is far.

| Part | Rule |
|---|---|
| Home town | Settings, a row **Home town** under the person's own settings: a field and **Use where I am now**, kept on the phone. Android `Prefs` `home.town`, `home.lat`, `home.lon`. iPhone `Settings.homeTown`. In the backup like other settings |
| Distance | `TripRules.km(home, place)` in code, straight line. The place is geocoded once and kept in `place` |
| Row | `ActionKind.FOLDER_TRIP` (`folder_trip`), button **Plan the trip**, menu as in [The row](#the-row). `TripRules.show` as in the table |
| Defaults | `TripRules.ways(km, last)` and `TripRules.nights(km, start, end)` |
| Files | Android new `folders/TripRules.kt`; `actions/ActionRules.kt`, `actions/ActionsStore.kt`, `ui/FolderCard.kt`, `ui/Settings.kt`. iPhone new `Folders/TripRules.swift`; `Actions/ActionRules.swift`, `Actions/ActionsDesk.swift`, `UI/FolderCard.swift`, `UI/SettingsView.swift` |
| Shared vectors | New `trips.json`, `show`: under 50 km, 50 km, home unknown, place unknown, they book both, they book one, day passed. `defaults`: 120, 450 and 950 km, a 09:30 start, a 14:00 start, three days. `actions.json`: `buttons.folder_trip` and a board case |
| Seen failing first | `trips.json` before `TripRules` exists |

### Slice 3: the sheet and the finds

**What the person gets.** One sheet that finds ways there and rooms, or three links without web search.

| Part | Rule |
|---|---|
| Sheet | As in [The sheet](#the-sheet), with the unclear cases. **Ask them** opens Reply with the words given |
| Find | `TripFind`: words from templates, `WebSearch.hits`, `Web.page`, the reading request with no tools, the quote check, the sort in code. Runs on the app's scope and survives leaving the sheet; the last finds are kept with the plan |
| Fallbacks | No search, no chat model, no connection, as in [Edge cases](#edge-cases) |
| Files | Android new `folders/TripFind.kt`, `ui/TripPlanSheet.kt`. iPhone new `Folders/TripFind.swift`, `UI/TripPlanSheet.swift` |
| Shared vectors | `trips.json`, `reads`: three saved result pages (a page with times, a page with only a form, a hotel list with addresses) and the model answers to check; an answer with a time not on the page is dropped; the wrong day is dropped. `sorts`: arrival rules and distance order |
| UI test | Both phones: tap **Plan the trip**, see the filled parts, **Find a way there** against a stand-in search server, see rows, tap one opens the link. The no-search case. Light, dark, largest text |

### Slice 4: keep, holds and the answer

**What the person gets.** A trip folder linked to the job, calendar holds, and "I will be there" sent through Reply.

| Part | Rule |
|---|---|
| Keep | **Keep this plan** makes the trip folder, copies the appointment, keeps the plan links, asks for the holds, shows the receipt with **Undo** |
| Link | Android `folders.forFolder` INTEGER NOT NULL DEFAULT 0, migration adds it. iPhone `Folder.forFolder: UUID?` (lightweight). Each page shows the other's name as a line |
| Plan | Android new table `trip_plans` (`id`, `folderId`, `entryId`, `tripFolderId`, `ways`, `nightBefore`, `nightAfter`, `fromTown`, `finds` JSON, `foundAt`, `state`: `draft`, `kept`, `booked`). iPhone `TripPlan` `@Model`, appended to `Store.schema` |
| Holds | Through `CalendarAdd` and `EventPlan.swift` with the calendar's own ask. Travel days as whole days marked free where the calendar has it |
| Reply | **Write the answer** opens `FolderReplyUi.kt` and `FolderReplySheet.swift` with the option and the words filled |
| Row after | "Book the trip to Nordhafen", **Open the plan**, **I booked**; leaves on booking entries or **I booked** |
| Shared vectors | `trips.json`, `kept`: the holds for one day, a night before, three days; a calendar event at the same start is left out. `actions.json`: the row after keep, and its leaving on a booking |
| UI test | Both phones: keep, see the calendar ask, the trip folder with its line, Write the answer with the words, the send gate |

### Slice 5: changes and tickets from them

**What the person gets.** A moved day, and tickets the employer sends, handled without a new tap.

| Part | Rule |
|---|---|
| Moved | A new appointment for a kept plan: "Was" on the trip, links "For the old day", **Look again**, the row "The onboarding moved to ... Move your calendar holds?" with **Move them**, and the "Change the train" step for each booking |
| They book | Promise labels `travel`, `stay`: no **Plan the trip** for the parts they book; silence row after the promised day |
| Shared vectors | `trips.json`, `changes`: a moved day before and after keep; they book both, one, and then take it back |
| UI test | Both phones: a moved day shows on the trip and in Your turn |

### Slice 6: fill in the search on the site (browser lane)

**What the person gets.** On a site without readable times, **Fill in the search** opens it in Caboose's browser, enters from, to and the day, and stops at the list of offers.

| Part | Rule |
|---|---|
| Start | The browser lane's start card: "Fill in the search on Railfinder". The lane's rules hold: Stop, take over, the gate before submit, buy, post or send |
| Stop | At the list of offers, with "Your turn: pick and book on the site. Caboose does not book." Never picks a fare, never fills a basket, never signs in |
| Files | Android `browser/` task from the plan, `ui/TripPlanSheet.kt`. iPhone `Browser/`, `UI/TripPlanSheet.swift` |
| Test | A stand-in site with a search form and a result list; the task stops at the list |

## Decided

The owner, 20 December 2026: take the recommended answers.

| Question | Decision |
|---|---|
| The distance | 50 km for **Plan the trip**, 300 km for a night and 800 km for a flight. |
| Home town shared with shopping | One **Home town** for both, with shopping's postcode on the same row. |

## Open for the owner

1. **Slice 6.** Fill in a provider's search in the browser lane, or links only.
