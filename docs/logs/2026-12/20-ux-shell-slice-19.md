---
type: Log Entry
title: "Many folders on Chats, both phones"
description: "Chats shows at most three open folders that need the person first, then All folders leads to a page grouped Needs you, Open and Closed. Status lines name a passed day and shorten at the largest text. Android answer dots start from seenFloor."
tags: [log, design, ux, folders, android, ios]
kind: Update
status: stable
---

Slice 19 of [Five UX hot spots, redesigned](../../design/ux-redesigns.md) is built on both phones. All data in the tests and shots is invented.

## Changes

| Phone | What changed |
|---|---|
| Both | `FolderShelfRules` in `folders/FolderShelfRules.kt` on Android and `Folders/FolderShelfRules.swift` on iPhone orders folders by what needs the person: your turn passed, your turn with a day, your turn with no day, their turn passed, new mails, stopped read. `FolderWords.stands` takes today and short, says "was due" for a passed day and shortens the day at the largest text. `folder-shelf.json` holds the shared cases |
| Android | Chats shows 3 open folders (2 at the largest text, or one extra when only one would be left), then **All folders** with the count and amber "more need you" when any are hidden. `FoldersPage` groups Needs you, Open and Closed. The back stack route `folders` and `Place.Folders` open it |
| iPhone | `FolderShelf` takes the rule's rows, puts **New folder** beside **Folders** and omits folders already shown in Your turn above from Chats and from the hidden-needed count. `FoldersPage` is pushed over Chats from **All folders** |
| Android | The answer dot follows the iPhone rule: a chat has no seen record below `seenFloor`, which is set on the first run of this version and after a restore. Only answers after the floor count as new |

## Checks

- Shared cases read by `FolderShelfRulesTest` on Android and `FolderTests.folderShelfFollowsTheSharedCases` on iPhone. `LibraryLogicTest` covers the floor.
- Android: `FolderManyUiTest.thirtyFoldersLeaveTheChatsOnTheFirstScreen` and `allFoldersOpensThePageInItsOrder`, `Slice19ShotsTest`, then `make lint test`.
- iPhone: `FolderTests`, `Slice19ShotsUITests`, then the full `CabooseTests` suite.
- Screenshots are in `ux-shell-shots/slice19/`, light and dark, normal and largest text, on both phones.
