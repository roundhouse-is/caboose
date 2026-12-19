---
type: Log Entry
title: "When a parcel needs the person"
description: "Shopping round 1a.2 on Android: late and missing order rows, customs and carrier requests, and the draft mail written by code."
tags: [log, shopping, orders, timetable, android]
kind: Added
status: stable
---

The Android shopping app builds slice 1a.2 of the [remaining shopping build](../../design/shopping.md#slice-1a2-when-a-parcel-needs-the-person). `OrderLate.of` decides the day after the last expected day when no later mail moved the step and `lateAt` is not set; the order page shows "Voltwerk expected it by Wed 23 Dec. No mail since." and **It did not come** sets `missingAt` and adds the line to the timeline. Your turn gains `order_late`, `order_missing` and `carrier_asks`, with shared `shopTurnCases`, `shopTurnButtons` and `shopTurnLocked` in `actions.json`. A checked carrier mail that asks customs for a kept parcel number becomes an `act` entry and a carrier request row; every other asking mail stays **New. Check it**. `OrderMailDraft.of` writes the late or missing mail by code, opens the person's mail app on the draft or copies it when no mail app is installed, and sends nothing; opening it on a late order sets `lateAt`. The shared `shopping.json` gains `mailDrafts` and `lates`, and the `late` debug seed shows the three rows. A Compose test checks the seeded late order at the largest text size. The page is [Your shopping](../../usage/shopping.md).
