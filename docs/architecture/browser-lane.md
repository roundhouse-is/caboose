---
type: Architecture
title: In-app browser lane
description: "How the agent drives Caboose's own WebViews: the four tools, tasks side by side, the site list, approvals, untrusted page text, sign-ins and stop."
status: draft
tags: [browser, safety, tools]
---

# In-app browser lane

The agent can open, read, click and type in WebViews that Caboose owns. Each reply that uses the browser has a task with a page of its own, see [Tasks](#tasks). It works out of sight, and the user can open the page over the app at any time. The lane is in both build flavors. The design is in [Browser and automation](../design/browser-and-automation.md); this page describes what the code does. Other apps, including the user's own Chrome or Firefox, are the [screen lane](screen-lane.md), which reuses this lane's judge for approvals, its cleaning of untrusted text, and the words for the user's turn.

## Tools

| Tool | Label | Risk | Default | What it does |
|---|---|---|---|---|
| `browser_open` | `browser.open` | read | ask | Reads the page first, see [below](#reading-comes-first). Where that is not enough it loads the address and returns the page text and numbered elements. Optional `private` boolean starts with an empty jar and deletes its profile at the end; a failed delete keeps its record for the next start's sweep |
| `browser_read` | `browser.read` | read | auto | Opens the page that was only read so far, or reads the open page again |
| `browser_click` | `browser.click` | remote | auto | Clicks an element number from the last read, then returns the new page |
| `browser_type` | `browser.type` | remote | auto | Fills a text field by element number |

## Tasks

`Browser` keeps the list of tasks. A `BrowserTask` has the page, the state, the question that waits and the sites allowed once, so nothing of one task can reach another. They share the sign-ins.

| Rule | Detail |
|---|---|
| Begins and ends | With the first browser call of a reply, and with the reply, however it ends. Then the page is destroyed. A page that the user has open stays until they close it, and the next reply of that chat goes on with it |
| Going on in the next message | The address of the last page is kept in memory. `browser_read`, `browser_click` or `browser_type` opens it again, with the site question where the site was allowed only once. Not kept: the address of a link from a mail, which works once, a task the user stopped, a private task, and a temporary chat |
| Places | Three tasks at once, two on a phone with less than 4 GB of memory. The others wait in the order they came |
| One task for each site | A task keeps every site it was on until it ends, so a cart or a form is as it left it. A second task for that site waits, also when it comes there through a redirect. Hosts of one registrable domain are one site, since they share cookies. A link that leads to a site in use is refused, and the agent is told to use `browser_open`, which waits |
| No endless wait | When two tasks wait for a site of each other, the second one gets an error and can go on without that site. Only tasks with a place hold sites, so a wait for a place cannot be part of such a circle |
| Parts of one job | Each [part of a job](../design/subtasks.md) has a task of its own, which ends with the part. See [below](#one-message-several-tasks) |
| What the user sees | The card in the chat, one line in other chats, and one quiet notification with Stop for the tasks that work out of sight. With the app off the screen, the notice about answers on the way takes its place |

The order is kept in `BrowserDesk`.

### Private tasks

A private task runs in an isolated WebView profile (`PrivateJar`, named `private-<taskId>` via AndroidX WebKit Multi-Profile) with no saved cookies, cache, form data or storage, and deletes it when the task ends; if delete returns false, its record stays so the next start sweeps it. The hidden page reader uses two fixed profiles `private-page-1` and `private-page-2`, one read at a time each; they are cleared before load and after the read (loading stopped first, cookies first, with `deleteBrowsingData` where available, else the older clear plus unregistering service workers and caches), their record lasts only while a read holds them and is kept if workers or caches were not surely cleared, and a later clean read on the older clear does not drop an unsure record; only a clear that surely cleared workers and caches of the whole profile does. The next start after a crash or Clear all sweeps them without breaking a running read.

| Trigger | Rule |
|---|---|
| Settings > Browser > **Private tasks** | Every browser task starts in a private jar (`Prefs.privateBrowser`). |
| `browser_open` with `private: true` | Starts that task in a private jar without changing Settings. |
| Temporary chat | Every browser call runs in a private jar. |

- **Quiet read**: Skips saved-cookie checks so a private task never assumes a signed-in session.
- **Teardown**: On finish or stop, cookies, web storage, cache, history and form data are cleared, the WebView is destroyed, the profile is deleted, and no last URL is kept. Cookies are cleared first, and a clear that takes over five seconds fails with a plain reason. A page closed while its profile is being cleared is not loaded, and its profile is attached before that clear so the normal browser's cache is not cleared. Leftover `private-*` profiles from a killed process are swept on the next app start and on **Clear all sign-ins**.
- **Fail closed**: If the device WebView does not support Multi-Profile, private tasks fail instead of falling back to saved sign-ins.
- **Approvals and tool bytes**: Approvals follow [ADR 0003](../adr/0003-approvals-are-the-users-to-set.md) unchanged. The optional `private` field on `browser_open` is fixed at compile time (invariant 1).

### One message, several tasks

"Compare the price of this kettle in these three shops" is split by the chat model with `delegate`. The parts get the four browser tools, and the rules above hold for each of them.

| Rule | Detail |
|---|---|
| The page of the chat itself | It gives up its site and its place while the parts work, which would wait for both. It goes on afterwards |
| A part that waits | For the user, a site or a place: another part takes its turn at the server meanwhile. That matters on a computer at home, where the parts run one after another |
| Set to *Ask* | Where the user set reading, clicking or typing to ask each time, the part asks on its own card |
| What stays | Nothing. The next message does not go on with the page of a part |
| Stop | On the row it ends that part, on the message all of them. *Stop all* in the notification also ends those that have not begun |

### A page that is not on the screen

Measured on an emulator with Android 15 and WebView 124, with the screen on and off:

| | In no window, with a size | In no window, drawn every 200 ms |
|---|---|---|
| `document.visibilityState` | `visible` | `visible` |
| `setInterval` of 100 ms, in 10 s | 93 to 102 times | 92 to 102 times |
| `requestAnimationFrame`, in 10 s | 20 to 66 times | 430 to 628 times |

That holds for a page that was never in a window. Once it was in one, Chromium counts it as hidden whenever it is not in a window that can be seen, and its frames stop for good. So the page is in the app's window only while the user looks at it. When they close it or leave the app, it moves to `BackRoom`, a window on a virtual display of the app's own without a picture. There it was `visible` again and its frames went on, with the screen off too. `BrowserPanelHost` moves it when the app leaves the screen, because Compose draws nothing more from then on.

While a step runs, the page is drawn small four times a second, because pages load and unfold by animation frames. The last of these drawings is the small picture on the card. It stays in memory, and there is none of a page with a field for a password, a code or a card.

Memory, as PSS, with three invented pages of 3,000 rows and 30 MB of script data each:

| | App | Process of the pages |
|---|---|---|
| Before | 138 MB | none |
| One, two, three pages | 171, 179, 173 MB | 84, 121, 200 MB |
| After the last task | 183 MB | ended |

With the app out of sight, [the service for answers](../usage/chat.md#leaving-while-an-answer-is-written) keeps the process and the processor going. It lets the phone sleep when every answer waits for the user or for its turn.

### When a page dies

Android draws all pages of the app in one process. When that ends, every task loses its page. A task that has done nothing there that counts opens its page again, once. The agent gets the fresh page and is told to do the last step again. A task that pressed something which asks, pressed anything on a trusted site, typed a code, or whose page the user had, does not: the agent is told that nobody knows whether the last step went through, and the answer says so. The same goes for a second loss and for the link of a mail. A page that does not answer a script for 30 seconds holds up the others too, so its process is ended in the same way.

## Reading comes first

"Open the page about the bridge and tell me when it opened" needs no browser. The descriptions say that [`web_fetch`](research-and-subagents.md) is for reading, but models take `browser_open` or `open_url` for such a request all the same. So `QuietRead` makes each of them right:

```mermaid
flowchart TD
  O[browser_open] --> Q{Read quietly?}
  Q -->|text| T[The text, no question, no browser]
  Q -->|empty, refused or a sign-in page| B[Browser, with its question]
  T --> A{browser_read, click or type?}
  A -->|no| E[Answer, with a button to open the page]
  A -->|yes| B
  U[open_url] --> R[The text and a button to open the page]
```

| Rule | Detail |
|---|---|
| The quiet read | The code of `web_fetch`: the same [rules for addresses](research-and-subagents.md#web_fetch), redirects, size and time, and the same marker around the text. It sends no cookies, so nothing of the sign-ins in the browser |
| Goes to the browser at once | The reply uses the browser already. The site is allowed and the browser holds cookies for it, so the user may be signed in there. The address is a link from a mail, which works once. `web_fetch` is off or set to ask |
| Only a browser can show it | No text at all, an answer of 401, 403, 429 or 503, endless redirects, or a password field on a page with fewer than 1,500 characters. Read from status and markup, never from words |
| From reading to acting | The page that was read is kept in memory for each chat. The first `browser_read`, `browser_click` or `browser_type` opens it, and the site question comes before that. A first click or type does nothing else: its number was not from this page, so the result is the numbered page |
| The same address again in one reply | Opens the browser: the text was not enough |
| `open_url` | Opens nothing by itself, so it does not ask. The user gets a button under the answer and the model gets the text. A scheduled run has no buttons, so there the model is told to write the address |
| The button | Also under an answer for which `browser_open` only read the page, unless the answer links it or the browser was used after all. One tap opens the user's own browser. An address that is cut, not https or could mislead is shown whole first |

When a page has no text of its own, or answers 401, 403, 429 or 503, the result of `web_fetch` names `browser_open` as the next thing to try. Helpers of `research` have `web_fetch` only.

The tools are listed after the built-ins, so chats that already carry the earlier tools keep their tool block. They belong to the `Caps.researchTools` set: with no tool-capable model they are not offered, and the Settings section is hidden. Their text and schemas are fixed at compile time and never change between turns (`browser_open` has a fixed optional `private` boolean parameter).

## Safety rules in code

| Rule | Where |
|---|---|
| Sites: the agent may only drive hosts on the list. A host not on it asks first, with *Allow once* or *Always for this site*. That card is the only question: the chat does not ask for `browser.open` as well. A quiet read is not driving and does not ask. In auto mode nothing asks. An entry covers the host and its subdomains, not look-alikes. | `SiteList`, `BrowserTask.open` |
| Submit, buy, post, send and delete ask before they run. The card has *Not now*, *Allow once* and *Always for this site*; a trusted site stops asking, and Settings lists trusted sites with *Ask again*. Auto mode answers these cards too. What a control does is [judged by a model](#what-a-control-does), not by its words alone. | `ControlJudge`, `BrowserStore.trust` |
| The approval is bound to what the card shows. The element is described again after the tap; if it changed, the step is cancelled and asked once more, then fails. | `BrowserTask.click` |
| Passwords and card fields are never read or typed by the agent. The user takes over for them. A one-time code from a connected mailbox can be typed: the agent passes a reference and never sees the code. Any other code is the user's. | `Snapshots`, `BrowserPolicy.mayType` |
| Stop ends its task at once, cancels the pending step and answers an approval card that still waits in that reply. The agent cannot use the browser again in that reply; the next message starts afresh. Other tasks go on. | `BrowserTask.stop`, `begin`, `Gates.stop` |
| When a reply ends, no card of it is left open. | `BrowserTask.finish` |
| Touching the page while the agent drives pauses the agent. *Hand back* or closing the page resumes it, and the next action needs a fresh read. | touch listener, `takeOver`, `handBack` |
| The page comes to the screen only when the user opens it. Stop is on the page, on the card in the chat and, while neither is on the screen, in a notification. | `BrowserPanel`, `BrowserCard`, `BrowserNotice` |
| The approval card is drawn by the app from the real element. The agent supplies no text for it. An answer goes to the question it was given for, and to no later one, and no answer is a no. | `BrowserTask.ask`, `Approvals` |

A press that leads to another page is answered with that page. The old one stays and answers until the new one comes, so the read after a press waits for up to 20 seconds once an address was asked for (`BrowserTask.asked` on Android, `BrowserPage.leaving` on iPhone). Once the new page is there, the rest of its load gets 3 seconds at most: a picture that never answers does not hold the agent. A press that asks for no address is read after 4 seconds at most on Android, and as soon as the page stands still on iPhone.

## What a control does

`ControlJudge` decides whether a press asks first. It serves this lane and the [screen lane](screen-lane.md), and it has to work in any language, so a decision model on the gateway reads the control. The question has one answer out of six: plain, buy, send, post, delete or submit. The model gets the app or site, the screen title, the kind of control, its label (or what an icon is called in the page) and the text next to it.

| Case | Result |
|---|---|
| Plain with a chance of 0.5 or more | No card |
| Otherwise | A card for the most likely act, or *Unclear control* when plain is still the most likely |
| An icon without any label while typed text waits on the screen | Always a card |
| A click into a text field, a list or a check box | No card, and the model is not asked |
| No decision model, no answer in time, or the server fails | The English word list in `BrowserPolicy.classify` names what it knows. Anything else is an *Unclear control*, except an ordinary web link, which stays free |

An answer is kept in memory for the same site or app, title, label and neighbouring text. Digits are ignored, so the next page of a list costs no new request. The neighbouring text is part of it because "OK" under "Delete all photos?" is not the same "OK". Nothing is written to disk, and a failure is not kept. After judging, the element is read once more, and the press is dropped if it changed.

The limit was set on made-up controls. On a separate set of 74 made-up controls in 16 languages (28 that act, 46 that do not), none of the 28 went without a card with either of the two decision models tried, and 3 to 12 of the 46 plain ones got a card they did not need. That is a small set of invented labels, not a measure of real apps. The small chat model is not a stand-in: asked for a yes or a no on the same 28, `fast` let 11 pass without a card.

## Where a question is put

A question, and the user's turn below, is put on the card in the chat and on the page. When neither is on the screen, a heads-up notification says what would happen and names the chat. A tap leads to that chat with its page open, *Allow once* and *Not now* answer from where the user is, and *Stop* ends the task. Each task has its own notification, which goes when the question is answered, when the user comes to the chat, or when the task ends. Ids of questions start at another number in every process, so a notification that outlived its process answers nothing.

A question waits an hour for somebody who is elsewhere, as [approvals in a chat](../usage/chat.md#leaving-while-an-answer-is-written) do, and five minutes in a scheduled run. A temporary chat says only that there is a question.

Until the first page is drawn, the panel covers the empty view with the app's own background. The view itself stays white, because a page that sets no colour expects that.

## Your turn

Each time the agent reads a page, the app looks for something only the user can do. If it finds it, the agent stops, the card in the chat says what and why, and the page is the user's. With the chat out of sight a notification says the same. *Continue* hands back: the app waits for the page to settle and reads it again.

| Card | Found by |
|---|---|
| YOUR TURN: PAYMENT | A field with a card autocomplete value, a card or IBAN name, or a visible frame named like a payment service's card field |
| YOUR TURN: CODE | `one-time-code`, a name or label for a code, or four or more one-character boxes |
| YOUR TURN: SIGN IN | A visible password field |
| YOUR TURN: CAPTCHA | A visible frame from a captcha service with no answer yet, a field named captcha, or Cloudflare's waiting page that does not clear in 3 seconds |

The rules are in `PageTurns` and read markup only, never the prose of the page, so an article about captchas stops nobody. The badge of an invisible check does not count; the puzzle it opens does. What the user types is never in what the agent gets: the page script returns no field values, and only whether a captcha is answered.

| Case | What happens |
|---|---|
| The page still shows the same thing after *Continue* | The agent is told that it is still there, and is not stopped again for it on that site |
| A code, with a mail account connected | The agent may look in the mail first with `email_verification_code`. The second time it reads the page the user is asked |
| The page goes through other sites during a sign-in | The site list does not apply until the page has settled after *Continue* |
| No answer for an hour, or 5 minutes in a scheduled run, with neither the chat nor the page on screen | The step fails, and the agent is told what is left for the user |

## The card in chat

While a reply uses the browser, its chat shows a card with the site, the current step or what the agent waits for, a small picture of the page, *Open* and *Stop*. A question has its answers there too. Below it one line counts the tasks of other chats, and says when one needs the user. It opens a list of all tasks: first those that need the user, then those at work, then those that wait their turn. The line is not there when no other chat browses.

The parts of a job share one card, `PartsCard`, from the first page one of them opens until all have ended. It shows each part with its name, site, state, *Open* and *Stop*. One question is shown at a time, above the rows, and keeps its place until it is answered, so no other question comes under a finger. A tap in the first 400 ms of a question counts for nothing. On a low screen, or beside a question in large letters, the other parts are one line that opens the list.

When a reply only reads a page via `browser_open` (quiet read) or `web_fetch` without opening the browser panel, the page joins the one source line under the answer (`SearchSourceLine`, fed by `ReadPageCard.sources`): "Searched with Brave · 6 results · read 2 pages", or "Read railnorth.example" with no search. Opened, it lists **READ FOR THIS ANSWER** (title, host only, `· private`) before **ALSO FOUND** (search results not read). Each row (`SourceRow`) opens the page in Caboose's browser with the user driving on tap, private when private, asking first for non-plain addresses, and offers **Open in browser** and **Copy link** on a hold and as screen reader actions. No card, excerpt or word count is shown for a page that was read, and nothing while it is read. `ReadCards` shows only a failed read the person is left with: a `FAILED` card with host, the reason (`ReadPageCard.failureLine`), **Open in browser** and **Copy link**, when the turn ended without an answer or when no other page read or successful `web_search` (with sources and no `searchProblem`) happened in the turn. While the turn is running or after recovery it stays quiet in the step list with its host, reason, **Open in browser** and **Copy link**.

## Page text is data

Page text reaches the model fenced as `<untrusted_page url="...">...</untrusted_page>`, with ` status="404"` in its first mark when the site said that the page is not there, after a fixed notice that it is data and cannot change what the user has allowed. The text is capped at 8,000 characters and 60 elements. Anything in the page that looks like the fence tags, and control and bidirectional characters, is removed before wrapping. Tool permissions come only from the user's settings and the site list; nothing in page text is read as a setting.

## Addresses

The browser opens `http` and `https` addresses only. Private, LAN, localhost and tailnet addresses are allowed; the site list is the gate. While the agent drives, a main-frame load that starts at a host not on the list, such as a link the page offers, is refused and the agent is told to use `browser_open`, which asks. A redirect by the server is followed without a question, also to a site that is not on the list or to a home address: Android reports only the first address of a load. Links with other schemes are never followed. When the user has taken over, the list does not apply. The first, quiet read goes through `agent/Web.kt` like `web_fetch`.

## Sign-ins

The WebView has its own data directory (`app_webview_browser`), which keeps its cookies apart from Chrome, Firefox and anything else. Android takes the folder name only before the first web engine call of the process, and Python and Settings make such calls too, so `CabooseApp` sets it before anything else. The directory, the default one (`app_webview`) and the site list are excluded from cloud backup and from phone-to-phone transfer. Settings lists the allowed sites with *Sign out* per site and *Clear all sign-ins*. The user signs in by hand; the agent never types a password.

## On iPhone

The agent has a visible browser in the iPhone app, driven through WKWebView, with the same four tools and approval gates as Android. `DrawnPage` (`ios/Caboose/Page/`) still reads a page without a word in its markup in an unseen view with its own store in memory; the agent's browser uses a separate persistent store and shows its page in the panel.

| Android | iPhone (WKWebView) |
|---|---|
| Private WebView data directory (`app_webview_browser`), excluded from backups | A named persistent `WKWebsiteDataStore` for the agent's own sign-ins. `Library/WebKit` and `Library/Cookies` are marked excluded from backup before the first load |
| Private tasks in an isolated profile, with Settings > Browser > Private tasks, `browser_open` with `private: true`, and temporary chat | The same triggers. A private task uses a non-persistent `WKWebsiteDataStore` with no saved sign-ins; the chat card says "No saved sign-ins. Nothing is kept after." and the panel idle line says "Nothing is kept when you close this." On finish, stop or closing the panel the view is removed and its data cleared |
| Quiet read and read pages in chat | `QuietRead` reads with `Web.page`/`PageReading` and no browser jar, skips saved-cookie checks when private, and records `ReadPageCard` on the step. Pages read join the source line under the answer with tap to open and hold for **Open in browser** and **Copy link**. `ReadCards` shows up to 3 `FAILED` cards with host, reason and both actions, only for a failure the person is left with; a recovered failed read stays quiet in the step list, and so does a map or a page whose event is in the calendar by then. A later `browser_read`, `browser_click` or `browser_type` hides both |
| Settings lists allowed sites with Sign out and Clear all sign-ins | Settings has a Browser section with **Private tasks**, the hosts whose cookies are in the agent's browser (`fetchDataRecords`), **Sign out** per site and **Clear all sign-ins** |
| Tasks side by side, task desk, list with Stop per task and Stop all | The same as Android: up to 3 tasks at once, 2 on a phone with less than 4 GB of memory; one task per site, with the others waiting in order and `WAITS ITS TURN`. Each task keeps its own `WKWebView` and state, a private task its own non-persistent store, and an approval its own card. The chat card counts the tasks of other chats ("2 more browser tasks, 1 needs you"), and the list and the panel's **Tasks** button switch, open or stop a task. **Stop all** ends every active task, including one that waits its turn |
| DOM read by injected JavaScript returning text, numbered elements and frames | The same snapshot script run by `evaluate` in the page, with the same `data-cab-i` element numbers, text cap of 8,000 characters and 60 listed controls |
| Clicks and typing by script on `data-cab-i` elements | The same script and element numbers. Password, code and card fields are blanked in the snapshot and refused by `BrowserPolicy.mayType` |
| `BrowserPanel` over the app with state strip, trace, Take over and Stop | A full-screen panel with the same state strip, trace, Take over, Hand back, Continue and a red Stop. Touching the page pauses the agent; the web view takes input only when it is your turn or takeover |
| `ControlJudge` and `BrowserPolicy` gates before submit, buy, post, send or delete | The same decision question, six choices, cache key with digits ignored, and word-list fallback. Sensitive controls ask with Not now, Allow once and Always for this site; a changed fingerprint cancels and asks again once |
| Four fixed tools, hidden without a tool-capable model | The same names, labels, descriptions and parameters, checked against `browser-tools.json` by both apps; steps show each tool's plain label from the contract ("Open a page" and so on), and `Caps.offers` hides them without a tool-capable model |

The browser task belongs to the reply that first calls a browser tool. A new site asks before opening unless it is on the list or auto mode is on. Reading, links and fields are free. A page with a password, code, card or captcha stops as the user's turn, with the panel interactive; the person signs in themselves and taps Continue. Stop answers a pending card or hand-back as no, marks the running trace stopped, stops the load and keeps the page open. The panel never opens by itself: the chat shows a card with Open and Stop while a reply uses the browser.

Several browser tasks run side by side on iPhone across chats, with the same task desk as Android. `BrowserDesk` gives each task a place and keeps each site to one task at a time, with the same wait words and refusal for a circle of tasks. Each task has its own `WKWebView`, snapshot and step list; private tasks each get their own non-persistent `WKWebsiteDataStore` and are discarded when they end. Approvals, questions and Stop stay per task. The chat card shows a line for other chats' tasks, which opens the list sorted with what needs the person first, then what works, then what waits its turn. The panel can switch tasks with **Tasks** and the list has **Stop all** as well as **Open** and **Stop** for each task.

The page text is fenced with the same notice and `<untrusted_page>` markers as Android. The chat step keeps the tool result whole, and debug logs carry no page text or typed values. `CABOOSE_SEED_BROWSER` and `CABOOSE_BROWSER_URL` open the panel on invented local fixtures for screenshots; `CABOOSE_SEED_BROWSER=readcard|private|sites` seed an answer with a search and two pages read, a private task card and the Settings site list, and `tasks` with `CABOOSE_BROWSER_URL2` seeds two tasks and the switcher.

A page without a word in its markup is still read: `DrawnPage` (`ios/Caboose/Page/`) loads it in a web view that nobody sees, reads the words and leaves the page. `Web.page` calls it, so `web_fetch` and [research](research-and-subagents.md#on-iphone) both have it, and what it returns is marked as untrusted text and kept for 30 minutes like any other page.

| Rule | Detail |
|---|---|
| When | Only when the quiet read gave a page without a single word. A refusal (401, 403, 429, 503) stays a refusal |
| When it is read | After 5 seconds without a change when the page has 200 letters or more, also before the load ends, so a long article beside a request that hangs is read then; after the load ends, 1.5 seconds when it has 200 letters, else 5. After 20 seconds it is read as it is |
| No sign-ins | A store in memory, wiped before each page: no cookies, storage, caches, workers or window name of another page. A question for a password is refused |
| One view again | After a page the view goes to a blank page, and the next page is read in it. A new store and view for each page started a process of WebKit and ended the one before, and on a busy GitHub Mac the next page then got no process, or one that never answered. Up to two views wait, none while the phone is short of memory or the app is not in front. A view that stalled or lost its page is ended. When a kept view never shows the page, it is read again in a new view: on a GitHub Mac kept views showed nothing while a Mac at home read them |
| Where it goes | `http` and `https` only, with up to five more steps when the page moves on by itself. No new windows, downloads or other apps |
| What it cannot do | Nothing is clicked or typed. Camera, microphone, motion and place are refused, and pictures, sound and fonts are not loaded |
| Not in front | iOS stops the pages of an app that is not on the screen, so a run in the background gets "This page has no text of its own." |
| WebKit stalls | Each call into WebKit gets 10 seconds, and the whole read 40, twice the time a page has to settle, which leaves room for the wipe, the markup and a second view. A page whose script never lets go, or a busy phone, holds the page's process, and then the tool says that the page did not answer in time. In a test the fault also names the last steps of WebKit and when they came |
| No words | A debug build says why before "This page has no text of its own.": the app was in the background, the load failed, the process ended or no words came, with the steps of WebKit |

`WebKitPageTests` reads in WebKit a page that draws itself late, tries to leave, to open a window and to ask for the place, one that never lets go, and five pages from two sites in a row that each leave all they can behind. It runs on a Mac and by hand: on GitHub's Macs WebKit stalls at random. `DrawnPageTests` runs on each push with views that stand in for WebKit: why a page gives no words, the second view, the order of the wipe, and the bounds of each call and of the whole read.

## Not built

- Screenshots and the red target ring beyond a 400 ms outline on the element.
- On iPhone: browser parts of a delegated job. The panel's trace shows the last three steps.

## Tests

`QuietReadTest` covers when a page is only read, when the browser comes, and the buttons. `BrowserPrivateAndReadCardTest` covers empty private jars, fail-closed Multi-Profile checks, teardown on finish/stop, crash sweep, the `browser_open` `private` schema, read pages and failed cards, the source line words and failure reasons from `read-cards.json`. `ReadSourcesUiTest` checks the source line opens the pages read and that a hold offers both actions. `HandOverTest` covers what counts as the user's turn and when it is asked again, `BrowserStateTest` whose task it is, Stop, the cookie folder and the backup rules, `BrowserDeskTest` the places, the sites and the order. The page script, the panel and the notification need a device.

On iPhone, `BrowserTests` serves invented local HTML from the test stand-in and covers reading with numbered elements and the untrusted fence, link navigation, a form that sends and asks first, decline, a password field left to the person and never typed, Stop during a turn and during an approval, the action word list, page fencing, and the persistent jar kept out of backups. `BrowserPrivateAndReadCardTests` covers private tasks with no saved sign-ins and no records left, quiet read metadata and private opening, read pages and failed cards, the source line words and failure reasons from `read-cards.json`, saved-step redaction, and the signed-in site list with sign out of one site. `BrowserTasksTests` covers the desk (room, one task per site, wait words and order), two tasks running at once without mixing pages or steps, separate non-persistent stores per private task, Stop one leaving the other and freeing its site, approvals independent per task, and Stop all including a queued task. `BrowserToolTests` runs `browser-tools.json` for the four tools' names, plain labels, descriptions, parameters and model offerings, including hidden without a tool-capable model, and checks that no step line shows a dotted or snake_case tool name. `BrowserShotsUITests` checks the panel, Stop, the source line with the pages read and the hold menu, the two-task card line, panel switcher and list with Stop all, and takes the review screenshots.
