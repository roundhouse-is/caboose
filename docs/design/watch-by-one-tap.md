---
type: Design
title: Watch by one tap
description: How a watch starts with one tap or one line of words, how Caboose picks the items and shops, what a price is compared with, when a notice comes, how new shops are found, and what a day of checks costs.
status: stable
tags: [design, shopping, watches, gifts, notifications]
---

# Watch by one tap

Code: `shop/WatchRules.kt`, `shop/PriceWatches.kt` and `shop/WatchPageUi.kt` on Android, `Shop/WatchRules.swift`, `Shop/PriceWatches.swift` and `Shop/WatchPageView.swift` on iPhone. Both run the cases of `price-watch.json`, `shop-finds.json` and `shop-fit.json` in `android/app/src/test/resources/`. Mockups: `design/watch-by-one-tap/`.

**One tap, or one line of words, starts the watch at once, with Undo. Caboose finds the items and shops. It never asks for an address.**

## Where it starts

| From | Action | What stands there |
|---|---|---|
| A gift idea | **Watch these prices** | The page of the idea becomes the page of the watch. Prices just looked up are used, nothing is read again |
| Your shopping | **Add a watch**, one field, **Watch it** | A row: "Looking in shops, 4 of 9 pages read" |
| A chat | The person's sentence | A card **Watching** with **Undo** and **Open the watch** |
| A link, pasted or shared | The same | That page only. **Find other shops** looks for more |

The search goes on when the page is left. A search cut short goes on the next time Caboose runs. The watch of a gift stands in its gift list, not a second time under Watching.

## What is watched

| Rule | Detail |
|---|---|
| How many | Up to 6 by itself, one per shop. The person can add up to 10 |
| What fits | The decision model compares the title of the page with the words, 0.6 or more is sure. The page must state the right currency, deliver to the country and still sell it |
| More or less than asked | The page's own title stands under the shop, and the notice names it, like a set of 39 pieces for a bare drill |
| Never watched | A list, a category or a page of search results. A used item or a private ad, unless the words ask for a used one. A watched page that sells a used one on a later day gives no price for that day |
| Named and not stated | A size, colour or model that the person named and the page does not state: "Size not checked" on its row. It waits for the person |
| Doubtful | 0.25 to 0.6, or something not checked: not watched, listed under **Add one** |
| No decision model | The chat model gets the same question. No answer: every find is doubtful |
| Which 6 | Sites that allow a daily check first, then the cheapest with delivery |
| One product or a kind of thing | One question to the decision model, asked once. No answer: each find stands for itself |
| Taken out | One tap, with Undo. It never comes back |
| Very wide words | The page asks for more exact ones, with **Watch anyway**. A gift idea offers gift ideas |

How it is told what a page is:

| Question | Answered by |
|---|---|
| Is it a list? | The address, the model that reads the page, and the decision model on the first 1,500 characters |
| Is it used, or sold by a private person? | `itemCondition` of the shop's data, then the same two models. 0.7 or more counts |
| Which size, colour, model and condition did the person name? | The small chat model, once for each look. Only what stands in their words counts. Without an answer every find is doubtful |
| Does the page state them? | Code compares them with the title and the shop's data, a colour and a model also with the address. Amounts are compared in all: 96 GB is 2x48 GB, and 1 kg is 1000 g but not a pack of six |

The reading model gets the visible text of the page, the decision model its beginning, the person's words go with a title or alone. All of it goes to the person's own server only.

## What counts as a drop

| | Compared with |
|---|---|
| One product | The lowest price seen at any of its shops |
| A kind of thing | Each item with its own lowest price only |
| The person set a price | That price, for each item. An item under it already is not news |

Only like is compared with like:

| Case | Rule |
|---|---|
| Delivery | It counts only as a sum with a currency, so "Delivery Wed, 30 Dec" is no price. When one of two prices has no delivery, both are compared without it |
| A price of the person, delivery not stated | The notice adds "delivery not stated" |
| Two currencies | Never compared. A page that changes its currency starts a new record |
| A price in another currency than the shops | It stays as said, like 150 $, and the page says that the prices here cannot be compared with it |

Without a price of the person, a drop is at least 5 percent under the lowest price, after 7 days of record. An item the shop calls sold out is not told. One notice a day for all watches, none between 22:00 and 7:00. It names the item with the biggest drop, its price, its shop and its own lowest price until now, and counts the others. A locked phone names nothing. Your turn has one row for each watch. The same price is told once.

## Later finds

Each watch looks for more once a week, and all watches together do at most one search a day, after the daily check. A watch with a page that is gone, or with nothing found, goes first. At most 4 new pages are read, by the rules of each site. A new find joins while fewer than 6 are watched, marked "New since", with no notice. A page that is gone on two days in a row leaves the watch. When the search refuses, the next day tries again.

## When nothing can be watched yet

| State | Words | Main action |
|---|---|---|
| Nothing with a price | No shop with a price yet | **Look again**, with the words to change |
| The search refuses | The web search does not answer | **Try now**. Caboose also tries by itself |
| Web search is off | Web search is off | **Turn on web search** |
| Very wide words | Many things would fit | **Look in shops** with more exact words, **Get gift ideas** for a gift, or **Watch anyway** |
| A link without a price | No price from this page yet | **Open the page**, or **Find other shops** |
| Only doubtful finds | Do any of these fit? | **Watch** beside each |

The watch stays in all of them, with **Stop watching**.

## Cost of a day

With 5 watches of 6 pages: at most 30 shop pages, 30 robots files, 1 search and 4 new pages. The model reads only a changed page without a price in its data, or with a crossed-out price. Up to 4 shops are read side by side. On iPhone the background time is short and not promised, so the rest is read when Your shopping opens.

## What is kept

The table `price_watches` (`PriceWatch` on iPhone) holds the watch itself: words, price of the person, one product or a kind, last look and its fault. `shop_watches` and `shop_gifts` point to it. A page has two more states, taken out and doubtful. The watches of today, and those in older backups, are moved over with their prices. What delivery cost is not known where a model or the browser read the page, since it may have been a day, and such a page is read again in full. Whether an old page may sell a used one is what its next check finds. A moved watch gets no new shops until **Find other shops** is tapped.

A model never decides that a price dropped, and no list of words decides that somebody wants a watch: the chat model calls the `shop` tool. Its text says that a hope that something gets cheaper, or a question if a price is good, is answered in words. A link counts only when a search, a read page, a mail or the person gave it ([Found links](../architecture/found-links.md)). A page without a price is said, never guessed.

## Relationship to standing watch

Non-price watches for pages, blogs, feeds, topics, and day-window events are a separate model described in [Standing watch](watching.md) (not a `PriceWatch` clone). Both share polite fetching, `robots.txt` rules, `Closed` host handling, quiet hours (`22:00-07:00`), redacted lock-screen notices, `Undo`, and `WatchStill` check-ins (3 months quiet or 6 months old): standing watches show `"Still watching ...?"` in notifications, **Your turn**, and watch detail with **Keep watching**, **Pause**, and **Stop**, while existing price watches keep `"Still want ...?"` in **Your turn** with **Keep watching** and **Stop watching** (no separate notice).

- Price watches stay in `price_watches` / `PriceWatch` with their existing engine, rules, checks, caps, and quiet hours (no duplicate store or engine).
- The **All watches** screen under **Timetable -> Watching** surfaces price watches alongside non-price watches (`Prices` filter chip when there are more than 5 watches or more than one type) and links to the existing price watch page, while preserving `ActionKind.DEAL` in **Your turn** (`Today`) and morning notices, the **Your shopping** shortcut, and gift-idea watches (`GiftLooks`) with zero duplicate rows.
