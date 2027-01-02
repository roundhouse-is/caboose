---
type: Reference
title: Debug launch flags
description: What debug builds of both apps accept at launch, for test devices.
status: stable
tags: [debug, testing]
---

# Debug launch flags

A new flag goes in its feature's section, in name order.

## Android

Debug builds read these `am start` extras. Release builds ignore them. They are read at cold start only, so force-stop the app first.

Any app and any link can start the main page. So the extras that name where the app sends something, what it hears, work on the data that is there, or replace the servers or keys of the person count only at an entry of their own, `app.caboose.DebugDoor`. Its permission adb has, and no installed app can have:

```sh
adb shell am start -n is.roundhouse.caboose/app.caboose.DebugDoor --es rh_url http://127.0.0.1:8080 --es rh_key test
```

| Extras | Count at |
|---|---|
| `computer_code`, `computer_door`, `drive_base`, `ear_fail_start`, `ear_fit`, `ear_unfit`, `ear_url`, `mic_wav`, `picture_look_dir`, `rh_compact`, `rh_key`, `rh_url`, `svc_base`, `svc_no_listener`, `system_ear_none`, `system_ear_words`, `travel_times` | `DebugDoor` only |
| `seed_browser_approval`, `seed_browser_private`, `seed_calendars`, `seed_connections`, `seed_order`, `seed_pages`, `seed_parts`, `seed_probe`, `seed_screen_route`, `seed_search`, `seed_selfhelp`, `seed_shop`, `seed_slash`, `seed_work` | `DebugDoor` only, because they replace the servers or keys in the app |
| All others, such as the seeds that only add or show invented data | `MainActivity` and `DebugDoor` |

Some of these seeds also remove mail accounts or folders, so use them on test devices only.

### Bills

| Extra | Type | Effect |
|---|---|---|
| `seed_bill`, `seed_bill_theme` | string | With any value such as `test` (`BillBuild` in debug builds), opens a chat with a ready test bill for Muster Praxis GmbH, 1.00 euro, reference `TEST 4711`, to tap through the hand-over to your own bank app. All data is invented; do not send the transfer. With `folder`, opens a folder made from a scan of an invented payment reminder, as reading it leaves it without a model; with `changed`, the same folder with a later mail that names another account, for the warning on top. With `yours`, opens **Your bills** with eight invented bills around today: one due in 11 days, one in 2 days, one 4 days late, one marked paid yesterday, one without a pay-by day, and three more for the other sections, one of them with an amount that did not check out. Each has the section a decision model would have chosen. With `medical`, the same page with five invented bills for the medical section: two bills of one visit, one of another doctor and one with no visit, and Your health holds the appointment of the first visit. With `kept`, the test bill's card says it was kept in Your bills by itself, which it starts if needed. With `join`, the same page with papers that came after another: a reminder that joined its invoice, one whose lines do not make its total, a reminder to compare with an earlier bill, an invoice that went on to a reminder and a final notice, and one with a collector's letter. With `subscriptions`, Your bills with four invented subscriptions (a yearly streaming contract with a cancel page, a yearly gym contract whose 14-day cancel row is due today, a monthly rolling power contract and a phone contract with no contract yet) and three bills due sooner. With `subscriptions_turn`, the same folder opened on **Your turn**. With `mail`, opens **Your bills** with two invented mailboxes turned on (Gmail and Posteo), an open invoice mail, one paid by creditor mail, one paid by a shared bank statement and a reminder after Paid. With `mail-slow`, the same page with Gmail slow to answer. With `mail-where`, the same page with **Where to look** open. With `statement`, `statement-reading`, `statement-empty` or `statement-error`, the same page with **From your statement** open over two matches, reading, no matches, or a server error. With `start-mail`, opens step 2 of starting **Your bills** with both mailboxes off. `seed_bill_theme=light` or `dark` sets the look. |

### Calendar

| Extra | Type | Effect |
|---|---|---|
| `seed_calendars`, `seed_calendar_screen`, `seed_calendar_theme` | string | With `demo` (`CalendarSeed` in debug builds), seeds an invented app-password account with CalDAV calendars, a read-only Proton link and a Timetable run whose result is a day list from CalDAV; with `ask` the account has no calendars yet and asks whether its login may go to another host, with `ask-stored` it asks that about its stored calendars; `seed_calendar_screen` is `tools`, `account` or `timetable`, and `seed_calendar_theme` sets the look to `light` or `dark`. |
| `seed_lookup` | string | With `train` (`LookupBuild` in debug builds), seeds an invented trip folder with a train tomorrow and opens the chat answer that the real `calendar_read` lookup made for it; only the model's answer is fixed. |

### Chats and shell

| Extra | Type | Effect |
|---|---|---|
| `news_had` | string | The version that ran before and whose news was seen, such as `0.17.0`, for the line on Chats and the rule on [What's new](../design/whats-new.md). Blank is an app that kept none. |
| `rh_compact` | boolean | On cold start, compact the newest chat as if it ran on an 8k model, to exercise the summary path. |
| `rh_drop` | string | Comma-separated model kinds to hide from the model list (`image_generation`, `audio`, `speech`), to see the UI adapt to a server without them. |
| `rh_research_seed` | string | On cold start, open a pre-seeded research chat in state `plan`, `running`, `waiting`, `refused` (the key), or `report` for layout and screenshot checks. |
| `seed_actions` | string | With `demo`, seeds invented **Your turn** items across Waiting for you, Overdue, Today, Tomorrow, Later and No day (`ActionsBuild` in debug builds). With `empty`, removes seeded demo items. |
| `seed_browser_approval`, `browser_approval_theme` | string | With `send` or `buy`, opens the browser panel on a seeded send or buy approval card for screenshots, and optionally sets `light` or `dark`. |
| `seed_browser_private`, `browser_private_theme` | string | With `read`, `private`, `recovered` or `noanswer`, seeds an invented chat with a search and two pages read in its source line, an active private browser task card, a recovered restaurant-menu answer with a quieted failed read, or a no-answer failed read card for screenshots, and optionally sets `light` or `dark`. |
| `seed_connections`, `seed_screen` | string | With `demo` / `fresh` / `settings` / `offer` (`ConnSeed` in debug builds), seeds invented Connections states (server, Kagi, Mem, mail, services and Wikipedia-only offer chat) and lands directly on `tools`, `settings`, `settings_suggestions` or `chat`. |
| `seed_contacts`, `seed_contacts_theme` | string | With `ask`, `answer` or `refused` (`ContactsBuild` in debug builds), opens a seeded chat with the contacts permission dialog, a seeded chat answer using `contacts_read` with an invented match (Clara Lind), or a refused state with **Allow contacts**. `seed_contacts_theme=light` or `dark` sets the look. |
| `seed_messages`, `messages_theme`, `seed_page` | string | With `chats`, `summary`, `nothing` or `draft` (`MessagesBuild` in debug builds), seeds invented kept WhatsApp chats, a listening and count gap, or a requested draft card in a chat, optionally sets the look to `light` or `dark`, and opens the chat list or the page named by `seed_page` such as `chat:fam:WhatsApp:summarise`. |
| `seed_pages`, `seed_pages_theme` | With `readout`, `chart`, `novision` or `library`, seeds an invented page-reading state for screenshots: a read-out card with a picture line, a chat answer with an invented chart, the no-vision caption line, or a scanned file read by the server with its PDF kept. `seed_pages_theme=light` or `dark` sets the look. |
| `seed_parcel`, `seed_parcel_theme`, `seed_parcel_open` | string | With `last`, `waiting`, `unsure`, `money`, `link`, `locker` or `number` (`ParcelBuild` in debug builds), seeds one invented parcel to pick up and stops the day; `order` and `shopping` open the page of its order or of Your shopping, and `empty` removes it. `page` or `code` opens its page or its code. |
| `seed_parts`, `parts_theme` | With `running` or `done`, seeds an invented chat with a delegated job in parts for screenshots, and optionally sets the look to `light` or `dark`. |
| `seed_probe`, `seed_probe_theme` | string | With `before`, `running`, `done`, `yes`, `no`, `unknown` or `mammouth` (`ProbeBuild` in debug builds), seeds an invented server and chat model, or a Mammouth server with chat and image models, and opens Settings, Models for the manual probe screenshots; `seed_probe_theme=light` or `dark` sets the look. |
| `seed_scanner`, `scanner_theme` | string | With `settings`, `settings_off`, `chat`, `folder` or `shop` (`ScannerBuild` in debug builds), seeds an invented server (plus an open folder or Your shopping when needed) and opens Settings, **Scanning** (on or off), a chat, the folder or Your shopping for document scanner fallback checks and screenshots; `scanner_theme=light` or `dark` sets the look. |
| `seed_screen_route`, `screen_route_theme` | string | Full flavor only. With `direct` or `fallback`, seeds an invented chat with the screen-lane trace card showing a direct route or screen fallback, and optionally sets the look to `light` or `dark`. |
| `seed_search`, `seed_search_theme`, `seed_search_detail` | With `free`, `key`, `service`, `source`, `none`, `kagi_before`, `kagi_signed_in`, `kagi_family` or `kagi_spike`, seeds invented web search or Kagi spike states for screenshots. `seed_search_theme=light` or `dark` sets the look. `service` opens the page named by `seed_search_detail`, `brave` when not set. |
| `seed_selfhelp`, `selfhelp_theme` | string | With `fault`, `well`, `change` or `undo` (`SelfHelpBuild` in debug builds), seeds the self-help state card in a chat (a fault with its fix, all well, an `app_change` approval gate, or a done `app_change` receipt with Undo) and optionally sets the look to `light` or `dark`. |
| `seed_slash`, `seed_slash_theme` | string | With `row` (`SlashBuild` in debug builds), opens an invented chat with the `Did not run` row after two replies of one repeated sign, and optionally sets the look to `light` or `dark`. |
| `seed_tidy`, `seed_tidy_theme` | string | With `move`, `pick`, `join`, `tidy` or `empty` (`TidyBuild` in debug builds), seeds invented folders and opens one for the tidy-folder screenshots and UI tests; `seed_tidy_theme=light` or `dark` sets the look. |

### Computer

Release builds ignore launch extras and always include the real line for [Your computer](../design/your-computer.md). These flags are debug/testing switches only.

| Extra | Type | Effect |
|---|---|---|
| `computer_door` | string | In debug builds, selects the backend for [Your computer](../design/your-computer.md): the address of a pretend computer, such as `http://127.0.0.1:5185` (`PlainLine`), `pretend` or `pretend:` with [words](#words-for-a-pretend-computer) for computers inside the app, or `line` to talk to real computers of the home network over [the line](../contribution/computer-line.md#talk-to-a-computer). Not needed by people in release builds. Kept until it is set to blank or the app's data is cleared. An emulator needs `adb reverse` for the port. |
| `computer_code` | string | With `computer_door` set to `line`: the text of the square that a computer shows. It is drawn in place of the camera, and a tap reads it. Kept only as long as the app runs. |

#### Words for a pretend computer

The same on both phones, with a `+` between them, such as `pretend:others+folderaway`. In place of the camera there is a drawn square, and a tap on it reads it. A tap on the three words is the yes at the computer. What stands after `then:` goes on once the computer is connected, such as `pretend:then:paused`. On iPhone, what stands after `file:` goes on once a file is opened, such as `pretend:then:x+file:paused`: a test there cannot change the words while the app runs.

| Words | What goes on |
|---|---|
| `used`, `over`, `nobody`, `tries`, `failed` | The pairing fails: used by somebody else, code too old, computer not reached, too many tries, another reason |
| `no`, `notin`, `lost`, `old`, `new` | After the yes: the computer said no, it did not let the phone in, the line broke off, the computer or the phone needs an update |
| `stranger` | The one that answers calls itself something else, also once connected |
| `early`, `asking`, `othercode` | The line breaks before the words, the computer does not answer to the code, or the code is that of something else |
| `camera`, `nocamera` | The real camera, or one that may not be used |
| `second`, `named`, `others` | A second computer, its name, other phones that are connected there |
| `quiet`, `off`, `away`, `paused`, `later`, `deaf` | It does not answer, is off, goes off after its first answer, is paused, answers later, or does not hear a disconnect |
| `removed`, `unknown`, `revoked`, `clock`, `full` | This phone was removed there and can be put back, the computer does not know it, or the connection ended for good. The computer could not be checked, also while connecting. Too much was sent at once |
| `empty`, `folderaway`, `notallowed`, `moved` | No folders, one that is not there now, one that this phone may not see any more, a folder inside of one that is gone |
| `asks`, `asksfolder` | It waits with a question that this version does not know, or with the one about a new folder that its first versions ask |
| `garbled`, `otherkey` | Its answer cannot be read, or a known computer comes with another key |
| `gone`, `nospace`, `cut`, `cutoff`, `slow`, `damaged`, `changed` | A file: it is gone, the disk there is full, the line breaks after half of it, once or each time, it waits after half of it, it arrives damaged, or it is another one than before |
| `fetch`, `anyfile`, `toomany`, `tooold` | **All my files** is off or on there. A search finds more than it shows, or the computer has let go of the list when a file is picked |
| `ai`, `home`, `internet` | The AI of the computer answers chats, or a service in its network, or one on the internet. `waits` with it: the AI gets ready and a question stands still |
| `jobs` | It has jobs in every state, see `PretendJobs`, sorts, and knows websites |
| `sites`, `nosites`, `signedagain` | It says where somebody signed in: at four websites or at none. With `signedagain` they signed in to the bank of the list a moment ago |
| `twins`, `alike` | A second folder with the name of the first, at the first computer only, so a call by that name has to ask which one. With `alike` it holds as many files as the first, and only some of their names tell them apart |
| `nobrowser`, `links`, `installed` | No browser there works with Caboose. With `links` it can show where to get one, and with `installed` one is there by the time somebody taps |
| `refused` | A service that this phone said no to, with the way back |
| `nolock`, `nohand` | This phone has no screen lock, or the person does not confirm a file. Without them every file is confirmed by itself |
| `mobile`, `phonefull` | This phone: it is on mobile data, or has no space |

### Folder work

| Extra | Type | Effect |
|---|---|---|
| `seed_weather`, `seed_weather_theme` | string | With `card` (`WeatherBuild` in debug builds), opens an invented chat, Weather today, with a short answer and the weather card for Ostrelde. With `failed`, the same chat after MET Norway failed and the tool read the web itself, with no card. `seed_weather_theme=light` or `dark` sets the look. |
| `seed_work`, `seed_work_theme` | string | With `new` (`WorkBuild` in debug builds), seeds an invented trip, Winter trip to Kornmark, with one Your turn step and nothing asked, and opens its page with the **Message** box and no Work. With `busy`, the same trip with questions asked from its page: one under **Needs you** whose answer failed, one under **Working** whose stand-in answer stays open until the next seed, two recent ones (one with a note and an answer not yet seen) and nine earlier ones. With `all`, the same, opened on **Show all**. With `failed`, opens Bike insurance claim with only a failed question. With `sheet`, opens the trip on the sheet of a question with a changed note, before and after, and an answer under the **New** line. With `closed`, the same question after it was closed, with the closed line. With `going`, opens the trip on the sheet of a question that looks in the mail for a forwarded train ticket, with a stand-in answer still being written: two steps done and one running, each with what the model wrote before it. With `steps`, the same question done, with four steps and an answer that names the mail by its id, which the screen shows as its subject. With `pasted`, a plan pasted in the chat of New job is noted by the folder tool on both days, with the card and Undo. With `none`, the `new` trip with no server, so there is no box. `seed_work_theme=light` or `dark` sets the look. |

### Health

| Extra | Type | Effect |
|---|---|---|
| `seed_health`, `seed_health_theme`, `seed_health_region` | string | With `start`, `card`, `mail-step`, `someone`, `someone-order`, `someone-start`, `bring`, `bring-first`, `bring-busy`, `missing`, `page`, `page-diagnoses`, `check`, `order`, `order-form`, `order-mail`, `redeem`, `covered`, `turn`, `explain`, `locked`, `locked-page`, `lock-settings`, `people`, `people-empty`, `person-add`, `role`, `find-start`, `find-referral`, `find-running`, `cards`, `no-results`, `referral-paper`, `book`, `book-when`, `book-when-time`, `book-mail`, `book-reason`, `booked`, `doctor-chat`, `doctor-plan`, `doctor-running`, `doctor-nothing`, `doctors` or `doctors-add` (`HealthBuild` in debug builds), seeds invented health folder screens and data: New folder with **Your health**, its start card, step 2 mail search, a health folder for someone else (Mum), its **Order now** sheet, New folder with **Health of someone else**, added papers summary, first-time notice and busy reading state, a paper whose file is no longer on the phone, Your health with medicines, diagnoses and papers (or scrolled to **Diagnoses**), waiting items under **Check these**, the **Order now** sheet (phone, web form or mail), Germany E-Rezept redeem state, a paper marked with covered Data Matrix codes, Your turn, an Explain chat with its fixed card, Library with **Your health, locked**, the locked page, Settings **Lock**, or round 2d **People** with a GP, preferred doctor with an away line, referral, radiologist and pharmacy (or empty with **Find a doctor**), the **Add a person** and **Set role** sheets, **Find a doctor** empty or filled from the referral, a running search, three candidate cards with known, unknown and flagged rows, no results with **Search further** and **Any insurance**, a paper with **Find a dermatologie**, the round 2e **Book** sheet for a candidate in DE or GB, the when step with or without a time, the mail draft and the reason from the referral, a folder with an appointment and its evening-before reminder, a chat with the doctors plan card, running line, no-results line or three candidate cards with **My doctor** and **Book**, or **Your doctors** (Hausarztpraxis Lind and a dentist) above four folded family doctors found near Altbruck, one with no distance (or the **Add a doctor** sheet). `seed_health_theme=light` or `dark` sets the look; `seed_health_region=DE` or `GB` sets the region the seed counts with (`DE` by default). |

### Pictures

| Extra | Type | Effect |
|---|---|---|
| `picture_look_dir` | string | With a folder on the phone, looks at every picture in it through the same look function as the app and logs one `CabooseLook` line per picture (`file`, `kind`, `sentence`, `model`, `role` as `chat` or `reader`, `seconds`, and `words` matched over expected for paper, screen and label when `words.json` is beside the pictures) and a total per kind, with `could not look` as its own total. Never logs the server address or a key. Use the 60 invented pictures and `words.json` from `design/picture-look/gen.py`. |
| `seed_picture`, `seed_picture_theme` | string | With `thing`, `unsure`, `paper`, `add` or `add_see` (`PictureBuild` in debug builds), seeds an invented folder Repair with a picture of a thing, an unsure picture, a picture that came as a paper, or the Add sheet with and without a seeing model; `seed_picture_theme=light` or `dark` sets the look. |

### Shopping

| Extra | Type | Effect |
|---|---|---|
| `seed_shop`, `seed_shop_theme` | string | With `start`, `empty`, `find`, `find_keeping`, `find_kept`, `merged`, `folder`, `order`, `order_paid`, `order_track`, `order_came`, `order_more`, `asked`, `noreply`, `delivered`, `chat`, `chat_card`, `receipt`, `waiting`, `waiting_row`, `waiting_page`, `draft`, `deal`, `turn`, `late`, `paper_turned`, `paper_server`, `paper_poor`, `share`, `shops`, `items`, `watch_cheaper`, `watch_none`, `watch_silent`, `watch_off`, `watch_doubt`, `watch_broad`, `watch_link`, `watches`, `add_watch`, `watch_card`, `watch_card_looking`, `piece`, `alert`, `alert_row`, `listing`, `gift_offer`, `gift_turn`, `gift_calendars`, `gift_settings`, `gift_stopped`, `gift_ideas` or `gift_lists` (`ShopBuild` in debug builds), seeds invented Your shopping states and opens the folder, order, watch, chat or Timetable; `waiting`, `waiting_row` and `waiting_page` seed a receipt that waits to be read, on the shopping list and on its page; `gift_offer` is the gift suggestion under an answer, `gift_turn` the gift rows in Your turn with the invented calendar events, `gift_ideas` a chat with the gift ideas card, `gift_lists` Your shopping with two gift lists, `gift_calendars` the calendar sheet, `gift_settings` Settings at Your shopping and `gift_stopped` the same with three occasions stopped for good under **No reminders for**; `seed_shop_theme=light` or `dark` sets the look. `find` shows the card of found orders with one row under **Not sure about**; `find_keeping` the card while it keeps three orders, the keeping line in its place; `find_kept` the line after it, "3 orders kept"; `merged` three kept Kornhaus orders of one order, which merge when the folder opens. `order_paid` shows a Marktfeld order paid through the invented payment service Paywell, read from its receipt, with no order number and no seller domain; `order_track` the same with the **Add tracking** sheet open; `order_came` an order of an earlier version, marked received by mistake, with its article as the parcel number and a token as the order number. `order_more` shows the Voltwerk order with model sentences, an invoice PDF, **Add to calendar** and the line for its own folder. `asked` shows a late order page marked as asked with Undo. `noreply` shows Your turn with a shop that takes no replies, for the address banner. `late` shows Your turn with a late order, a missing order and a customs row. `chat_card` shows the order card in a chat with **Track the parcel**. `receipt` shows an order page from a Kornhaus receipt photo. `share` opens a new chat with a shared product link and the **Watch its price** row. `shops` opens a watch of one product at three shops, `items` one of a kind of thing with two doubtful finds, `watch_cheaper` one where three of ten items got cheaper. `watch_none`, `watch_silent`, `watch_off`, `watch_doubt`, `watch_broad` and `watch_link` open a watch that has no price yet, for each cause. `watches` shows **Watching** with a look under way and a watched gift idea, `add_watch` the sheet over it. `watch_card` and `watch_card_looking` open a chat with the card of a watch, `draft` one with a draft of an earlier version. `piece` opens the watch of something bought before, `alert` a watch that asks about a price alert mail, and `alert_row` its row. `listing` opens a listing check card with one **Stop**, one **Ask** and two **Seen** lines. `paper_turned`, `paper_server` and `paper_poor` open the page of a camera paper, a customer receipt that was read on the phone, read by the server, or too poorly to show. `food` seeds Your shopping with three fixed order rows (Kestrel with no shop, Boltbox with only a number, Nimbus from Voltwerk) and invented food deliveries and rides in December and November, folded into **Food and rides**; `food_list` opens the Food and rides list, `food_page` a food delivery page, `ride_page` a ride page, `food_moved` Your shopping with the "4 moved to Food and rides" line and Undo, `order_fixed` the Boltbox order page with "You said you have it", and `food_trip` the Lisbon trip with its **Food and rides on this trip** row. |

### Trip

| Extra | Type | Effect |
|---|---|---|
| `seed_trip`, `seed_trip_theme`, `seed_trip_today`, `seed_trip_time` | string | With `before` or `after` (`TripBuild` in debug builds), seeds an invented Lisbon trip with bookings, mail receipts and expenses, including the old bad offers and out-of-window refund for `before`, and opens the trip page. With `frame`, seeds an invented trip of three stops whose line names the first, with two stops new since the last visit, and opens its page. With `cancel_ask`, seeds an invented rail trip whose mail cancels the return trip, with tickets that do not print which way they are, so the page asks which one; with `cancelled`, the decision model chose the way back. With `start`, opens step 1 of a new folder with the line "Selvhaven trip December 2026" and a geocoder that knows Selvhaven. With `calendar`, opens step 2 of that trip with Your calendar; with `where`, step 3 of a trip named "Trip" that asks Where to?; with `when`, the page of that trip after its first look, whose card asks When?; with `known`, the frame trip after Not sure yet, whose card brings the days once; with `outside`, a Dresden trip whose days were set with an older Hamburg to Munich train ticket under **Not sure about**; with `nomail`, a Bergen trip with one hand-added rail ticket paper and no mailbox connected; with `failmail`, the same Bergen trip with a failing connected mailbox; with `rental`, a Brightwater trip with an invented Kestrel Cars rental whose mail names only the town, the branch found on the company's site and three car terms (use `seed_trip_today=2026-12-26` for Next); with `pass`, a Tindvik trip from two invented boarding pass screenshots, one with its day and terminal and one whose day the paper does not name; with `boarding_one` or `boarding_two`, the Selvhaven trip on the day before departure (`2026-12-22`) with one invented boarding pass PDF (Aztec) or two invented ticket PDFs (Aztec flight + QR train); with `terms`, the invented flight BX412 with its terms; with `terms_chat`, also the invented games-console chat answer; with `numbers`, the invented Nordhafen car hire with a booking mail and a rental agreement read across its two columns, for **Numbers and people**; with `tickets`, the invented Ammerfeld to Tindvik trip on the day of the way out with both invented tickets, their two cards, Next and **Not booked yet**; with `ticketday`, that trip with a real, invented QR code on each ticket, two people, a photo ID to bring and two trains that the tickets do not cover, and with `ticketday_link` also a web link code on the first ticket; `seed_trip_theme=light` or `dark` sets the look; `seed_trip_today` sets the ISO day the trip page counts from, and `seed_trip_time` the time of that day (`15:00`, 10:00 without it). With `onballday`, seeds an invented day at ten in the morning for the list by day: a train that is over, a car pick-up at 11:30, a train tomorrow and a folder with four steps. `onballdayeve` is that day at eight in the evening with a flight at six the next morning, and `onballdaylost` has a train in two weeks that was cancelled |
| `travel_times` | string | Where a debug build asks for travel times: `on` for Transitous, or the address of a stand-in. Without it a debug build asks nobody, and the card shows the estimate |

### Voice

| Extra | Type | Effect |
|---|---|---|
| `ear_fail_start` | boolean | The stand-in model downloads and then fails to start, as a model that cannot run on this phone does. |
| `ear_fit` | string | `ok`, `memory` or `chip` makes the phone report that it can run the hearing model, or that it is below the memory or chip limit. |
| `ear_unfit` | boolean | Pretend `EarFit` fails, as on a phone below 6 GB of memory, to see the phone's own speech recognizer take over. |
| `ear_url` | string | The base address of a stand-in hearing model with one file, `words.txt`, whose content is `How long is the platform?`. Its download, check and start go through the same steps as the real model, and it then hears those words. |
| `mic_wav` | string | WAV files with `:` between them, by full path or by name in the app's files folder. Live, realtime or not, and dictation hear them in place of the microphone, at the pace of a microphone: 2 seconds of silence, a file, 2 seconds of silence, the next file, and silence after the last. Each file is heard once. Files that are set while Caboose listens are heard after the next 2 seconds of silence. Any rate and mono or stereo, made 16-bit mono at the rate the app records at. Blank turns it off. For an emulator, which has no sound. |
| `system_ear_none` | boolean | Fake that the phone has no speech recognizer of its own, to see the words where neither Parakeet nor it can listen. |
| `system_ear_words` | string | Fake the phone's own speech recognizer: it counts as available and returns these words for each recording or live turn instead of calling Android. |

### Other

| Extra | Type | Effect |
|---|---|---|
| `drive_base` | string | Use a stand-in for Google at this address for [Drive backup](../architecture/drive-backup.md): `/auth`, `/token`, `/drive/v3` and `/upload/drive/v3` below it. Kept until it is set to blank or the app's data is cleared, because the backup job also starts without the app. The build needs a [Google client](../usage/build-and-run.md#google-drive), and a made-up id is enough. |
| `rh_url`, `rh_key` | string | Preload the gateway and skip onboarding. The key travels in adb arguments, so use it on test devices only. |
| `svc_base` | string | Use a stand-in for the [known services](../architecture/service-sign-in.md) at this address: `/auth` for the sign-in page, `/openrouter`, `/mammouth` and so on for each service, and for a ChatGPT plan `/chatgpt-auth` in place of OpenAI's sign-in host and `/chatgpt` in place of its API. Kept until it is set to blank or the app's data is cleared. |
| `svc_no_listener` | boolean | Sign in as on a phone that lets no app listen: the page ends with a code to paste. |

Debug builds also log Kagi spike step ids and HTTP status codes under the tag `CabooseKagi`, never tokens, verifiers or query words:

```sh
adb logcat -s CabooseKagi
```

Debug builds also log a per-message hash and length for each request under the tag `CabooseReq`, never message text, so prompt-prefix stability can be checked.

In the `full` flavor, debug builds log one line per notification from the phone app or WhatsApp under the tag `CabooseCall`, while Calls is on. It holds the package, category, channel id, call type, flags, whether a person and a number are present, the verdict, and where a picked name was found (`title`, `text`, `people`, `part`, `none`, or `unread` when the verdict was not a missed call). It never holds a name, a number or text. Digit runs of five or more in a channel id become `#`.

```sh
adb logcat -s CabooseCall
```

A realtime Live writes one line per answer under the tag `CabooseRt`, numbers only, never words or sound, so a log from a real phone can be shared. It holds, in ms since the answer began: when the [echo guard](../design/realtime-voice.md#echo-on-the-loudspeaker) opened (`opens`), at which bar in dB (`bars`), whether it heard the person (`confirm`) and when it closed as echo (`closes`); the echo it measured at the start and the end (`echo`), the loudest echo of the last second (`peak`); when the answer was turned down (`duck`), up (`restore`), stopped (`stop`) or tapped (`tap`); and for each held transcript how close it was to the answer, its letters and words, whether the guard had let sound through, and what it was taken for (`rule`). Words judged after their answer ended get a `late rule` line.

```sh
adb logcat -d -s CabooseRt > caboose-rt.log
```

```sh
adb shell am start -n is.roundhouse.caboose/app.caboose.MainActivity --es rh_drop image_generation,audio,speech
```

A file for `mic_wav` goes into the app's files folder through `run-as`, which only a debug build allows. Then Live opens and hears it:

```sh
adb shell "run-as is.roundhouse.caboose sh -c 'mkdir -p files && cat > files/utterance.wav'" < utterance.wav
adb shell am start -a android.intent.action.VIEW -d is.roundhouse.caboose://live -n is.roundhouse.caboose/app.caboose.DebugDoor --es mic_wav utterance.wav
```

## iPhone

Debug builds read these from the launch environment. Release builds do not have the code. `simctl` passes a variable on when its name starts with `SIMCTL_CHILD_`.

### Bills

| Variable | Effect |
|---|---|
| `CABOOSE_SEED_BILL`, `CABOOSE_SEED_THEME` | With `folder`, opens a folder made from a scan of an invented payment reminder, as reading it leaves it without a model; with `changed`, the same folder with a later mail that names another account, for the warning on top; with `yours`, Your bills with eight invented bills around today: to pay, due soon, late, paid yesterday, without a pay-by day and three more, each in the section a decision model would have chosen. As `seed_bill` does on Android. `medical` is the page for the visit line, as on Android. `medical-mail` is the same with a medical bill that came as a mail, for the lock; iPhone only. `medical-card` opens a chat with the payment card of its dental bill as version 0.19.0 made it, without the mark of a medical bill, and `medical-card-closed` the same with Your bills closed; iPhone only. `join` is the page with papers that came after another: a reminder joined to its invoice, one whose lines do not add up, one to compare, a final notice and a collector's letter. `subscriptions` is Your bills with four invented subscriptions (a yearly streaming contract with a cancel page, a yearly gym contract whose 14-day cancel row is due today, a monthly rolling power contract and a phone contract with no contract yet) and three bills due sooner; `subscriptions_turn` opens the same folder on Your turn. `medical-gap` is `medical` with a bill that lacks its amount, for the lock; iPhone only. `page` is a year of invented bills on the page of Your bills, with `page-started`, `page-halfway` and `page-done` for the first look, `page-nothing` and `page-no-mail` without bills, `page-asked` with two bills of a mail that the person said is paid; `page-answers` with bills of three companies that ask the same twice or more, `page-names` with a bill found long after its day, a paid one that names neither its sender nor its currency, and one company written in two ways, `page-sent` with an invoice that the person may have sent, one that they did send, a large bill, one that may be paid already and one that names nobody; the search for a missed mail then finds two invented ones; iPhone only, the Android test seeds the same itself. `mail`, `mail-slow`, `mail-where`, `statement`, `statement-reading`, `statement-empty`, `statement-error` and `start-mail` seed the mail and statement states, as on Android; `start-mail-out` is `start-mail` with one mailbox chosen and the other in need of a new sign-in |
| `CABOOSE_SEED_PEOPLE`, `CABOOSE_SEED_THEME` | Opens Your people with invented people: `empty` with nobody in it, `list` with nine and one who is put away. `PeopleUiTest` on Android writes the same itself |
| `CABOOSE_SEED_ORDER`, `CABOOSE_SEED_THEME` | With `order`, seeds an invented order answer with `Ships to` and a DPD tracking link, plus an unrelated Harrowmere trip folder not attached to the chat |

### Calendar

| Variable | Effect |
|---|---|
| `CABOOSE_EMPTY_CALENDAR` | With a month such as `2027-03`, takes every event of that month out of the calendar, after iOS asked for full access, and posts the Darwin notice `is.roundhouse.caboose.debug.calendar.empty`. Only in a simulator: its calendar outlives the app, and a UI test must not meet the events of an earlier run |
| `CABOOSE_SEED_CALENDARS`, `CABOOSE_SEED_THEME` | With `demo`, seeds an invented app-password account with CalDAV calendars, a read-only Proton link and a Timetable run whose result shows an event from CalDAV; with `ask` the account has no calendars yet and asks whether its login may go to another host, with `ask-stored` it asks that about its stored calendars; with `multi`, adds a second Fastmail account sharing the `Work` calendar name and a Gmail account with a read-only `Shared` calendar; `CABOOSE_SEED_THEME=light` or `dark` sets the look |

### Chats and shell

| Variable | Effect |
|---|---|
| `CABOOSE_WEATHER_SEED` | With `1`, the weather tool answers with the invented Ostrelde card and asks no one, for the Live card test and its picture |
| `CABOOSE_ASK` | Asks this in a new chat once the app is connected, as the Shortcut does |
| `CABOOSE_CHAT_MODEL` | The chat model for that connection, `auto` when not set |
| `CABOOSE_LOCK`, `CABOOSE_LOCK_PROMPT`, `CABOOSE_LOCK_AWAY` | With `on`, `off` or `none`, pretends the iPhone has a screen lock or none for lock screenshots and UI tests; `CABOOSE_LOCK_PROMPT=no` makes the prompt refuse, and `CABOOSE_LOCK_AWAY=6` counts every time in the background as 6 minutes more. Debug builds only |
| `CABOOSE_NEWS_HAD` | The version that ran before and whose news was seen, such as `0.17.0`, for the line on Chats and the rule on [What's new](../design/whats-new.md). Blank is an app that kept none |
| `CABOOSE_NOTICE_SECONDS` | The first notice of a letter comes this many seconds after **Remind me**, the second after twice as long, and so on. The planned notices of a folder and those of what is booked come the same way, and iOS asks for its permission also with a seed |
| `CABOOSE_RESEARCH_SEED` | Open a pre-seeded research chat or report (`plan`, `running`, `waiting`, `refused` (the key), or `report`) for layout and screenshot checks |
| `CABOOSE_SEARCH`, `CABOOSE_SEARCH_KEY`, `CABOOSE_SEARCH_URL` | Use this search service: `kagi`, `tavily`, `staan` or `searxng`. It is not checked |
| `CABOOSE_SEARCH_SEED`, `CABOOSE_SEED_THEME`, `CABOOSE_SEARCH_DETAIL` | With `free`, `key`, `service`, `source`, `none`, `kagi_before`, `kagi_signed_in`, `kagi_family` or `kagi_spike`, seeds invented web search or Kagi spike states for screenshots; `CABOOSE_SEED_THEME=light` or `dark` sets the look; `CABOOSE_SEARCH_DETAIL` picks the service page, `brave` when not set |
| `CABOOSE_SEED_ACTIONS` | With `demo`, seeds invented **Your turn** items (stopped run, overdue bill, today folder step, tomorrow letter, later bill and `You decide` ask) offline for screenshots. With `empty`, clears seeded items |
| `CABOOSE_SEED_BROWSER`, `CABOOSE_BROWSER_URL`, `CABOOSE_BROWSER_URL2`, `CABOOSE_SEED_THEME` | With `read`, `send`, `buy` or `signin`, opens the browser panel on a local fixture address for screenshots: a read page, a waiting send or buy approval, or your turn to sign in. With `jobs` and the door `pretend:jobs`, opens a chat with one card for each state of a job, or only the one that `CABOOSE_SEED_JOB` names, such as `w-asks`. `w-secret` is the card that takes a password, `w-again` the same for a website that asks again, and `w-bank` the card with **Try again**, with the door `pretend:sites`. With `readcard`, `private`, `recovered`, `noanswer` or `sites`, seeds an answer with a search and two pages read in its source line, a private browser task card, a recovered menu answer with a quieted failed read, a no-answer failed read card, or Settings with invented signed-in sites. With `setuplink` or `setuplinknewer`, seeds an invented Korbwerk chat with the set up card for a service and a skill, or the skill-only card where the service needs a newer Caboose. With `tasks`, seeds two chats with active browser tasks from `CABOOSE_BROWSER_URL` and `CABOOSE_BROWSER_URL2` for the two-task card line, panel switcher and list. `CABOOSE_SEED_THEME=light` or `dark` sets the look |
| `CABOOSE_SEED_CONNECTIONS` | With `demo`, `fresh`, `settings` or `offer`, seeds invented Connections fixtures offline for layout and screenshot checks. With `mail-refused`, `mail-once`, `mail-silent`, `mail-gone` or `mail-old`, one invented mailbox that was refused twice, refused once, got no answer for hours, lost its password, or was marked by an older version. With `mail-cert` or `mail-cert-new`, one whose server at home shows a certificate of its own, or another one than before. With `mail-send`, one that may send |
| `CABOOSE_SEED_CONTACTS`, `CABOOSE_SEED_THEME` | With `ask`, `answer`, `picture` or `refused`, shows the contacts permission alert, a seeded chat answer using `contacts_read` with an invented match (Clara Lind), a chat with a picture that a service tool sent, or a refused state with **Open Settings**. `CABOOSE_SEED_THEME=light` or `dark` sets the look |
| `CABOOSE_SEED_MESSAGES`, `CABOOSE_SEED_THEME` | With `draft`, seeds a chat with an invented requested draft card for layout and screenshot checks; `CABOOSE_SEED_THEME=light` or `dark` sets the look |
| `CABOOSE_SEED_CARDS`, `CABOOSE_SEED_ANSWER` | Opens an invented chat, Tuesday, with one of the [cards under an answer](../design/answer-cards.md): `reminder`, `reminder-changed`, `reminder-long`, `reminder-out`, `day`, `day-one`, `day-forty`, `day-old`, `booking`, `booking-moved`, `booking-cancelled`, `contact`, `contacts`, `place`, `several`, or with `memory` and `memory-long` under **Remember this?**. With `answer`, the answer is the Markdown of `CABOOSE_SEED_ANSWER`. The reminders are a list in memory. On Android `AnswerCardsUiTest` makes the same cards. |
| `CABOOSE_SEED_LOOKUP`, `CABOOSE_SEED_THEME` | With `train`, seeds an invented trip folder with a train tomorrow and opens the chat answer that the real `calendar_read` lookup made for it; only the model's answer is fixed. `CABOOSE_SEED_THEME=light` or `dark` sets the look |
| `CABOOSE_SEED_NAV`, `CABOOSE_SEED_THEME` | With `chats`, seeds invented chats with a linked folder, an unseen answer, a marked row and a kept temporary chat for layout and screenshot checks. With `live`, launches straight into standalone Live with `CABOOSE_SEED_THEME=light` or `dark`. With `triptells` on iPhone, seeds a trip whose mails do not agree: a train with two times and a mail that may tell the return of a car. With `trip`, seeds the invented trip of three stops of `seed_trip=frame` and opens its page. With `tripreceipts`, opens an invented Lisbon trip with mail receipts waiting in the picker and expenses, for screenshots and UI tests. With `tripcalendarasks`, opens an invented trip whose calendar waits for an answer about its login. With `tripstart`, opens step 1 of a new folder with the line of that trip, as `seed_trip=start` does. With `tripcalendar`, `tripwhere`, `tripwhen`, `tripknown`, `tripoutside`, `tripnomail` and `tripfailmail`, opens what `seed_trip=calendar`, `where`, `when`, `known`, `outside`, `nomail` and `failmail` open. With `trippass`, opens what `seed_trip=pass` opens. With `triprental`, opens what `seed_trip=rental` opens; set `CABOOSE_SEED_TODAY=2026-12-26`. With `tripboarding1` and `tripboarding2`, seeds the Selvhaven trip on the day before departure with one or two invented ticket PDFs containing real barcodes, as `seed_trip=boarding_one` and `boarding_two` do. With `terms`, seeds the invented flight BX412 with its terms and opens the trip page; with `termschat`, also seeds the invented games-console chat answer and opens it. With `tripnumbers`, seeds the invented Nordhafen car hire of `seed_trip=numbers` and opens its page. With `triptickets`, opens what `seed_trip=tickets` opens (set `CABOOSE_SEED_TODAY=2027-02-09`). With `ticketday`, opens what `seed_trip=ticketday` opens, and with `ticketdaylost` the same trip without the file of the first ticket, and with `ticketdaynotice` its page as **Show ticket** of the notice about the way back opens it, with `ticketdaylink` the trip of `seed_trip=ticketday_link`, and with `ticketdaygo` its notices once the codes are kept (set the same day, and `CABOOSE_SEED_TIME`). With `ticketdaystands`, a mail of that trip cancels the tickets, and the person said that the way out stands. With `tripcancelask` and `tripcancelled`, opens what `seed_trip=cancel_ask` and `cancelled` open. With `tripbybooking`, seeds the invented Kornmark trip of Fri 8 to Mon 11 January 2027 (two trains of one mail, a rental car, a stay and their numbers) and opens its page; with `CABOOSE_SEED_TODAY` it is seen before the trip or on its day. With `tripafterrental`, seeds the invented Selvhaven trip (a rental of 10 to 13 March 2027 told by two mails, a train on 14 March and a mail of an insurer) and opens its page |
| `CABOOSE_SEED_SHELL`, `CABOOSE_SEED_THEME` | With `home18`, `folders19`, `settings17` or `chat4`, seeds the shared invented data of the shell redesign screenshots, the same as the Android test seeds, and connects to the stub gateway at `CABOOSE_SERVER_URL` when given. `aboutme` seeds About me with one thing of each kind, and `aboutme0`, `aboutme1`, `aboutme25` or `aboutme300` with so many, `aboutmemem` with Nowledge Mem on. `aboutmepayee` has two payees kept from bills. `aboutmefound` seeds trips and bills with something to count, `aboutmefoundchat` also a chat whose answer used it |
| `CABOOSE_SEED_PAGES`, `CABOOSE_SEED_THEME` | With `readout`, `chart`, `novision`, `library` or `again`, seeds an invented page-reading state for screenshots: a read-out card with a picture line, a chat answer with an invented chart, the no-vision caption line, a scanned file read by the server with its PDF kept, or a read-out card whose audio is gone so Make it again can be tried after the page changed; `CABOOSE_SEED_THEME=light` or `dark` sets the look |
| `CABOOSE_SEED_PARTS`, `CABOOSE_SEED_THEME` | With `running` or `done`, seeds an invented chat with a delegated job in parts for screenshots; `CABOOSE_SEED_THEME=light` or `dark` sets the look |
| `CABOOSE_SEED_PROBE`, `CABOOSE_SEED_THEME` | With `before`, `running`, `done`, `yes`, `no`, `unknown` or `mammouth`, seeds an invented server and chat model, or a Mammouth server with chat and image models, and opens Settings, Models for the manual probe screenshots; `CABOOSE_SEED_THEME=light` or `dark` sets the look |
| `CABOOSE_SEED_SCREEN` | Used with seeded fixtures (`timetable`, `chats`, `newchat`, `settings`, `settings_suggestions`, `chat`) to land directly on that screen and suppress startup prompts and background refresh |
| `CABOOSE_SEED_PRIVATE`, `CABOOSE_SEED_THEME` | Seeds the invented folder New job with two papers, and a chat with a photo, a file and a letter card, and opens one with `folder`, `chat` or `files` (Library). With `-on` after it, such as `chat-on`, all but the second paper are [private](../design/private-papers.md) already, and with `folder-facts` the first paper also has an expense and a term. Goes with `CABOOSE_LOCK` |
| `CABOOSE_SEED_SELFHELP`, `CABOOSE_SEED_THEME` | With `fault`, `well`, `change`, `undo` or `always`, seeds the self-help state card (a fault with its fix, all well, an `app_change` approval gate, or a done `app_change` receipt with Undo) or a `read_out` approval gate naming two tools in a chat for screenshots; `CABOOSE_SEED_THEME=light` or `dark` sets the look |
| `CABOOSE_SEED_SLASH`, `CABOOSE_SEED_THEME` | With `row`, opens an invented chat with the `Did not run` row after two replies of one repeated sign, and `CABOOSE_SEED_THEME=light` or `dark` sets the look |
| `CABOOSE_SEED_TIDY`, `CABOOSE_SEED_DUE`, `CABOOSE_SEED_THEME` | With `move`, `pick`, `join`, `tidy`, `tidy-question` or `empty`, seeds invented folders and opens one for the tidy-folder UI tests and screenshots; `tidy-question` also opens a question sheet with the Tidy card; `new`, `new-trip`, `new-health` and `new-closed` open a folder of that kind with nothing in it; `mail` opens an empty folder with a mailbox, which is the stand-in of `CABOOSE_MAIL_PORTS`, and `mail-shopping` does the same with Your shopping; `CABOOSE_SEED_DUE=2026-12-21` is the day by which others have their turn in `tidy`; `CABOOSE_SEED_THEME=light` or `dark` sets the look |
| `CABOOSE_SEED_WORK`, `CABOOSE_SEED_THEME` | Seeds the invented folder "Trip to Lyon" and opens its page for the Work UI tests and screenshots ([questions fold into Work](../design/folder-work.md)). With `empty`, the folder has no question, so the page shows only the **Message** box. With `work`, it has six questions: one answered 40 minutes ago that changed and noted things in the folder and is not opened yet, one from yesterday, one that failed, under **Needs you**, and three older ones behind **Show all**. `receipt` opens the sheet of the first question at its receipts, `reopen` opens it closed, with the **New** line and the closed line, `failed` opens the failed one, `all` opens **Show all**, `working` keeps the first question's answer on its way after its sheet was closed, reading "Reading 3 of 5 hotel pages", under **Working**, and `pasted` opens New job with a pasted plan noted by the folder tool on both days, with the card and Undo. A question that waits for an OK needs a gate from a running tool, so it is not seeded; `CABOOSE_SEED_THEME=light` or `dark` sets the look |
| `CABOOSE_UNDO_SECONDS` | How long **Undo** stays after something was deleted, 5 seconds when not set |

### Computer

Release builds do not have this launch-flag code and always include the real line for [Your computer](../design/your-computer.md). These variables are debug/testing switches only.

| Variable | Effect |
|---|---|
| `CABOOSE_COMPUTER_DOOR` | In debug builds, selects the backend for [Your computer](../design/your-computer.md): the address of a pretend computer, such as `http://127.0.0.1:5185` (`PlainLine`), `pretend` or `pretend:` with [words](#words-for-a-pretend-computer) for computers inside the app, or `line` to talk to real computers of the home network over [the line](../contribution/computer-line.md#talk-to-a-computer). Not needed by people in release builds. Not kept: each launch needs it |
| `CABOOSE_COMPUTER_CODE` | With the door `line`: the text of the square that a computer shows. It is drawn in place of the camera, and a tap reads it |

### Health

| Variable | Effect |
|---|---|
| `CABOOSE_SEED_HEALTH`, `CABOOSE_SEED_THEME`, `CABOOSE_SEED_REGION` | With `start`, `card`, `mail-step`, `someone`, `someone-order`, `someone-start`, `someone-whose`, `new-step1-ready`, `new-step2`, `new-step3`, `bring`, `bring-first`, `bring-busy`, `missing`, `page`, `page-diagnoses`, `check`, `order`, `order-form`, `order-mail`, `order-mail-draft`, `redeem`, `redeem-ask`, `redeem-card`, `covered`, `medicine`, `turn`, `explain`, `locked`, `locked-page`, `locked-chat`, `locked-explain-list`, `locked-letter`, `locked-papers`, `locked-mail`, `people`, `people-empty`, `person-add`, `role`, `find-start`, `find-referral`, `find-running`, `cards`, `no-results`, `referral-paper`, `book`, `book-when`, `book-when-time`, `book-mail`, `book-reason`, `booked`, `doctor-chat`, `doctor-plan`, `doctor-running` or `doctor-nothing`, seeds invented **Your health** folder states offline for screenshots and UI tests, including round 2d **People**, the **Add a person** and **Set role** sheets, **Find a doctor** empty, from a referral, running or with no results, the candidate cards and a paper with **Find a dermatologie**, and round 2e the **Book** sheet in DE or GB, the when step with or without a time, the mail draft and the reason from the referral, a folder with an appointment and its evening-before reminder, or a chat with the doctors plan card, running line, no-results line or three cards with **Keep** and **Book**; `CABOOSE_SEED_THEME=light` or `dark` sets the look; `CABOOSE_SEED_REGION=DE` or `GB` sets the region (`DE` by default) |
| `CABOOSE_SEED_SCROLL` | With `CABOOSE_SEED_HEALTH`, opens the seeded page, sheet or chat scrolled so that the part with this id is at the top: a section title such as `People` or `Timeline`, `person:<name>` for a row of **People**, `doctors` for the line of found doctors, `doctor:<name>` for a doctor's card, `doctor-search` for the running search, `no-doctors` for no results, `paper:<subject>` for a paper, a way on the **Book** sheet such as `By phone`, `Web form` or `By mail`, and in the chat card `doctor:<name>:Open` or `doctor:<name>:Red flags`. `<id>@end` puts the end of that part at the bottom, `end` opens at the end and `top` opens a chat at its start. It holds until a finger scrolls. Without it, `page-diagnoses` opens at **Diagnoses** |

### Mail

| Variable | Effect |
|---|---|
| `CABOOSE_MAIL_ADD_SEED` | Open **Add an account** pre-seeded with `address:<email>` or `microsoft:<email>`, or on its last page with `allow:<email>` of a mailbox from `CABOOSE_SEED_CALENDARS`, for layout and screenshot checks |
| `CABOOSE_MAIL_PORTS` | Every mail server is a stand-in on this Mac, at these ports for IMAP and SMTP with `:` between them, without TLS |

### Pictures

| Variable | Effect |
|---|---|
| `CABOOSE_PICTURE_LOOK_DIR` | With a Mac folder of pictures, looks at each through the same look function as the app and prints one `LOOK` line per picture (`file`, `kind`, `sentence`) and a total per kind, with `could not look` as its own total. Use the 60 invented pictures from `design/picture-look/gen.py`. |
| `CABOOSE_SEED_CHANGE`, `CABOOSE_SEED_CHANGE_DIR`, `CABOOSE_SEED_THEME` | Seeds a chat with a picture of two people on a bench. `roles` attaches a photo for Make a picture, `many` three, `one` does it with a model for one picture, `result` shows the changed picture and `refused` the card of a model that took only one. The pictures are plain shapes, or `made.png`, `photo.png` and `result.png` of the folder. |
| `CABOOSE_SEED_PICTURES`, `CABOOSE_SEED_THEME` | With `pictures`, seeds an invented folder Repair with a picture of a thing, a picture that came as a paper and an unsure picture; `thing` or `paper` opens that paper page; with `add` or `add_nosee`, opens the Add a photo or file sheet with or without a seeing model. `CABOOSE_SEED_THEME=light` or `dark` sets the look. |

### Shopping

| Variable | Effect |
|---|---|
| `CABOOSE_SEED_PARCEL`, `CABOOSE_SEED_PARCEL_OPEN` | With `last`, `waiting`, `unsure`, `money`, `link`, `locker` or `number`, seeds one invented parcel to pick up and stops the clock on its day; `order` and `shopping` open the page of its order or of Your shopping. `page` or `code` opens its page or its code. `CABOOSE_SEED_THEME` sets the appearance |
| `CABOOSE_SEED_SHOP`, `CABOOSE_SEED_THEME` | With `watch_ends` (Your shopping where a search by name is first refused and then finds nothing, and no page can be drawn), `start`, `empty`, `find`, `find_keeping`, `merged`, `folder`, `order`, `order_paid`, `order_track`, `order_came`, `order_more`, `asked`, `noreply`, `delivered`, `chat`, `chat_card`, `draft`, `deal`, `turn`, `late`, `receipt`, `waiting`, `waiting_row`, `waiting_page`, `paper_turned`, `paper_server`, `paper_poor`, `share`, `shops`, `items`, `watch_cheaper`, `watch_none`, `watch_silent`, `watch_off`, `watch_doubt`, `watch_broad`, `watch_link`, `watches`, `watch_card`, `watch_card_looking`, `piece`, `alert`, `alert_row`, `listing`, `gift_offer`, `gift_turn`, `gift_calendars`, `gift_settings`, `gift_stopped`, `gift_ideas`, `gift_lists`, `gift_page` (a gift idea for each state of its own page, with a web search that finds nothing), `gift_page_off` (two ideas with web search off), `mailcar` or `mailhotel`, seeds invented Your shopping states offline for UI tests and screenshots (New folder step 1, empty folder with **Find them**, start card "4 orders, 8 mails" with one row under **Not sure about**, the keeping line in place of the card while it keeps three orders, three kept Kornhaus orders of one order that merge when the folder opens, populated folder, Voltwerk order page, a Marktfeld order paid through Paywell with no order number, the same with the **Add tracking** sheet, an order marked received by mistake with its article as the parcel number, Voltwerk order page with model sentences, an invoice PDF and a kept folder, a late order page marked as asked with Undo, Your turn with a shop that takes no replies for the address banner, Fjellbrook delivered order with return day, chat answer with **Keep this order in Your shopping?**, the order card in a chat with **Track the parcel**, a chat with a watch draft of an earlier version, the page of a watch that got cheaper, the states of a watch as on Android, Your turn with `parcel_today`, `return_day` and `deal`, Your turn with `order_late`, `order_missing` and a customs ask, or an order page from a Kornhaus receipt, `waiting`, `waiting_row` and `waiting_page` a receipt that waits to be read, on the shopping list and on its page, the gift suggestion under an answer, the gift rows in Your turn with the invented calendar events, the calendar sheet, Settings at Your shopping, Settings at Your shopping with three occasions stopped for good, a chat with the gift ideas card, or Your shopping with two gift lists; `mailcar` and `mailhotel` a trip folder with one kept mail, its look, a card of entries and a booking time that differs from the words, for the mail page); `CABOOSE_SEED_THEME=light` or `dark` sets the look `food_rides` seeds the same food deliveries, rides and fixed order rows as Android's `food` and opens Your shopping; `food_sorted` shows the "moved to Food and rides" line with Undo, `food_meal` a food delivery page, `food_ride` a ride page and `food_order` the Boltbox order page. |

### Trip

| Variable | Effect |
|---|---|
| `CABOOSE_SEED_PLACES` | Towns, with a comma between them, that the geocoder is said to know, so that UI tests can use invented places |
| `CABOOSE_SEED_TODAY` | With `CABOOSE_SEED_NAV=trip`, `tripbybooking`, `tripafterrental` or `triptickets` on iPhone, the day (`2026-12-28`) that a trip page counts from, so a screenshot can show the trip before it, on a hop day or after it |
| `CABOOSE_SEED_TIME` | The time (`15:00`) of the day of `CABOOSE_SEED_TODAY`, 9:00 without it |
| `CABOOSE_SEED_CLOCK` | On iPhone, the time (`2027-03-18T12:00`) at which the clock of the folder pages starts. A day of it lasts a minute, so a test can leave a page open and see the days go by |
| `CABOOSE_SEED_NAV=tripedit`, `tripeditagain`, `tripeditchats` | With `CABOOSE_SEED_TODAY`, an invented trip to Lisbon in February 2027 whose flight, table and rental car have no time and whose way home has only boarding; the same folder as an earlier start left it; and a flight of today without its time on Chats |
| `CABOOSE_SEED_NAV=tripstops`, `tripstopsempty` | With `CABOOSE_SEED_TODAY`, an invented trip by car with two planned stops on 13 April 2027 among its bookings; and the same trip with nothing booked and a planned stop outside its days. The places are known, so nothing is looked up |
| `CABOOSE_SEED_NAV=tripday`, `tripdayrain`, `tripdaybroken`, `tripdayweb` | On iPhone, with `CABOOSE_SEED_TODAY=2027-04-13`, an invented trip whose day can be planned: free; with a plan and rain at a stop outside; with a booking that moved onto the plan; and without a web search. The search, the pages, the map and the model for places are answered in the app |
| `CABOOSE_SEED_NAV=packing`, `packingtrip` | On iPhone, with `CABOOSE_SEED_TODAY=2027-04-10`, an invented trip with a packing list, open on the list or on the page of the trip. The address lookup and the forecast are answered in the app. `CABOOSE_SEED_SHELL=aboutmepack` has the things of **Always pack** |
| `CABOOSE_TRAVEL_TIMES` | With `on`, a debug build looks up the addresses of bookings and asks Apple Maps for travel times, which it does not do by itself. With a number and `CABOOSE_SEED_NAV=onballleave`, that many minutes are the answer |
| `CABOOSE_SEED_NAV=onballday`, `onballdaylist` | An invented day at ten in the morning, on Chats and on the Timetable: a train that is over, a car pick-up at 11:30, a train tomorrow, and a folder with a missed step, one of today, one of tomorrow and one in two weeks |
| `CABOOSE_SEED_NAV=onballdayeve`, `onballdayevelist`, `onballdaylost` | The same day at eight in the evening with a flight at six the next morning, on Chats and on the Timetable, and the same day with a train in two weeks that was cancelled, on Chats |
| `CABOOSE_SEED_NAV=onballleave`, `onballleaveask`, `onballleavevisit`, `onballleavenotice`, `onballleavenoticehealth` | An invented car pick-up at 11:30 after a night at a hotel, for the time to leave; the same without the hotel, so that the card asks for the location; an appointment in four hours; and the pick-up or an appointment in two days, for their notices with `CABOOSE_NOTICE_SECONDS` |
| `CABOOSE_SEED_TRIP_SEEN` | With `CABOOSE_SEED_NAV=trip`, `new` seeds only Selvhaven as seen, so the two new stops show their Undo rows for screenshot and UI checks |

### Voice

| Variable | Effect |
|---|---|
| `CABOOSE_CAMERA` | Pictures on the Mac with `:` between them, which stand in for the camera that a simulator does not have. In a chat each is a page, and Live sees the first |
| `CABOOSE_MED_READ` | A JSON file on the Mac, `{"page", "phone", "said"}`: **Add a medicine** in Your health reads its picture as if the server read `page`, the phone read `phone` and the model answered `said`. Nothing is sent anywhere. With `CABOOSE_CAMERA` for the picture |
| `CABOOSE_EAR_GB` | A number of GB of memory for the hearing model to see, such as `4`, for the screens where it does not fit |
| `CABOOSE_EAR_START_FAIL` | The stand-in speech model downloads and then fails to start |
| `CABOOSE_EAR_URL` | Load `words.txt` from this address in place of the speech model. The iPhone then hears its words each time |
| `CABOOSE_FORCE_EAR_UNFIT` | `1` | Pretend `EarFit` fails, as on an iPhone below 6 GB of memory, to see the phone's own speech recognizer take over |
| `CABOOSE_MIC_WAV` | WAV files on the Mac with `:` between them. Live hears one for each turn in place of the microphone, then silence. Talk anytime hears them at the pace of a microphone, so one file can hold a whole talk with a real server |
| `CABOOSE_SYSTEM_EAR_NONE` | `1` | Fake that the iPhone has no speech recognizer of its own, to see the words where neither Parakeet nor it can listen |
| `CABOOSE_SYSTEM_EAR_WORDS` | string | Fake the phone's own speech recognizer: it counts as available and returns these words for each recording instead of calling Apple's recognizer |

### Other

| Variable | Effect |
|---|---|
| `CABOOSE_DRIVE` | Use a stand-in for Google at this address for backups to [Google Drive](../architecture/drive-backup.md#on-iphone): `/auth`, `/token`, `/drive/v3` and `/upload/drive/v3` below it. The build needs no Google client |
| `CABOOSE_FRESH` | Start as after an install: chats, memory, settings, keys and place alerts are deleted |
| `CABOOSE_KEYCHAIN_SHUT` | With `1`, every look into the Keychain answers "not now", as before the first unlock, with Brave and Nowledge Mem set up, to see what the pages say of [a key that does not open](../architecture/storage.md#sealed-secrets) |
| `CABOOSE_SEED_CUT_STEP`, `CABOOSE_SEED_THEME` | With `1`, an invented run that was stopped while it sent a mail, and opens Chats with its row "Needs a look". Its chat holds the step with **Do it again** |
| `CABOOSE_SEED_RUN_TIMES`, `CABOOSE_SEED_THEME` | With `demo`, an invented timing record of timetable runs, mail looks and price checks over the last weeks, and opens **Background runs** under About; with `empty`, none. `CABOOSE_SEED_THEME=light` or `dark` sets the look |
| `CABOOSE_SERVER_URL`, `CABOOSE_SERVER_KEY` | Connect to this server and skip setup. Only used when no server is set up |
| `CABOOSE_SERVICES` | Use a stand-in for the [known services](../architecture/service-sign-in.md) at this address: `/auth` for the sign-in page, `/openrouter`, `/mammouth` and so on for each service, and for a ChatGPT plan `/chatgpt-auth` in place of OpenAI's sign-in host and `/chatgpt` in place of its API |
| `is.roundhouse.caboose.debug.look.light`, `.dark` | Not a variable: Darwin notices that a UI test posts to switch the look in place, so a shot test takes light and dark in one launch. The app answers with `is.roundhouse.caboose.debug.look.done` once the look is set |
| `CABOOSE_TEST_HOST` | Start as the app that holds the unit tests: no setting is read, no work is started and notices stay in memory. The test action of the `Caboose` scheme sets it |

Debug builds log the same realtime line per answer to the unified log, subsystem `is.roundhouse.caboose`, category `realtime`, numbers only, and Kagi spike step and HTTP lines under subsystem `is.roundhouse.caboose`, category `kagi` (no tokens or queries). Console on a Mac shows them for an iPhone on its cable.

```sh
SIMCTL_CHILD_CABOOSE_SERVER_URL="$SERVER_URL" SIMCTL_CHILD_CABOOSE_SERVER_KEY="$SERVER_KEY" xcrun simctl launch booted is.roundhouse.caboose
```
