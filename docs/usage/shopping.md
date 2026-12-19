---
type: Guide
title: Your shopping
description: Orders, tracking, returns, watched prices and the one deal notice of the day.
status: stable
tags: [shopping, orders, watches, folders]
---

# Your shopping

**Your shopping** is one folder that holds your orders and the product pages you watch. It tracks what you bought from your mail, tells you when a parcel is due or a return window is closing, watches product pages you pick for price drops, and gives at most one deal notice a day.

## Start it

Open **New folder** (over your chats on iPhone) and tap **Your shopping** under the examples. You can also keep an order straight from a chat answer that read an order mail by tapping **Keep it** under **Keep this order in Your shopping?**

The tap makes the folder at once and opens its page. Once it exists, the button reads **Open Your shopping**. In Library it is one row, like any other folder, and can be closed or deleted there.

With a [mailbox](email.md) connected, one line at the top says that new order and shipping mails are read by your server until you close Your shopping. Closing it stops the mail reading for orders and the watch checks. Orders are pages inside it, not rows of their own in Library.

Nothing is scanned until you start it. With a mailbox connected, Caboose reads new order and shipping mails for your open **Your shopping** folder until you close it. On an empty folder with mail connected, **Find them** searches the last 60 days (at most 200 mails) and shows the orders it found for you to tick and keep.

## Orders

**Orders** lists the orders on the way and the ones still in their return time, newest first, up to five, with **All orders** for the rest. Each row names the product, the shop, the step and the next day that counts. Past orders stay in **All orders** as a record of what was bought.

An order is found from its order and shipping mails, from a chat, or from a receipt. A shop's order number decides what is one order, sign by sign: mails with the same number belong together, and a carrier's mail joins the order whose parcel number it names. A carrier mail whose parcel number matches no order waits under **Not sure about**. A mail that asks for money, customs, a card, a new address or a sign-in is marked **New. Check it**, moves no step and never turns its links into buttons.

Under a chat answer that read an order mail, the app draws the order card above **Keep this order in Your shopping?**: the shop, the first item, the step in plain words with the shop's words in quotes, the parcel number with copy, and **Track the parcel** when there is a safe link. An order already kept also has **Open the order** beside it. The card is drawn by the app and never sent to the model.

Orders created automatically from new mail carry a **New** line with **Not an order** and **Undo**. The `folder` tool's `add` can also put mails into Your shopping or add mails that read as an order: each joins the order page with the same shop and order number or makes a new one, with the receipt "Kept in Your shopping: Voltwerk order" and **Undo**.

The first kept order offers once to look for other orders in your mail of the last 60 days. **Find them** reads at most 200 mails and shows a start card with the orders and their mails, the sure ones ticked and the doubtful ones apart. **Keep these** makes their pages, with a receipt and **Undo**. **No** never asks again. Without a mailbox those parts do not show.

At the end of **All orders**, once the 60-day find has run or was declined, **Look further back** searches the last two years (at most 600 mails read) and shows the same start card. It is hidden without a mailbox.

### A receipt

**Add** on Your shopping offers **A receipt**: a photo or a PDF from a shop, taken in as a paper the folder engine reads. The phone reads its words and `ReceiptRead` checks the shop, day, items, total and payment method against those words; nothing that is not printed there is kept. It makes an order page with no delivery parts: no Ships to, no carrier and no delivery day. Its step is **Received** on the receipt's day with "Your receipt" as its source, and its return line reads "Bought in the shop: the shop's own return rules". A receipt can be undone with **Undo** right after it is kept. Where the server has no model that reads pictures, the photo choices are not shown; a PDF with words still works.

### The order page

An order page has the answer first, then the facts, each line from a mail or from you:

| Part | What it shows |
|---|---|
| Where it stands | Two sentences written from the entries by your server, or by the app when there is no server or nothing it wrote holds |
| The step | The app's step in plain words, the shop's own words in quotes, the mail it came from and **Open the mail** |
| The steps | Ordered, Paid, Packed, With the carrier, Out for delivery, Delivered. Reached steps name their mail with its day and time; skipped steps before the latest reached one say "no mail about it" and later steps say "not yet" |
| Buttons | **Track the parcel** when there is a safe link, and **I have it** until received. A delivered, received or ended order never offers **Track** |
| Shop and order number | The shop, its domain, and the order number, which a tap copies |
| Ordered and items | The order day and each item with its quantity and amount |
| Paid | The amount with delivery, the method as the mail prints it, and the day |
| Ships to or Delivered to | The address as the mail writes it. It says **Delivered to** only after a carrier's mail says delivered or you tap **I have it** |
| Carrier | The carrier and parcel number, which a tap copies. Without one it says the shop has not named a carrier yet |
| Expected | The expected days, with whose words they are. A later carrier mail replaces the old one. When a day is known, the parcel is not received and the phone can write a calendar, **Add to calendar** opens the calendar question for one all-day event **Parcel from <shop>** across every expected day the shop gave |
| Invoice | A PDF attached to an order mail whose name or first page says invoice, Rechnung or receipt, with **Open**. Else, when the mail links an invoice on the shop's own domain, "Voltwerk keeps the invoice in your account" with **Open <shop>'s order page**. Any other link is never a button |
| Return | The last day to return, or how long after arrival |
| Timeline, papers and mails | Only lines the facts above do not already show, with plain labels, newest first, each opening its source |
| Own folder | **Keep track of this** in the order page's menu makes a Library folder from the order's mails and papers, with the order page's name. The order page then says "Kept as its own folder too: ..." with **Open the folder**, and the menu reads **Open its folder**. Both read the same new mails. It is offered only with a mailbox connected |

The step moves only on a mail from the shop or the carrier. A mail that states an earlier step joins the timeline and does not move the step back. A failure is shown as the mail says it. **Cancelled**, **Return sent** and **Refunded** end the list. **I have it** makes the step **Received** for good, clears **It did not come**, and later delivered mails only join the timeline. A carrier's delivered mail shows **Delivered**, with the carrier named. When the expected day has passed with no later mail, the page says "Voltwerk expected it by Wed 23 Dec. No mail since." and the day after puts **Ask Voltwerk about your order** in Your turn. **It did not come** in the page's menu keeps the step as the mails say, adds "You said it did not come, ..." to the timeline and puts **Tell Voltwerk it did not come** in Your turn.

A customs request is let through only from a carrier whose sender check passed and whose mail holds the parcel number of a kept order: it becomes a carrier request row in Your turn and never a **New. Check it** warning. Every other mail that asks for money, customs, a card, an address or a sign-in stays **New. Check it** and moves nothing.

**Write the mail** on a late or missing order opens a draft in your mail app, written by the app from the order's facts: to the shop's reply address or sender, with the subject "Order VW-418833" and a body naming the order, the days and the parcel. Caboose sends nothing. Opening the mail app marks the order as asked, and its page shows "Marked as asked" with **Undo** to put it back in Your turn. A no-reply sender leaves the address empty, and while the mail app opens a banner in Caboose says to add the shop's address; it is never in the mail body. When no mail app is installed, the button reads **Copy the mail** and copies the subject and body. **Later** on a late order hides it until the next morning. **I have it** on a late or missing order marks it received and clears **It did not come**. **Done** on a carrier request ends that row.

### Tracking

**Track the parcel** opens the carrier's or shop's own page in your browser or its app. It uses a link from one of the order's mails on the shop's or carrier's own domain that holds the parcel or order number, or else the carrier's public tracking page from the app's short list. A shortened link or a link to any other site is never offered. The model never writes a tracking link. Without a safe link there is no button, only the parcel number to copy. Once a delivered mail or **I have it** has arrived, Track is no longer offered.

### The last day to return

The last day comes from the shop's mail when it states a return time. Counted from delivery when it says so, or from the order day. When a trader in the EU states nothing, the legal 14 days count from the day after arrival, with **The law, 14 days** as the source. A shop that says the item cannot be returned sets no day. Outside the EU, or when the region is not known, no day is set. Until the parcel arrives, the page says how long after arrival the return runs.

Three days before the last day a row **Last day to return** appears in Your turn, until the last day. **Keeping it** ends that row for good, also from the order page. **Return it** opens the shop's return page when its mail links one on the shop's own domain; otherwise it opens a new chat with the order attached and "Help me return this" in the composer, not sent.

## Watches

**Add a watch** on Your shopping or in **Watching** takes a pasted link to a product page and an optional price mark. **Read the page** checks the site's robots rules first, then reads the page once with the app's own agent. A draft shows the title, today's price, delivery when stated, the mark or "the lowest Caboose has seen", that the page is looked at once a day, and that it runs until stopped. **Watch it** makes the watch and records the first price.

A page whose robots rules forbid it is not watched, and the draft says so. A page with no price in its structured data says Caboose cannot read a price there yet. A page that does not answer says it could not be opened.

Watches identify themselves as Caboose, never as a browser. The check runs once a day in the morning, and when Your shopping opens after more than 12 hours. It sends **If-None-Match** and **If-Modified-Since** when known. A 304 adds a record row with the same price and reads nothing. Robots rules are cached for a day per host; a server error or no answer means not now. The price, delivery and a stated list price come from the page's structured data by code, never from a model. The page's HTML is not kept, only the price with its time and source, the ETag and the date.

**Watching** lists each watch that is on, with its latest price, a mark when set, and when it was checked. A fault is shown in amber with the day it began, while the last price stays. A tap opens the card; **Stop watching** is in the menu and on a long press. **Pause all watches** pauses every watch until **Watch again**. A stopped watch leaves the list and keeps its record. **Bought it** stops it, keeps the record, and makes an order page with you as its source.

## Deals and the notice

A deal is judged by facts, in this order: your mark with delivery included, then Caboose's own record. **Under your mark** means the price with delivery is at or below your mark. **The lowest Caboose has seen** needs at least seven days of record and a price lower than every earlier one. A discount from a list price is flagged as not being a reduction from an earlier price at the shop, and Caboose names the earlier price it saw when that was at or under today's. The same price at the same shop is never told twice. The card shows the price, the verdict, a line chart of Caboose's checks with its price scale and **Caboose's daily checks** as source, when it was checked, and **Open the shop**, **Bought it**, **Keep watching** and **Stop watching**. Nothing is put in a basket.

A deal found today shows under **A deal came in today** on Your shopping and as a row **A deal** in Your turn. There is at most one notice a day for all watches, with "A deal from your watches" or "2 deals from your watches", and the body names the first product. Nothing is sent between 22:00 and 7:00: a deal found then waits until 7:00. On a locked phone the notice says "A deal from your watches" and "Unlock to see it", with no product. With notices off, deals wait in Your turn and in the folder.

## In Your turn

| Row | When | Actions | Counted |
|---|---|---|---|
| **Parcel from Voltwerk today** | A mail names today as the delivery day and the parcel is not received | **I have it** and **Track** when there is a link | No, and no notice of its own |
| **Last day to return** | From three days before the last day until it, unless **Keeping it** | **Keeping it**, **Return it** (opens the shop's return link or a draft chat) | Yes, in the morning notice |
| **Ask Voltwerk about your order** | The day after the last expected day passed with no mail moving the step, not received, not written or set aside | **Write the mail**, **I have it**, with **Later** in the row menu | Yes |
| **Tell Voltwerk it did not come** | After **It did not come**, until a later mail or **I have it** | **Write the mail**, **I have it** | Yes |
| **Parcelway asks for customs**, **Pick up at the parcel shop by Wed 23 Dec**, **Sign for it** | A checked carrier mail asks the person to act, with or without a day | **Track**, **Done** | Yes, in the morning notice |
| **A deal** | A deal that is not looked at and not later | **Look**, **Later** | Yes |

On a locked phone the rows say "A parcel today", "A day to return something", "An order to ask about", "A parcel needs you" and "A deal from your watches", never the product or shop. Without a mailbox no **Ask Voltwerk about your order** row is offered, since no mail can move the step.

## What is never done

Caboose never buys, pays, bids or fills a basket. It never signs in for you and never keeps a password. It never writes to a seller without your OK, never uses a discount code, never shares your address with a seller, and never adds affiliate links or takes money from a shop for showing it. It never reads a shop or carrier page in the background by code whose terms or robots rules forbid it; it does not read the carrier's tracking page to move a step. Tracking and shop pages open only on your tap. No check sends your watches or prices to your server or to a shop; the shop sees only the page request your watch makes. Watches, prices, orders and their entries stay on the phone, and in a locked backup as folders do.

## On iPhone

Daily watch checks run as a `BGAppRefreshTask` (`is.roundhouse.caboose.shop`), scheduled for the next morning after each run. iOS decides the exact moment and may run it later or skip a window, so there is no fixed check time promised. Opening **Your shopping** also checks any active watch that was last checked more than 12 hours ago.
