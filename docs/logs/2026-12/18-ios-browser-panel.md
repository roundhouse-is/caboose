---
type: Log Entry
title: "The agent's browser on iPhone"
description: "The iPhone app now has the visible WKWebView browser with read, click, type, approval gates, sign-in takeover and Stop, the same four tools as Android, shared vectors and local fixture tests."
tags: [log, browser, ios, tools, safety]
kind: Feature
status: stable
---

Built the visible agent browser on iPhone ([backlog #4](../../design/browser-and-automation.md)):

- **Panel and Stop**: The panel opens over chat from the browser card, shows the live WKWebView page, address, state strip, trace, Take over, Hand back, Continue and a red STOP that ends the step, cancels a pending card and keeps the page. Touching the page pauses the agent; the page is interactive only for the person. The layout was adjusted for the largest text size, with a scrolling approval card and Stop kept in place.
- **Read and navigate**: The app drives a persistent `WKWebsiteDataStore` named for the agent's sign-ins and marks `Library/WebKit` and `Library/Cookies` excluded from backups. Injected JavaScript returns the same snapshot shape as Android: title, URL, fenced text, numbered `data-cab-i` controls and frames. Links and forms stay on the allowed site list while the agent drives; a new site asks first unless auto mode is on.
- **Click, type and approvals**: `ControlJudge` asks the gateway's decision model the same six-choice question, caches by site, title, label and neighbouring text with digits ignored, and falls back to the same word list. Submit, buy, post, send, delete and unclear controls ask with Not now, Allow once and Always for this site; a changed element cancels and re-asks once. Reading, links and fields do not ask. Password, code and card fields are blanked in the snapshot and refused by `mayType`; the person signs in in the panel.
- **Tools and vectors**: The same four tools (`browser_open`, `browser_read`, `browser_click`, `browser_type`) with the same labels, descriptions and parameters as Android, checked by shared `browser-tools.json` in `BrowserToolsVectorsTest` and `BrowserToolTests`. `Caps.offers` hides them without a tool-capable model; a browser_open site card replaces the generic tool gate.
- **Tests and deliberate break**: `BrowserTests` uses invented local HTML from the stand-in for read, link click, a form that sends and asks first, declined send, password field left to the person, Stop during a turn and an approval, policy classification, text fencing and the jar's backup rules. Breaking `BrowserPolicy.classify` for send on purpose made `aFormThatSendsAsksFirstAndThenSends` fail on the expected card title and consequence; restored, it passed. `BrowserShotsUITests` passed for the panel and Stop and wrote 12 screenshots (panel reading, send approval, sign-in; light and dark; normal and largest) to the shared `ios-browser-shots` folder.
- **Checks and docs**: Android `make lint test` passed for both flavors (one failure in the new vector test fixed and rerun). On the Mac the touched suites passed, then full `CabooseTests` passed once (1432 tests in 156 suites). Updated [The agent's browser](../../usage/browser.md), [In-app browser lane](../../architecture/browser-lane.md#on-iphone), [iPhone design](../../design/iphone.md) and the debug flags.
