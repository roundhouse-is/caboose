---
type: Guide
title: Your shopping
description: Orders, tracking, returns, watched prices, the one deal notice of the day, and gift lists with birthday and Christmas reminders.
status: stable
tags: [shopping, orders, watches, folders]
---

# Your shopping

**Your shopping** is one folder that holds your orders, the product pages you watch and your gift lists. It tracks what you bought from your mail, tells you when a parcel is due or a return window is closing, watches product pages you pick for price drops, reminds you of birthdays and Christmas two weeks ahead, and gives at most one deal notice a day.

## Start it

Open **New folder** (over your chats on iPhone) and tap **Your shopping** under the examples. You can also keep an order straight from a chat answer that read an order mail by tapping **Keep it** under **Keep this order in Your shopping?**

The tap makes the folder at once and opens its page. Once it exists, the button reads **Open Your shopping**. In Library it is one row, like any other folder, and can be closed or deleted there.

With a [mailbox](email.md) connected, one line at the top says that new order and shipping mails are read by your server until you close Your shopping. Closing it stops the mail reading for orders and the watch checks. Orders are pages inside it, not rows of their own in Library.

Nothing is scanned until you start it. With a mailbox connected, Caboose reads new order and shipping mails for your open **Your shopping** folder until you close it. On an empty folder with mail connected, **Find them** searches the last 60 days (at most 200 mails) and shows the orders it found for you to tick and keep.

## Orders

**Orders** lists the orders on the way and the ones still in their return time, newest first, up to five, with **All orders** for the rest. Each row names the product, the shop, the step and the next day that counts. Past orders stay in **All orders** as a record of what was bought.

An order is found from its order and shipping mails, from a chat, or from a receipt. A shop's order number decides what is one order, sign by sign: mails with the same number belong together, and a carrier's mail joins the order whose parcel number it names. A carrier mail whose parcel number matches no order waits under **Not sure about**. A mail that asks for money, customs, a card, a new address or a sign-in is marked **New. Check it**, moves no step and never turns its links into buttons.

Under a chat answer that read an order mail, the app draws the order card above **Keep this order in Your shopping?**: the shop, the first item, the step in plain words with the shop's words in quotes, the parcel number with copy, and **Track the parcel** when there is a safe link. An order already kept also has **Open the order** beside it. The card is drawn by the app and never sent to the model.

Orders created automatically from new mail carry a **New** line with **Not bought by me** and **Undo**. The `folder` tool's `add` can also put mails into Your shopping or add mails that read as an order: each joins the order page with the same shop and order number or makes a new one, with the receipt "Kept in Your shopping: Voltwerk order" and **Undo**.

The first kept order offers once to look for other orders in your mail of the last 60 days. **Find them** reads at most 200 mails and shows a start card with the orders and their mails, the sure ones ticked and the doubtful ones apart. **Keep these** makes their pages, with a receipt and **Undo**. **No** never asks again. Without a mailbox those parts do not show.

At the end of **All orders**, once the 60-day find has run or was declined, **Look further back** searches the last two years (at most 600 mails read) and shows the same start card. It is hidden without a mailbox.

### A mail that was missed

**Add**, then **Mail**, shows your newest mails to [pick from](folders.md#pick-mails-by-hand). A mail about an order becomes its order page, with **Undo**. Any other mail stays under Mails. When your server cannot be reached the mail stays there too, and Caboose says that it was not read.

### A receipt

**Add** at the top of Your shopping offers **Receipt or invoice**: a photo (via Google's document scanner when on and available, or the plain camera fallback) or a PDF from a shop. The file is kept on the phone first as its own order row; then the sheet closes and the row says **Waits to be read**. One small waiting list reads it later, on events while the app is open and in the background with the platform's job runner. A file that is the same as one already kept is one receipt. **Nothing was kept** when the phone has too little free space: the sheet says "Nothing was kept. Make some room, then add it again." and no empty row stays.

The reading keeps the shop, day, order number, items, total and payment method only when `ReceiptRead` finds them printed in the paper. It makes an order page with no delivery parts: no Ships to, no carrier and no delivery day. It is marked **Received** only when the paper says the goods were handed over or is a receipt for what you have; an invoice or a parcel still on its way stays an order. When the paper prints an order number of a kept order, the paper joins that order by its number. A receipt that is still read on the phone says **Waits to be read**; on its page it says "It is kept on this phone and waits for your server." with **Take it out**, which removes the file with **Undo**. A kept receipt can be undone with **Undo** right after it is added. Where the server has no model that reads pictures, the photo choices are not shown; a PDF with words still works.

### The order page

An order page has the answer first, then the facts, each line from a mail or from you:

| Part | What it shows |
|---|---|
| Where it stands | Two sentences written by the app from the entries: the step and what comes next, such as "Paid on Mon 14 Dec. Waiting for Marktfeld to send it." |
| The step | The app's step in plain words, the shop's own words in quotes, the mail it came from and **Open the mail** |
| The steps | Ordered, Paid, Packed, With the carrier, Out for delivery, Delivered. Reached steps name their mail with its day and time; skipped steps before the latest reached one say "no mail about it". The steps still to come are one quiet line, "Next: packed, with the carrier, out for delivery, delivered" |
| Buttons | **Track the parcel** when there is a safe link, and **I have it** until received. With no parcel number yet, **Add tracking** stands beside **I have it**. A delivered, received or ended order never offers **Track** |
| Shop and order number | The shop a mail names as the seller, with its domain when the mail came from the shop itself. A payment service's receipt is never the shop: when it names no seller, the shop is "Not known". The order number shows only when a mail states an order or transaction number, and a tap copies it |
| Ordered and items | The order day, and each item: its name, then "Quantity 1 · Price 1.344 €" with the price written the way the phone writes money. Shipping and fees are never items |
| Paid and delivery | The amount the mail says was paid, the method as the mail prints it, and the day. A delivery amount the mail states has a row of its own. Amounts are shown as the mail states them and never added up |
| Ships to or Delivered to | The address as the mail writes it. It says **Delivered to** only after a carrier's mail says delivered or you tap **I have it** |
| Carrier | The carrier and parcel number, which a tap copies. Without one it says the shop has not named a carrier yet. A parcel number you added has **Change tracking** in the page's menu |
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

**Add tracking** adds a parcel number by hand. The carrier is chosen from the app's own list: where the number's format fits one carrier only, such as UPS or a Deutsche Post registered letter, it is picked for you with "from the number's format"; otherwise you pick it, or **Not sure**, which keeps the number to copy and offers no **Track**. **Change tracking** in the page's menu changes it or takes it out with **Remove tracking**. A parcel number a mail gave is not changed here.

In a chat, "my kettle has a tracking number now" with the number puts it on the order through the `shop` tool's `track`, the same way as **Add tracking**. The number must stand in your own message. A carrier link you share counts only on the carrier's own domain with the number in it. The answer says what was set, or that nothing was and why.

### The last day to return

The last day comes from the shop's mail when it states a return time. Counted from delivery when it says so, or from the order day. When a trader in the EU states nothing, the legal 14 days count from the day after arrival, with **The law, 14 days** as the source. A shop that says the item cannot be returned sets no day. Outside the EU, or when the region is not known, no day is set. Until the parcel arrives, the page says how long after arrival the return runs.

Three days before the last day a row **Last day to return** appears in Your turn, until the last day. **Keeping it** ends that row for good, also from the order page. **Return it** opens the shop's return page when its mail links one on the shop's own domain; otherwise it opens a new chat with the order attached and "Help me return this" in the composer, not sent.

## Watches

**Add a watch** on Your shopping or in **Watching** takes a link to a product page or a product name and an optional price mark. **Read the page** checks the site's robots rules first, then reads the page once with the app's own agent. A draft shows the title, today's price, delivery when stated, the mark or "the lowest Caboose has seen", that the page is looked at once a day, and that it runs until stopped. **Watch it** makes the watch and records the first price. A chat with no Your shopping yet starts it on **Watch it**.

A product name searches the web, keeps the first eight links whose host is not on the closed list, reads at most five pages with robots rules, and lists each shop that gave a price with a tick: "Caboose found 3 shops with a price for Tern NV2 2 TB. Untick any that is not the same product." The decision model ticks the shops it counts as the same product; a doubtful match waits unticked under **Not sure about**. **Watch it** makes one watch per ticked shop in one group with the first watch's id as `groupId`. **Watching** shows one row per group, "84.90 € at Pixelmarkt now, 3 shops", and the card lists each shop with its price and check time and **Add a shop**. Without web search the field reads "Link to the product page" and notes that web search starts a watch from a name.

The closed list is in code: Kleinanzeigen, Amazon, Vinted and Facebook. A link to one of them is never read by a watch or a name search: "Its site asks apps not to read it. Caboose cannot watch this page."

A page whose robots rules forbid it is not watched, and the draft says so. A page with no price in its structured data can be read by a model request without tools when a server is set up; without a server the watch keeps its last price and says "Waiting for your server to read this page". The price a model read is kept only when its amount stands in the page's visible text, and the card says "Price read from the page's words". A page that does not answer says it could not be opened.

A chat can start a watch through the `shop` tool with a link or a name. The tool only drafts: the app draws the same draft card under the answer with **Watch it** and **Cancel**. Nothing is watched until the person taps **Watch it**. A shared link in a chat shows one row above the composer with **Watch its price** and **Check this listing**; the row leaves once a button is tapped or the person types.

Watches identify themselves as Caboose, never as a browser. The check runs once a day in the morning, and when Your shopping opens after more than 12 hours. It sends **If-None-Match** and **If-Modified-Since** when known. A 304 adds a record row with the same price and reads nothing, and never asks a model. Robots rules are cached for a day per host; a server error or no answer means not now. The price, delivery and a stated list price come from the page's structured data by code, never from a model. Where a page has no structured price, or states a list or strike price, a separate request without tools reads the page text for hashes.

**Watching** lists each group that is on, with its latest price, a mark when set, and when it was checked. A fault is shown in amber with the day it began, while the last price stays. A tap opens the card; **Stop watching** is in the menu and on a long press. **Pause all watches** pauses every watch until **Watch again**. A stopped watch leaves the list and keeps its record. **Bought it** stops it, keeps the record, and makes an order page with you as its source.

**Watch its price** on an item row of an order page opens Add a watch with the product link when an order mail holds one on the shop's domain. **Pieces in one pack** shows only when the page did not give a number, empty rather than 1, with a note of the order quantity and amount. The watch keeps `orderId`, `pieces` and `unit`. A group older than six months, or with no deal for three months, asks once in Your turn **Still want this?** with **Keep watching** and **Stop watching**; it is not counted and has no notice of its own.

## Deals and the notice

A deal is judged by facts, in this order: your mark with delivery included, then Caboose's own record, then the shop's stated 30-day lowest, then for a repeat buy what you paid last time per piece. **Under your mark** means the price with delivery is at or below your mark. **The lowest Caboose has seen** needs at least seven days of record and a price lower than every earlier one. **Cheaper per pair than last time** compares today's price with delivery per piece with the order item's price per quantity. A stated discount from a list price is flagged as not being a reduction from an earlier price at the shop; when the shop's stated lowest price of the last 30 days is at or under today's, it is never a deal. **Not lower than before** names that stated lowest price. The same price at the same shop is never told twice. The card shows the price, the verdict, a line chart of Caboose's checks with a dashed line at the shop's stated 30-day lowest and **Caboose's daily checks** as source, when it was checked, and **Open the shop**, **Bought it**, **Keep watching** and **Stop watching**. Nothing is put in a basket.

### Price alerts in mail

With a mailbox connected, price alert mails from comparison sites or shops are read into a product, price, shop and link checked against the mail. An alert whose link is a watched page joins that watch. Otherwise the decision model checks whether it is about one watch above the threshold, and the watch asks once: "Is this price alert from idealo.example about Tern NV2 2 TB?" **Yes** joins it and remembers the sender and title, so a later alert with both joins by code; **No** never asks about that pair again. A joined alert is a price row with the mail's source and time and is judged by the same verdict. The card says "Found in a price alert mail from idealo.example at 07:12. Caboose has not seen it on the shop's page yet." An alert that matches nothing is not shown; no comparison site's page is read.

### Check this listing

**Check this listing** reads a shared listing link as the person's own reading, then a model request without tools reads the title, price, seller, place, shipping and payment ways from the page text, keeping each value only when it stands there. The check is in code, each line a fact with its level first. **Stop**: a link to pay, PayPal Friends, gift cards, crypto or a money transfer, or a price under half the usual price with both prices named. **Ask**: a seller joined under 30 days, or no ratings. **Seen**: private seller or trader, collect or send, and on a marketplace that paying outside it loses its buyer protection. Every listing has the safe ways box: "Collect it, see it work and pay then. Or pay inside the marketplace with its protection. Never pay from a link sent in a message." The card never says safe and never gives a score.

A deal found today shows under **A deal came in today** on Your shopping and as a row **A deal** in Your turn. There is at most one notice a day for all watches, with "A deal from your watches" or "2 deals from your watches", and the body names the first product. Nothing is sent between 22:00 and 7:00: a deal found then waits until 7:00. On a locked phone the notice says "A deal from your watches" and "Unlock to see it", with no product. With notices off, deals wait in Your turn and in the folder.

## Gifts

Under an answer that names a birthday or Christmas from a calendar read, or after you ask for a gift idea, one quiet card offers birthday and end-of-year reminders with gift ideas: "Caboose can remind you of birthdays and end-of-year gifts ahead of time, with gift ideas." The decision model decides when the moment fits; when it gives no answer there is no card. **Turn it on** opens a sheet, **Which calendars hold the birthdays?**, under the heading **Birthdays and the end of the year**, with each calendar the phone shows; those with yearly all-day events start ticked, and the iPhone Birthdays calendar is ticked. **Done** keeps your choice. Contacts are never read. **No thanks** means the offer is never shown again.

After reminders are on, each yearly all-day event in the chosen calendars becomes a row in Your turn 14 days ahead: **A gift: Mia's birthday, Sat 16 Jan**, with the event's title as written and no second line. The end of the year has its own row, **End-of-year gifts**, from 1 December, with its day under it: "By Fri 25 Dec". Each row has two buttons, **No gift this year** on the left and **Gift ideas** on the right; **No gift this year** ends the row for that year. The rows are counted and join the morning notice: once at the start of the row, on its first morning, or on the next morning when reminders are turned on after that morning or it has passed, and once more three days before the gift's day. A gift that is the only morning item speaks in its own notice on both phones, from 09:00 and once a day under the same rule, so it never uses the gathered notice before folder turns are due. On a locked phone they read **A gift to think about**. On both phones the notices are planned when the app runs, so a morning that passes before the app has run once with the row is not planned: if the app is opened on 1 January and next on 14 January, neither the 2 nor the 13 January notice is planned and the first comes on the 15th. On Android that run arms the morning alarm, which rings the next morning at 09:00 without an open folder or a mailbox.

A row's menu holds the choice to stop for good. When the title reads `<name>'s birthday` it is **No gifts for Mia**; for any other title it is **Stop reminding me about this**; on the end-of-year row it is **Stop end-of-year reminders**. On Android the menu is the **More** button of the row, on the iPhone a long press on the row. The row goes, a line says "No more reminders for Mia" with **Undo**, and that event never makes a row again. The stop is kept by the event's own identity: the calendar and the event's series id, or the calendar and the title when the calendar gives no id, so another event with the same title still comes. It is kept with the gift lists, so a locked backup carries it as it carries them.

**Gift ideas** always opens a new chat with the question sent, on both rows.

**Gift ideas** opens a new chat and sends "Gift ideas for Mia's birthday on Sat 16 Jan", or "Gift ideas for the end of the year", with that occasion's gift list and the ideas given before at the tail of the first message, as an attachment is. The model may use web search and memory. It shows ideas with the `shop` tool's `ideas` action as a card under its answer: one row per idea with the idea, the price range the model gave, **Open** when a web search or a page read in the chat gave a link, and **Keep**. The range says "from a web search" when a search gave the page, and "an estimate" otherwise. Prices on this card are the model's, never a deal or a verdict. **Keep** adds the idea to that occasion's list, with **Undo** on the card. A chat with no birthday or Christmas keeps its ideas in a list named after the person you name.

**Gift lists** is a part of Your shopping after **Watching**: one block per occasion, newest day first, with a row per idea. Under its name stands the one thing known about it: the lowest price found and its shop, the watched price, the estimate it came with, or that it is bought or given. A tap opens the idea's own page. A row's menu has **Bought it**, **Given**, and **Take it out**. **Add an idea** adds one by hand, for an existing list or a new named list. Gift lists by hand work without calendar access and without a server. Settings has **Your shopping** under **More**, with the switch **Birthday and end-of-year reminders** and **Calendars for birthdays**; turning reminders off ends the steps and keeps the lists. Under them, once something was stopped, **No reminders for** lists each stopped person, event or the end of the year with **Remind me again**, which brings its row back when its days come.

### The page of a gift idea

The first time you open an idea, Caboose looks for it in shops. Only the words of the idea go to the web search, without the person's name as the list or the birthday has it, and never who it is for or when. A name written in another form, as some languages bend it, is not found: change the words then. You can leave the page meanwhile. What was found stays with the idea, and Caboose looks again only when you tap **Look again**, where you can also change the words. What you type there goes to the web search as you typed it.

| You see | What you can do |
|---|---|
| **In shops**: the cheapest that fits, then the others, delivery counted | **Open the shop**, **Watch its price**. A tap on another row opens its shop; its menu has **Watch its price** and **Bought this one** |
| **The page you kept**: the link the idea came with stands first | The same |
| **Watched**: the product whose price is checked once a day | **Stop watching**. Watching another product moves the watch |
| **Not sure these fit** | A tap opens the shop |
| **Many things would fit**: the idea is still wide, like something for the garden | **Get gift ideas**, or **Look in shops anyway** |
| **No shop with a price found** | Other words. On Android also **Search in the browser** |
| **The web search does not answer** or **The look was cut short** | **Try again**, on Android also **Search in the browser**. Prices from an earlier look stay, with their day |
| **Web search is off** | **Add a link**, or **Turn on web search**. On Android also **Search in the browser** |

**Bought it** asks which one you bought and ends the watch. A watch that you started yourself, or that another idea uses, goes on under **Watching**, and the line below says so. The same holds for **Stop watching** and **Take it out**. The page then shows only that product with its price at the time. **Not bought** brings the shops back. Caboose never buys anything: **Open the shop** opens the shop's page in your browser.

Without calendar access there is no offer from the calendar and no steps, while lists by hand still work. Without a server **Gift ideas** waits as every chat does. Without web search ideas have no price ranges.

## In Your turn

| Row | When | Actions | Counted |
|---|---|---|---|
| **Parcel from Voltwerk today** | A mail names today as the delivery day and the parcel is not received | **I have it** and **Track** when there is a link | No, and no notice of its own |
| **Last day to return** | From three days before the last day until it, unless **Keeping it** | **Keeping it**, **Return it** (opens the shop's return link or a draft chat) | Yes, in the morning notice |
| **Ask Voltwerk about your order** | The day after the last expected day passed with no mail moving the step, not received, not written or set aside | **Write the mail**, **I have it**, with **Later** in the row menu | Yes |
| **Tell Voltwerk it did not come** | After **It did not come**, until a later mail or **I have it** | **Write the mail**, **I have it** | Yes |
| **Parcelway asks for customs**, **Pick up at the parcel shop by Wed 23 Dec**, **Sign for it** | A checked carrier mail asks the person to act, with or without a day | **Track**, **Done** | Yes, in the morning notice |
| **A deal** | A deal that is not looked at and not later | **Look**, **Later** | Yes |
| **Still want Tern NV2 2 TB?** | A watch group is 6 months old, or no deal for 3 months, and not answered for that span | **Keep watching**, **Stop watching** | No, no notice of its own |
| **A gift: Mia's birthday, Sat 16 Jan** or **End-of-year gifts** | 14 days before a yearly all-day event in the chosen calendars through the day, or from 1 December to 25 December for the end-of-year row, unless **No gift this year** or stopped for good | **No gift this year**, **Gift ideas**, with **No gifts for Mia**, **Stop reminding me about this** or **Stop end-of-year reminders** in the row menu | Yes, in the morning notice |

On a locked phone the rows say "A parcel today", "A day to return something", "An order to ask about", "A parcel needs you", "A deal from your watches", "A watch to look at" and "A gift to think about", never the product or shop. Without a mailbox no **Ask Voltwerk about your order** row is offered, since no mail can move the step.

## What is never done

Caboose never buys, pays, bids or fills a basket. It never signs in for you and never keeps a password. It never writes to a seller without your OK, never uses a discount code, never shares your address with a seller, and never adds affiliate links or takes money from a shop for showing it. It never reads a shop or carrier page in the background by code whose terms or robots rules forbid it; it does not read the carrier's tracking page to move a step. Tracking and shop pages open only on your tap. No check sends your watches or prices to your server or to a shop; the shop sees only the page request your watch makes. Watches, prices, orders and their entries stay on the phone, and in a locked backup as folders do.

## On iPhone

Daily watch checks run as a `BGAppRefreshTask` (`is.roundhouse.caboose.shop`), scheduled for the next morning after each run. iOS decides the exact moment and may run it later or skip a window, so there is no fixed check time promised. Opening **Your shopping** also checks any active watch that was last checked more than 12 hours ago.

The same round 1b features are on the iPhone with iPhone sheets and menus. A product name searches the web with the configured service or free chain, and a shared link in a chat shows the same **Watch its price** and **Check this listing** row above the composer. The shop tool is the app's own tool at the end of the list, level auto, and is not offered to a Timetable run. The six round 1b seeds `share`, `shops`, `group`, `piece`, `alert` and `listing` open the same screens, and the gift seeds `gift_offer`, `gift_turn`, `gift_ideas` and `gift_lists` open the gift states, with `gift_page` and `gift_page_off` for the page of a gift idea, `gift_calendars` and `gift_settings` for the calendar sheet and Settings, and `gift_stopped` for Settings with occasions stopped for good; see [Debug launch flags](../reference/debug-flags.md).

## On Android

Watches from a shared link open from the share sheet, and a shared link in a chat shows the **Watch its price** and **Check this listing** row above the composer. The shop tool is the app's own tool with a fixed description, level auto, and never runs in a Timetable run. The board's **To look at** group holds **Still want this?**. Debug seeds `share`, `shops`, `group`, `piece`, `alert` and `listing` open their screens, and the gift seeds `gift_offer`, `gift_turn`, `gift_ideas` and `gift_lists` open the gift states, with `gift_calendars` and `gift_settings` for the calendar sheet and Settings, and `gift_stopped` for Settings with occasions stopped for good; see [Debug launch flags](../reference/debug-flags.md).
