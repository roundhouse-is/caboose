---
type: Guide
title: Your shopping
description: Keep orders, parcel tracking, return days and daily price watches together in one folder.
status: stable
tags: [shopping, orders, folders, watches]
---

# Your shopping

**Your shopping** is a folder you start by a tap. It tracks what you bought from your mail, tells you when a parcel is due or a return window is closing, and watches product pages you pick for price drops.

## Start it

Open **New folder** (over your chats on iPhone) and tap **Your shopping**. You can also keep an order straight from a chat answer that read an order mail by tapping **Keep it** under **Keep this order in Your shopping?**

Nothing is scanned until you start it. With a [mailbox](email.md) connected, Caboose reads new order and shipping mails for your open **Your shopping** folder until you close it. On an empty folder with mail connected, **Find them** searches the last 60 days (at most 200 mails) and shows the orders it found for you to tick and keep.

## Orders and tracking

Each order is its own page inside **Your shopping**. Every line comes from a mail or from you:

- **Where it stands**: two plain sentences written by the app from the order's checked entries.
- **Steps**: Ordered, Paid, Packed, With the carrier, Out for delivery and Delivered. A later mail with an earlier step does not move the order backward. A delivery failure, cancel, return or refund is shown as the mail states it.
- **Track the parcel**: shown only when the mail gives a link on the shop's or carrier's own domain holding the parcel or order number, or when the carrier is in the built-in carrier table. Shortened links and third-party tracking sites are refused.
- **I have it**: marks the order received for good. The address label switches from **Ships to** to **Delivered to** once a carrier says delivered or you tap **I have it**.
- **Warnings**: a mail that asks for money, customs fees, a card, an address or a sign-in moves no step and shows **New. Check it** in red words.

Orders created automatically from new mail carry a **New** line with **Not an order** and **Undo**. Tap **All orders** to see every order, including older ones past their return window.

## Returns and Your turn

For each order, Caboose works out the last day to return:

- When the order mail states return days (from delivery or from the order date), Caboose uses that number and names the mail as source.
- When nothing is stated and the phone's region is in the EU, Caboose shows the legal 14 days from the day after arrival.
- When a shop states no return, Caboose says so and adds no return row.
- Outside the EU with nothing stated, nothing is added.

Three row kinds appear in **Your turn**:

| Row | When | Actions | Counted |
|---|---|---|---|
| Parcel today | A mail names today as the delivery day and the order is not received | **I have it**, **Track** (when a tracking link exists) | No |
| Last day to return | From three days before the last day until it, unless you tapped **Keeping it** | **Keeping it**, **Return it** (opens the shop's return link or a draft chat) | Yes, in the morning notice |
| A deal | A watched product hits your price or a new lowest price | **Look**, **Later** | Yes |

## Price watches and deals

Tap **Add a watch** in **Your shopping** and paste a product page link, with an optional target price. Caboose reads the site's `robots.txt` rules first, fetches the page, and reads the price by code from structured data (JSON-LD or microdata). No model is used. A watch is saved only when you tap **Watch it** on the draft card.

- Watches identify themselves as Caboose, never as a browser.
- `robots.txt` is cached once a day per host. A site that forbids Caboose is not checked and shows **Its site asks apps not to read it. Not checked.**
- Subsequent checks send `If-None-Match` and `If-Modified-Since`. A `304` answer records `same` without reading the page body.
- When a page has no readable price or does not answer, the last price stays and the row shows an amber note with the date since it failed.
- A deal fires when the total price (including delivery when stated) is at or under your target, or after at least 7 days of record when it is strictly lower than every earlier price. The same price is never told twice.
- A discount based only on a list or strikethrough price shows a red-flag note instead of claiming a drop from the shop's earlier price.

Tap a watch or deal row to open the deal card with its price history chart, **Open the shop**, **Bought it** (moves the item into Orders with you as source), **Keep watching** and **Stop watching**.

## The deal notice

At most one deal notice is sent per day across all watches. Between 22:00 and 07:00 it waits until 07:00. On a locked phone it reads **A deal from your watches** with **Unlock to see it**, never the product name. With notifications turned off, deals still wait in **Your shopping** and **Your turn**.

## What Caboose never does

Caboose never buys, pays, bids or fills a basket; never signs in or stores a shop password; never messages a seller without your approval; never uses a discount code; never adds affiliate links; and never ignores `robots.txt` rules or pretends to be a browser when checking watches.

## On iPhone

Daily watch checks run as a `BGAppRefreshTask` (`is.roundhouse.caboose.shop`), scheduled for the next morning after each run. iOS decides the exact moment and may run it later or skip a window, so there is no fixed check time promised. Opening **Your shopping** also checks any active watch that was last checked more than 12 hours ago.
