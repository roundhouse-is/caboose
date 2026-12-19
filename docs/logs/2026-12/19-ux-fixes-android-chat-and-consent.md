---
type: Log Entry
title: "Android chat and consent fixes from the 19 December review"
description: "Tool calls are checked before asking, approval buttons stay in view, the largest text sheds chrome, the status bar follows the look, the reply sheet is the one ask, and the composer is tidier."
tags: [log, android, chat, consent, accessibility]
kind: Fix
status: stable
---

The Android app takes findings 1, 3, 4, 5, 6, 13, 25 and 26 from the UX review of 19 December 2026. All data in the tests and shots is invented.

## Changes

| Finding | What changed |
|---|---|
| 1 | `ToolArgs` checks required values and types before the approval card; `timer_set` and `alarm_set` also check their ranges. A call that cannot run is marked failed and its error goes back to the model, with no gate and no ask |
| 3 | At the largest text the approval card scrolls its body inside a capped area, so its buttons stay in view above the composer |
| 4 | `Chrome.tabsVisible` hides the bottom bar inside a chat and on pushed pages at the largest text. `ScreenBar` keeps titles to one line, and the chat bar moves New chat, Talk in this chat and Settings into its menu at that size |
| 5 | `appDark` gives the app's own light or dark look, and `CabooseTheme` sets the status and navigation bar icons from it instead of the phone setting |
| 6 | The reply sheet shows From and To, its button reads Send it, and sending from it goes straight through `email.send`; Always for this tool stays on the sheet, and no second Send this email? card appears |
| 13 | The + sheet holds only things to add. Auto mode and Read answers aloud move into the chat menu, and Auto on still stands above the composer while on |
| 25 | The composer hint is Message on every screen and at every text size |
| 26 | A new chat stacks the offline line above the Your turn chip in its scrolling content, so it does not cover the chip |

## Checks

- Android unit tests: `ToolArgsTest`, `ThemeTest` and `ChromeTest` passed, together with the full `make lint test` run.
- Android instrumentation on a headless emulator: `TurnLoopTest`, `LargeTextUiTest`, `FolderReplyUiTest` and `AuditShotsTest` (light and dark, normal and largest text).
- Screenshots before and after are in `ux-and-a-shots/`, light and dark, normal and largest text.
