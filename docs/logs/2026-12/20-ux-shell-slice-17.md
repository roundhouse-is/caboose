---
type: Log Entry
title: "Settings with Tools folded in, on both phones"
description: "One Settings with eight rows and More on Android and iPhone, with Connections and What Caboose may do as pages and no gear outside Chats."
tags: [log, design, ux, settings, android, ios]
kind: Update
status: stable
---

Slice 17 of [Five UX hot spots, redesigned](../../design/ux-redesigns.md) is built on both phones. All data in the tests and shots is invented.

## Changes

| Phone | What changed |
|---|---|
| Both | `SettingsRows` in `ui/SettingsRows.kt` on Android and `App/SettingsRows.swift` on iPhone makes the same eight rows and the same **More** list from caps and state. `settings-rows.json` holds the shared cases |
| Android | Settings has the eight rows, each opening its page. **More settings** holds the rare rows, with an amber count when one needs the person. **Connections** and **What Caboose may do** are pages; Tools leaves the tab bar and its gear. The only gear is on Chats. Routes `settings/connections`, `settings/may-do` and `settings/more` exist, and `tools` redirects to `settings/connections` |
| Android | A health folder puts **Lock** between **What Caboose may do** and **Your instructions**; without one it is in **More**. The plus sheet's **Connections** opens Settings at Connections |
| iPhone | Settings is a list of the eight rows that push pages in the sheet's stack. Server and Models share **Server**; Listening and Voice share **Voice**; Tools gained Auto mode at the top and lost Skills, which moved to **More**. **More settings** holds Skills, Suggestions, Browser, Lock and About |

## Checks

- Shared cases read by `SettingsRowsTest` on Android and `SettingsRowsTests` on iPhone.
- Android: `SettingsUiTest`, `Slice17ShotsTest`, `LargeTextUiTest.settingsHasEightRowsAndMore`, then `make lint test`.
- iPhone: `SettingsRowsTests`, `Slice17ShotsUITests`, then the full `CabooseTests` suite.
- Screenshots are in `ux-shell-shots/slice17/`, light and dark, normal and largest text, on both phones.
