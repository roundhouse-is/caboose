---
type: Log Entry
title: "Your shopping on Android"
description: "The Android app builds phase 1 of shopping: Your shopping, order pages from mail, returns in Your turn, watches with robots and conditional requests, and the one deal notice a day."
tags: [log, shopping, orders, watches, android]
kind: Added
status: stable
---

The Android app builds the frozen [phase 1 of shopping](../../design/shopping.md#phase-1-build) in six slices. **Your shopping** starts from the new folder step and holds **Orders**, **Watching** and a deal today, with order pages read by an order-only request and kept in the database at version 23, after health's migration 21 to 22 that adds `folders.kind`. **Find them** reads the last 60 days of mail, carrier mails join by parcel number, and a chat line offers **Keep this order in Your shopping?** under an answer.

**Your turn** gains today's parcel, the last day to return and a deal row, and the order page shows the last day and **Keeping it**. Watches check a pasted page once a day with `Robots` rules, a cached robots file, conditional ETag and date requests and a structured-data price read by code, in the unique periodic work `shop-watch`. `Verdict` and `DealNotice` judge a real deal and send at most one notice a day, never at night, with a private lock-screen version. Skipped order steps before the latest reached one say "no mail about it", reached steps name their mail and time once, the deal card uses the chat chart with its price scale and source, and prices keep amount and currency together with a no-break space. The page is [Your shopping](../../usage/shopping.md).
