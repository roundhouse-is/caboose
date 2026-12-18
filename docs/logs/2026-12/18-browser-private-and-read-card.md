---
type: Log Entry
title: "Private browser tasks and read card in chat on Android"
description: "Android browser tasks now support an isolated empty cookie jar per task with full teardown, and read-only page fetches render a compact read card in chat."
tags: [log, browser, privacy, android, tools]
kind: Feature
status: stable
---

Built the Android browser lane's two remaining items from [In-app browser lane](../../architecture/browser-lane.md): private tasks with an empty jar and the read card in chat.

- **Design**: Updated [Browser and automation](../../design/browser-and-automation.md) sections 2.1 and 2.3 and added draft subsection 2.5 covering private task triggers, WebView profile isolation, teardown, fail-closed handling, and read card layout.
- **Private jar (`PrivateJar`, `BrowserTask`, `Browser`)**: Added `androidx.webkit:webkit` Multi-Profile support (`private-<taskId>`) when enabled via Settings > Browser **Private tasks** (`Settings.privateBrowser`), per-task `browser_open(..., private: true)`, or a temporary chat. Private tasks start with empty cookies and storage, skip saved-cookie checks in `QuietRead`, never write to the default profile, fail closed if Multi-Profile is unsupported, clear and delete their profile on finish/stop without keeping a last URL, and sweep leftover profiles on cold start and **Clear all sign-ins**.
- **Tool schema and approvals**: `browser_open` gained an optional boolean `private` parameter in `BrowserTools` (compile-time fixed schema, preserving invariant 1); ADR 0003 site and action approvals are unchanged.
- **Read card in chat (`ReadCards`, `ReadPageCard`)**: `QuietRead` and `WebPages` record `ToolStep.readPage` (sanitized in `KeepRules.saved`). When the full browser panel was not used, `ReadCards` shows up to 3 cards in chat with lamp (`READING`, `DONE`, `FAILED`, plus `PRIVATE`), title, host only, word count, up to 3 cleaned excerpt lines or a plain failure line, **Open in browser** (user-driven panel, private when private/temporary, confirm dialog for non-plain addresses), and **Copy link**, suppressing duplicate `PageButtons`.
- **Tests, shots, and docs**: Added `BrowserPrivateAndReadCardTest` (11 tests), broke `PrivateJar.backend.delete` in `BrowserTask.release()` on purpose to confirm 2 tests failed before restoring it, passed `make lint test` across both `play` and `full` flavors, and inspected all 8 light/dark normal/largest-text emulator screenshots (`seed_browser_private`). Updated [In-app browser lane](../../architecture/browser-lane.md), [Chat, approvals and attachments](../../usage/chat.md), [Temporary chat](../../usage/temporary-chat.md), and [Debug launch flags](../../reference/debug-flags.md).
