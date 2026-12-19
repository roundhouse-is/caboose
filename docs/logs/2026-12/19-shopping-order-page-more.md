---
type: Log Entry
title: "More on an order page"
description: "Shopping round 1a.1 on Android: model sentences from entries, the invoice part, Add to calendar and Keep track of this."
tags: [log, shopping, orders, android]
kind: Added
status: stable
---

The Android shopping app builds slice 1a.1 of the [remaining shopping build](../../design/shopping.md#slice-1a1-more-on-an-order-page). Room moves to version 25 with `MIGRATION_SHOP_1A`, adding `trackId`, `missingAt` and `lateAt` to `shop_pages` with defaults so existing rows and locked backups still read. An order page now asks the folder engine for its two sentences from the entries, with `OrderWords.of` as the fallback when no server answers or nothing written holds. `OrderRead` keeps an invoice link only on the shop's own domain and an `act` only from a checked carrier. The page shows an attached invoice PDF or the invoice link, **Add to calendar** when the phone can write a calendar and a day is known, and **Keep track of this** in its menu makes a Library folder of the order's mails and papers with a line back to it. The shared `shopping.json` gains `orderReads2`; the `order_more` debug seed shows the order page with model sentences, an invoice, **Add to calendar** and its own folder. The page is [Your shopping](../../usage/shopping.md).
