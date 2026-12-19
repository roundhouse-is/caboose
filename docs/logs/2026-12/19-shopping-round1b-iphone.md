---
type: Log Entry
title: "Your shopping round 1b on iPhone"
description: "Built round 1b on the iPhone side against the shared vectors: watches from the share sheet, a chat, a name and several shops, model page reads, price per piece, alert mails and listing checks."
tags: [log, ios, shopping, watches]
kind: Feature
status: stable
---

Built round 1b of [Help with shopping](../../design/shopping.md#round-1b-watches-the-rest) on the iPhone side, with the round 1b design review rows.

The iPhone store adds the round's fields on `ShopWatch` and `ShopPrice`, with `ShopPrice` decoding older price data through `decodeIfPresent`, and appends `ShopAlert` at the end of the store schema. The share sheet offers **Watch its price** and **Check this listing**; the `shop` tool draws its draft and listing cards under answers; product names search the web and match shops with the decision model; watches are grouped by product with **Add a shop**; the deal card shows the stated 30-day low with its dashed chart line and an alert question names the product on Watching; alert mails are matched by link, remembered sender and title, or the decision model; and **Check this listing** reads a shared listing with a separate request without tools and checks it in code. The six debug seeds open their screens, and the usage page and debug flags are updated.
