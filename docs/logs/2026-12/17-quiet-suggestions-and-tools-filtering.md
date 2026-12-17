---
type: Log Entry
title: "Built the quiet suggestion ledger and fixed Tools capability filtering"
description: "Filtered Tools / What Caboose may do by server and phone capabilities on both apps, implemented the shared suggestion ledger and Settings switch against offers.json, and migrated Connections chat offers onto it."
tags: [log, android, ios, suggestions, connections, capabilities]
kind: Feature
status: stable
---

Implemented the quiet suggestion ledger from [First run and quiet suggestions](../../design/onboarding.md#one-quiet-suggestion) and fixed capability filtering on the Tools screens across Android and iPhone:

- **Tools capability filtering (Invariant 2)**: Android (`Tools.kt`, `ToolsPane.kt`) and iPhone (`Tools.swift`, `ToolsView.swift`, `Models.swift`) now filter built-in Tools rows and the Android permissions audit pane through `Caps.offers`, hiding **Draw an image** (`image_generate`), **Make an audio clip** (`clip_make`), and **Read out a page or file** (`read_out`) when the server or phone cannot run them, while hiding nothing before the model list loads.
- **Suggestion ledger and Settings switch**: Added `SuggestionLedger` and `SuggestionRules` (`Suggestions.kt`, `Suggestions.swift`) backed by shared vectors in `offers.json` (once per kind, **No thanks** forever, 1 a day and 2 a week dropping to 1 a week after two **No thanks** in a row, suppressed during busy states or typing, and off outside idle chat after the first answer), persisted in settings and backups alongside a single **Suggestions** switch in Settings (on by default).
- **Connections chat offers migrated**: Moved missing search and mail chat offers (`ConnOffers`, `Chat`, `Thread`, `ConnOfferCard`, `Agent`, `ChatModel`) onto the shared ledger with **No thanks** first, keeping the plain refused-search fault line visible without a button when suppressed, and updated [Connections](../../design/connections.md) and `connections.json` to match.
