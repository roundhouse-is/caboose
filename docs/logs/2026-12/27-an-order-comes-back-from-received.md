---
type: Log Entry
title: "An order comes back from Received"
description: "An order marked received by mistake goes back on its way with one tap, and only a number that looks like a parcel number counts as one."
tags: [log, shopping, tracking, android, ios]
kind: Fix
status: stable
---

| Repaired | What it was |
|---|---|
| [Not here yet](../../usage/shopping.md#orders) | A received order had no way back. It stands under **Received** now, and **I have it** has **Undo** everywhere |
| **Picked up** on one of several parcels | It marked the whole order received, and the page said that the person had tapped **I have it** |
| The same article bought again | The mails of the new order joined the one that was received already. A mail after that day with an order number of its own makes a new order now |
| [Parcel numbers](../../usage/shopping.md#tracking) | "12 x candle, white" was kept as a parcel number and hid **Add tracking**. A number counts by its shape and its place in the mail now. Orders of earlier versions get right without a new reading |
| Order numbers | A code out of a link was shown as the order number. It still joins the mails, and is not shown |
