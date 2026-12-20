---
type: Log Entry
title: "One search and one home on both phones"
description: "Chats is the one home with Memory, Files and a single search that finds folders, chats, files and memory in the same five groups on Android and iPhone."
tags: [log, design, ux, search, navigation, android, ios]
kind: Update
status: stable
---

Slice 18 of [Five UX hot spots, redesigned](../../design/ux-redesigns.md) is built on both phones. All data in the tests and shots is invented.

## Changes

| Phone | What changed |
|---|---|
| Both | `Found.groups` in `data/LibraryLogic.kt` on Android and `Data/Found.swift` on iPhone makes the same five groups from one search: Folders, Chats, Files, Memory, Similar. Each group shows three rows and its count, with **Show all**. `search-groups.json` holds the shared cases |
| Android | Chats is the root of the Chats tab, with the one search box, **Memory** and **Files** rows, the folders and the chats. Memory and Files are pushed pages (`MemoryPage.kt`, `FilesPage.kt`), with no search and no switch. The Library tab is gone. The bottom bar is Chats, Live and Timetable |
| Android | The Memory page keeps the phone's backup card at its foot. The single search field reads "Search chats, files, memory" and "Search" at the largest text, and "Search chats, folders, files and memory" to a screen reader |
| iPhone | The search uses the shared five groups, with Chats as one group newest first and **Show all**. A matching line stands above the unseen line in a result row |

## Checks

- Shared cases read by `LibraryLogicTest` on Android and `SearchTests` on iPhone.
- Android: `SearchUiTest`, `ChatsUiTest`, `Slice18ShotsTest`, then `make lint test`.
- iPhone: `SearchTests`, `Slice18ShotsUITests`, then the full `CabooseTests` suite.
- Screenshots are in `ux-shell-shots/slice18/`, light and dark, normal and largest text, on both phones.
