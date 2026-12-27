---
type: Design
title: Five UX hot spots, redesigned
description: The folder page at the largest text, a server that lists only model names, Settings with Tools folded in and a More row, one search on one home, and many folders on Chats, the same on Android and iPhone, with exact words, edge cases and a frozen build slice per phone.
status: draft
tags: [design, ux, folder, onboarding, settings, search, navigation, accessibility, android, ios]
---

# Five UX hot spots, redesigned

**Verdict.** The UX review of 19 December 2026 found five places where a person sees text, levers or places they do not need. Each gets one design that both phones share:

| # | Problem | The design in one line |
|---|---|---|
| 7 | A folder at the largest text opens on a wall of summary | What to do comes first: the step card, then **Ask about this** and **Add**, then the summary in two lines with **More** |
| 12 | A server that lists only names: iPhone picks a model, Android asks for one per job | Both try each model with one word and keep the first that answers. The card says which model chats. No job to pick |
| 17 | Android has Tools as a tab and a Settings row, a gear on every tab, 14 Settings rows; iPhone has 12 sections | One Settings on both: 7 rows and **More**. Tools leaves the tab bar and becomes **Connections** and **What Caboose may do** |
| 18 | Android has two searches and two homes | One home, **Chats**, with Memory and Files on it and one search that finds chats, folders, files and memory. The Library tab goes |
| 19 | Every folder is a full card on Chats, so with many folders the chats start screens down | Chats shows at most 3 folders, those that need the person first, then one row **All folders** to a page sorted the same way |

Screens: `design/mocks/ux-redesigns.html`, before and after for each, both phones, light and dark, the key screens at the largest text. All names, practices and numbers in them are invented.

## What the five share

| Rule | How it shows here |
|---|---|
| Few levers, the app chooses | The probe picks the model; Settings loses half its rows from sight; one search box, no scope switch |
| Plain labels | **Connections**, **What Caboose may do**, **More**, "Chats use llama-3.1-8b." |
| Only offer what the server has | Jobs the server cannot do stay hidden; Voice shows only when the server speaks or listens |
| Legible at the largest text | #7 is about it; every new screen is drawn at the largest text in the mock |
| Say server | Every new string says server |

## 7. The folder page at the largest text

### Problem

On both phones the page opens with **Where it stands**. At the largest text its two sentences fill the first screen. **Ask about this**, **Add** and the **Your turn** card need a scroll. On iPhone the fault banner ("Cannot reach the server. Try again") comes even before it. The person sees prose, not what to do.

| Phone | Order today | Where |
|---|---|---|
| Android | Closed or busy line, **Where it stands**, **Ask about this** and **Add**, step cards, health parts, notices, ... **Mail checked** | `ui/FolderPage.kt` from line 158; `Summary` in `ui/FolderMany.kt:84`; `StepCard` at `FolderPage.kt:406` |
| iPhone | Closed, busy or fault banner, **Where it stands**, step cards, **Ask about this** and **Add**, notices, ... | `UI/FolderPage.swift` `parts(_:)` and `top(_:_:)` at line 640; `FolderSummary` in `UI/FolderMany.swift:54`; `fault(_:_:)` at line 738 |

The two phones also differ in order: Android puts the buttons above the step card, iPhone below it.

### Design

One order on both phones, at every text size. Only the length of the summary changes with the size.

| # | Part | Normal text | Largest text (Android `bigText()`, font scale over 1.3; iPhone `dynamicTypeSize.isAccessibilitySize`) |
|---|---|---|---|
| 1 | Closed line or busy line | As today | As today, one line |
| 2 | Step cards, **Your turn** and **Their turn** | As today, moved up | The day in short form: "By Mon 21 Dec". **Done** full width, **Later** as a text button under it |
| 3 | **Ask about this**, **Add** | Side by side | Stacked, full width |
| 4 | Fault line | One amber line with **Try again**, under the buttons | The same |
| 5 | **Where it stands** | The whole summary, the number chips, the facts line | The first two lines of the summary, then **More**. The number chips stay. The facts line and the rest of the summary show after **More** |
| 6 | Everything else | Unchanged | Unchanged |

Why this order: the step card holds the one thing the person must do and its button; **Ask about this** is the most used way into a folder; the summary explains, and the person reads it when they want to. With no open step the page starts at the buttons, then the summary, so the summary is still on the first screen.

The fault moves below the buttons because the page is read from the phone: the folder still works while the server does not answer, only new mail and a new summary wait.

### Exact words

| Place | Words |
|---|---|
| Fold button, closed | **More** |
| Fold button, open | **Less** |
| Fold button, screen reader | "Show the whole summary" / "Show less of the summary" |
| Day on the step card, largest text | "By Mon 21 Dec", "Was due Thu 17 Dec" (the date style of the Your turn rows) |
| Fault line | "Cannot reach the server." **Try again** (unchanged words, smaller box) |

### What moves where

| What | From | To |
|---|---|---|
| Step cards | Under the buttons (Android), under the summary (iPhone) | First, under the closed or busy line |
| **Ask about this**, **Add** | Under the summary (Android), under the step cards (iPhone) | Under the step cards, on both |
| Fault banner | Above the summary (iPhone), in the task line (Android) | Under the buttons, one line |
| Facts line | Always shown | Behind **More** at the largest text |

This changes the order rule in [Folders with many mails](folder-many.md#the-page-from-the-top), which put **Ask about this** below the summary. Once built, that table follows this one.

### Edge cases

| Case | What shows |
|---|---|
| No open step, no summary yet | The buttons, then the facts line alone, as today |
| Summary of two lines or fewer | No **More** |
| Several open steps | All step cards first, newest due day on top, as `state.stepCards` and Android's list already order them |
| Their turn only | The Their turn card first. It has no button, so it is short |
| Closed folder | The closed line, then **Ask about this** alone, then the summary |
| Health folder (Android) and trips | Health parts and trip days keep their places below the summary. iPhone shows no summary for health and trips today; that stays |
| Locked health folder | The locked page; nothing of this applies until it is open |
| Text size changes while **More** is open | It stays open until the page is left |

### Screen reader

The fold is visual only. TalkBack and VoiceOver read the whole summary in one element, then "More, button". The step card reads as one element: "Your turn. Order the repeat prescription for Ramipril. By Monday 21 December." The short day is only on screen.

### Build slice 7, frozen

**The rule** (pure, shared): `FolderTop.order(hasSteps, closed, fault, big)` returns the list of parts and whether the summary folds. Cases in `android/app/src/test/resources/folder-top.json`, read by both apps: no step, one step, two steps, their turn, closed, fault, big and normal, summary of 1, 2 and 5 lines.

| Phone | Files | Tests, seen failing first |
|---|---|---|
| Android | `folders/FolderTop.kt` (new, pure); `ui/FolderPage.kt` (order of the column from line 158, fault line); `ui/FolderMany.kt` (`Summary` takes `fold: Boolean`, `maxLines = 2` plus **More**); `ui/FolderPage.kt` `StepCard` (short day when `bigText()`) | Unit: `folders/FolderTopTest.kt` reads `folder-top.json`. UI: `FolderManyUiTest.theFirstScreenAtTheLargestTextShowsTheStepAndAsk` (font scale 2, the **Done** and **Ask about this** nodes are inside the window bounds), `FolderManyUiTest.theSummaryFoldsAtTheLargestText` (**More** shown, tap, **Less**, the facts line shown). Existing `lightLargest`, `darkLargest` tours keep passing |
| iPhone | `Folders/FolderTop.swift` (new, pure); `UI/FolderPage.swift` (`top(_:_:)` and `parts(_:)` order, `fault` as a line); `UI/FolderMany.swift` (`FolderSummary` with `.lineLimit(2)` and **More** at accessibility sizes) | Unit: `CabooseTests/FolderTests.swift` gains `folderTopFollowsTheSharedCases`. UI: `FolderUITests.testManyMailsInThreeSteps` checks at the largest text, after a relaunch: Your turn above **Ask about this** above **Where it stands**, and **Ask about this** inside the window. New `testTheSummaryFoldsInTheLargestText` |

No data, no migration. Light and dark use the existing amber step colours; contrast is measured by `ContrastTest` and `InkTests` as today.

## 12. A server that lists only model names

### Problem

Some servers list model names and nothing about what each model does. Both phones already have a probe that sends each model one word and keeps the first that answers as the chat model: `ui/ModelProbe.kt` on Android, `ModelProbe` in `App/FirstRun.swift` on iPhone. On iPhone the person sees "Trying each model" and then lands in a chat. On Android the probe runs, but the card from `ServerLogic.card` (`ui/ServerLogic.kt:35`) still says:

> Connected, 1 model. This server gives names but not what each model does. Pick a model for each job you want it to do.

There is no button on that card, and the chat model is already picked. The person is told to do a job the app did, and the other phone never asks.

| Piece | Android | iPhone |
|---|---|---|
| Probe | `ModelProbe.first(server, models)`, text models first, `server.test(m)` | `ModelProbe.first(server:models:)`, list order, `Server.test(model)` sends "OK", up to 16 tokens |
| Words while it runs | None, the button says "Checking" | "Trying each model" / "One short word to each, to see which one chats." |
| Words after | The names-only card above | The chat opens; the line "Connected to Roundhouse." with **What works** |
| No model answers | Card "No model answered" / "None of the models answered." | "None of the models answered." |
| Time bound per model | The client's default | None of its own: the URLSession default of 600 seconds |
| Also runs in | Settings, a service's key (`ServicesUi.kt:245`) | `HomeView`, `PowerView` |

### Design

The iPhone way on both phones, with the card the person needs and a time bound:

1. **Connect** checks the list. A names-only list goes straight on to the probe; no card about names.
2. While it runs, one amber card, updated per model: **Trying each model** / "One short word to each, to see which one chats." and a line "llama-3.1-8b, 2 of 5".
3. The first model that answers is the chat model. The card turns green: **Connected, 5 models** / "Chats use llama-3.1-8b." **Continue** goes on as today.
4. Other jobs (pictures, speech, second opinion, research) are not guessed. They stay hidden, as [Model servers](providers.md#8-offering-only-what-exists) already rules for names only. **What works** and Settings say how to add one: "Your server does not say which model makes pictures or speaks. Name one in Settings, Server, if it has one."
5. When no model answers, a red card with **Try again**, and the person stays on the address screen.

Each try is bounded by 60 seconds as a failure bound, not a wait: a model that answers sooner ends the try at once. A home server that loads a model on the first call is the reason it is not shorter. Text models are tried first when the list says which are text, then the rest in the server's order: the same rule on both phones. Nothing private is sent, only "OK".

### Exact words

| State | Title | Line |
|---|---|---|
| Running | **Trying each model** | "One short word to each, to see which one chats." then "{model}, {n} of {count}" |
| Found | **Connected, {count} model(s)** | "Chats use {model}." |
| None answered | **No model answered** | "None of the {count} models answered. Check that the server runs a chat model, then try again." **Try again** |
| One model, it answered | **Connected, 1 model** | "Chats use {model}." |
| One model, no answer | **No model answered** | "The model {model} did not answer. Check that the server runs it, then try again." **Try again** |
| Settings, Server, under the chat model | "Your server does not say which model makes pictures or speaks. Name one if it has one." **Name a model** opens the existing sheet to type a model name |
| **What works**, a job with no model | (row of the job) | "Your server does not say which model does this. Name one in Settings, Server, if it has one." |

Gone: "This server gives names but not what each model does. Pick a model for each job you want it to do." in `ServerLogic.card` and in [Model servers](providers.md#add-a-server), whose table changes to the words above once built.

### Edge cases

| Case | What happens |
|---|---|
| A chat model is already set and still listed | No probe, as `needed` / `asksChat` rule today |
| The set chat model left the list | The probe runs again on the next check, and the card says the new model |
| A model answers with an error body, not text | Not an answer; the next model is tried (iPhone rule: a text or reasoning event counts) |
| The key is refused during the probe | Stop at once with "The server refused this key", no more tries |
| The person leaves the screen while it runs | The probe stops; nothing is saved |
| Server lists `auto` | `auto` is tried first, as any listed name, and wins if it answers |
| Adding a second server from Settings with a names-only list | The same probe and cards, in the add form. Its chat model is used only for jobs the person ticks, as today |
| Offline | "Cannot reach this address", as today, before any probe |

### Build slice 12, frozen

**The rule** (pure, shared): order of candidates and the card for each outcome. Cases in `android/app/src/test/resources/model-probe.json`: names only with text hints, names only without, `auto` listed, first refuses then second answers, none answers, one model, key refused mid way, chat model already set. Each case gives the order tried, the model kept or none, and the card title and line.

| Phone | Files | Tests, seen failing first |
|---|---|---|
| Android | `ui/ModelProbe.kt` (60 second bound per try, progress callback, stop on refused key); `ui/ServerLogic.kt` (`card` for `ListState.Names` returns the found card; new `probing(model, n, count)` and `noAnswer(count, model)`); `ui/Setup.kt` `Connect` and `ServerForm.probe()` (show the running card, then the found card); `ui/ServersUi.kt` and `ui/ServicesUi.kt` (same cards in the add form and a service's key) | `ui/ModelProbeTest.kt` reads `model-probe.json`. New `ui/ServerLogicTest` cases: no card contains "Pick a model for each job". UI: `SetupStepsTest` or a new `ModelProbeUiTest.namesOnlyServerSaysWhichModelChats` against `MockWebServer`: first model 400, second answers, the card reads "Chats use b." |
| iPhone | `App/FirstRun.swift` `ModelProbe` (same order rule, 60 second bound with a request `timeoutInterval`, progress, stop on refused key); `UI/SetupView.swift` and `UI/HomeView.swift` (the found card before the chat opens, the running line); `UI/PowerView.swift` (the running card, which it lacks); `ReadySheet` words for a job with no model | `CabooseTests/OnboardingTests.swift`: `theModelProbeTriesEachNameWithOneWord` keeps passing; new `theModelProbeFollowsTheSharedCases` reads `model-probe.json`. UI: `FirstRunTests` gains `testNamesOnlyServerSaysWhichModelChats` |

No data change: the chat job pick is stored where it is today (`JobPick` on Android, `.chat` job on iPhone).

## 17. Settings, with Tools folded in

### Problem

| Android today | Count |
|---|---|
| Tabs | Chat, Library, Live, Timetable, Tools (`ui/NavBar.kt:39`, `enum class Dest`) |
| Gears to Settings | Chat bar, Library, Timetable, Tools (`Chat.kt:839`, `Library.kt:169`, `Timetable.kt:235`, `Tools.kt:246`) |
| Settings rows (`ui/SettingsPane.kt`, `SettingsIndex`) | Tools, Models, Voice, Your instructions, Skills; On this phone: Bank app, Reply help, Calls, Browser, Screen control, Python; App: Suggestions, Look, Backup, About. Up to 15 |
| Tools tab (`ui/Tools.kt`) | Connections groups, then **What Caboose may do**. The Settings row **Tools** opens the same screen |

iPhone has no tab bar and one gear, on Chats, but its Settings sheet (`UI/SettingsView.swift`) has 12 sections and about 30 rows: Server, Models, Connections, Listening, Voice, Tools, Browser, Instructions, Suggestions, Look, Backup, About.

So a connection lives in two places on Android, and the two phones file the same thing in different places.

### Design

One Settings, the same rows in the same order on both phones. Each row opens a page; nothing is set on the list itself.

| # | Row | Value on the right | Opens | Holds (Android today, iPhone today) |
|---|---|---|---|---|
| 1 | **Server** | "Roundhouse, connected" / "Not answering" / "2 servers" | The server page | Settings Models and the Server group of Tools; iPhone Server and Models sections |
| 2 | **Connections** | "3 need you" in amber, or "All on" | Connections | The Tools tab without its last section; iPhone Connections section |
| 3 | **What Caboose may do** | "Asks first" or "Auto mode on" in amber | The tools list with Auto mode and tools allowed for good | The last section of Tools; iPhone Tools section without Skills |
| 4 | **Your instructions** | "None" or "Set" | The field, and Language on iPhone | Both as today |
| 5 | **Voice** | "Heart", the voice | Who speaks, who listens, the voice | Android Voice; iPhone Listening and Voice. Shown only when the server or the phone speaks or listens |
| 6 | **Look** | "System", "Light" or "Dark" | The three choices | Both as today |
| 7 | **Backup** | "19 Dec" or "Not backed up" in amber | Backup | Both as today |
| 8 | **More** | "Skills, Suggestions and 6 more" | The rare rows | See below |

With a health folder, **Lock** (from [the health folder, round 1](health-folder.md#round-1-the-lock-phase-1b)) is shown between **What Caboose may do** and **Your instructions**, with "On", "Off" or "No screen lock". Without one it is in **More**. This replaces "between Bank app and Python" in that spec. (decided)

**More** holds, in this order, each only where it exists today:

| Row | Android | iPhone |
|---|---|---|
| Skills | Yes | Yes (moved from Tools) |
| Suggestions | Yes | Yes |
| Browser | Yes | Yes |
| Bank app | Yes | - |
| Reply help | Where built | - |
| Calls | Where built | - |
| Screen control | Where `ScreenLane.available` | - |
| Python | Yes | - |
| Lock | Without a health folder | Without a health folder |
| About | Yes | Yes (Version, Last answer, Read by the server, Credits, Privacy policy) |

A row inside **More** that needs the person (a Calls permission taken back, say) makes **More**'s value amber: "1 needs you". So nothing that needs the person hides.

**The tab bar on Android** becomes **Chats**, **Live**, **Timetable** (see #18 for Chats). Tools leaves; Library leaves for #18. The gear is only on Chats, at the top right, as on iPhone. A chat, Timetable and Live have no gear. The **Connections** row at the end of the plus sheet in a chat (from [Connections](connections.md#where-people-look-first)) opens Settings at Connections on both phones.

On iPhone, Settings stays a sheet from the gear, now a short list of rows that push pages, as Android already works.

### Exact words

| Place | Words |
|---|---|
| Title | **Settings** |
| Row 1 | **Server**; "{name}, connected", "{name}, not answering", "{n} servers", "Not set up" |
| Row 2 | **Connections**; "{n} need(s) you", "All on" |
| Row 3 | **What Caboose may do**; "Asks first", "Auto mode on" |
| Row 8 | **More**; "{first}, {second} and {n} more", or "{n} need(s) you" |
| Page **More**, its title | **More settings** |
| Connections page, footer (both) | "Everything Caboose connects to. Keys and sign-ins stay on this phone." |

### What moves where

| What | From | To |
|---|---|---|
| Android Tools tab | Bottom bar | Gone. Its groups are the **Connections** page; **What Caboose may do** is its own page |
| Android Settings row **Tools** | Settings | Gone; **Connections** and **What Caboose may do** replace it |
| Android **Models** | Settings | Inside **Server** |
| iPhone Server and Models sections | Settings sheet | **Server** page |
| iPhone Listening and Voice | Two sections | **Voice** page |
| iPhone Auto mode | Tools section | **What Caboose may do**, first row |
| Skills | Android top level, iPhone Tools | **More** |
| Bank app, Reply help, Calls, Screen control, Python, Browser, Suggestions, About | Top level | **More** |
| Gears | Android: four screens | Chats only |
| `goConnections(t)` | `Place.Connections` on the Tools tab | Settings, Connections |

### Edge cases

| Case | What shows |
|---|---|
| No server yet | **Server** says "Not set up" and opens first run's address screen. Connections and What Caboose may do show as usual |
| Server cannot use tools | **What Caboose may do** is hidden; Connections shows only Server-independent groups, as `ConnRules` already decides |
| Neither the server nor the phone can speak or listen | **Voice** hidden |
| The list of models never loaded | Nothing hidden, as invariant 2 says |
| A link or notice that opened Tools at a place | Opens the same place in Settings; old routes `tools` redirect to `settings/connections` for one release of state restore |
| Wide screens (Android panes) | `SettingsPanes` shows the 8 rows on the left and the page on the right; **More** is one more pane |
| Largest text | Rows grow to two lines with the value under the name, as `settingsListWrapsTheStateAsOneUnit` already checks |

### Build slice 17, frozen

**The rule** (pure, shared): which rows show at the top level and in **More**, from caps and state. Cases in `android/app/src/test/resources/settings-rows.json`: fresh install, full server, no tools, no voice, a health folder, a Calls permission taken back, iPhone with no Android-only rows. Each gives the top rows in order, the More rows in order and More's value.

| Phone | Files | Tests, seen failing first |
|---|---|---|
| Android | `ui/SettingsPane.kt` (`SettingsIndex` becomes the 8 rows and a `More` group, reading `SettingsRows`); `ui/SettingsRows.kt` (new, pure); `ui/Settings.kt` (sections become pages; a **More settings** page); `ui/Tools.kt` (split: `ConnectionsPage` and `MayDoPage`, no tab, no gear); `ui/NavBar.kt` (`Dest`: Chats, Live, Timetable); `MainActivity.kt` (routes `settings/connections`, `settings/may-do`, `settings/more`; `tools` and `library` redirect; gear removed from `Chat.kt`, `Timetable.kt`, `Library.kt`); `ui/Sidebar.kt`, `Adaptive.kt` `NavRail` (same three) | Unit: `ui/SettingsRowsTest.kt` reads `settings-rows.json`; `AdaptiveTest` for three tabs. UI: `LargeTextUiTest.settingsHasEightRowsAndMore`, `settingsListWrapsTheStateAsOneUnit` keeps passing; new `SettingsUiTest.connectionsIsReachedFromThePlusSheet` and `noGearOutsideChats` |
| iPhone | `App/SettingsRows.swift` (new, pure); `UI/SettingsView.swift` (a list of 8 rows and **More**, pages pushed in the sheet's stack); `UI/ConnectionsSection.swift` becomes a page; `UI/ToolsView.swift` gains Auto mode on top; a `MoreSettingsView` | Unit: `CabooseTests/SettingsRowsTests.swift` reads `settings-rows.json`. UI: `AuditShotsUITests` settings shots updated; new `SettingsUITests` is not needed, `ConnectionUITests` and `SkillUITests` change their path to the rows |

No data change. Preferences keep their keys; only where they are shown changes.

## 18. One search, one home

### Problem

| | Android | iPhone |
|---|---|---|
| Home | The Chat tab opens a chat; the list is **Chats** (`ui/Chats.kt`), with folders on it | **Chats** (`UI/ChatsView.swift`) is the root: Your turn, Memory, Files, Timetable, Folders, chats |
| Memory and Files | The Library tab (`ui/Library.kt`), Memory and Files as a switch | Rows on Chats |
| Search | "Search chats" on Chats (chats, documents, folders, similar) and "Search Library" on Library (documents, memory, files, similar) | One box at the bottom, "Search chats, files, memory": folders, chats, files, memory, similar |
| Result groups | Chats: Documents, Folders, Chats, Similar. Library: Documents, Memory, Files, Similar | Folders, chats by day, Files, Memory, Similar |

The person on Android has to know where a thing is kept before they can find it.

### Design

**One home, Chats, on both phones**, top to bottom:

| # | Part | Android | iPhone |
|---|---|---|---|
| 1 | Search | The box at the top | The box at the bottom, at the thumb (unchanged, see [Caboose on iPhone](iphone.md)) |
| 2 | Your turn | On the Timetable tab, as today | The Your turn section, as today |
| 3 | **Memory**, "{n} saved" | New row, opens Memory | As today |
| 4 | **Files**, "{n} kept" | New row, opens Files | As today |
| 5 | **Timetable** | It is a tab | As today |
| 6 | **Folders** | As today | As today |
| 7 | Pinned, Today, This week, Earlier | As today | As today |

Memory and Files are pages pushed over Chats on both phones. The Library tab goes, with its search and its Memory and Files switch. Its "Stored on this phone" card with **Backup** moves to the foot of the Memory page.

**One search.** The box finds chats, folders, files and memory, as iPhone does. Results come in the same groups in the same order on both:

| Group | Holds | Row |
|---|---|---|
| **Folders** | Folders by name | The folder's row, as on the shelf |
| **Chats** | Chats by title, message text and the folder they belong to | Title, then the line that matched with the words in bold |
| **Files** | Documents, attachments and pictures | Name, then the line that matched |
| **Memory** | Memories | The memory, words in bold |
| **Similar** | Close in meaning, where the server has a model for it ([finding by meaning](find-by-meaning.md)) | As today |

Each group shows 3 rows, then **Show all {n}**. A group with nothing is left out. Chats are one group, newest first, not split by day: a search result is a list of hits, not a history.

### Exact words

| Place | Words |
|---|---|
| Box hint, normal text | "Search chats, files, memory" (the iPhone words today; folders are found too, and their rows show it) |
| Box hint, largest text | "Search" |
| Box, screen reader | "Search chats, folders, files and memory" |
| Groups | **Folders · {n}**, **Chats · {n}**, **Files · {n}**, **Memory · {n}**, **Similar** |
| More of a group | **Show all {n}** |
| Nothing found, with Similar | "Nothing has these words. This comes closest." |
| Nothing found, without | "Nothing found for "{words}"." / "Try other words." |
| Memory row on Android Chats | **Memory**, "{n} saved" |
| Files row on Android Chats | **Files**, "{n} kept" |
| Tabs, Android | **Chats**, **Live**, **Timetable** |

### What moves where

| What | From | To |
|---|---|---|
| Android Memory list and **Add** | Library, Memory | Memory page from Chats |
| Android Files | Library, Files | Files page from Chats |
| "Stored on this phone" with **Backup** | Library | Foot of the Memory page |
| Android "Search Library" | Library | Gone; the Chats box finds the same |
| Android "Documents" result group | Chats search | Inside **Files** |
| iPhone chats by day in results | Search | One **Chats** group |
| Android Chat tab | Opens the last chat | **Chats** tab opens the list; a chat is pushed over it, and back returns to the list ([moving between chats](chat-navigation.md)) |

### Edge cases

| Case | What shows |
|---|---|
| One letter typed | Nothing yet; search starts at 2, as today on both |
| Locked health folder | Its name matches; nothing inside it does (health round 1.2) |
| A closed folder | Found, under its name, with "Closed" |
| A temporary chat | Never found, as today |
| Nothing kept yet | **Memory** "None yet", **Files** "None yet": the rows stay so the person learns where things go |
| Server has no model for meaning | No **Similar** group, no lever |
| Live not offered (server cannot hear or speak) | The bar has two tabs: **Chats** and **Timetable** |
| A notice or link that opened Library | Opens Memory or Files over Chats |
| Wide screens | The sidebar lists chats; Memory and Files are rows at its top, as on Chats |

### Build slice 18, frozen

**The rule** (pure, shared): `Found.groups(query, hits)` gives the groups in order, three rows each and the count. Cases in `android/app/src/test/resources/search-groups.json`: a word in a chat and a memory, a folder name that also names its chats, a file and a document with the same word, nothing found with and without similar, a locked health folder, two letters, one letter. Both apps read it.

| Phone | Files | Tests, seen failing first |
|---|---|---|
| Android | `data/LibraryLogic.kt` (`search()` returns the five groups, memories and media joined); `ui/Chats.kt` (one `SearchField` with the new hint, results in groups, Memory and Files rows); `ui/Library.kt` split into `ui/MemoryPage.kt` and `ui/FilesPage.kt`, no search, no switch; `ui/NavBar.kt` `Dest` (Chats, Live, Timetable; shared with slice 17); `MainActivity.kt` (routes `memory`, `files`, `library` redirects); `ui/Chat.kt` `SearchField` hint "Search chats, files, memory", "Search" at the largest text | Unit: `ui/LibraryLogicTest.kt` reads `search-groups.json`; `ChatsLogicTest` for the rows. UI: `ChatNavShotsTest` and `AuditShotsTest` shots updated; new `SearchUiTest.oneBoxFindsAMemoryAndAChat` |
| iPhone | `Data/Found.swift` (new, pure); `UI/ChatsView.swift` (groups from `Found`, chats in one group, **Show all**); `UI/Pieces.swift` `SearchBox`: "Search" at accessibility sizes, the screen reader label at every size | Unit: `CabooseTests/SearchTests.swift` gains `searchGroupsFollowTheSharedCases`. UI: `AuditShotsUITests` search shots; `EverydayTests` search step expects **Chats ·** |

No data change. Search stays a `LIKE` with `likeEscape` on Android and `localizedStandardContains` on iPhone; [finding by meaning](find-by-meaning.md) is unchanged.

## 19. Many folders on Chats

### Problem

Chats draws every kept folder, each as a full row with its name and one status line, above the first chat. Closed folders fold after two; open ones never fold. The order is the day the folder was made, newest first, so the folder used yesterday can be last.

| Piece | Android | iPhone |
|---|---|---|
| The shelf | `FolderShelf` in `ui/FolderCard.kt:324`, the first item of the list in `ui/Chats.kt:287` | `FolderShelf` in `UI/FolderCard.swift:358`, in `UI/ChatsView.swift:100` |
| Above it | The title, **New chat**, the search box | The title, Your turn (up to 3), **Memory**, **Files**, **Timetable** |
| Order | `FolderDao.shelf()`: open first, then `createdAt DESC` (`folders/Folder.kt:210`) | `@Query` sorted by `created`, reversed; open first (`ChatsView.swift:44`, `:74`) |
| Row | A card of 2 dp border, 64 dp at least: icon, name, status line, new mails | A list row, 48 pt at least: icon, name, status line, new mails |
| Status line | `FolderWords.stands` (`FolderCard.kt:74`) | `FolderWords.stands` (`UI/FolderCard.swift:62`) |

**How many fit before the first chat.** Worked out from the sizes in the code, on a phone of 412 by 915 dp (Android, gesture bar, three tabs) and 393 by 852 pt (iPhone). The list window is what is left between the bars: about 650 dp and 690 pt. Normal text first, then the largest (Android font scale 2, where 14 sp grows to about 26; iPhone AX5, where 17 pt grows to 53).

| Folders | Android, normal | Android, largest | iPhone, normal | iPhone, largest |
|---|---|---|---|---|
| One row | About 81 dp with its gap | About 200 dp: 2 lines of name, 3 of "Their turn, by Thursday 17 December 2026" | About 64 pt | About 480 pt: 3 lines of name, 5 of status |
| 3 | 300 dp, half the window. About 5 chats still show | 710 dp. No chat on the first screen | Starts about 400 pt down, under Your turn, Memory, Files and Timetable. With 2 Your turn rows, no chat on the first screen | 3 rows fill 2 screens. No chat until the fourth |
| 10 | No chat on the first screen. The first is 1.4 screens down | 3.5 screens down | 1.6 screens down | About 8 screens down |
| 30 | 3.9 screens down | 10 screens down | 3.5 screens down | About 22 screens down |

On Android the chats leave the first screen at 7 folders at normal text. Slice 18 adds **Memory** and **Files** rows above the folders, which moves that to 5.

**Verdict: yes, it is a UX issue, and it starts early.**

| Where it breaks | When | Why it matters |
|---|---|---|
| First screen | Android at 7 folders, iPhone at 3 with Your turn showing, both phones at 3 at the largest text | The screen is called Chats. A person who opens it to go back to a chat sees no chat |
| Finding a chat | From about 10 | Every visit is a scroll past all folders. Search helps, but only if the person knows the words |
| Scanning folders | From about 5 | All rows look the same and come in the order they were made. The folder that needs the person hides among those that do not |
| Largest text | From 3 | Each row is 3 to 8 lines, so a few folders are screens of text |

Two smaller things in the same screen:

| Seen | Cause in the code | Judgement |
|---|---|---|
| A dot and "An answer is ready" on nearly every chat | Android: `isUnseenAnswer(answerId, seenId)` (`data/LibraryLogic.kt:42`) counts a chat with no seen record as unseen. The seen records live in preferences (`Prefs.kt:340`), not in the backup, so after a restore, and for every chat answered before the dot came, each chat with an answer gets a dot. iPhone sets `unseen` only when an answer ends while its chat is not on screen (`App/ChatModel.swift:481`) | Noise, and a fault on Android. When every row is marked, no row is. The owner decided "a dot for an answer not yet seen" ([moving between chats](chat-navigation.md)); the iPhone rule is that meaning |
| "Their turn, by Thursday 17 December 2026" on 19 December | `FolderWords.stands` prints `FolderState.on(by)` (`EEEE d MMMM yyyy`) with no check against today, on both phones | Wrong in a quiet way: it reads as still to come. A day that passed is the moment the person may want to ask for news. The year is noise in the current year |

### Options

| Option | What the person gets | Verdict |
|---|---|---|
| A. Every folder, as a shorter row | One line each. 30 folders are still 30 rows above the chats; at the largest text a row cannot be one line | No: it scales with the count |
| B. Only the folders that need the person, then **All folders** | At most 3 folders on Chats, those that need the person first. The rest on one page, sorted the same way | **Chosen** |
| C. Folders as a row of chips that scrolls sideways | Short, but the status line goes, a sideways scroll hides most of it, and at the largest text a chip holds one word | No |

A fourth tab for folders was not weighed again: the owner chose three tabs (slice 17).

### Design

**On Chats**, the Folders part keeps its place and its heading with **New folder**. On iPhone **New folder** moves from its own row to the right of the heading, as on Android, and wraps under it at the largest text; that gives one row back. Under the heading:

1. At most **3 folder rows**, **2 at the largest text** (Android `bigText()`, iPhone `dynamicTypeSize.isAccessibilitySize`). Open folders only.
2. Folders that need the person come first, in the order below. Free places go to the other open folders, the one with the newest mail, entry or paper first.
3. When folders are left over, one more row: **All folders**, with the count on the right. It names the total, how many left over need the person, how many have only new mail, and how many are closed, each part left out when zero: "30, 2 need you, 1 with new mail, 4 closed". It is amber when one needs the person. Without room beside the title the closed count goes first, then the rest takes the line below. Nothing that needs the person is hidden without a word.
4. If only one folder would be left over, it shows in place of **All folders**: the row would take the same room.

With 3 open folders and none closed, Chats shows the same 3 rows as today, only in the new order. The person with few folders loses nothing.

**What needs the person or is new**, in this order (a pure rule, the same on both phones):

| Rank | Folder | Within the rank | Needs you |
|---|---|---|---|
| 1 | Something today | Newest first | Yes |
| 2 | Your turn, the day has passed | Oldest day first | Yes |
| 3 | The look of this folder alone stopped and only the person can help | Newest first | Yes |
| 4 | Your turn, within 7 days | Soonest first | Yes |
| 5 | New mails not yet seen | Newest mail first | Only with another reason of this table |
| 6 | Your turn, a later day, then no day | Soonest first, then oldest step first | Yes |
| 7 | Their turn, the day they gave has passed | Oldest day first | Yes |

New mail stands before a step that is weeks away, since the person has not seen what it says. By itself it asks for nothing, so it is counted and grouped as **New mail** and not as **Needs you**.

A look that stopped is the work of Caboose, not of the person. Caboose takes it up again by itself, see [what tries again](../architecture/folders.md#a-look-that-stopped), and until then the row says "Still looking for new mails" and wants nothing. Only the person can help when a mailbox wants a sign-in, when the server refuses the key, or when three tries over at least a day came to nothing.

**What a mailbox or the server wants is said once**, in a line above the folders, on Chats and on the page Folders, with the button that leads there. The folders that wait for it are not lifted and do not say it again. On the page the line stands under **Needs you** and counts there as one thing. On Chats the number beside **All folders** is only what is not shown, so the line is not in it. The server comes first, then each mailbox. More than two become two and "and 1 more", which opens Connections. Each line names its mailbox by the provider, and by the words before the @ only where two have the same one. A locked Your health adds no line.

| Line | Button |
|---|---|
| "Gmail needs you to sign in again." | **Sign in** |
| "Your server refused the key.", "Your server needs you to sign in again.", "Your server has not answered since 25 Dec." | **Settings** |
| "Outlook has not answered since 25 Dec.", with only one mailbox "Your mailbox has not answered since 25 Dec." | **Connections** |

Their turn on time, a folder only kept for its papers, and a busy folder still reading do not need the person. A closed folder never shows on Chats, also not when new mail or an entry arrives while it is closed.

**The Folders page**, from **All folders**. Pushed over Chats; back returns to Chats.

| # | Part | Holds |
|---|---|---|
| 1 | Title **Folders**, then **New folder** | As on Chats |
| 2 | **Needs you · {n}** | The lines of the mailboxes and the server, then the folders that need the person, by rank |
| 3 | **New mail · {n}** | Those with new mail where nothing else is wanted, newest mail first |
| 4 | **Open · {n}** | The other open folders, newest activity first |
| 5 | **Closed · {n}** | Closed folders, newest first. 3 shown; with more than 3, then **Show {n} more closed** |

A group with nothing is left out. Each row is the row of Chats, with the same menu: **Rename**, **Close folder** or **Open again**, **Share as PDF**, **Delete folder**. The page has no search, no sort and no filter: the box on Chats already finds folders by name (slice 18), and the order is chosen for the person.

**The status line, both phones, every list row of a folder.**

| Case | Normal text | Largest text |
|---|---|---|
| Your turn, a day to come | "Your turn, by Monday 21 December" | "Your turn, by Mon 21 Dec" |
| Your turn, the day passed | "Your turn, was due Thursday 17 December" | "Your turn, was due Thu 17 Dec" |
| Their turn, a day to come | "Their turn, by Monday 21 December" | "Their turn, by Mon 21 Dec" |
| Their turn, the day passed | "Their turn, was due Thursday 17 December" | "Their turn, was due Thu 17 Dec" |
| New mail | "New mail, their turn", "2 new mails, your turn by 18 January", "New mail, their turn was due 17 December", or "New mail" with no step | "2 new mails, your turn by 18 Jan" |
| Something today | "1 thing today", "2 things today, new mail" | The same |
| A look stopped and is tried again | Where it stands, then "Still looking for new mails", or "Still reading" when the server is away: "Their turn. Still reading" | The same |
| A folder waits for a line above | Where it stands, then "No new mails for now", "No more for now" after new mail, or "Not read for now" when it is the server | The same |
| Only the person can help, where no line stands above, as in a chat, and no step of theirs, nothing today and nothing overdue | "Gmail needs you to sign in again.", "Your server refused the key. See Settings.", "Your server has not answered since 25 Dec. See Settings.", "Your mailbox has not answered since 25 Dec. See Connections.", or "Not read to the end since 25 Dec. Open it to see why." New mail goes before it | The same, with the short day |
| Only the person can help, beside one of those | Both, the fault last: "Your turn, was due Sunday 20 December. Gmail needs you to sign in again." | The same, with the short day |
| A day in another year | "Your turn, by Monday 4 January 2027" | "Your turn, by Mon 4 Jan 2027" |
| No step, a mail | "Mail on Tue", or "Mail on 16 December" when older than 6 days | The same |
| No step, changed | "Changed today", "Changed yesterday", "Changed 3 days ago", or "Changed on 16 December" when older than 6 days | The same |
| No step, no mail or change | Its kind: "Trip, 17 to 18 Dec", "Your shopping, 2 orders", "Your health", "Your bills", "Folder, 3 mails", or "No mail yet" | The same |
| Closed | "Closed after the trip", "Closed, refund received", "Closed 3 Dec", else "Closed, last mail 18 Dec", "Closed, changed 17 Dec", or "Closed" | The same |

The second line takes the first that fits: its state when it has one, else when something last happened, else its kind. It is never the bare word "Folder". A changed day comes from the newest entry or paper; when mail and a change fall on the same day, the mail shows.

The line says why the folder stands where it does, then where the matter stands. A line with new mail is bold beside the dot of an unseen answer; the words alone say it, so colour is never the only sign. On the page of the folder the conversation with the new mail has the same mark until the page is left. "Was due" is the wording of slice 7's step card. The rule is the same as on the folder page: a day is passed when it is before today in the phone's zone.

**The answer dot.** Android takes the iPhone rule: a chat gets a dot only when an answer ends while that chat is not on screen. A chat with no seen record counts as seen. One number, `seenFloor`, the newest message id when the new version first runs or when a backup is restored, stands in for every older answer, so nothing that came before gets a dot. Words stay: "An answer is ready" and the dot, as decided. iPhone does not change.

Options weighed for the dot: drop the words and keep the dot (still on every row, so still noise); a count on the tab (one more sign to learn); fix the rule (chosen: the dot means what it was decided to mean).

### Exact words

| Place | Words |
|---|---|
| Row under the folders on Chats | **All folders**, value "{n}", then ", {m} need(s) you", ", {k} with new mail" and ", {c} closed", each left out when zero: "7, 1 needs you, 1 with new mail" |
| Screen reader for that row | The whole count, also when the line leaves the closed ones out: "All folders, 30, 2 need you, 4 closed. Button" |
| Folders page title | **Folders** |
| Groups | **Needs you · {n}**, **New mail · {n}**, **Open · {n}**, **Closed · {n}** |
| Fold of closed folders | **Show {n} more closed** (unchanged) |
| Status lines | The table above |

Gone: the year in a status line of the current year, and "by" before a day that has passed.

### What moves where

| What | From | To |
|---|---|---|
| Open folders past the third (second at the largest text) | Chats | The Folders page, behind **All folders** |
| Closed folders | Chats, two then **Show more closed** | The Folders page, **Closed**, 3 then **Show more closed** |
| The order of folders | Day made, newest first | What needs the person, then newest activity |
| **New folder** | Heading on Chats (Android), its own row (iPhone) | The heading on both, and on the Folders page |

### Edge cases

| Case | What shows |
|---|---|
| No folder | The line that says what a folder is, with **New folder**, as today |
| 1 to 3 open, none closed (2 at the largest text) | All of them, no **All folders** |
| 4 open at normal text | All 4: one left over shows in place of the row |
| Only closed folders | No folder row; **All folders**, "{n}, {n} closed" |
| A closed folder gets new mail or an entry | It stays off Chats; it shows in **Closed**, by its closed line |
| More than 3 need the person | The first 3 by rank; the row says "{m} need you" |
| iPhone, a folder whose step stands in Your turn above on Chats | It is one of the 3, but it is not drawn again under Folders, and it does not count in "more need you": the person already sees it. With 3 such folders, Folders shows only **All folders**. On the Folders page it shows as usual. Android has Your turn on the Timetable tab, so nothing is skipped |
| Locked health folder | Its row says only its locked words, as today. It ranks by its latest activity only, never in Needs you on Chats, so its place does not tell what is inside |
| A shop order's folder | Left out, as today (`shop_pages` role `order` on Android, `orderIds` on iPhone) |
| A folder changes rank while Chats is on screen | The order holds until Chats is shown again, so a row never jumps under a finger. Its status line updates at once |
| Text size changes | The count of rows follows at once (3 or 2) |
| Search typed | The search groups of slice 18. **Folders · {n}** lists every folder that matches, open or closed, 3 then **Show all {n}** |
| Wide screens (Android sidebar) | The same rule; **All folders** opens the page in the right pane |
| The answer dot after a restore | No chat has a dot; new answers from then on do |

### Screen reader

Each folder row reads its name and its status line, which holds the new mails, then the actions **Rename** and **More**. **All folders** reads its count and, when some need the person, how many. The groups on the Folders page are headings, so a person can jump between **Needs you**, **New mail**, **Open** and **Closed**.

### Build slice 19, frozen

**The rule** (pure, shared): `FolderShelfRules.home(folders, today, big, inTurn)` gives the rows on Chats, the count for **All folders** (0 for no row) and how many left over need the person; `FolderShelfRules.page(folders, today)` gives the groups. Each folder comes in as its state, its next step with whose turn and day, its newest activity, its new mails, its busy or stopped state and whether it is locked. `FolderWords.stands(f, s, today, short)` gives the status line. Cases in `android/app/src/test/resources/folder-shelf.json`, read by both apps: none; 2; 3; 4 open (one left over shows); 30 with 5 needing the person; 30 with none; only closed; largest text with 3; a your-turn day passed; a their-turn day passed; a day next year; a locked health folder with an open step; iPhone `inTurn` skip; a shop order folder; a stopped read.

| Phone | Files | Tests, seen failing first |
|---|---|---|
| Android | `folders/FolderShelfRules.kt` (new, pure); `folders/Folder.kt` (`FolderDao.shelfMails()` and `shelfEntries()`, flows of the mails and entries of kept and closed folders, so the order is known before rows draw); `ui/FolderCard.kt` (`FolderShelf(home: Boolean)` reads the rule, draws the **All folders** row, order held while shown; `FolderWords.stands` takes `today` and `short`); `ui/FoldersPage.kt` (new: title, **New folder**, the three groups); `surfaces/Links.kt` (`Place.Folders`); `MainActivity.kt` (route `folders`); `data/LibraryLogic.kt` (`isUnseenAnswer(answerId, seenId, floor)`); `data/Prefs.kt` (`seenFloor`, set on the first run of the version and after a restore in `BackupCodec`) | Unit: `folders/FolderShelfRulesTest.kt` reads `folder-shelf.json`; `ui/LibraryLogicTest.kt` gains `noRecordBelowTheFloorIsSeen` and `anAnswerAfterTheFloorIsNew`. UI: `FolderManyUiTest.thirtyFoldersLeaveTheChatsOnTheFirstScreen` (30 seeded, the first chat row inside the window at font scale 1 and 2, **All folders** shows "30, 2 need you"); `FolderManyUiTest.allFoldersOpensThePageInItsOrder`; `noFolderYetSaysWhatOneIs` and the `lightLargest`, `darkLargest` tours keep passing |
| iPhone | `Folders/FolderShelfRules.swift` (new, pure); `UI/FolderCard.swift` (`FolderShelf` takes the rule's rows, draws **All folders**, and **New folder** beside the heading; `FolderWords.stands` with `today` and `short`); `UI/FoldersPage.swift` (new); `App/CabooseApp.swift` (`Router.Page.folders` and its destination); `UI/ChatsView.swift` (passes the folders in Your turn as `inTurn`, holds the order while shown) | Unit: `CabooseTests/FolderTests.swift` gains `folderShelfFollowsTheSharedCases`. UI: `FolderUITests.testThirtyFoldersLeaveTheChatsInSight` (seeded, normal and AX5: a chat row is hittable without a scroll at normal text, **All folders** is, at AX5); `testAllFoldersOpensThePage`. `testItIsFoundAgainInTheLargestText` keeps passing |

No data change on iPhone. On Android, one preference, `seenFloor`; no migration, the Room version stays. Light and dark use the existing amber text colours (`C.amberText`, `Ink.amberText`), measured by `ContrastTest` and `InkTests` as today.

## Order to build

Slices 17 and 18 share the Android tab bar, so they land together on Android: **18 first** (Memory and Files move off Library), **then 17** (Tools leaves). Slices 7 and 12 stand alone and can go in any order. Slice 19 comes after 18 on Android, since both change the top of Chats; on iPhone it stands alone. Each slice is whole on its own on each phone.

## Decided

The owner, 20 December 2026: take the recommended answers.

| Question | Decision |
|---|---|
| Android tab bar of three (**Chats**, **Live**, **Timetable**), or four with **Folders** as a tab | Three: folders live on Chats on both phones, and a fourth tab is one more place to know. |
| **Lock** at the top level only when a health folder exists | Yes. |
| The step card above the summary at every size, not only the largest | Yes: one order is easier to learn and to test. |
| How many folders on Chats before **All folders** | 3, and 2 at the largest text. |
| A their-turn day that has passed counts as "needs you" | Yes: it is when the person may ask for news. |
