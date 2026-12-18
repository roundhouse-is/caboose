---
type: Log Entry
title: "Plain tool labels in iPhone browser steps"
description: "iPhone browser step lines now show the plain labels from the shared browser-tools contract instead of raw tool names, with a shared plain field and tests that reject dotted or snake_case step labels."
tags: [log, browser, ios, tools]
kind: Fix
status: stable
---

Fixed the iPhone chat step lines for browser tools:

- **Shared plain labels**: Added the display label to each tool in `browser-tools.json` (`Open a page`, `Read the open page`, `Click on the page`, `Type on the page`). Android checks the contract against `ToolNames.plain`, and the iPhone uses the same labels on its tools and steps.
- **Legacy keys**: `Tools.named` resolves dotted contract keys such as `browser.open` to the same tool, so older step keys still show plain words.
- **Tests**: `BrowserToolTests` checks every browser tool's step line shows its contract label and never its name, and checks that no step line or heading in the app's tools shows a dotted or snake_case tool name. `BrowserShotsUITests` checks the read card's step line says `Open a page` and not `browser.open`. Retook the read card screenshots in light and dark, normal and largest text. Android `make lint test`, the Mac touched suites, `BrowserShotsUITests` and full `CabooseTests` passed.
