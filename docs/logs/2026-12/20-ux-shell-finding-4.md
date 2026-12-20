---
type: Log Entry
title: "Android keeps the words, not the bars, at the largest text"
description: "The Android tab bar stays only on Chats, Live and Timetable; the Chats title is one line; at the largest text New chat and Settings move into the overflow menu."
tags: [log, android, accessibility, layout]
kind: Fix
status: stable
---

Finding 4 on Android: at the largest text the fixed bars took half the screen. All data in the tests and shots is invented.

## Changes

| Part | What changed |
|---|---|
| Tab bar | `Chrome.tabsVisible` shows the bar only on the three top-level tabs. Inside a chat and on pushed pages it is hidden, as on iPhone |
| Title | The top bar title stays on one line at every text size |
| Overflow | At large text the Chats bar puts New chat and Settings into its More menu. The chat bar already puts New chat there, and no chat bar has a gear after slice 17 |

## Checks

- `ChromeTest` covers the three top-level tabs and the hidden bar on every pushed route.
- Android: `LargeTextUiTest`, `AuditShotsTest`, then `make lint test`.
- Screenshots are in `ux-shell-shots/finding-4/`, light and dark, normal and largest text.
