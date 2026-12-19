---
type: Log Entry
title: "More ways in for orders"
description: "Shopping round 1a.3 on Android: the order card in chat, receipts as order pages, the folder tool's order add and two-year lookback."
tags: [log, shopping, orders, folders, android]
kind: Added
status: stable
---

The Android shopping app builds slice 1a.3 of the [remaining shopping build](../../design/shopping.md#slice-1a3-more-ways-in-for-orders). Under an answer about an order mail, the app draws an order card from the order reading and the chat's mails: shop, first item, step with the shop's words, parcel number with copy and **Track the parcel** when a safe link exists, plus **Open the order** when it is kept. **Add** on Your shopping offers **A receipt**: a photo or PDF goes in as a paper, `ReceiptRead` checks the shop, day, items, total and method against the paper's words and makes a receipt-only order page with step **Received**, source "Your receipt", no delivery parts and **Undo**. The `folder` tool's `add` routes mails into Your shopping or into order pages when they read as orders, with a receipt and Undo. **All orders** gains **Look further back** after the 60-day find: 730 days and at most 600 mails read, same start card. The shared `shopping.json` gains `receipts`; the `chat_card` and `receipt` debug seeds show the new screens. The page is [Your shopping](../../usage/shopping.md).
