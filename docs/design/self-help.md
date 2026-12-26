---
type: Design
title: Caboose helps set itself up and fix itself
description: How a chat answers "Why does search not work?" from the app's real state, which fixes the model may make and which wait for the person's OK, how a step that needs a key or a sign-in hands over to its screen, and how all of it stays out of the frozen prompt, on both apps.
status: stable
tags: [design, ux, settings, approvals, tools, context]
---

# Caboose helps set itself up and fix itself

**Recommendation: option B.** One read tool, `app_status`, tells the model the state of one part of Caboose, built from the same code that draws the Settings screens, with the last fault of that part and what can be done about it. The app shows the same facts as a **state card** in the chat, drawn by the app, with up to two buttons: open the screen, and the one fix the app can make. A second tool, `app_change`, makes such a fix when the person asks for it in words, behind the usual gate. A key, a password or a sign-in is never asked for in the chat: the card opens the screen that takes it. Nothing about the app's state goes into the system prompt or the tool block.

Mock: `design/mocks/self-help.html`, light and dark, at the normal and the largest text size. Backlog item #12. Built on both apps.

## The problem

Caboose knows a great deal about itself, and the model knows none of it. Asked "Why does search not work?", a model guesses from what it knows of apps in general, or says it cannot see the settings.

| What the app knows today | Where | Does the model see it? |
|---|---|---|
| What the server offers and what is hidden, and why | `Caps`, `capsReport` (Android `agent/Caps.kt`, `ui/CapsReport.kt`); `Caps.of` (iPhone `Net/Models.swift`) | No. Settings, About shows it |
| The state of each model server: refused key, no plan, cannot reach, signed out | `ServerLogic` lamps and cards (Android `ui/ServerLogic.kt`); `ServersView` (iPhone) | No |
| Why a service said no to an answer: no credit, a limit, signed out, a closed model | `ServiceFault.Why` (both apps, `net/ServiceFault.kt`, `Net/ServiceFault.swift`), kept in the fault row of the chat by `Fault` | Only the words of the fault row, if the model reads the chat |
| Which search service is chosen, with or without a key | `Settings.searchKind`, `searchState` (Android `ui/SearchUi.kt`); `SearchView` (iPhone) | No |
| Why the chosen search service failed: no credit, key refused, no answer | `SearchFault.why`, said by `Searching.notes()` in one tool result (both apps, `agent/SearchProviders.kt`, `Agent/Search.swift`) | Once, inside the result of that one search. **Not kept anywhere** |
| The state of each service a chat can use: ready, sign in, not well, failed, off | `McpState` and `ConnectionsLogic.rowView` (Android); `Connections.State` (iPhone `App/Connections.swift`) | No. A lost sign-in shows `SignInAgain` in the chat |
| The state of each mailbox: connected, sign in, offline, slow, password refused | `MailState` and `MailLogic` rows (Android `ui/MailLogic.kt`); `MailView` (iPhone) | No |
| What each scheduled run did last: ok, fault, open for an OK, asked something | Table `automation_runs`, `status` and `text` (Android `data/Runs.kt`) | No |
| The level of each tool: auto, ask, off. Auto mode | `ToolLevels` (Android `agent/ToolLevels.kt`), `Settings.levels` (iPhone) | Only by the tools it gets |
| Microphone and notifications allowed | The Tools screen (Android `ui/Tools.kt`); `PhoneStart` | No |
| Battery, network, phone model | `device_info` tool (Android `agent/Tools.kt`) | Yes, the one tool about the phone today |

Two more things matter. The Settings list already says each section's state in a word or two (`SectionInfo` in Android `ui/SettingsPane.kt`), and Android can open any Settings section by its title (`goSettings` in `MainActivity.kt`) or a server's page (`server/{id}`). So the pieces of an answer and the way to a screen are there; what is missing is a way for the model to read them, a record of the last fault, and a way to hand the person to the right screen from a chat.

The docs in `docs/usage/` are not shipped with the app, and are written about code and files. They are not what the model should read: the screens' own sentences are, because they are always in step with what the app does.

## Who it is for

| Person | Says | Needs |
|---|---|---|
| New, has never heard of an API | "Set up search", "Connect my mail" | Be taken to the one screen that does it, and told what to bring |
| Something broke | "Why does search not work?", "Why did my morning run not come?" | The real reason in one sentence, and the one thing that fixes it |
| Curious | "Which model reads photos?", "What can you do here?" | What is set and what the server's list says, never a ranking |

## Options

| | A. Words only | B. State tool, state card, change tool | C. A check screen in Settings |
|---|---|---|---|
| What the model gets | `app_status`, a text report | `app_status` and `app_change` | Nothing. It sends the person to the screen |
| What the person sees | An answer in words: "Open Settings, Web search" | The answer, and below it the app's own card with the facts, **Open** and the fix | A link to a page of lamps |
| Way to the screen | Told, then found by hand | One tap on the card | One tap, then find the line |
| A fix | By hand | One tap on the card, or "Do it" in words, with the gate | By hand |
| Can the model get it wrong | It can say the wrong place or the wrong reason | The card shows the truth even if the words are off | Nothing to get wrong, nothing explained |
| Works without a model that can use tools | No | No; Settings shows every lamp | Yes |
| Cost to build | One tool, one fault record | Two tools, one fault record, one card | One screen |

**Why B.** A is half a help: the person is told where to go and must find it, and a model's words are the only proof. C does not help in a chat, which is what #12 asks for, and repeats what the Settings list already says. B keeps the model to explaining and puts the facts and the buttons in a card the app draws, the way an approval gate is drawn by the app and cannot be styled by the model. The fix is a tap on a button the person can read before tapping, never a switch the app flips from a guess.

## How a question is answered

```mermaid
sequenceDiagram
  participant P as Person
  participant M as Model
  participant A as App
  P->>M: Why does search not work?
  M->>A: app_status(part: "search")
  A-->>M: Kagi chosen, key saved. Last search 09:12: no credit left. Built-in answered. Fix: use_builtin_search. Screen: search
  A-->>P: State card: Kagi, red lamp, "No credit left", Use the built-in search, Open Web search
  M-->>P: Kagi says your account has no credit left, so since 09:12 the built-in search has answered instead...
```

1. The model gets `app_status` like any tool: the [sensor](../architecture/context-engine.md#which-tools-a-chat-carries) adds it when a message is about Caboose itself, and `more_tools` lists it.
2. The model asks for one part, never all at once, so the answer is short and the card is one card.
3. The app builds the report from the code that draws that part's screen, and the card from the same report. The words and the card cannot disagree.
4. The model answers from the report. Its tool description says: answer only from the report, name only the fixes and screens it lists, never ask for a key or a password, and never guess a cause the report does not give.

### The parts

| Part | What the report holds | Last fault from | Screen |
|---|---|---|---|
| `server` | Each model server: its name, address, kind, state line, the jobs it does | `ServerLogic`, the last `ServiceFault` of a chat answer | The server's page (`server/{id}`, `ServerView`) |
| `models` | Each job (chat, pictures, hearing, voice, short jobs, decisions, research): the model in use, and what its list says it can do: "the list says it takes images", "the list does not say" | `Caps`, `capsReport` | Settings, Models |
| `search` | The chosen service, key saved or missing, the address when the person set one, whether the built-in search was turned away | The last `SearchFault`, the last time the built-in one was turned away | Settings, Web search; later the Kagi setup of #9 and #10 |
| `services` | Each connected service: name, state (ready, sign in, not well, failed, off), how many tools, level of its tools | `McpState` and its detail | Services; later the one place for connections of #13 |
| `mail` | Each mailbox: provider, state, last checked | `MailState` and its fault | The mailbox screen; later the mail services of #11 |
| `memory` | Nowledge Mem on or off, connected or not, local memory in use | Mem status | Settings, Nowledge Mem |
| `runs` | Each run: name, next time, on or off, the last result with its time and status | `automation_runs`, the gate that timed out | The run in Timetable |
| `phone` | Notifications, microphone, location, exact alarms on Android: allowed or not | The system | The system's page for Caboose |
| `tools` | Each group of tools: its level. Auto mode on or off | `ToolLevels` | Tools (Android), What Caboose may do (iPhone) |

### What the report never holds

| Never | Instead |
|---|---|
| A key, a token, an app password, a client id | "Key saved" or "No key" |
| Words of a message, a mail, a memory, a document or a chat title | Counts and states only |
| Senders or subjects of mail | "Last checked 09:40" |
| A ranking of models | What each list says, and what the person picked |

Addresses of servers and names of runs and services are in the report: the person typed them, and the server is trusted with what is in a chat.

### Example reports

These are what `app_status` returns, word for word, in the mock. The lines are fixed in form so both apps write them the same way, and the shared cases in `self-help.json` hold them.

```text
Part: search
Chosen: Kagi. Key: saved on this phone.
State: not working.
Last fault: today 09:12, Kagi could not be used: there is no credit left. The built-in search answered instead, 4 times since.
Fixes: use_builtin_search (asks first).
Screens: search. Credit is added on the Kagi website.
```

```text
Part: runs
Morning mail: on, every weekday at 07:30. Next: Fri 18 Dec 07:30.
Last: today 07:30, stopped. It waited for your OK, and nobody answered in 5 minutes.
Fixes: run_now:morning-mail (asks first).
Screens: run:morning-mail.
```

## Which fixes the model may make

A fix is one of a fixed list. The model names a fix that the last report offered, and the app does it the same way as the screen's own button. Reads never ask a second time: a fix that only checks is a read.

| Fix | Part | Asks first | Why |
|---|---|---|---|
| Check the server, a service or a mailbox again | server, services, mail | No | A read. Changes nothing |
| Check the search service again | search | **Yes**, when the service bills each search | It costs one search on the person's account |
| Use the built-in search | search | Yes | Changes a setting. Undo on the receipt |
| Use a model for a job | models | Yes | Only a model the person named, or the only one whose list says it does the job. Never picked by name, size or price |
| Switch a service or a mailbox on or off | services, mail | Yes | Changes what every chat can do |
| Let an off tool ask again | tools | Yes | Only from off to ask. Never to always |
| Turn a run on, or run it now | runs | Yes | A run may send |
| Download what the phone needs to listen | models | Yes, with its size | Like the Python download: it puts something on the phone |

**Never by the model**, also in auto mode, also when "Always for this tool" is set:

| Never | Why |
|---|---|
| Type, paste or change a key, a password or a client id | Secrets go only into the screen that seals them |
| Sign in, or sign out | Only the person signs in, in the browser |
| Remove a server, a service, a mailbox or a run | Not undone by Undo |
| Turn auto mode on, or set a tool to always | These are the person's own levers, see [ADR 0003](../adr/0003-approvals-are-the-users-to-set.md) |
| Allow a system permission | Only Android or iOS can ask. The card opens the system's page |
| Change the person's instructions | They are the person's words |

The gate for `app_change` is the usual one: what it does, where, the three choices **Allow once**, **Not now** and **Always for this tool**. Auto mode lets it through. A scheduled run gets `app_status` but never `app_change`: a setting changed while nobody looks is a surprise. The receipt says what changed and has **Undo** where the change can be undone.

## The state card

| Line | Example | Rule |
|---|---|---|
| Head | Lamp and "Web search" | The part, in the words of its screen |
| State | "Kagi · Not working" | Red, amber or green lamp, always with the word |
| Why | "No credit left on your Kagi account since 09:12. The built-in search answered instead." | The screen's own sentence for this fault |
| Buttons | **Use the built-in search**, **Open Web search** | At most two: the fix, then the screen. No fix, only **Open** |

A tap on the fix button is the person's own act on a button that says what it does, so it does not ask again, as with a button on the screen itself. A fix that costs money or downloads still shows its question, unless auto mode is on. The card updates in place when the state changes, and is kept in the chat as it was last shown.

When all is well the card is green and says so: "Kagi · Working. Last search 09:40." There is no fix button then.

## Setting up: secrets go to a screen

"Set up Kagi", "Connect my Proton mail", "Add my Readwise": the model asks `app_status` for that part, sees it is not set up, and the card offers **Set up Kagi**. The tool description says: never ask for a key or a password in the chat.

| Step | What happens |
|---|---|
| 1 | The card says what the person needs to bring, from the screen's own words: "Kagi needs a key from your Kagi account. It is billed per search." |
| 2 | **Set up Kagi** opens the search screen with Kagi chosen. Later this is the Kagi setup of #9 and #10, the mailbox screens of #11, or the one place for connections of #13 |
| 3 | The person pastes the key there, or signs in in the browser, and the screen checks it as today |
| 4 | Back opens the chat again. The card shows the new state: "Kagi · Working" |
| 5 | The next message carries one line at its tail: "Changed in Settings since your last answer: web search is Kagi, it answers." So the model knows without asking again |

A key pasted into the chat anyway is not taken by the app, and the model says: "Paste it on the screen instead, where it is locked on this phone." The app does not look for key-shaped text: that would be a guess, and the chat already goes only to the person's own server.

## The frozen prompt prefix

[Invariant 1](../architecture/context-engine.md): the system prompt and the tool block keep their bytes between turns.

| Where state could go | Chosen? | Why |
|---|---|---|
| The system prompt | No | It is written once per chat. State changes |
| The tool block, a description that lists what is set up | No | It would change the block when a setting changes |
| The tail of every message, a summary of all parts | No | Many tokens on every turn, for a question asked once a month |
| A tool result, `app_status` | **Yes** | Read when needed. It stands in the history like any result and is replayed as it was |
| One tail line after a change made on a screen opened from this chat | **Yes** | Volatile, short, only when it happened. Stored with the turn, so the message keeps its bytes |

The descriptions of `app_status` and `app_change` are fixed text: they list the parts and the kinds of fix, never what is set up. A new chat carries `app_status` from the start when the window allows; an older chat gets it from the sensor or `more_tools`, which grows its block once and never shrinks it.

## The last fault

Today a search fault lives in one tool result and is gone. A small store keeps, for each part and each item in it, the last fault: when, a code (`ServiceFault.Why`, the `SearchFault` reason, the `McpState` detail, the `MailState` fault, the run status) and how many times since. Not the request, not the answer, not a key. It is on the phone only, never in a backup, and is cleared when the part works again. Debug logs keep their rule: hashes, never text.

## Both phones

| | Android | iPhone |
|---|---|---|
| Tool names and parts | Same | Same |
| Report lines | Same, from `self-help.json` cases | Same |
| Screens | Settings sections by title, `server/{id}`, Tools, Timetable run, Android's app settings | Settings pages, `ServerView`, Services, What Caboose may do, Timetable, iOS Settings for Caboose |
| `phone` part | Notifications, microphone, location, exact alarms | Notifications, microphone, location. iOS has no exact-alarm setting |
| Runs | Last result from `automation_runs` | Last result from the run's own record. A run iOS did not start in time says so: "iOS did not let it run before 08:00" |

Shared cases in `self-help.json`, next to `actions.json`, hold for each part a state, the report lines, the card, the fixes offered and whether each asks. Both apps run them.

## Edge cases

| Case | What happens |
|---|---|
| The chat server does not answer | No model can help. The chat's own notice says "Your server is not answering" with **Open the server**, as today. That notice is the help |
| The chat model cannot use tools | `app_status` is not offered. Settings shows every lamp. Nothing is offered that can only fail |
| The model list has not loaded | The report says "The server has not answered yet", as `capsReport` does. Nothing is called hidden |
| Offline | The report is read from the phone, so it works. The model needs the server, so only a model on this phone could answer |
| Nothing set up at all | The first-start setup is the help; the chat cannot run without a server |
| A temporary chat | `app_status` and `app_change` are there. They keep nothing of the chat |
| A scheduled run | `app_status` only |
| Two faults in one part | The newest first, then "and 1 more" with **Open** |
| A fix that did not help | The receipt says so with the new state: "Still not working: Kagi refused the key" |
| A screen reader | The card is read as one: "Web search. Kagi, not working. No credit left since 09:12." Its buttons are actions of the card. A change says so once, politely |
| The largest text | The buttons stack under the words, full width. The why line wraps, never cut |
| Light and dark | Solid grounds. A red lamp always has its word. Colours only from the theme, as measured by `ContrastTest` and `InkTests` |

## Open questions for the owner

| Question | Recommended answer |
|---|---|
| Should a check of a billed search service ask first, also in auto mode? | No, decided on 26 December 2026: one check costs little, and the searches of a chat bill in auto mode anyway. Without auto mode it asks |
| May the model ever pick a model for a job by itself? | Only when one model alone fits by its list, and then with the gate. Never by name or size |
| Should a scheduled run be able to fix things? | No. It reads state, and says what it found in its result |
| Should the card show for "What can you do here?", where nothing is wrong? | Yes, a green card with **Open** to the part. It shows where the answer came from |
| Should the app warn when a message looks like a key? | No. It is a guess, and the chat goes only to the person's own server. The model says where to paste it |
| Ship the `docs/usage` pages for the model to read? | No. The screens' own sentences, through `app_status`, stay in step with the app; the docs do not |

## Decided

The owner accepted option B on 17 December 2026 with every recommended answer:

- Option B: one read tool `app_status`, one change tool `app_change`, a state card drawn by the app, and fixes behind the usual gate.
- Checking a search service that bills per search asks first, unless auto mode is on.
- The model may pick a model for a job only when exactly one model fits by its list, and then with the gate.
- A scheduled run only reads state; it never gets `app_change`.
- A green "all well" card is shown when nothing is wrong, with **Open** to the part.
- The app does not warn when a pasted message looks like a key. The model says where to paste it.
- The `docs/usage` pages are not shipped for the model; the screens' own sentences are used.
