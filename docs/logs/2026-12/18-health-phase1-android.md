---
type: Log Entry
title: "Health folder phase 1 on Android"
description: "Android builds the first health folder: Your health started by a tap, medicines with the repeat order and Your turn, diagnoses and medicines read from papers, Explain this report in a chat, and the folder lock."
tags: [log, folder, health, android]
kind: Update
status: stable
---

The first phase of the [health folder](../../design/health-folder.md#phase-1-build) is built on Android. New folder, step 1 has **Your health**, with a start card that names the chat server; **Start** makes a kept folder of kind `health` with no mail search and no **How far back**. The page has no sentences on top and shows **Your turn**, **Check these**, **Medicines** and **Diagnoses** above the ordinary parts; filing in a drive is not offered.

Medicines keep the days and pack, count the day they run out and the order day in `HealthOrders`, add two 09:00 reminders through `Nudge.Kind.Medicine`, add **Order Ramipril** to Your turn, and give **Order now** with the lines to copy, **Call the practice** and **I ordered**, then **Collected**. A paper added to the folder is read once more with the fixed instructions in `HealthRead`, and `HealthCheck` keeps only what stands on the page; waiting entries stay under **Check these** until **Keep** or **Not right**, and diagnoses group by code with their certainty, chronic mark and linked medicines.

**Explain this report** opens a chat with the paper attached, its title in the fixed form and the guide at the tail of the first message only, before the language line; a fixed card of whom to call stands under the newest answer, and a chat on a locked folder's paper is locked with it. A locked health folder asks for the phone's own screen lock on open and after five minutes away, shows nothing before unlock, and Library reads **Your health, locked**. Room migration 21 to 22 adds `folders.kind`; the database is version 22. The shared cases are in `health.json`, read by `HealthVectorsTest`, with `MigrationTest`, `HealthBackupTest`, `ExplainTailTest`, `FolderLockTest` and `HealthUiTest`.
