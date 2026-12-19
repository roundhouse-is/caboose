---
type: Log Entry
title: "Your shopping round 1a on iPhone"
description: "Built the three round 1a slices on iPhone: more on an order page, parcel rows that need the person, and more ways in for orders."
tags: [log, ios, shopping, orders]
kind: Feature
status: stable
---

Built round 1a of [Help with shopping](../../design/shopping.md#round-1a-orders-the-rest) on the iPhone side against the shared vectors in `shopping.json` and `actions.json`.

Slice 1a.1 adds model-written sentences on order pages with the app fallback when nothing holds or no server answers, invoice papers and shop-domain invoice links, **Add to calendar** beside **Expected**, and **Keep track of this** as a Library folder linked by `trackId` and shown on top with **Open the folder**. Slice 1a.2 adds `order_late`, `order_missing` and `carrier_asks` rows with code-written mail drafts, **Copy the mail** when there is no mail app, the late line under the step, **It did not come** on the order page and customs from a checked carrier. Slice 1a.3 adds the order card in a chat, **A receipt** with `ReceiptRead` and receipt order pages with no delivery parts, the `folder` tool adding order mails to Your shopping with Undo, and **Look further back** searching two years. New debug seeds `order_more`, `late`, `chat_card` and `receipt` are in `docs/reference/debug-flags.md`, with screenshots in light and dark, normal and largest text.
