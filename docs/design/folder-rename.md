---
type: Design
title: Rename a folder
description: How a person gives a folder their own name - from the folder's menu and a long press in the list, one field with a limit of 60 signs, a name that later mail never changes, a way back to the app's own name, undo, every place the name shows and the screen reader action, on Android and iPhone.
status: stable
tags: [design, folder, rename, accessibility, android, ios]
---

# Rename a folder

**Verdict.** One new action, **Rename**, in the folder's menu and on a long press of its row. It opens a small sheet with one field. The name the person types is stored apart from the app's own name, so no later mail, paper or chat can overwrite it, and **Use Caboose's name** puts the app's name back. Nothing else is added: no setting, no second lever. It is a [folder](dossiers.md) matter, see also [folders with many mails](folder-many.md).

## What is wrong today

A folder is named once, by the model, from the mail or chat that started it ("Employment contract"). The person cannot change it when it is wrong, too long or not how they think of it. `Folder.name` (Android, `folders/Folder.kt`) and `Folder.name` (iPhone, `Folders/Folder.swift`) are set when the folder is made, in `FolderWork`, and a name is also what `FolderFit.twin` falls back on and what `FolderAsk.pick` matches.

## Where it lives

| Place | Gesture | Result |
|---|---|---|
| Folder page, menu | **Rename** (first item, above **Close**) | The sheet |
| Library, folder row | Long press | The row's menu, with **Rename** first. The menu is the one that the row's own button opens |
| Library, folder row, screen reader | Action **Rename** in the actions list | The sheet |
| Folder page, title | Nothing. A tap on a title that looks like text is not a promise of editing | - |

On iPhone the long press is a `contextMenu` on the row, on Android a `combinedClickable` long click that opens the same dropdown as the row's menu button. A closed folder can be renamed too. A folder that is only an offer on a card in a chat cannot: it has no page yet.

## The sheet

| Part | Detail |
|---|---|
| Form | Android: a modal bottom sheet. iPhone: a sheet with a medium detent that grows at the largest text. Never a pop-up dialog with a cramped field |
| Title | **Rename folder** |
| Field | Label **Folder name**, filled with the name now shown, all selected. Keyboard: sentence case, **Done** saves. The field wraps to as many lines as it needs and is never cut |
| Counter | "23 of 60", shown from 45 signs on, not before |
| Buttons | **Save** (fills with the accent, 48 dp or more) and **Cancel**. At the largest text they stand one under the other, full width |
| Below, only when a name was given | **Use Caboose's name** and the name itself: "Employment contract", as a plain secondary text button in the normal text colour, with a screen reader label |
| Focus | The field has focus and the keyboard is up when the sheet opens. The sheet scrolls above the keyboard |

### Limits and checks

| Rule | Detail | Words when it fails |
|---|---|---|
| Length | 60 signs after trimming, the same as the name the model may give (`FolderTool`) | Typing stops at 60, the counter says "60 of 60" |
| Not empty | Spaces only, or nothing | **Save** is off. The field says: "Give the folder a name." |
| Spaces | Trimmed at both ends, runs of spaces and line breaks become one space | Nothing shown |
| Control signs | Taken out | Nothing shown |
| Same as now | **Save** is off and the sheet closes on **Cancel** only | - |
| Another folder has it | Compared without case and accents, against the shown names of all folders, open or closed. A name must tell folders apart because `FolderAsk.pick` takes a whole name | "Another folder is called this. Pick a different name." |
| Letters | Any language, emoji allowed | - |

Errors show under the field in text, never by colour alone, and a screen reader reads them when they appear.

## Keeping a name the person gave

The app's name and the person's name are two fields, so no rule has to remember to skip a rename.

| | Android | iPhone |
|---|---|---|
| Stored as | New column `given` on `folders`, text, default empty, a Room migration | New property `given` on `Folder`, default empty |
| Shown name | `given` if it is not blank, else `name` | The same |
| The app's name | `name`, written when the folder is made and by nothing after that | The same |
| In a backup | `Folder` is serialised whole in `FolderCopy`, so `given` goes with it. An older backup has no `given` and reads as empty | `FolderCopy` carries it the same way |
| In sync between the apps | Not applicable: no server holds folders | - |

Rules for the naming step:

| Rule | Why |
|---|---|
| `FolderWork` and the offer card write `name` only, and only at the start. They never read `given` to decide and never write it | A correction by the person sticks structurally, not by a check |
| Where a name is shown, sent to a model, matched or searched, the shown name is used (`Folder.shown`) | One place decides |
| `FolderFit.twin` matches folders by number first. Where the name decides, it tries both the given and the app's name | A new mail for a renamed matter still lands in it |
| A re-read of the matter, a merge, or a new model run changes `name` at most. The person's name stays | Corrections stick and are never overwritten by later mail |
| `FolderAsk.pick` takes the shown name, the app's name and the id | The model may know either, and the person may say either |

The model never gets a list of folder names in the prompt prefix, so the [byte-stable prefix](../architecture/context-engine.md) is not touched. The shown name is in tool results and at the tail of a turn, as before.

## Going back, and undo

| Action | What happens | Undo |
|---|---|---|
| **Save** a new name | `given` is set. A bar at the bottom: "Renamed to Laptop repair." with **Undo** | **Undo** restores what `given` was, empty or the earlier name. It stays for 8 s, longer with a screen reader, as in the other [undo bars](folder-many.md#menus-of-the-rows) |
| **Use Caboose's name** | `given` is emptied. The bar says: "Back to Caboose's name: Employment contract." | **Undo** puts the person's name back |
| **Save** with the field equal to the app's name | Counts as going back: `given` is emptied, so the name follows nothing | The same |

No history of names is kept. The model's name is never lost, since `name` is not touched.

## Where the name shows

| Place | Shown name | Notes |
|---|---|---|
| Library list | Yes, at once | Sort order stays by newest news, not by name |
| Page header and the bar of a paper or mail | Yes | Wraps at the largest text. The title never cuts to "Employment co..." without the full name being read |
| Search | The shown name and the app's name are both searched. The row shows the shown one | So an old word still finds it |
| Timetable and trip | Yes, read from the folder when drawn | Nothing is stored in a timetable entry |
| Reminders and calendar entries | The name at the time they are made | Posted reminders and events already in the calendar are not rewritten. Those yet to come are built from the shown name when they are made |
| Notifications | New ones use the shown name. The public version has no name, as before | One already on the lock screen stays as it was |
| Chats | A folder chip or card in a chat looks the folder up by id, so it shows the new name. Words in old messages stay as written. The model uses the shown name from the next turn | No text of the past is rewritten |
| Share, export, backup | The shown name is the file name. The backup holds both | - |
| Screen reader | The shown name everywhere | - |

## Screen reader

| Where | What it hears |
|---|---|
| Row in Library | The row reads as one: name, where it stands, count. Actions: **Rename**, **More** |
| Page menu | "Rename folder Employment contract" |
| Sheet | "Rename folder, edit box, Folder name, Employment contract". Errors are announced with `liveRegion` (Android) and `UIAccessibility.post(.announcement)` (iPhone) |
| After saving | The bar is announced: "Renamed to Laptop repair. Undo" and **Undo** is an action of the bar |
| Switch Access, Voice Control | Every button has a visible name equal to its spoken one |

## Legibility

| Rule | How |
|---|---|
| Sheet | Solid surface of the theme, never see-through. Contrast as the other sheets, measured by `ContrastTest` and `ThemeTests` |
| Largest text | The field and the buttons wrap and stack, the sheet scrolls, nothing is cut. The mock shows it at 200 % |
| Touch | 48 dp or more |
| Error | Text plus a sign, not colour only |

## Decision

| | Option | Verdict |
|---|---|---|
| A | Overwrite `name`, and have the naming step skip folders marked as renamed | No. One missed path overwrites a correction |
| B | Keep `given` apart, shown name picks it first (this page) | Yes |
| C | Let the person edit the title in place on the page | No. Not found without trying, and clumsy with large text |

The owner accepted this design on 17 December 2026. It is built in both apps. Nothing is left open that needs a choice by the owner.

## Test list

| Test | Both apps |
|---|---|
| A renamed folder gets a new mail and a re-read: `given` is unchanged | Yes |
| **Use Caboose's name** shows `name`, and undo restores `given` | Yes |
| Names of 0, 1, 60, 61 signs, spaces only, a duplicate with other case | Yes |
| A backup made before the change restores with an empty `given` | Yes |
| The chat request body before and after a rename is byte for byte the same up to the tail of the newest message | Yes |
| The sheet at the largest text, light and dark, shows no cut text | Screenshots |

Mock: `design/mocks/folder-rename.html`.
