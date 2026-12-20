---
type: Log Entry
title: "Your shopping round 2, gifts, on both phones"
description: "Gift lists and occasions, the once-only gifts offer, birthday and Christmas steps in Your turn, gift ideas in a chat, and the shared gift vectors."
tags: [log, android, ios, shopping, gifts]
kind: Feature
status: stable
---

Built round 2, Gifts, of [Help with shopping](../../design/shopping.md#round-2-gifts) on both phones against shared `shopping.json` sections `giftDays` and `giftOffer`, gift cases in `offers.json` and the `gift` cases in `actions.json`.

The `gifts` suggestion kind shows once under an answer that named a birthday or Christmas from a calendar read, or after a gift-idea question, judged only by the decision model. **Turn it on** opens the calendar sheet, **Done** keeps the chosen calendars, and Settings under **Your shopping** has the reminders switch and calendar choice. Each yearly all-day event in the chosen calendars makes a **gift** row in Your turn 14 days ahead, with **Gift ideas**, **Done** and **No gift this year**; Christmas reads **Christmas gifts** from 1 December. The `shop` tool gains `ideas`, drawing a card with model price ranges labelled from a web search, **Open** and **Keep**; **Keep** adds an idea to an occasion's list with Undo. **Gift lists** shows blocks newest day first, with **Watch its price**, **Bought it**, **Given**, **Take it out** and **Add an idea** by hand. Android adds `MIGRATION_SHOP_GIFTS` at the next free Room step, the locked backup carries gift rows, and both phones add the four gift debug seeds, plus `gift_calendars` and `gift_settings` for the calendar sheet and Settings.
