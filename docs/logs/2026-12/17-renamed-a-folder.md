---
type: Log Entry
title: "Renamed a folder"
description: "Built folder rename on Android and iPhone with a given name kept apart from the app's name, shared validation, undo, backups, migration and tests."
tags: [log, folder, android, ios]
kind: Feature
status: stable
---

Implemented [rename a folder](../../design/folder-rename.md) on Android and iPhone. **Rename** is in the folder menu and on a long press, with one sheet, a 60-sign limit, duplicate and empty checks, **Save**, **Cancel**, **Use Caboose's name** and **Undo**. The person's name is stored in `given` beside the app's `name` and shown everywhere; later mail never overwrites it. Android database version 21 adds the `given` column, and the iPhone model gains the property, both in backups. Updated [Folders usage](../../usage/folders.md) and [architecture](../../architecture/folders.md), recorded the owner's acceptance in the design, and covered the rules, sheet and migration with tests on both apps.
