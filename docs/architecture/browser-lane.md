---
type: Architecture
title: In-app browser lane
description: "How the agent drives Caboose's own WebView: the four tools, the site list, approvals, untrusted page text, sign-ins and stop."
status: draft
tags: [browser, safety, tools]
---

# In-app browser lane

The agent can open, read, click and type in one WebView that Caboose owns. The user watches it in a panel over the app. The lane is in both build flavors. The design is in [Browser and automation](../design/browser-and-automation.md); this page describes what the code does. Other apps, including the user's own Chrome or Firefox, are the [screen lane](screen-lane.md), which reuses this lane's judge for approvals, its cleaning of untrusted text, and the words for the user's turn.

## Tools

| Tool | Label | Risk | Default | What it does |
|---|---|---|---|---|
| `browser_open` | `browser.open` | read | ask | Reads the page first, see [below](#reading-comes-first). Where that is not enough it loads the address and returns the page text and numbered elements |
| `browser_read` | `browser.read` | read | auto | Opens the page that was only read so far, or reads the open page again |
| `browser_click` | `browser.click` | remote | auto | Clicks an element number from the last read, then returns the new page |
| `browser_type` | `browser.type` | remote | auto | Fills a text field by element number |

## Reading comes first

"Open the page about the bridge and tell me when it opened" needs no browser. The descriptions say that [`web_fetch`](research-and-subagents.md) is for reading, but models take `browser_open` or `open_url` for such a request all the same. So `QuietRead` makes each of them right:

```mermaid
flowchart TD
  O[browser_open] --> Q{Read quietly?}
  Q -->|text| T[The text, no question, no panel]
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

When a page has no text of its own, or answers 401, 403, 429 or 503, the result of `web_fetch` names `browser_open` as the next thing to try. Helpers of `delegate` and `research` have `web_fetch` only.

The tools are listed after the built-ins, so chats that already carry the earlier tools keep their tool block. They belong to the `Caps.researchTools` set: with no tool-capable model they are not offered, and the Settings section is hidden. Their text is fixed and never changes between turns.

## Safety rules in code

| Rule | Where |
|---|---|
| Sites: the agent may only drive hosts on the list. A host not on it asks first, with *Allow once* or *Always for this site*. That card is the only question: the chat does not ask for `browser.open` as well. A quiet read is not driving and does not ask. In auto mode nothing asks. An entry covers the host and its subdomains, not look-alikes. | `SiteList`, `Browser.open` |
| Submit, buy, post, send and delete ask before they run. The card has *Not now*, *Allow once* and *Always for this site*; a trusted site stops asking, and Settings lists trusted sites with *Ask again*. Auto mode answers these cards too. What a control does is [judged by a model](#what-a-control-does), not by its words alone. | `ControlJudge`, `BrowserStore.trust` |
| The approval is bound to what the card shows. The element is described again after the tap; if it changed, the step is cancelled and asked once more, then fails. | `Browser.click` |
| Passwords and card fields are never read or typed by the agent. The user takes over for them. A one-time code from a connected mailbox can be typed: the agent passes a reference and never sees the code. Any other code is the user's. | `Snapshots`, `BrowserPolicy.mayType` |
| Stop ends the task at once, cancels the pending step and answers an approval card that still waits in that reply. The agent cannot use the browser again in that reply; the next message starts afresh. | `Browser.stop`, `begin`, `Gates.stop` |
| A reply owns the browser from its first browser call until it ends, however it ends. Then the browser is free, and no card is left open. | `Browser.begin`, `finish` |
| Touching the page while the agent drives pauses the agent. *Hand back* resumes it, and the next action needs a fresh read. | touch listener, `takeOver`, `handBack` |
| Closing the panel while the agent works asks *Stop* or *Let it work*. A closed panel stays closed until the user opens it or is needed. Stop is then on the card in the chat and, while the panel is not on screen, in a notification. | `BrowserPanel`, `BrowserCard`, `BrowserNotice` |
| The approval card is drawn by the app from the real element. The agent supplies no text for it. When the app is not in the foreground the approval goes to a heads-up notification instead, and no answer is a no. | `Browser.ask`, `Approvals` |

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

## Before the first page

The panel opens with the question whether a site may be opened, and at that moment there is no page. Until the first one is drawn the panel covers the empty view with the app's own background. The view itself stays white, because a page that sets no colour expects that.

## Your turn

Each time the agent reads a page, the app looks for something only the user can do. If it finds it, the agent stops, the panel opens with a card that says what and why, and the page is the user's. With the app out of sight a notification says the same. *Continue* hands back: the app waits for the page to settle and reads it again.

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
| No answer for 5 minutes and the panel not on screen | The step fails, and the agent is told what is left for the user |

## The card in chat

While a reply uses the browser, the chat shows a card with the site, the current step or what the agent waits for, *Open* and *Stop*.

## Page text is data

Page text reaches the model fenced as `<untrusted_page url="...">...</untrusted_page>`, after a fixed notice that it is data and cannot change what the user has allowed. The text is capped at 8,000 characters and 60 elements. Anything in the page that looks like the fence tags, and control and bidirectional characters, is removed before wrapping. Tool permissions come only from the user's settings and the site list; nothing in page text is read as a setting.

## Addresses

The browser opens `http` and `https` addresses only. Private, LAN, localhost and tailnet addresses are allowed; the site list is the gate. While the agent drives, a main-frame load that starts at a host not on the list, such as a link the page offers, is refused and the agent is told to use `browser_open`, which asks. A redirect by the server is followed without a question, also to a site that is not on the list or to a home address: Android reports only the first address of a load. Links with other schemes are never followed. When the user has taken over, the list does not apply. The first, quiet read goes through `agent/Web.kt` like `web_fetch`.

## Sign-ins

The WebView has its own data directory (`app_webview_browser`), which keeps its cookies apart from Chrome, Firefox and anything else. Android takes the folder name only before the first web engine call of the process, and Python and Settings make such calls too, so `CabooseApp` sets it before anything else. The directory, the default one (`app_webview`) and the site list are excluded from cloud backup and from phone-to-phone transfer. Settings lists the allowed sites with *Sign out* per site and *Clear all sign-ins*. The user signs in by hand; the agent never types a password.

## Not built

- Private tasks with an empty jar, and the read card in chat.
- Screenshots and the red target ring beyond a 400 ms outline on the element.
- A listing of every host that holds cookies: Android does not expose one, so Settings lists the allowed sites only.

## Tests

`QuietReadTest` covers when a page is only read, when the browser comes, and the buttons. `HandOverTest` covers what counts as the user's turn and when it is asked again, `BrowserStateTest` who owns the browser, Stop with a closed panel, the cookie folder and the backup rules. The page script, the panel and the notification need a device.
