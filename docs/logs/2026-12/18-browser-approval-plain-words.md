---
type: Log Entry
title: "Plain words on browser approval cards"
description: "Both apps now explain browser approvals in plain words naming the site and quoting non-secret form values, verified with shared vectors, deliberate breaks, unit and UI tests, and screenshots."
tags: [log, browser, android, ios, safety]
kind: Fix
status: stable
---

Replaced raw `"Button: ... / Form: ..."` text on the browser approval card in both apps (backlog #25):

- **Plain wording and shared vectors**: Added `ApprovalWords` (`ApprovalWords.kt` and `ApprovalWords.swift`) backed by shared test vectors in `browser-approvals.json`. Form actions ask `"Send this on <site>?"`, `"Buy this on <site>?"`, `"Post this on <site>?"`, `"Delete this on <site>?"`, or `"Change this on <site>?"` and quote non-secret field values (for example `The note: "Table for two at 19:00"`) or non-secret checkout summaries (`1 x Day pass, Line 4 · Total 9.50 EUR`). Plain buttons outside forms ask `"Press \"<button>\" on <site>?"`.
- **Secret redaction and re-check**: `PageJs` extracts form field metadata for buttons inside forms, skipping `password`, one-time code, and payment card values before returning values to Kotlin or Swift, with a second check in `Snapshots` and `ApprovalWords`. A change to form field values while the card is open cancels and re-asks.
- **Large text legibility**: `BrowserPanel.kt` now gives the approval card full available height at large font scales with a scrolling body and pinned choices and Stop button, matching `BrowserPanel.swift`.
- **Checks and screenshots**: Deliberately broke `ApprovalWords.isSecret` on both platforms and confirmed `ApprovalWordsTest` and `ApprovalWordsTests` failed, then restored. Passed Android `make lint test` for both `play` and `full` flavors, Mac touched suites (`ApprovalWordsTests`, `BrowserTests`: 15 tests in 2 suites), `BrowserShotsUITests` (6 tests), and full `CabooseTests` (1437 tests in 157 suites). Captured and inspected 16 screenshots across send and buy, light and dark, normal and largest text on both apps.
