---
type: Log Entry
title: "Private tasks, read card and signed-in sites on iPhone"
description: "The iPhone browser now supports private tasks with a non-persistent store, the read card in chat for pages only read, and a Settings list of signed-in sites with sign out."
tags: [log, browser, privacy, ios, tools]
kind: Feature
status: stable
---

Finished the iPhone browser's remaining gaps from [backlog #4](../../design/browser-and-automation.md):

- **Private tasks**: `BrowserTask` uses a non-persistent `WKWebsiteDataStore` for `browser_open` with `private: true`, the Settings **Private tasks** switch and temporary chats. No saved sign-ins go along; the chat card says "No saved sign-ins. Nothing is kept after." and the panel idle line says "Nothing is kept when you close this." Finishing, stopping or closing the panel removes the view and clears its data. Private tasks do not keep their address or reuse a normal task.
- **Read card in chat**: `QuietRead` reads a page without the browser jar when `browser_open` only has to read, records `ReadPageCard` on the step, and falls back to the browser for a sign-in page, refusal, empty page, private saved-cookie risk or a second tool use. `ReadCards` shows title, host only, word count, up to three cleaned excerpt lines or a plain failure line, **Open in browser** (person driving, private when private, temporary or set in Settings; asks first for non-plain addresses) and **Copy link**. The card hides once `browser_read`, `browser_click` or `browser_type` uses the browser. Saved steps redact keys from the card.
- **Signed-in sites in Settings**: `BrowserStore.signedInSites()` lists hosts from `WKWebsiteDataStore.fetchDataRecords` cookies. Settings has a Browser section with **Private tasks**, **Sign out** per site and **Clear all sign-ins**.
- **Tests and deliberate break**: Added `BrowserPrivateAndReadCardTests` with local fixtures and invented cookies: a private task sees no saved cookie and leaves none in the private or persistent store, quiet read records the card and opens privately, read card states, buttons and redaction, and signing out of one host leaves the other. Breaking `ReadCardActions.openDecision` to always return `.direct` made the button test fail on the confirm cases; restored, all touched suites and `BrowserShotsUITests` passed. Screenshots of the private task card, read card and signed-in site list were taken in light and dark, normal and largest text.
- **Docs**: Updated [In-app browser lane](../../architecture/browser-lane.md), [The agent's browser](../../usage/browser.md), [Caboose on iPhone](../../design/iphone.md) and the debug flags for the new screenshot seeds.
