---
type: Design
title: First run and quiet suggestions
description: The way from installing Caboose to its first useful answer on both apps, measured in taps and words, a review for people who are not technical, a shorter way, permission asked at the moment it is needed, and one quiet suggestion system with a weekly budget in place of six separate offers.
status: draft
tags: [design, ux, onboarding, permissions, connections, words]
---

# First run and quiet suggestions

**Recommendation.** Keep the first question and its order as decided, and take away what stands between a connected server and the first answer: the Ready page becomes one green line in the chat, a backup is offered at the start, the choices fold to four, and the starters show Caboose doing something on the phone. Ask for a permission only when the person starts the thing that needs it, with one plain sentence before Android or iOS asks. Fold the six separate offers that exist today into **one quiet suggestion**: a card under the answer that just needed the ability, each kind once, **No thanks** means never, and at most **one a day and two a week**.

The first useful moment is **a reminder set on the phone from the first message**: "Remind me to call the dentist at 9", with the OK that a change on the phone asks for anyway, and a reminder that comes. It is something Caboose did, not only said, it needs nothing but the server, and it is the moment the notice question makes sense to anyone, so the OK carries that reason and Android or iOS asks right after it.

Mock: `design/mocks/onboarding.html`, light and dark, at the normal and the largest text size. Built on both apps on 17 December 2026.

## Who it is for

| Person | Comes with | Needs |
|---|---|---|
| Someone who never heard of a server | A phone, maybe a ChatGPT plan, a friend who said "try this" | To find their way in one screen, and see Caboose do something real before reading more |
| A Roundhouse or home computer owner | An address and a key | Paste, connect, chat. No tour |
| Someone coming back | A backup file, a new phone | Their chats back before anything else |
| Anyone, a week later | A working Caboose | To hear about mail, a search service or a backup only when it would have helped just now, and never twice |

## Today

What the code does on both apps from a clean install, with the Android steps shot on a clean emulator. Paths are under `android/app/src/main/java/app/caboose/` and `ios/Caboose/`.

### The way in

| Step | Android | iPhone | Words to read |
|---|---|---|---|
| Welcome | "Your assistant, on your phone. Chats and memory stay here. You choose who does the thinking." **Get started** (`ui/Setup.kt` `SetupScreen`, step `welcome`) | Same words, plus **Restore a backup** (`UI/SetupView.swift`, `UI/BackupView.swift`) | 20 |
| Do you have an AI server? | Five cards and two links: No or not sure (OpenRouter), Yes Roundhouse (Recommended), Yes on my computer, Continue with ChatGPT, I have an AI plan already, See an example, Type an address (`ui/Setup.kt` step `choose`) | The same seven (`UI/PowerView.swift`) | about 100 |
| The way chosen | Roundhouse: address, key, "run `rh keys mint`", Connect. OpenRouter: sign-in. Home computer: program, address. Plan: key from a website | The same, with the system Paste button, a line on what goes to the server, and the Local Network question on a home computer | 45 to 200 |
| Ready | What works: Chat, Photos you send, Making pictures, Speaking and listening. **Send a first message**, **Restore a backup** (`Ready`) | The same list (`PowerView.swift`) | about 40 |
| Empty chat | "What are we working on?" and up to five starters, each only if the server can (`ui/Chat.kt` `suggestions`) | Four starters, each only if its tool is there (`UI/ChatScreen.swift`) | about 25 |

Counted on Android, from the launcher to the first answer: see the table in [Measured](#measured).

### Without a server

There is no way into the chat. **See an example** plays a fixed chat with a calendar step and an approval card, then **Connect Caboose** leads back to the question (`ui/Setup.kt` `ExampleChat`, `UI/ExampleView.swift`). Shortcuts and widgets on iPhone say "Open Caboose and connect it to your server first." This is right by the rule that a feature with no model behind it is hidden; it is a dead end only if the person has no way at all, which the first card ("No, or I am not sure") answers.

### Permission questions

| Permission | Android: when, and a reason first? | iPhone: when, and a reason first? |
|---|---|---|
| Notices | After coming back to an answer, once: "You can leave while an answer is written. Shall Caboose tell you when it is ready?" (`turns/NoticeOffer.kt`). Right after the first reminder, with no reason (`ui/Chat.kt`). On **Start research**, with no reason. From a folder, with a reason (`ui/FolderReminders.kt`). Opening the Timetable's run form | On leaving the app while an answer is written, with no reason (`App/Away.swift`). Opening the Timetable when runs exist. Bills, letters, backup. Only folders give a reason first (`UI/FolderReminders.swift`) |
| Microphone | A tap on the mic, Android asks at once; a refusal gets "Dictation needs the microphone. Open settings" (`ui/Chat.kt`). Live shows **Allow** with a line first (`ui/Live.kt`) | A tap on Live, iOS asks at once (`Voice/LiveModel.swift`) |
| Calendar | A dialog that says why first, then Android: "Caboose needs this to see your events. It reads them only when you or a scheduled run ask, and sends them to your server for the answer. It changes nothing." (`calendar/CalendarAccess.kt`) | iOS asks at once when a message needs the calendar (`Agent/CalendarRead.swift`); its own dialog carries the reason from `project.yml` |
| Camera | Android asks at once from the plus menu | A sheet says why first in Live (`UI/LookView.swift`); the chat's camera asks at once |
| Location | A reason first (`place/LocationAccess.kt`) | iOS asks at once, a reason only for place alerts (`Agent/Near.swift`) |
| Local network | Not asked | Asked by iOS on the first connection to a home computer, explained only after a failure (`UI/HomeView.swift`) |
| Contacts | A dialog that says why first, then Android: "Caboose needs this to look up people you ask about. It reads contacts on this phone only when you ask, and sends only the matching entries to your server for the answer. It changes nothing." (`contacts/ContactsAccess.kt`) | A dialog that says why first, then iOS (`Agent/ContactsRead.swift`); its own prompt carries the reason from `project.yml`, including limited access |
| Photos, files | Not asked: pickers need no permission | Not asked; saving a picture asks for add-only access |

### Offers of something more

| Offer | Where | Its own rule |
|---|---|---|
| Notices after leaving an answer | Under the chat, Android | Once, whatever the answer |
| Ask another model, as a second opinion | Under one answer | Once (`secondOffer` in `data/Prefs.kt`) |
| Papers of a folder to a drive | Folder | Asked once |
| A folder for a group of mails | Under an answer, iPhone (`App/ChatFolders.swift`) | Once per group |
| Pictures and voice with a ChatGPT plan | Settings, iPhone | Always while it applies; cannot be closed |
| Working Memory card, Your turn line | Empty chat | Only with something to show; **Hide today** |
| Connection offer in a chat ([Connections](connections.md#offered-in-a-chat)) | Under the answer | Designed, not built: once a chat per kind, gone after three **Not now** |
| State card ([Self-help](self-help.md)) | In the chat when asked | Designed, not built |

Six rules, made one at a time. None of them knows about the others, so on a bad day a person could see three in a row.

## Measured

Shot on a clean install of the `play` debug build on the headless emulator, against an invented server that lists two models and says nothing about them. Words are every visible word on each screen, headings and buttons included, from the screen's own text. Typing an address and a key is not counted as taps.

| Way | Today: taps | Today: words | Improved: taps | Improved: words |
|---|---|---|---|---|
| Roundhouse, address and key copied | 5: Get started, Roundhouse, Paste, Send a first message, a starter | about 250 | 4: Get started, Roundhouse, Paste, a starter | about 130 |
| Type an address, a list that does not say which model chats (shot) | 11: Get started, Type an address, two fields, Connect, Chat model, a model, Continue, Send a first message, the box, send | 307 | 7: Get started, Other ways, Type an address, two fields, Connect, a starter | about 165 |
| No server | No way in. The example: 3 taps, 124 words, then back to the question | | The same; the first card is the way for them | |
| Sign-in services | OpenRouter 127, ChatGPT 157, an AI plan 120 and its service 126 words, before the website | | Unchanged: these pages say what money and data depend on | |

Measured again on 17 December 2026 from a clean install of the `play` debug build on the headless emulator, with the same invented server of two bare model names: the improved way took 7 taps and about 165 words through **Other ways** and **Type an address** (predicted 7 and about 150), and 4 taps and about 130 words on Roundhouse (predicted 4 and about 115). The words are every visible word on the screens along the way, without the persistent top and bottom bars, with **Other ways** open and the typed address counted. The probe removed the chat model question and the Continue tap.

The biggest single cost on the shot way was a question the person could not answer: which of two model names chats.

| Shot | What was seen |
|---|---|
| Settings after setup | Nowledge Mem "Off", Bank app "Not picked", Python "Not installed", Backup "Not backed up": six states that read as things left undone |
| Tools | "Draw an image" and "Make an audio clip" listed while Ready said this server makes no pictures. To check against invariant 2 |
| Timetable, empty | 114 words, and **Allow exact times** before any run exists |
| **Describe a new run** | Android's notice question at once, with no line of ours; Tools says only "Asked when you add a run" |
| Camera in the plus menu | Android's question at once; a refusal gets "Camera is blocked. Open settings" |
| Calendar **Allow** in Tools | "Read your calendar?" with the reason, then Android: the model to follow |
| Microphone | Not shown with a server that cannot listen, so never asked: right by invariant 2 |

## Review

Nielsen's heuristics, read with a person who is not technical in mind. Weight: how many people it stops or slows on the way in.

| # | Finding | Heuristic | Weight |
|---|---|---|---|
| 1 | The first answer waits behind the Ready page, a table of jobs and models the person has not needed yet | Aesthetic and minimal design | High |
| 2 | The choice screen holds seven ways and about 100 words; the person who knows least reads the most | Recognition over recall, minimal design | High |
| 3 | A returning person on Android sets up a server first and is offered the backup only after it, on the Ready page | Match with the real world | High for them |
| 4 | The notice question comes without a word of why after a reminder and on Start research (Android), and on leaving an answer (iPhone). A refusal there is lasting | Help users recognise, user control | High |
| 5 | Starters are about what the person reads (news, calendar), not what Caboose does; none shows it acting on the phone | Match with the real world | Medium |
| 6 | Six separate offers, each with its own memory; no shared limit | Consistency, minimal design | Medium, grows with every feature |
| 7 | When the server's list does not say which model chats, setup stops on "Chat model. Could not tell what these do." and a list of names: a choice by name, before the first answer, for someone who cannot know | Error prevention, match with the real world | Medium: home computers and typed addresses |
| 7b | "Model" and "base URL" on Ready and Type an address | Match with the real world | Low: only on the ways that need them |
| 8 | "You choose who does the thinking" on the first screen asks a question before anything happened | Minimal design | Low |
| 9 | The iPhone's Pictures and voice note cannot be closed | User control and freedom | Low |
| 9b | Settings right after setup shows six "Off", "Not picked", "Not installed" states, and the empty Timetable 114 words with **Allow exact times** before any run | Minimal design | Medium: reads as a list of chores |
| 9c | Android asks for notices at once on **Describe a new run**, with no line of ours | Help users recognise | Medium |
| 10 | Calendar on iPhone, the mic on both, the camera in a chat: the system asks with no line of ours first | Help users recognise | Low: the tap says what it is for |

What works and stays: the first question and its order, paste that fills both fields, the check card that says what went wrong in words, Android's calendar dialog that says why first, the folder's notice question, the example for people without a server, everything hidden that the server cannot do.

## Options

| | A. Trim the way in, one suggestion system | B. A short tour after connecting | C. A setup checklist screen |
|---|---|---|---|
| What changes | Ready folds into the chat, choices fold, backup moves to the start, one ledger for offers | Three pages after Ready: what Caboose can do, permissions, mail | A list in Settings with ticks: server, search, mail, notices, backup |
| Taps to the first answer, Roundhouse | 4 | 8 or more | 5 |
| Room in the person's head before the first answer | One question, one form | One question, one form, three pages | One question, one form, and a list of what is "not done" |
| Permissions | When needed, a line first | All at once, up front | From the list, out of context |
| Later offers | One card under the answer that needed it, budgeted | None after the tour | A count that stays until all is ticked |
| Fits the owner's rules | Few levers; asks only about money, privacy, permission | Asks before it is needed | A to-do list the person did not ask for |
| Cost | Small changes on existing screens, one ledger | Three new pages | One new screen |

**Why A.** The first answer is what proves Caboose works with this server, so nothing that can wait stands before it. A tour asks for permission before the person knows what it is for, and is skipped by most. A checklist turns abilities into chores with a count that nags. A reuses what is there: the connection offer under an answer, the self-help card, the Your turn line, the reason dialogs Android already has for the calendar and folders.

## The improved way

```mermaid
flowchart LR
  W[Welcome] -->|Get started| Q[Do you have an AI server?]
  W -->|I used Caboose before| R[Restore a backup] --> Q
  Q -->|Roundhouse, computer, sign-in, plan| F[Connect]
  F -->|connected| C[Chat, one green line]
  C -->|starter or own words| A[First answer]
  A -->|a reminder set| N[Why, then the notice question]
```

| Step | What changes | Taps | Words |
|---|---|---|---|
| Welcome | "Your assistant on your phone. It gets things done." **Get started**, and **I used Caboose before** under it on both apps | 1 | 14 |
| The question | Same title, same order, same Recommended mark. One short line per card. ChatGPT, other plans, Type an address and See an example fold under **Other ways** | 1 | 48 |
| Connect | Paste first, filling both fields and connecting at once, as today. The `rh keys mint` help and "base URL" move behind **Where do I find these?** | 1 | 30 |
| Chat | Connected goes straight to a new chat. One green line: "Connected to Roundhouse. **What works**", which opens today's Ready list as a sheet. Gone once the first answer is in | | 25 |
| First answer | Three starters, each shown only if it can work: one that reads the web, one that does something on the phone (a reminder), one that plans | 1 | |

Four taps and about 115 words to the first answer on the Roundhouse way, against five and about 250 today; see [Measured](#measured). The other ways keep their own pages (sign-in, cost, data), because those say what money and privacy depend on.

### Starters

| Starter | Shown when | Why |
|---|---|---|
| "What is in the news today?" | Web search is on (built in needs no account) | Shows an answer with sources, no setup |
| "Remind me to call the dentist at 9" | Reminders work (Android; iPhone with Reminders) | Caboose acts on the phone; brings the notice question where it belongs |
| "Plan a dinner for four on Saturday" | Always | A longer, useful answer with a list |
| "What is on my calendar today?" | After the calendar is allowed, in place of the plan | Today it brings a permission question as the first thing a starter does |
| "Draw a small red train at dusk" | The server makes pictures | As today |

At most three show, so they fit above the box at the largest text without scrolling.

### The first useful moment, and why

| Candidate | Needs | Shows | Chosen |
|---|---|---|---|
| Any first answer | The server | That it is connected | Too little: any chat app does this |
| An answer with web sources | Server, built-in search | That it looks things up | The fallback, when reminders are not there |
| **A reminder set from one sentence** | Server, the reminder tool, then notices | That it acts on the phone, and asks first where it must | **Yes** |
| Calendar read | Calendar permission first | The phone's own data | No: a permission before the first proof |
| Mail | A mailbox, often an app password | The most, later | No: far too much for the first minute |

## Asking at the moment

| Rule | How |
|---|---|
| Only when the person starts the thing | A tap on the mic, a reminder set, research started, a calendar question. Never on launch, never in setup |
| One sentence first, in our words | What it is for, in the person's terms: "To remind you, Caboose needs to show a notice." **Not now**, **Allow**. Then the system asks |
| No on our line | Nothing is asked of the system, so the system's own question is kept for a later yes. The task goes on without it where it can: the reminder is in the Timetable and shows there |
| No from the system | Said once where it matters, with **Open settings**, as the calendar and folders do today |
| Never twice for the same thing in one day | The line comes back only when the person starts something that needs it again |

| Ask | Android today | iPhone today | Change |
|---|---|---|---|
| Notices after a reminder | System question, no reason, after the OK | iOS asks for Reminders after the OK, with no line of ours | The OK of the reminder says it: "Caboose shows a notice then. Android asks once whether it may." Allow once, then the system asks. One tap of ours, not two |
| Notices on Start research | System question, no reason | | A line in the research card: "Caboose tells you when the report is ready", with **Allow** |
| Notices on leaving an answer | Offer afterwards, with a reason | System question as the app goes away | iPhone moves to the Android way: offered after coming back |
| Mic | System question on tap | System question on tap | Our line first, on both |
| Calendar | Reason first | System question with its reason | iPhone: our dialog first, as Android |
| Local network | | After a failure only | One line on the home computer page before Connect: "iPhone will ask to let Caboose find devices on your Wi-Fi. Allow it." |

## One quiet suggestion

Every offer of an ability goes through one ledger on the phone. It is the [connection offer](connections.md#offered-in-a-chat) made general: the same card under the answer, the same app-drawn look, with rules both apps read from shared cases in `offers.json`, next to `actions.json` and `self-help.json`.

### When one may show

All must hold:

1. **Relevant.** The person just did something that needed the ability, and it was not there: the free search was turned away, the decision model said the message needed mail, the person came back to an answer they left. Never from a timer, never from a count of days.
2. **Not during a task.** The answer is complete, no OK waits, no research or run is going in this chat, the box is empty and has no focus. If the person starts typing before it shows, it does not show.
3. **Once per kind.** Never offered before, and not set up.
4. **Budget.** No suggestion today, and fewer than two in the last seven days.
5. **Where.** Not before the first answer ever, not in a temporary chat, Live, a scheduled run, a notice or a widget.

When a check fails nothing is shown, and nothing is queued for later: a suggestion that missed its moment is not relevant any more. The fact line that explains a fault, such as "The free search was turned away", always shows, without a button.

### The card

| Part | Rule |
|---|---|
| One sentence | What the person gets, in their words: "Caboose can look in your mail once a mailbox is added." Never a product name as the head |
| **No thanks** | First, as easy to reach as the action. This kind never again. Connections still lists it, and the self-help card still answers |
| The action | Opens the one screen that sets it up. Nothing is set up by itself |
| Left alone | The card stays under its answer and counts as offered |
| Prompt | Drawn by the app. Nothing goes into the system prompt or the tool block |

### Kinds

| Kind | Shows after | Opens |
|---|---|---|
| search | The free search was turned away | Web search |
| mail | A message needed mail and there is no mailbox | Add mail |
| notices | Back after leaving an answer, notices not asked yet | The reason, then the system |
| backup | The 20th chat is kept, and there is no backup | Backup |
| second | **Ask another model** with no model set for it | Models, Second opinion |
| folder | Mails of one matter answered twice (iPhone today) | A folder for them |
| voice | The ChatGPT plan answered and a voice was asked for | Add pictures and voice |

### Not suggestions, not counted

| What | Why |
|---|---|
| A permission for what the person just started | It is the task itself, asked as above |
| **Your turn** on an empty chat | The person's own steps, not an ability |
| Sign in again, a server that does not answer, a key refused | A fault in what is set up. It must be said |
| The [self-help card](self-help.md) | The person asked. "What else can you do?" lists what is on and the next one or two that are not |
| Working Memory card | The person's own memory |

Never: a badge or dot for something not set up, a notice to suggest anything, a pop-up on launch, a tour, a checklist with a count.

### Budget

One a day and two a week fits a person who uses Caboose every day: seven kinds exist, so the full list takes a month at the fastest, and only if each one was relevant. A person who says **No thanks** to two kinds has told the app enough: after two **No thanks** in a row, the budget drops to one a week.

## Both phones

| | Android | iPhone |
|---|---|---|
| Restore at the start | **I used Caboose before** | **I used Caboose before** |
| Ready folded into the chat | `Ready` becomes a sheet behind the green line | `PowerView` Ready becomes a sheet |
| Ledger | `Prefs`, replaces `secondOffer` and the notice offer flag | `Settings`, replaces the folder offer marks and the notice ask |
| Notice question | `turns/NoticeOffer.kt` joins the ledger | Moves from leaving the app to coming back |
| Shared cases | `offers.json` | `offers.json` |

## Edge cases

| Case | What happens |
|---|---|
| No server | The question screen is the help. **No, or I am not sure** is the first card. The example stays |
| The server lists no model that uses tools | The reminder starter is not shown; news and plan are. No suggestion that needs tools is offered |
| The model list has not loaded | Starters wait for it; nothing is hidden or offered on a guess |
| Offline after setup | The green line says "Connected" only after the list came. Offline, the chat's own notice says the server does not answer |
| A backup restored | No starters, no first-answer moment: the chats are there. The ledger comes back with the backup, so nothing is offered twice |
| Two phones | Each keeps its own ledger. A backup carries it |
| Screen reader | A suggestion is read after the answer, as one: "Suggestion. Caboose can look in your mail once a mailbox is added. Actions: No thanks, Add mail." It never takes the focus |
| Largest text | Starters stack full width, three fit above the box. The card's buttons stack, **No thanks** first. The reason line wraps, never cut |
| Light and dark | Solid grounds, only the theme's colours, measured by `ContrastTest` and `InkTests`. The amber edge of a reason line has its words, never colour alone |

## Fixes, ranked

Impact on the way to the first answer and on noise later, against cost. Each is one build task.

| # | Fix | Impact | Cost | Apps |
|---|---|---|---|---|
| 1 | Connected opens the chat; Ready becomes a sheet behind one green line | High | S | Both |
| 2 | The OK of a reminder and the research card say why notices are needed, then the system asks; iPhone asks after coming back, not on leaving | High | S | Both |
| 3 | **I used Caboose before** on the welcome, restore before the server | High for returning people | S | Both |
| 4 | The offer ledger with the five checks and the budget, and the connection offer built on it | High later | M | Both |
| 5 | Starters: news, a reminder, a plan; calendar only after it is allowed; at most three | Medium | S | Both |
| 6 | Fold ChatGPT, other plans, Type an address and the example under **Other ways**; one line per card | Medium | S | Both |
| 7 | Move notice offer, second opinion, folder and voice notes into the ledger; the voice note gets **No thanks** | Medium | M | Both |
| 8 | One sentence before the mic question, and before the calendar on iPhone | Low | S | Both |
| 9 | Roundhouse help and "base URL" behind **Where do I find these?** | Low | S | Both |
| 10 | The Local Network line before Connect on the iPhone home computer page | Low | S | iPhone |
| 12 | A new run asks for notices when it is saved, inside the run sheet: "A run tells you what it did with a notice." Not on **Describe a new run** | Medium | S | Android |
| 13 | Settings says nothing for what is not set up: no "Off", "Not picked", "Not installed" on a row; the row is there, quiet. **Allow exact times** only once a run exists | Medium | S | Both |
| 14 | Check that Tools hides **Draw an image** and **Make an audio clip** when the server has no model for them | Medium | S | Android |
| 11 | When the list does not say which model chats, try a one-word message on each model and keep the first that answers, instead of asking; the choice shows behind **What works** and stays changeable in Settings | Medium | M | Both |

## Decisions

Owner, 17 December 2026: the suggestion rules are accepted, with one addition: a single **Suggestions** switch in Settings turns every suggestion off. Owner, 17 December 2026: the onboarding changes are approved ("onboarding changes look good") and the recommended answers in Open questions are taken.

## Open questions for the owner

| Question | Recommended answer |
|---|---|
| Is a reminder set from the first message the first useful moment, with news as the fallback? | Yes. It shows Caboose acting, needs only the server, and gives the notice question its reason |
| Fold ChatGPT, AI plans, Type an address and See an example under **Other ways**, keeping the order of the first three? | Yes. Seven ways at once is the heaviest screen of the way in; the decided order and the Recommended mark stay |
| One suggestion a day and two a week, each kind once, **No thanks** forever? | Yes. It replaces the Connections rule of three **Not now**, which can show the same offer three times |
| Drop the Ready page as a page? | Yes. Its list stays one tap away, behind the green line and in Settings |
| A switch to turn all suggestions off? | Owner, 17 December 2026: yes. One switch, **Suggestions**, on by default, in Settings beside notifications; off means no suggestion card of any kind. Per-kind **No thanks** and the budget stay |
