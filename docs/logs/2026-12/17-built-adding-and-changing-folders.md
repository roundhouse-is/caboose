---
type: Log Entry
title: "Built adding to and changing folders"
description: "Implemented folder tool add/change/remove/undo, receipts with cross-offers, trip day details, Add sheet, edit form, trip expenses and claim export on Android and iPhone."
tags: [log, folder, trips, android, ios]
kind: Feature
status: stable
---

Implemented [Add to and change a folder](../../design/dossiers.md#add-to-and-change-it) on Android and iPhone. The `folder` tool gains `add` (mail by search id, paper), `change` (reading values from the person's message only) and `remove` alongside `read`, `note`, `start` and `undo`, running without an approval prompt and showing a receipt with **Undo** and cross-offers (**Add to calendar**, **Also add to ...**). Fixed tool descriptions keep "add to this trip/folder" routed to `folder` while a folder chat appends its tail line outside the prompt prefix. Folder and trip pages gain trip day addresses, **Map** and source links, a unified **Add** sheet (mail, photo/file, event, place, expense, note), an edit form (**What is right?**) on every entry, receipt mail offers (**Add both**, **Pick**, **Not these**), two-reading agreement vs **Compare** for photo amounts, per-currency and per-day totals, and **Share for an expense claim** as PDF with receipts and CSV. Covered by shared cases in `folders.json["edit"]` and UI tests on both platforms.
