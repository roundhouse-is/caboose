---
type: Log Entry
title: "Your shopping round 1b on Android"
description: "Built the round 1b slices on Android: watches from the share sheet, a chat, a name and several shops, model page reads, price per piece, alert mails and listing checks."
tags: [log, android, shopping, watches]
kind: Feature
status: stable
---

Built round 1b of [Help with shopping](../../design/shopping.md#round-1b-watches-the-rest) on Android against the shared vectors in `shopping.json` and `actions.json`, with the review rows for round 1b.

Slice 1b.1 adds the share row, the `shop` tool with its draft card, product name search with decision-model matching across shops, ticked multi-shop drafts, grouped watches and **Add a shop**, the closed-list check, and the `watch_still` row in **To look at**. Slice 1b.2 adds `PageRead` as a separate request without tools, model-read prices, the shop's stated 30-day lowest and its dashed chart line. Slice 1b.3 adds **Watch its price** on order items with the optional pack field, the `piece` verdict and alert mails matched by link, remembered sender and title, or the decision model. Slice 1b.4 adds **Check this listing** with `ListingRead` and `ListingCheck`. Room step 26 to 27 carries the round's tables and columns, the locked backup holds the alert rows, and the six debug seeds open their screens.
