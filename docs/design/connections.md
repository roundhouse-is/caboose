---
type: Design
title: Connections
description: One place on each phone where a person finds and sets up everything Caboose connects to, the server, web search, Nowledge Mem, mail, other services and the phone itself, each with one state, plus a one-line offer in a chat and pointers from where people look first. Then MCP services, sign-in and Nowledge Mem in detail.
status: stable
tags: [design, ux, mcp, memory, search, mail, connections]
---

# Connections

**Recommendation: option A.** On Android the **Tools** tab opens on **Connections**: one list, in a fixed order, of everything Caboose talks to, the server, web search, memory, mail, other services and this phone, each with a lamp and one state word. Web search and Nowledge Mem move out of Settings into it. What each tool may do stays on the same tab, below. On iPhone the same list is one section of Settings, right under the server and models, and takes in Web search. No new tab. Where a person looks first, Settings, the plus menu and a tool's own page, a row points to it, and a chat offers a missing connection in one line when it could have used it.

Mock: `design/mocks/connections.html`, light and dark, at the normal and the largest text size.

Words: what a person reads says **server** for the one that runs the models, and **service** for anything else Caboose connects to. From [Services in detail](#services-in-detail) on, this page and the code say "server" for an MCP server.

## The problem

A person who wants Caboose to search with their Kagi key, or to use the memory they keep in Nowledge Mem, opens **Tools**, because that is where Caboose's abilities are. Neither is there.

| Connection | Android today | iPhone today |
|---|---|---|
| The server | Settings, **Models** (`ui/Settings.kt`, `ui/ServersUi.kt`) | Top of Settings, **Servers** (`UI/SettingsView.swift`, `UI/ServersView.swift`) |
| Web search | Settings, **Web search** (`ui/SearchUi.kt`). Tools has the level of **Search and read the web**, nothing about who answers | Settings, Tools, **Web search**, hidden while the search tool is off (`UI/SettingsView.swift`, `UI/SearchView.swift`) |
| Nowledge Mem | Settings, **Nowledge Mem** (`ui/MemUi.kt`). Tools shows a row for it only once an address is saved (`ui/Connections.kt`), so a person who has not set it up never sees it there | Settings, Tools, **Services**, then **Memory** (`Mem/MemView.swift`) |
| Mail | Tools, under the services, only when the server can use tools (`ui/MailUi.kt`, `MailRows`) | Settings, Tools, **Services**, first section (`UI/MailView.swift`) |
| MCP services | Tools, **Services** (`ui/Connections.kt`) | Settings, Tools, **Services**, **Other services** (`UI/ConnectionsView.swift`) |
| Phone permissions | Tools, **Android access**: microphone, notifications, calendar, contacts, location (`ui/Tools.kt`). Reply help, Calls and Screen control are in Settings, **On this phone** (`ui/SettingsPane.kt`) | Settings, Tools, **What Caboose may do**, **This iPhone**: calendars, contacts, places (`UI/ToolsView.swift`). iOS asks its own questions |
| Google Drive for backups | Settings, **Backup** | Settings, **Backup** (`UI/DriveView.swift`) |

Paths are under `android/app/src/main/java/app/caboose/` and `ios/Caboose/`.

So on Android a connection lives in one of two screens, chosen by when it was built, and the two that people ask about most, search and memory, are in the one they do not look in. The iPhone is closer: mail, Mem and services are on one page, but search is a row beside it and the whole page is two taps into Settings under a heading, Tools, that also holds Auto mode and Skills. The states differ too: a service row says READY or SIGN IN, Mem says "Connected" or "Not checked", search says "Kagi, no key", a mailbox says its own line.

## Who it is for

| Person | Comes with | Needs |
|---|---|---|
| Someone new | A server, nothing else | To see what more Caboose can use, without having to set any of it up. Web search already works |
| A Kagi or Tavily user | A key | Where to paste it, and to see it is in use |
| A Nowledge Mem user | An address and a key | Where to put them, and whether chats use Mem or this phone's memory |
| Someone whose sign-in ran out | A chat that says so | The one row that needs them, among those that are fine |

## Options

| | A. Connections on Tools (Android), in Settings (iPhone) | B. Connections in Settings on both | C. A tab of its own | D. Leave them, add pointers |
|---|---|---|---|---|
| Android | Tools opens on **Connections**, then **This phone**, then **What Caboose may do**. Search and Mem move from Settings into it | A **Connections** page first in the Settings list. Services and mail move out of Tools into it; Tools keeps the levels and one pointer row | **Connections** takes a place in the bar | Mem row always shown in Tools, a search row in Tools that opens Settings |
| iPhone | One **Connections** section in Settings, under Models: search, memory, mail, other services, this iPhone | Same as A | No tab bar, so the same as A | A row in Services that opens Web search |
| Where a person looks | Tools on Android, Settings on iPhone, which is where each phone keeps such things | Settings. The Android person who looks under Tools finds a pointer, one tap more | Seen at once | Everywhere, by pointers |
| What moves | Search and Mem, from Settings to Tools, on Android. Search into the section on iPhone | Services and mail from Tools to Settings on Android | A tab, and Tools or Timetable loses room | Nothing |
| States | One set of words for all | One set of words for all | One set of words for all | Each keeps its own |
| Largest text | Long list, scrolls | Long list, scrolls | Six tabs crowd: labels touch, as in [Your turn](actions.md#where-it-lives) option B | As today |
| Cost | Two sections moved, one row type | Three sections moved, one row type | A tab, a new screen | Two rows |

**Why A.** It puts the list where people already look: the issue that started this is that they look under Tools on Android, and on iPhone they look in Settings, because there is nothing else. It moves only search and Mem, which are the two that are lost. B fixes the scatter but sends the Android person who looks under Tools on one more step, to a Settings page that already has fifteen sections. C is what [Your turn](actions.md#where-it-lives) already turned down: a tab that is quiet most days, and labels that crowd at the largest text. D keeps two places and four kinds of state, and every new connection, Kagi or a calendar, would have to choose a place again.

## Connections, the list

One row per thing Caboose connects to, grouped by kind, in a fixed order. The order never changes with state: a row that needs the person keeps its place, so a person who knows where Mem is finds it there.

| Group | Row | Opens | Shown when |
|---|---|---|---|
| **Server** | The server by name, "Roundhouse", with the number of models | Its page, as Settings, Models opens it today. On iPhone the server is the section right above, so the group is left out | Always |
| **Web search** | Who answers: "Built in", "Kagi", "SearXNG" | The search choice, moved here unchanged from Settings | The server's models can use tools, or that is not known yet |
| **Memory** | "Nowledge Mem", or "On this phone" when Mem is not set up | The Mem page, moved here from Settings | Always, also with no address: that is the whole point |
| **Mail** | One row a mailbox, by address | Its page | The server's models can use tools, or that is not known yet |
| **Other services** | One row a service, then **Add a service** | Its page, as today | Always |
| **This phone** | Microphone, notifications, calendar, contacts, location | The permission, or the phone's own settings | Always. On iPhone: calendars, contacts and places |

**Not in the list**, and why:

| What | Where it stays | Why |
|---|---|---|
| Google Drive for backups | Settings, Backup | A place to keep a backup, not something a chat uses. Backup shows its own state |
| Reply help, Calls, Screen control | Settings, On this phone | Each is a feature with its own settings; the permission is one step of it. **This phone** names them in one line: "Reply help, Calls and Screen control have their own pages in Settings." |
| Bank app | Settings | An app to hand a bill to, not a connection |
| Skills | Tools, above the levels | Made in Caboose, not connected |

### Room for what comes next

The groups are the slots. A new connection takes a row in its group, with the same row and states, and needs no new place.

| Coming | Slots into | What this page leaves to it |
|---|---|---|
| Kagi as search, and more of what Kagi offers | **Web search**: the row says "Kagi". If Kagi gives more than search, its page lists it | The Kagi page, its key, and what it adds |
| Mail and calendar services | **Mail** becomes **Mail and calendar** once a calendar service exists: one row an account, whatever it holds | The accounts, sign-in, and which calendar is which |
| A second search service, a second Mem | Not planned. One search and one Mem, as today | |

## One row

| Part | Example | Rule |
|---|---|---|
| Lamp | green, amber, red, grey ring | Never the only sign: the state word stands beside it |
| Name | "Nowledge Mem", "Kagi", "alex@example.com", "Readwise" | What the person knows it as |
| Line | "Chats use your Mem, space Work", "Sign-in expired. Sign in again.", "Kagi refused the key." | One line of what it does now, or what is wrong, in words. At most three lines at the largest text |
| State | **On**, **Off**, **Needs you**, **Not working**, **Set up** | One word or two, see below |
| A tap | The whole row | Opens its page. **Set up** and **Sign in again** are the one button on the row, so a fix is one tap |

### States

Five states for every row, mapped from what each kind already knows. The service's own page keeps its finer tags (CHECKING, PARTIAL) from [States](#3-states).

| State | Lamp | Means | Server | Web search | Memory | Mail | Service | This phone |
|---|---|---|---|---|---|---|---|---|
| **On** | green | In use and working | Answers | The choice answered its check, or Built in | Mem connected | Mailbox reads | READY, PARTIAL | Allowed |
| **Off** | grey | Set up, turned off by the person | | | Mem switch off: line "Chats use this phone's memory" | | OFF | |
| **Needs you** | amber | Only the person can fix it | Key refused | Key refused, or no key saved | Key refused | Sign-in expired, password refused | SIGN IN | Refused once, iOS or Android asks no more: opens the phone's settings |
| **Not working** | red | Cannot be reached now, may pass by itself | Cannot reach | The service fails: line "Built in answers until it works" | Cannot reach: line "Using this phone's memory" | Cannot reach | FAULT | |
| **Set up** | grey ring, button | Nothing there yet | | | No address: line "Use the memory you keep in Nowledge Mem" | No mailbox: line "Codes, reminders and alerts from your mail" | | Not asked yet: the word is **Not asked**, the line says when it is asked |

The heading counts only what needs the person: "Connections · 1 needs you". Not working is not counted, since nothing the person does fixes it, and Set up is not counted, since nothing is wrong. There is no dot on the Tools tab: a connection that breaks says so in the chat that needs it, as an expired sign-in [already does](#44-token-expired).

## Offered in a chat

When a chat could have used a connection that is not set up, one quiet suggestion card under the answer offers it through the shared suggestion ledger (`offers.json`, see [One quiet suggestion](onboarding.md#one-quiet-suggestion)). It is a tap, never set up by itself.

| Moment | The line | Opens | How the app knows |
|---|---|---|---|
| The built-in search was turned away and only Wikipedia was searched | "The free search was turned away, so only Wikipedia was searched. **Set up a search service**" | Web search | The search said so; today's line "[a refused search is not an empty one](../logs/2026-12/12-a-refused-search-is-not-an-empty-one.md)" gains the button when the suggestion ledger allows a card, or stays as a plain fact line without a button otherwise |
| A message needs the person's mail and there is no mailbox | "Caboose can look in your mail once a mailbox is added. **Add mail**" | Add mail | The [decision model](../architecture/context-engine.md#which-tools-a-chat-carries) that already asks which missing tools a message needs gets one more question for each kind that is not connected: "Does this message need the person's mail?" A yes is an answer about this message, not a guess from words. Without a decision model nothing is offered, and no words are searched |
| The same, memory, and Mem is not set up | None | | This phone's memory answered. Nothing failed, so nothing is offered |
| A service's sign-in ran out | The card that is there today, **Sign in again** | The service | As today |

| Rule | |
|---|---|
| Once per kind | Each kind is offered once on the newest answer after the first completed answer, never twice across chats |
| Budget and switch | At most 1 suggestion a day and 2 in the last 7 days (1 in 7 days after two **No thanks** in a row). Off when the **Suggestions** switch in Settings is off |
| Quiet when busy | Never while an answer is being written, an approval waits, research or a run is going, or the message box has text or focus |
| Only what can work | Only when the server's models can use tools. Never in a temporary chat, Live, a scheduled run, a notice or a widget |
| **No thanks** | First in the card, before the action. **No thanks** means that kind is never offered again; Connections still has it |
| Prompt | The card is drawn by the app under the answer. Nothing goes into the prompt prefix or the tool block |

## Where people look first

| Where | What is there |
|---|---|
| Android Settings, the section list | The **Web search** and **Nowledge Mem** sections leave. In their place, first in the list: **Connections**, with the count "1 needs you" or "All on", which opens Tools at Connections |
| iPhone Settings | The section itself, under Models. The **Tools** section keeps Auto mode, Skills and **What Caboose may do** |
| The plus menu in a chat | A last row, **Connections**, below Auto mode, on both phones. Fixed, so it never jumps in and out |
| A tool group's page, such as **Search and read the web** or **About me and past chats** | One line at the top: "Who answers: Built in. **Change**", "Memory: on this phone. **Use Nowledge Mem**" |

## Edge cases

| Case | What happens |
|---|---|
| Nothing set up | Server On, Web search On "Built in, no account", Memory "On this phone" (on iPhone the row only opens its page, where **Use Nowledge Mem** is; one way in, no second button), Mail **Set up**, Other services: one line and **Add a service**, This phone with its states. The list is never empty and nothing is red |
| The model list has not loaded | Nothing is hidden. Rows that need tools show as usual |
| The server's models cannot use tools | Web search and Mail are not shown. Memory stays: Mem also gives the context of a new chat. Other services stays, with one line: "Your server's models cannot use tools, so services are not used." |
| Offline | Rows show the last state they knew, with the line "Not checked since 14:02". Nothing turns red only because the phone is offline. A tap still opens the page |
| A check is running | The row's lamp pulses amber, the word stays the last one known. Under reduced motion it does not pulse |
| Auto mode on | No change here: it is about asking, not about connecting. **What Caboose may do** says it, as today |
| Screen reader | Each group name is a heading. A row is read as one: "Nowledge Mem. Needs you. Mem refused the key. Button." **Set up** and **Sign in again** are actions of the row. A state that changes while the list is open is said once, politely |
| Largest text | The state word goes under the name, the button under the line, as wide as the words, as in [Your turn](actions.md#screen-reader-and-the-largest-text). Nothing is cut but the line, after three lines; its page has the rest |
| Light and dark | Solid surfaces, the theme's own colours as measured by `ContrastTest` and `InkTests`. Amber and red words use the text tones, never the lamp colours |
| A wide window | Connections is the list, the page of a row opens beside it, as Tools does today |
| Backup and restore | Unchanged: the list of services and the choice of search come back, keys and sign-ins do not. After a restore those rows say **Needs you** |

## Decided

- Option A (17 December 2026): Android Tools opens on **Connections** (server, web search, memory, mail, other services, this phone) with **What Caboose may do** below; iPhone Settings gets one **Connections** section under Models.
- Name (17 December 2026): called **Connections**; "Services" stays the name of the MCP group (**Other services**).
- Settings migration on Android (17 December 2026): Web search and Nowledge Mem move out of Android Settings into Connections, leaving a **Connections** pointer row first in Settings.
- Server row on Android (17 December 2026): the server stands first in Connections and opens its page as Settings, Models does.
- Chat offers (17 December 2026): moved onto the shared suggestion ledger ([One quiet suggestion](onboarding.md#one-quiet-suggestion)) with **No thanks** first and forever, at most 1 a day and 2 a week (1 a week after two **No thanks** in a row), suppressed while busy or typing or when the Settings **Suggestions** switch is off, and never in a temporary chat.
- Plus menu (17 December 2026): a fixed last row **Connections** in the chat plus menu on both phones.
- No tab dot (17 December 2026): no dot on the Tools tab; chats surface problems where needed and the Connections heading counts what needs the user.
- Unconfigured Memory row (17 December 2026): always shown, reading "On this phone" with **Use Nowledge Mem** when Mem has no address.
- Android label (18 December 2026): the Tools page heading, its list heading and the Settings row all say **Tools**; iPhone keeps **Connections**.

## Services in detail

The sections below are the design of MCP services, sign-in and Nowledge Mem, now reached from Connections. "Server" in them is an MCP server, as in the code.

## 3. States

The lamp is a colour plus a text tag. Colour is never the only signal. Existing lamp colours apply: green connected, amber working or needs the user, red fault, grey off.

| State | Lamp | Tag | Row copy | Tools offered |
|---|---|---|---|---|
| Empty | none | none | A service gives Caboose more tools, such as your notes or research papers. | n/a |
| Adding | amber, pulse | ADDING | Saving | none |
| Discovering | amber, pulse | CHECKING | Checking the address | none |
| Needs sign-in | amber, steady | SIGN IN | Sign in to use this service | none |
| Connected | green | READY | 12 tools | enabled and not Off |
| Degraded | amber, steady | PARTIAL | Reachable, slow or some tools failed | those that loaded |
| Failed | red | FAULT | Cannot connect. Reason in one line. | none |
| Disabled | grey | OFF | Off. Tools are not offered. | none |

Fault reasons are short and specific: "Address not found", "Timed out after 10 s", "Not an MCP server", "Sign-in refused", "Server returned an error (502)".

Expired sign-in is the Needs sign-in state with different copy: "Sign-in expired. Sign in again." The tag is SIGN IN and the action is "Sign in again".

## 4. Flows

### 4.1 Add by URL

1. Tools, Connections, Other services, **Add a service**, or the plus at the top of Tools. The add sheet opens with the URL field focused and a paste button.
2. The user pastes a URL and taps "Add service". State: Adding, then Discovering.
3. Caboose contacts the server. Three outcomes:

| Result | Next |
|---|---|
| Server answers with tools | Connected. The detail screen opens with the tools list. |
| Server asks for sign-in and publishes sign-in details | Needs sign-in. The sign-in sheet opens (4.2). |
| Server asks for sign-in and gives no details, or wants a key | The sheet shows the Advanced fields: "Header name" and "Key". Copy: "This service wants a key, not a sign-in." |
| No answer | Failed with a reason. The URL stays in the field and "Try again" is the primary action. |

The server stays in the list after a failed add, with the FAULT lamp, so the user can retry later. "Remove" is one tap away.

### 4.2 Discover auth and sign in

The sheet names where the user will go before it opens the browser. This is the phishing guard.

```
 Sign in to alphaXiv
 ------------------------------------
 alphaXiv asks you to sign in.
 You will sign in at: <sign-in host>
 Caboose keeps the token on this phone.

 [ Continue to sign in ]      (primary, 48dp)
 [ Cancel ]
```

- "Continue" opens a Custom Tab. The user signs in on the provider's own page. Passwords never touch Caboose.
- The provider redirects back to the app. The sheet shows "Signing in" with an amber lamp for the token exchange, then the server moves to Discovering, then Connected.
- If the user closes the Custom Tab, the server stays Needs sign-in. A snackbar says "Sign-in cancelled." The row action stays "Sign in".
- If the provider returns an error: Failed with "Sign-in refused". The detail screen offers "Sign in again".

### 4.3 Signed in

The detail screen shows "Signed in" with the account label if the provider gives one, the tool count and two actions: "Look for new tools" and "Sign out". Sign out deletes the token on the phone and moves the server to Needs sign-in. It does not remove the server.

### 4.4 Token expired

**Different in the app:** the card is a line above the chat, so it also shows in a chat that has not called the server yet. It has **Sign in again** and a button to put it away.

- Caboose refreshes the token silently when it can. The user sees nothing.
- If refresh fails, the server moves to Needs sign-in with "Sign-in expired. Sign in again."
- If this happens in the middle of a chat, the prompt prefix and tool block do not change. A call to that server returns a short tool result: "Sign-in expired for alphaXiv." The chat shows a card with the action "Sign in again" (opens 4.2). Nothing is retried silently.

### 4.5 Server down

- Failed state, FAULT tag, reason in one line, row actions "Retry" and "Remove".
- In a chat, a call to a down server returns "alphaXiv is not reachable." and the assistant carries on without it.
- Caboose does not poll in the background. It checks when the Tools screen opens, on "Retry", and when a chat first needs the server.

### 4.6 Tools list and permissions

Server detail lists every tool the server reports. Each row shows the title the server gives the tool, or else its name in words, the exact name below it in small mono, one line of description, and its level. The list is behind **More**, under one level for all tools of the server.

| Level | Meaning |
|---|---|
| Runs by itself | The tool runs without asking. |
| Asks first | A gate appears each time (Allow once, Always for this tool, Not now). |
| Off | The tool is never offered to the model. |

- A server-wide level sits above the list. Changing it sets all tools. A tool can differ from it.
- Defaults for a new server: read-only looking tools (name or server annotation says read) start as Ask on first add, never Auto. Auto is always the user's choice. Tools with side effects (create, update, delete, send, post) are Ask and show a "CHANGES DATA" note when the server marks them destructive.
- Phone actions from a server always ask first unless the user sets Auto.
- Search field appears when a server has more than 12 tools.

### 4.7 Catalogue

Add sheet has a "Suggested" list above the URL field. Entries carry their URL, so a tap on one leads to its sign-in, or adds it at once when it needs none (the tag reads **Add**). A tap is the only way one is turned on.

| Entry | Type | Copy |
|---|---|---|
| alphaXiv | Sign-in | Search and read research papers. Sign in with your alphaXiv account. |
| Readwise | Sign-in | Your highlights and Reader library. Sign in with your Readwise account. |
| Wolfram | No sign-in | Exact math, units and facts from Wolfram\|Alpha. Your questions go to Wolfram. |
| Nowledge Mem | Managed | Set up under Memory. |

## 5. Screen layouts

Annotations in brackets. All rows are at least 48dp, server rows at least 56dp.

### 5.1 Tools, Other services

The rows below are the **Other services** group of [Connections](#connections-the-list). Nowledge Mem is no longer a row here: it has the **Memory** group.

```
 TOOLS                          [+] [gear]
 =====================================
 BUILT IN
  (g) Web search           gateway  AUTO
  ...
 SERVICES                          Add
  (g) alphaXiv         READY  12 tools  >
      api host
  (a) Readwise         SIGN IN          >
      Sign-in expired. Sign in again.
  (r) My server        FAULT            >
      Timed out after 10 s   Retry
 -------------------------------------
 THIS PHONE ...
```

- Row tap opens the detail. The switch moves to the detail screen so a row has one tap target and no hidden state.
- The tag replaces the old server-level permission tag on the row. The server-wide level lives in the detail.
- Empty state: one paragraph (see 3) and a primary "Add a service" button.

### 5.2 Add sheet

```
 ADD A SERVICE                        [x]
 -------------------------------------
 SUGGESTED
  alphaXiv     Sign-in      >
  Readwise     Sign-in      >
  Wolfram      Add          >

 Address
 [ https://                    ] [Paste]
 Name (optional)
 [                                    ]
 > Advanced: header and key
 [ Add service ]               (primary)
```

Below the button while working: lamp, tag and one line ("Checking the address").

### 5.3 Server detail

**Not built:** the account label after Signed in.

```
 < alphaXiv                        [switch]
 =====================================
 (g) READY    Signed in as <account>
 12 tools        [Refresh] [Sign out]

 ALL TOOLS            [AUTO ASK OFF]
 -------------------------------------
 discover_papers
   Search papers by topic            ASK
 get_paper_content
   Read a paper                     AUTO
 save_papers_to_folder
   Changes your library   CHANGES DATA ASK
 ...
 -------------------------------------
 [ Remove service ]          (red text)
```

- The switch disables the server (state Disabled). Tools are not offered and the token is kept.
- Remove asks once: "Remove alphaXiv and its sign-in from this phone?"

### 5.4 Connections, Memory, Nowledge Mem

The page that the Memory row opens. On Android it moves here from Settings unchanged.

**Not built:** the `Space` line.

```
 NOWLEDGE MEM
 -------------------------------------
 Use Nowledge Mem                [switch]
 Memory and context come from your Mem.
 When off, Caboose uses its own memory.
 -------------------------------------
 Address
 [ https://                           ]
 API key
 [ ******                             ]
 [ Save and check ]    (g) Connected
 Works on your tailnet or with an
 Access Anywhere address.
 -------------------------------------
 Space                    Default  >
 Sync chats after they go quiet  [switch]
 Show Working Memory in new chats [switch]
 -------------------------------------
 Last sync 14:02 . 3 chats
```

- The global switch is the only switch that decides the memory source. Off means local memory, as today. Address and key stay saved when it is off.
- The switch can be turned on before the check passes. The status line then reads "Not checked" (grey) and chats use local memory until the check passes.
- Status line values: Connected (green), Checking (amber), Unreachable (red, "Cannot reach Mem. Using local memory."), Key refused (red), Not checked (grey).
- Space is a row that opens the list of names. It is drawn only when Mem is on and has more than one space.
- The two sub-switches are visible only when the global switch is on. Show Working Memory defaults on. Sync chats is off until the user turns it on, because it sends chat text.
- The key field follows the Roundhouse key field: write only, "Key saved. Paste a new one to replace."

## 6. Nowledge Mem behaviour

| Aspect | Design |
|---|---|
| Memory source | Global switch on: Mem. Off: local. One source at a time. |
| Context bundle | Taken once, at the first message of a chat, and written into the frozen system prompt. It never changes for that chat. A chat started with local memory stays local. |
| Mem unreachable at chat start | The chat starts with local memory. A grey chip in the chat header reads "Mem offline. Using local memory." It is not retried in that chat. |
| Mid-chat memory | Volatile matches ride at the tail of the newest user message as today. They do not enter the prefix. |
| Mem tools | Mem is also a server with search memory, add memory and working memory tools, using the same Auto, Ask, Off levels. Defaults: search Auto, working memory Auto, add memory Ask. |
| Thread sync | After a chat has had no new message for a quiet period, the thread is sent to Mem once. One way, phone to Mem. New messages after a sync are sent in the next pass. |
| Sync visibility | A grey chip under the chat header shows "Synced to Mem 14:02" or "Not synced". Failures retry quietly and show in Settings as "Last sync failed". |
| Per-chat opt out | Tap the sync chip: "Do not sync this chat". Shown only when the switch is on. |

### 6.1 Working Memory card

Shown on the empty chat, above the composer, only when Mem is on, reachable and returns content. Otherwise nothing is drawn, with no placeholder.

```
 WORKING MEMORY             [ Hide today ]
 Finish the Connections design
 OAuth redirect on Android 14
 Keep tokens on the phone
```

- A glance, not a document: the headline of each focus area, up to 3 of them and 2 with text above 1.5 times the normal size. Each is one line, 14sp, cut after a word. The prompts below must stay in view on a phone 360dp wide, so the mark above the title is not drawn while the card is there.
- Tapping the card opens the whole text in a sheet that scrolls, with headings, lists and bold. Ids of memories are left out. A memory with a name is a link and opens in a sheet above, so going back leads to the text.
- "Hide today" hides the card until the next day. The card never loads in the middle of a chat.
- A screen reader hears each headline whole, also where the line is cut.
- The card reads Mem once when the empty chat opens. It uses the same read as the context bundle when one was fetched in the last minute.

### 6.2 Save as decision

Entry: the More menu of an assistant message. The label is "Save as decision". It is shown only when Mem is on.

```
 SAVE AS DECISION                     [x]
 -------------------------------------
 Title
 [ Keep tokens on the phone          ]
 What was decided
 [ message text, editable ...        ]
 Goes to your Nowledge Mem.
 [ Save to Mem ]  (primary)   [ Cancel ]
```

- The sheet opens prefilled: the title is the first sentence of the message cut at 80 characters, the body is the message text. The user can edit both.
- "Save to Mem" is the consent step. The text goes to the user's own Mem and nowhere else. The first use shows one extra line: "This sends the text to your Mem at the address under Memory."
- Success: the sheet closes and a green receipt line appears under the message: "Saved to Mem as a decision. Undo". Undo is offered for 10 seconds and removes the entry if the Mem API allows it. If it does not, the receipt has no Undo.
- Failure: red line under the message: "Not saved. Mem did not answer. Retry".
- The action is separate from the existing "pin to memory". Pin writes local memory. Save as decision writes a decision to Mem.

## 7. What the model sees

| Server state | Tools in the tool block | Prompt cost |
|---|---|---|
| Connected, enabled | Tools that are not Off, chosen by the existing keyword planner | Only the tools planned for the chat |
| Needs sign-in | none | none |
| Failed, Disabled | none | none |
| Degraded | tools that loaded | as connected |

- A server's tools are never listed in the system prompt. They go through the normal tool planning, so the prefix stays byte-stable.
- Adding, signing in or removing a server does not change an existing chat. New chats pick it up. This follows the rule that the tool set is a pure function of the chat.
- Mem context bundle lands in the frozen system prompt once per chat. Working Memory and Save as decision never touch the prefix.

## 8. Privacy copy

| Where | Copy |
|---|---|
| Sign-in sheet | Caboose keeps the token on this phone. It is not sent to Roundhouse. |
| Server detail footer | Tokens and keys are sealed on this phone and left out of backups. |
| Backup screen | Server sign-ins and keys are not in backups. After a restore, sign in again. |
| Mem section | Chats you sync go to your own Mem. Nothing goes to Roundhouse for this. |
| Remove service | Removing a service deletes its sign-in from this phone. |

Backups carry the server list (name, URL, per-tool levels). They exclude tokens, keys and the Mem key. After a restore every server that needs sign-in shows SIGN IN.

## 9. Voice

Plain, short, operational. No emoji, no em-dashes, no "please".

| Moment | Copy |
|---|---|
| Add, first line | A service gives Caboose more tools, such as your notes or research papers. |
| Checking | Checking the address |
| Sign-in needed | alphaXiv asks you to sign in. |
| Cancelled | Sign-in cancelled. |
| Connected | Connected. 12 tools. |
| Expired | Sign-in expired. Sign in again. |
| Down | Cannot connect. Timed out after 10 s. |
| Signed out | Signed out. Tools are off until you sign in. |
| Empty tools | This service has no tools. |
| Mem on, unreachable | Cannot reach Mem. Using local memory. |
| Mem key refused | Mem refused the key. |

## 10. Accessibility

- Every row, tag, switch and sheet button is at least 48dp high and wide.
- Lamps carry a text tag and a content description that includes the state, for example "alphaXiv, ready, 12 tools".
- State changes are announced once through a polite live region: "alphaXiv connected, 12 tools", "Readwise needs sign-in", "My server cannot connect". Pulsing lamps stop under reduced motion and keep the text tag.
- The sign-in sheet takes focus when it opens. After the Custom Tab closes, focus returns to the server row and the result is announced.
- The permission tag exposes its value and action: "Permission Ask. Double tap to change to Off." Order is Auto, Ask, Off, as now.
- The Working Memory card is reachable in reading order before the composer. Its action is "Read all", and "Hide today" is a button of its own.
- Save as decision is a dialog: focus on the title field, close on back, result announced ("Saved to Mem").
- At 200% font scale rows grow and tags wrap under the name. Nothing clips.
- Contrast follows foundations. Amber and green lamp text uses the existing `amberText` and green tokens.

## 11. Acceptance checklist

An engineer can check each line without reading this page twice.

Servers
- [ ] Pasting an open server URL ends in Connected with a tool count and no sign-in step.
- [ ] Pasting a URL for a server that needs sign-in shows the sign-in sheet naming the sign-in host before any browser opens.
- [ ] Sign-in opens a Custom Tab and returns through the `is.roundhouse.caboose:/oauth` redirect. The server ends Connected with its tools listed.
- [ ] Closing the Custom Tab leaves the server in Needs sign-in with "Sign-in cancelled."
- [ ] Expired and unrefreshable tokens show SIGN IN with "Sign-in expired. Sign in again." and the server offers no tools.
- [ ] An expiry in the middle of a chat returns a short tool result, shows a "Sign in again" card and leaves the prompt prefix and tool block byte-identical.
- [ ] A server that is down shows FAULT, one reason line, Retry and Remove.
- [ ] A failed add keeps the server in the list.
- [ ] The detail screen lists every tool with Auto, Ask or Off. Off tools are never sent to the model.
- [ ] A new tool never starts as Auto.
- [ ] Needs sign-in, Failed and Disabled servers add zero tools and zero tokens to a request.
- [ ] Sign out removes the token and keeps the server. Remove deletes both.
- [ ] Tokens and keys are not in logs, in Room backups or in the backup file. After a restore, servers show SIGN IN.
- [ ] Web search works with no server added.

Mem
- [ ] The global switch off means local memory and no Mem calls of any kind.
- [ ] With the switch on and Mem reachable, a new chat gets the context bundle once, in the frozen system prompt, and a second turn sends an identical prefix.
- [ ] With Mem unreachable at chat start, the chat uses local memory and shows the grey chip. It does not retry in that chat.
- [ ] The Working Memory card shows only on an empty chat, with Mem on and content returned. It draws nothing otherwise.
- [ ] Save as decision opens a prefilled editable sheet. Nothing is sent until "Save to Mem". The receipt line appears on success and a retry line on failure.
- [ ] Thread sync runs once after the chat is quiet, is one way, and can be skipped per chat.
- [ ] The Mem key is stored sealed and is write only in the field.
- [ ] Both an address on a tailnet and an Access Anywhere address work with the key.

Accessibility
- [ ] All targets are at least 48dp. TalkBack reads state and count for each server row. State changes are announced once. Reduced motion stops the pulse.
