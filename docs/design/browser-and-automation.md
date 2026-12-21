---
type: Design
title: Browser and automation
description: In-app browser the agent can drive, and sideload-only screen automation of other apps, with trace, stop control, approvals and honesty copy.
status: draft
tags: [design, browser, automation, safety]
---

# Browser and automation

Two lanes, one safety model. Visual language and the gate rule come from [Design foundations](foundations.md) and [Phone actions ask first](../adr/0002-phone-actions-ask-first.md). A static mock is at `design/mocks/browser-and-automation.html`.

| Lane | What it drives | Build flavors | Where it lives |
|---|---|---|---|
| **Read** | One page fetched as text, no UI | `play`, `full` | Result card in chat |
| **Browser** | Caboose's own WebView, out of sight until the user opens it | `play`, `full` | Browser panel over chat |
| **Screen** | Other installed apps, including Chrome and Firefox, through an AccessibilityService | `full` only | Overlay stop control, trace in chat |

## 1. Rules that do not bend

**Different in the app:** rule 2 no longer holds. The card has `Always for this site` or `Always in this app`, and auto mode grants it, because [approvals are the user's to set](../adr/0003-approvals-are-the-users-to-set.md).

1. **Consent is a signal.** The approval card is drawn by the app from the real tool call. The agent supplies no text, colour or button for it. The agent cannot see, tap or dismiss it, in the browser or on screen.
2. **Submit, buy, post, send are always asked.** No "always allow" for these, per site or per app. Reads, scrolling and navigation can be allowed.
3. **Stop is always one tap away** while the agent acts, on every surface, and the agent cannot hide or press it.
4. **The user can take over at any moment.** Touching the page or the screen pauses the agent. Handing back is explicit.
5. **Ask first is the default.** Nothing in the screen lane runs for an app until the user has put that app on the allow-list, and each task still starts with a start card unless the user chose *Allowed*.
6. **The `play` flavor shows nothing of the screen lane.** No settings row, no onboarding, no tool, no mention in the prompt or tool block. The browser lane exists in both flavors.
7. **Sensitive text stays out.** Password fields are never read, typed by the agent, or shown in a screenshot (the field is blanked before the image leaves the phone).

## 2. Browser lane

### 2.1 Pages read for an answer (phase 1)

A one-shot read gets no card. The page joins the one source line under the answer, the same line web search uses, and the step list keeps every read. Approved by the owner on 21 December 2026 after a tester found two read cards filled the screen under a short answer, with adverts as their excerpts.

| What ran | Line |
|---|---|
| Search and reads | `Searched with Brave · 6 results · read 2 pages` |
| Reads only, one page | `Read railnorth.example` |
| Reads only, two pages | `Read 2 pages: railnorth.example, valeweather.example` |
| Reads only, three or more | `Read 3 pages` |
| Read through another reader | The read note joins the line: `Read railnorth.example through Kagi` |

Opened, the line shows a 2 px rule, then **READ FOR THIS ANSWER** with one row per page read, in read order: the title in bold, red link colour (up to 2 lines, 3 at the largest text; the host when there is no title), and the host, with `· private` for a private read. Then **ALSO FOUND** with the search results that were not read: title, host and date.

| Part | Rule |
|---|---|
| Tap a row | Opens the page in Caboose's browser with the person driving, private when the read was private or the chat temporary. A plain address opens at once; any other asks first in a dialog with the full address. Search rows work the same way |
| Hold a row | A menu with **Open in browser** and **Copy link** (iPhone context menu, Android dropdown). A screen reader gets both as actions. **Copy link** is there only when there is an address to copy. A row with an address that cannot be opened is plain text |
| Excerpt and word count | Not in the chat. The step detail behind the steps line keeps the full step result |
| A page being read | No card. The steps line shows it while it runs; the source line comes with the answer |
| Full browser used | Nothing: the browser card takes over |
| Failure | A failed read the person is left with keeps its card with the reason, see 2.5. A recovered one stays quiet in the step list |
| Screen reader | The line is one button: "Searched with Brave, 6 results, read 2 pages, opens the sources" |

The words are fixed by the shared vectors in `android/app/src/test/resources/read-cards.json` (`lines`).

### 2.2 Browser panel (phase 2)

**Not built:** screenshots in the trace, a time per step, the raw call behind a step, the expected number of steps and an address bar to type in. The trace shows the last three steps.

A full-height panel over chat, entered from the card in the chat, the list of tasks or a notification. It never opens by itself. Chat stays one tap away.

```
+--------------------------------------------+
| [x]  example.org/checkout      [lock] [...]|  address, read-only while agent drives
|--------------------------------------------|
| [lamp] AGENT IS BROWSING        step 4 / ~8|  state strip, amber
|                                            |
|            WebView page                    |
|     (agent target gets a red ring)         |
|                                            |
|--------------------------------------------|
| TRACE   (collapsed: last step only)        |
| o Read page                       0.8s     |
| o Scroll down                     0.3s     |
| * Tap "Add to basket"             running  |
|--------------------------------------------|
| [ Take over ]              [  STOP  ]      |  48px+, stop is red fill
+--------------------------------------------+
```

| Element | Behaviour |
|---|---|
| State strip | Lamp, state tag, step counter. Mirrors the states table in section 5. |
| Target ring | A 2px red ring on the element the agent is about to tap or type into, for 400ms before the action. Reduced motion: ring shows with no animation. |
| Trace | A `track` of steps: read, click, type, scroll, screenshot, each with a verb, a target label and a time. Tap a stop for the raw call. Typed text is shown, except in password fields ("typed 12 characters"). |
| Take over | Pauses the agent. The panel becomes a normal browser. A bar offers *Hand back* and *Stop task*. |
| Stop | Ends the task at once, cancels the pending step, keeps the page open. |
| Address bar | Read-only while the agent drives. Editable on takeover. |
| Leaving | Closing the panel lets the agent go on. Stop stays on the card in the chat, and in a notification when that is out of sight. If the user had only touched the page, closing it hands it back. |

### 2.2.1 Several tasks

The person gives a task and goes on with their day. Caboose calls them when it needs them.

| Moment | What the person sees |
|---|---|
| A task works | The card in its chat: site, step, a small picture, *Open*, *Stop* |
| Tasks in other chats | One line: "2 more browser tasks, 1 needs you". It opens the list |
| The list | Each task with the name of its chat. What needs the person is first, with its question and answers. What waits its turn is last, and says why |
| A question, or their turn | The card where they can see it, else one notification that names the chat and leads to it and the page |
| The end | The notice that the answer is ready, as for every answer |

There is no setting for how many tasks run. The rules are in [Tasks](../architecture/browser-lane.md#tasks).

One message can start several: "compare the price in these three shops" becomes [a job in parts](subtasks.md), and each part has a page, a question and a *Stop* of its own. The card shows the parts as rows, and the one that needs the person is first with its question. The answer comes once, when all have ended.

**Open:** tasks side by side with the screen lane.

### 2.3 Sign-ins and the cookie jar

**Not built:** the list of sites with a session, `Other cookies`, the line `Using your sign-in` and the confirm sheets. Settings lists the sites the agent may open, each with Sign out and Remove, and has Clear all sign-ins.

The browser has its own cookie jar inside Caboose. It is not shared with Chrome or Firefox and is excluded from backups.

```
Settings > Browser
  SIGNED-IN SITES
  [lamp] example.org          signed in        [Sign out]
  [lamp] mail.example.net     signed in        [Sign out]
         shop.example.com     no session
  [ Clear all sign-ins ]
  [switch] Private tasks: use no saved sign-ins
```

| Item | Rule |
|---|---|
| List | Hosts that hold a session cookie. Tag reads *SIGNED IN*; sites with only tracking cookies are listed under *Other cookies*. Caboose cannot always tell a real session, so the tag says "has a session" in the detail sheet. |
| Sign out | Clears cookies and site storage for that host. Confirm with a one-line sheet. |
| Clear all | Clears the whole jar. Confirm, then a green receipt "Cleared 4 sites". |
| Private tasks | A switch. Each task starts with an empty jar and discards it on finish. |
| Who signs in | The user, by hand, in the panel. The agent never types a password. When a task needs a login the state is *waiting for you*. |
| Use of a session | The first time a task uses a signed-in site, the start line reads "Using your sign-in on example.org". This is information, not a gate. |

### 2.4 Approval cards (both lanes)

**Not built:** the picture of the button. **Different in the app:** a third button, Always, is on every one of these cards, and auto mode grants them, see [ADR 0003](../adr/0003-approvals-are-the-users-to-set.md).

One component, drawn by the app, amber border, lamp pulses, takes focus when it appears. The agent can set none of its text. Fields come from the tool call.

```
+--------------------------------------------+
| [amber] BUY - NEEDS YOUR OK                |
| example.shop                      mono     |
|--------------------------------------------|
| 1 x Day pass, Line 4                       |
| Total 9.50 EUR                  (big, bold)|
| Card ending 4242 (site-held)               |
| [ screenshot crop of the button ]          |
|--------------------------------------------|
| This will place the order.                 |
| [ Not now ]            [ Allow once ]      |
+--------------------------------------------+
```

| Variant | Header | Body shows | Consequence line |
|---|---|---|---|
| Submit | SUBMIT A FORM | Host, form title, each field name and value (passwords masked) | "This sends these values to example.org." |
| Buy | BUY | Host, items, total with currency, payment method label if visible | "This will place the order." |
| Post | POST | Host or app, audience if visible, full text | "This will be public to <audience>." If audience unknown: "Audience not shown by the site." |
| Send | SEND | App, recipient, full text | "This will send to <recipient>." |
| Delete or confirm destructive | DELETE | What the page says will be removed | "This cannot be undone." |
| Leave the allow-list | OPEN ANOTHER APP | App name | "The task wants to use <app>. It is not on your list." |

Rules for all variants:

- Buttons are *Not now* and *Allow once* only. No *Always* on submit, buy, post, send or delete.
- The approval is bound to what is shown. If the amount, recipient, text or field values change before the tap lands, the step is cancelled and the card is asked again.
- After the choice the card collapses to a receipt line: "Placed order, 9.50 EUR" (green) or "Not sent" (neutral).
- If the user does not answer, the task waits. It never times out into an approval.
- Decline ends that step. The agent is told "declined" and is not told how to retry.

### 2.5 Private tasks and read card (draft)

**Draft:** for owner review.

#### Private tasks with an empty jar

| Trigger | How it applies |
|---|---|
| Settings > Browser > **Private tasks** | Every browser task starts with an empty jar. No new setting beyond this switch. |
| `browser_open` with `private: true` | Per-task option when the person asks to browse privately or without saved sign-ins. |
| Temporary chat | Every browser call in a temporary chat runs in a private task. |

- **Empty jar**: On Android, each private task runs in its own WebView profile (`private-<taskId>`) via AndroidX WebKit Multi-Profile. It starts with zero cookies and zero web storage and never reads or writes the default jar.
- **Quiet read**: Skips saved-cookie checks when private, so it never assumes a signed-in session.
- **Teardown**: When the task finishes or is stopped, its cookies, web storage, cache, history and form data are cleared, the WebView is destroyed, the profile is deleted, and no last URL is kept for the next message. Any profile left by a hard kill is swept on the next app start.
- **Fail closed**: If the device WebView lacks Multi-Profile, private browsing fails with an error rather than falling back to saved sign-ins.
- **Visibility**: The chat card header reads `PRIVATE BROWSER` with the line `"No saved sign-ins. Nothing is kept after."`. The browser panel state strip shows `PRIVATE`.
- **Approvals and tool bytes**: Approvals follow [ADR 0003](../adr/0003-approvals-are-the-users-to-set.md) unchanged. The optional `private` field on `browser_open` is fixed at compile time (Invariant 1).

#### Failed read card in chat

A page that was read joins the source line under the answer (2.1). Only a failed read the person is left with gets a card, up to 3, red-bordered:

| Part | Rule |
|---|---|
| Header | Lamp and stencil `READ A PAGE` with `FAILED` (red); plus `PRIVATE` when private. |
| Host | Host only (no path secrets, query string, or credentials). |
| Reason | One plain line: the status in words ("It needs a sign-in.", "The address was not found.", "The site turned the phone away.", "The site had a fault."), or the app's own sentence, such as "Could not read this page. There is no site at this address, or the phone has no connection." The shared vectors (`reasons`) fix it. |
| **Open in browser** | Opens the page in Caboose's browser panel with the person driving (in a private jar when private or temporary). Non-plain addresses ask first in a dialog showing the full address. |
| **Copy link** | Copies the page address to the clipboard. |

#### When a failed read shows a card

A failed `browser_open` quiet read or `web_fetch` read shows a red-bordered `FAILED` card only when the failure is the outcome the person is left with, decided from the turn's own record (never from words in the answer):

| Turn record | Where the failed read appears |
|---|---|
| Turn still running | Quiet in the step list until the turn ends |
| Turn ended without an answer | Failure card under the turn |
| Turn ended with an answer, and no other page read succeeded and no `web_search` succeeded with sources and without a search problem | Failure card under the answer |
| Turn ended with an answer, and another page read succeeded or a `web_search` succeeded with sources and without a search problem | Quiet in the turn's step list, with its host, plain failure reason, **Open in browser** and **Copy link** inside the step detail (and in Details on Android) |

Approvals, refusals and permission asks are unchanged and keep their own cards and receipts.

## 3. Screen lane (`full` flavor only)

### 3.1 What Android allows

The tool's text tells the model to use a direct tool, a direct route, or the browser when it can.

Android has no way to control your installed Chrome or Firefox directly. Chrome's debugging socket is reachable only over adb, and Firefox has no outside control protocol. The one route is an accessibility service, which reads what is on screen and taps and types for you. Caboose uses that route in the sideload build only, and prefers a direct route when an app offers one.

Order Caboose tries, shown in the trace as the first stop:

| Order | Route | Example |
|---|---|---|
| 1 | Intent or deep link | Open a map route, compose a message draft |
| 2 | Caboose's own browser | Any web task that does not need your Chrome tabs |
| 3 | Screen control of an allowed app | Your Chrome with your open tabs, or an app with no other route |

### 3.1.1 Direct routes: intents and deep links (draft)

**Draft:** for owner review.

Before opening an app on screen, `screen` (`action: "open"`) tries a direct route whenever a `route` or URI `target` is given.

| Route | Intent or URI | Approval | Example trace line |
|---|---|---|---|
| `link` | `ACTION_VIEW` custom deep link | Open view: none (communication schemes upgrade to their gated route) | Opened link in Shop |
| `maps` | `ACTION_VIEW` `geo:` URI | None | Opened Maps at 12 Harbour Road |
| `url` | `ACTION_VIEW` `http:` or `https:` URI | None | Opened Browser at example.org |
| `dial` | `ACTION_DIAL` `tel:` URI | Asks first | Opened Phone to dial +49 30 5550199 |
| `mail` | `ACTION_SENDTO` `mailto:` URI | Asks first | Opened Mail to compose mail to sam@example.com |
| `message` | `ACTION_SENDTO` `smsto:` URI | Asks first | Opened Messages to compose message to +49 30 5550199 |
| `alarm` | `AlarmClock.ACTION_SET_ALARM` | Asks first | Set alarm in Clock for 07:30 |
| `timer` | `AlarmClock.ACTION_SET_TIMER` | Asks first | Set timer in Clock for 5m |
| `calendar` | `ACTION_INSERT` calendar event | Asks first | Opened Calendar to add Harbour meeting |
| `share` | `ACTION_SEND` `text/plain` | Asks first | Shared text with Notes |

- **Resolution:** chosen solely from what Android's `PackageManager` (`queryIntentActivities` and `resolveActivity`) reports as resolvable, never from a hardcoded list of app names. Caboose itself, blocked apps (`ScreenPolicy.blocked`), and apps set to *Off* are excluded. Dangerous URI schemes (`file`, `content`, `intent`, `javascript`, `data`, `android-app`) are rejected.
- **Approvals (ADR 0003):** opening a view runs without a card; anything that dials, composes, shares, or changes phone state asks with the screen-lane card (`Not now`, `Always in this app`, `Allow once`) and honours per-app trust and auto mode. Declining ends the step without falling back.
- **Route visibility:** the trace card and saved step show which route ran (`"Opened Maps at 12 Harbour Road"` for a direct route vs `"Used the screen"` on screen open or fallback).
- **Fallback:** if no allowed handler resolves or launching the intent fails and an `app` was named, the trace records the missed direct route and falls back to driving `app` by its screen.
- **Prompt stability (Invariant 1):** `route`, `target`, `subject`, and `time` are fixed compile-time optional fields on `screen`; no installed app list ever enters the tool text.

### 3.2 Honesty copy: Chrome and Firefox

Shown in the onboarding, on the Chrome and Firefox rows of the allow-list, and when a task asks for "my Chrome".

> **Android does not let Caboose control Chrome or Firefox directly.**
> There is no connection for it. Here is what Caboose does instead.
> 1. For most web tasks it uses its own browser. That is faster and shows exactly what it does.
> 2. If you need your own Chrome or Firefox, for your open tabs or your sign-ins there, it can use screen control: it looks at the screen and taps and types like a person would. This is slower and can miss.
> 3. Your Chrome and Firefox sign-ins and cookies are not shared with Caboose's browser.

### 3.3 Onboarding

Started from Settings > Screen control (`full` only). Four short steps, each skippable back. No step enables anything by itself.

| Step | Title | Body | Action |
|---|---|---|---|
| 1 | Screen control, in plain words | "Caboose can use other apps for you by looking at the screen and tapping and typing. It is slower than apps that offer a direct link, and it can make mistakes." | Next |
| 2 | What it can see | "While it works, it can read text and buttons on the screen of an app you allow. That text is sent to your gateway as part of the task. It does not read password fields. It does not watch apps you have not allowed." | Next |
| 3 | What it will not do | "It never submits, buys, posts or sends without your OK. It never opens Settings, other password or banking apps, or Caboose itself. It stops when you tap Stop." | Next |
| 4 | Turn it on in Android | "Android asks you to switch this on yourself. On Android 13 and later, open Caboose in App info, tap the menu, and choose Allow restricted settings first. Then open Accessibility, choose Caboose, and switch it on." | *Open Accessibility settings*, then check on return |

After step 4, Caboose checks that the service is connected and shows a green receipt "Screen control is on". Then the allow-list opens empty with "Add the apps Caboose may use."

Notes:
- The system dialog that Android shows for accessibility is Android's text, not ours. The onboarding prepares the user for it.
- Turning the service off in Android settings is always honoured and shown as *permission revoked* (section 5).

### 3.4 Per-app allow-list

Settings > Screen control > Apps.

```
+--------------------------------------------+
| < Apps Caboose may use                     |
|--------------------------------------------|
| Nothing runs in an app until you add it.   |
|                                            |
| [icon] Chrome                  Ask first  v|
|        Slower than Caboose's browser.      |
| [icon] Firefox                 Ask first  v|
| [icon] Maps                    Allowed    v|
|--------------------------------------------|
| [ + Add an app ]                           |
|--------------------------------------------|
| NEVER AVAILABLE                            |
| Settings, Caboose, password managers,      |
| banking and wallet apps, the Play Store    |
| payment screens                            |
+--------------------------------------------+
```

| Mode | Meaning |
|---|---|
| **Ask first** (default for any added app) | Every task shows a start card naming the app and the task. |
| **Allowed** | Tasks in this app start without a start card. Submit, buy, post and send still ask. |
| **Off** | Row stays so it can be switched back. The agent is not told the app exists. |

- New apps are added as *Ask first*. There is no bulk "allow all".
- The never-available list is fixed and not editable. A user cannot allow it, which keeps a prompt-injected page from steering the agent into them.
- Chrome and Firefox rows carry the line "Slower than Caboose's browser. Your sign-ins there stay there."
- Removing an app is a button in its row, with undo.

### 3.5 Start card (ask first)

An approval card variant, drawn by the app, shown once per task.

```
+--------------------------------------------+
| [amber] USE CHROME - NEEDS YOUR OK         |
| Task: find my open tab about train fares   |
| Caboose will look at the screen and tap    |
| and type. Slower than its own browser.     |
| You can stop any time.                     |
| [ Not now ]  [ Use Caboose browser ]       |
|                [ Allow for this task ]     |
+--------------------------------------------+
```

When the task could run in Caboose's own browser, that choice is offered as an equal option. *Allow for this task* ends when the task ends.

### 3.6 Overlay stop control

Visible from the first step until the task ends, over every app.

```
 +-------------------------------------+
 |   (the other app, e.g. Chrome)      |
 |                                     |
 |                                     |
 |                       +-----------+ |
 |                       |[o] 3  STOP| |  red pill, 56px tall
 |                       +-----------+ |
 +-------------------------------------+
   bottom right, above the system bar
```

| Aspect | Rule |
|---|---|
| Content | Lamp, step number, the word STOP in stencil caps. Never icon-only. |
| Size | 56px tall, at least 96px wide, so thumb-reachable. |
| Position | Bottom right by default. Draggable along the side edge, snaps to the edge. Position is remembered. It never sits over the gesture bar. |
| Drawn as | An accessibility overlay window owned by the service. It needs no extra "draw over other apps" permission. |
| Hidden from the agent | The overlay is excluded from what the agent reads and cannot be tapped by agent actions. |
| Tap | Stops at once. Cancels the pending gesture, releases input, shows a notification "Stopped. 6 steps done." and returns the user to Caboose. |
| Long press | Opens a small sheet: *Pause*, *Stop*, *Open Caboose*. |
| Backup stops | A foreground-service notification with a Stop action, and a Stop button on the task card in chat. |
| Lamp | Mirrors state: amber pulse running, amber steady waiting for you, red blocked. |
| When the user touches the screen | The agent pauses within one step. The overlay changes to *PAUSED, tap to resume* beside STOP. |
| Failure to draw | If the overlay cannot be shown, the task does not start. |

### 3.7 Step-by-step trace

**Not built:** screen captures, and the expected number of steps. The card goes when the task ends, and its steps stay in the thread.

In chat the task is a card with a `track`. It updates live and stays after the task as the record.

```
USING CHROME            [amber] step 4 of ~9
o Open Chrome                       1.1s
o Tap address bar                   0.6s
o Type "train fares line 4"         0.9s
* Tap first result                  running
  Screen: "Fares - Line 4 - example.org"
```

Each stop shows verb, target as the app labels it, time and, on tap, a small screen capture with the target ringed. Captures are kept on the phone with the thread and dropped with it. Typed text appears except where a field is a password field.

### 3.8 Needs your attention

The agent stops and asks for the user when it meets any of these. It does not guess, retry in a loop, or try to solve a captcha.

| Case | Detected by | Card title | Copy | Buttons |
|---|---|---|---|---|
| Captcha | Known widgets or text such as "verify you are human" | YOUR TURN: CAPTCHA | "This page wants to check you are a person. Solve it, then hand back." | Take over, Stop |
| Login | A sign-in form and no saved session | YOUR TURN: SIGN IN | "Sign in to example.org yourself. Caboose will not see your password." | Take over, Stop |
| Two-step code | Code field after sign-in | YOUR TURN: CODE | "Enter the code, then hand back." | Take over, Stop |
| Payment entry | Card or bank fields | YOUR TURN: PAYMENT | "Caboose does not enter card details. Enter them yourself." | Take over, Stop |
| Android permission dialog | System dialog over the app | YOUR TURN: ANDROID ASKS | "Android is asking about <permission>. Decide it yourself." | Take over, Stop |
| Screen not readable | App blocks capture or shows no text | NOT READABLE | "This screen cannot be read by Caboose." | Take over, Stop |
| Not sure | Two steps in a row with no change | STUCK | "The screen did not change. Choose what to do." | Take over, Try again, Stop |

Delivery: the overlay lamp goes amber steady, a heads-up notification "Caboose needs you" is posted, and the card appears in chat. Take over drops the user into the app with a *Hand back* pill beside the stop control. Handing back makes the agent re-read the screen before acting.

### 3.9 Speed expectations

Said once in onboarding, and again as a line on the task card.

| Lane | Typical step | A ten-step task |
|---|---|---|
| Read a page | 1 to 3 s | one step |
| Caboose browser | 1 to 3 s | 15 to 40 s |
| Screen control | 3 to 8 s | 1 to 2 min |

Each step sends the screen text to the model and waits for the next move. Copy on the task card: "About 1 to 2 minutes. You can leave. Stop is on the overlay." Over 3 minutes the card adds "Taking longer than expected" and offers *Stop*.

## 4. Flows

**Browser task**
```
user asks -> track: read page -> (enough?) yes -> answer + source line
                                   no -> panel opens, agent drives
panel: step, step, step -> [approval card] -> allow once -> step -> finished
       any time: Take over | Stop
       sign-in or captcha -> waiting for you -> user acts -> Hand back
```

**Screen task (full)**
```
user asks -> route check: intent? browser? -> else screen lane
start card (ask first) -> allow for this task
overlay appears -> steps -> [attention or approval] -> resume -> finished
Stop (overlay, notification, chat) -> stopped
```

**First setup (full)**
```
Settings > Screen control -> 4 steps -> Android Accessibility -> check
-> empty allow-list -> add Chrome (Ask first) -> done
```

## 5. States

**Not built:** the BLOCKED state, the time in the DONE line, `Open page`, and `Show steps` and `Run again` after the end.

Lamp rule from foundations: amber is working or needs you, green is done, red is a fault. Neutral is the grey outline lamp. Every lamp has a tag, never colour alone.

| State | Lamp | Tag | One-line copy | Controls |
|---|---|---|---|---|
| Idle | neutral | READY | "Ready. Ask for something on the web." | none |
| Running | amber, pulsing | WORKING | "Working in example.org. Step 4." | Take over, Stop |
| Waiting for you | amber, steady | YOUR TURN | "Waiting for you. Sign in, then hand back." | Take over, Stop |
| Waiting for approval | amber, steady | NEEDS OK | "Needs your OK to place the order." | Not now, Allow once |
| Blocked | red | BLOCKED | "Could not continue. The page changed." | Try again, Take over, Stop |
| Finished | green | DONE | "Done in 6 steps, 48s." | Show steps, Open page |
| Stopped | neutral | STOPPED | "Stopped. 6 steps done. Nothing was sent." | Show steps, Run again |
| Permission revoked | red | OFF | "Screen control is off in Android. Turn it on to continue." | Open Accessibility settings, Stop task |
| Flavor not available | none | none | `play`: nothing is shown. If the user asks for screen control: "Caboose cannot control other apps in this version." | none |

Rules: the stopped line always says what did and did not happen ("Nothing was sent", "Order was placed"). If the service is revoked mid-task, the task stops at once, the overlay disappears and the notification explains.

## 6. Voice and copy

Plain, short, operational. No emoji, no em-dashes, no "I'd be happy to".

| Do | Do not |
|---|---|
| "Needs your OK to place the order." | "I'd like to proceed with your purchase!" |
| "Sign in yourself. Caboose will not see your password." | "Please authenticate." |
| "Stopped. Nothing was sent." | "Task cancelled." |
| "Taking longer than expected." | "Hang tight!" |

## 7. Accessibility

- Every control is 48px or larger. The overlay stop is 56px tall.
- State is never colour alone: lamp plus tag plus text.
- The overlay announces itself once ("Caboose is using Chrome. Stop button available") and its content description is "Stop Caboose". It is reachable by TalkBack and by the system accessibility menu.
- Approval cards take focus when they appear, and read header, then values, then consequence, then buttons.
- Trace stops are a list with state descriptions ("done", "running"). The step counter is a polite live region, not per step chatter beyond a change of state.
- The browser panel exposes the page to TalkBack in takeover. While the agent drives, a live region announces each step verb.
- Font scale to 200% wraps stencil labels. The overlay grows in height, not width.
- Reduced motion removes lamp pulse and the target ring animation. Static rings stay.
- Contrast follows foundations. Red fill buttons keep bold 16px or larger labels.

## 8. Acceptance checklist

- [ ] A `play` build contains no screen-lane string, row, screen, permission or service declaration.
- [ ] A `full` build shows the screen lane only after onboarding step 4 is complete.
- [ ] No app is drivable until it is on the allow-list. New apps default to *Ask first*.
- [ ] The stop overlay shows from the first step to the last, over every app, and a tap stops within one step.
- [ ] Stop is also on the notification and on the chat task card.
- [ ] The agent cannot read, tap or dismiss the overlay or any approval card.
- [ ] Submit, buy, post, send and delete always show an approval card with exact values and no *Always* option.
- [ ] An approval is cancelled and re-asked if the shown values change before the action.
- [ ] Captcha, login, code, payment and Android permission dialogs stop the task with a *Your turn* card.
- [ ] Password fields are never read, typed by the agent, or present in a screenshot.
- [ ] The signed-in sites list shows each host, with sign out per site and clear all, and the jar is excluded from backups.
- [ ] Revoking the accessibility service mid-task stops the task and explains it.
- [ ] The Chrome and Firefox honesty copy appears in onboarding, on both rows and on a "use my Chrome" request.
- [ ] Task cards state the expected time for the lane.
- [ ] All states in section 5 have a lamp, a tag and copy, and none relies on colour alone.
- [ ] TalkBack and 200% font scale pass on the panel, the overlay, the allow-list and every approval variant.
- [ ] Features are hidden when the server has no tool-capable model.

## 9. Open questions

| Question | Leaning |
|---|---|
| Allow *Always* for low-risk submits such as a search box? | No for now. Search forms count as navigation and need no card. |
| Tag a site "signed in", or only "has cookies"? | Show *SIGNED IN* when a session cookie exists, with detail text that it is a best guess. |
| Does an unattended timetable run use the browser lane? | Reads only. Any submit, buy, post or send waits for the user. |
| Is the adb self-connect lane shown in onboarding? | Not in this design. It is a separate advanced setting. |
