---
type: Design
title: "Waiting work: keep first, read later"
description: "What Caboose keeps on the phone when the server is away: a receipt, a paper or a mail is in its place first and a small waiting list reads it later, one bad item never holds up the rest, and the order look follows arrival, not the day in the mail header. Android and iPhone, slice 1 built."
status: draft
tags: [design, shop, shopping, mail, receipts, waiting, android, ios]
---

# Waiting work: keep first, read later

An order and its parcel never came into Your shopping. Adding the receipt by hand made the sheet jump back to its start, the fault showed behind the sheet, and the PDF was gone. The cause was one habit in the code: ask the server first and keep the result after. When the server is away there is nothing to keep. This page replaces that with keep first, read later. All names, shops, parcels and amounts here are invented.

Mockups of the slice 1 screens are in `design/waiting-work/` (`s1` frames). The `s2` and `s3` frames show parts of slice 2 (such as Try now and Fill it in) and are only there for context.

## The rule

**Keep first, read later.** What you give Caboose is in its place at once, and the reading waits for the server. One short list on the phone holds what still has to be read. It goes on by itself, one item at a time, and a bad one never holds up the rest. You hear of it in the row that waits, in one line for the screen, and when you must do something.

Not proposed: storing failed requests and sending them again. They would arrive out of date, and some send or change something. Only what it is, since when, how often it failed and when it is next waits; never the request.

## What was found

| Finding | Code today |
|---|---|
| Receipt by hand | Android went back to the choices and said nothing; the fault showed behind the sheet once it was closed. Both phones threw the file away on a fault, and every receipt counted as Received, so an invoice of a parcel on its way looked like an order that had arrived |
| Android: one bad mail ends or empties a look | One error in one mail ended the whole order look (`ShopLook.kt`), and an answer that could not be parsed ended that mail for good |
| Android: a mail that arrives late | The look compared the day in the mail's own header with the last look. A mail written at 10:00 that a forwarding service delivered at 10:20 was never read, and a mail forwarded by hand had the day of the original |
| Android: mails with a list header | Left out before their body was read, although the model could decide, as it does on the iPhone |
| iPhone: no permission to notify | The look for new orders stood behind the notification permission, so without it the look never ran |
| iPhone: a failed mail | A mail that failed or gave an answer that could not be parsed was still marked done, because the look moved its start past it |
| Search words | Each phone and each look kept its own list; "Paket" was missing on Android |

## Receipts: keep first, read later

The sheet no longer reads a receipt. A picked photo or PDF is stored on the phone in its own order row, then the sheet closes and the row says **Waits to be read**. The waiting list reads it later. Closing the Android sheet while the file is kept no longer cancels the work or removes the file.

- Your space and unreadable paper are the only cases where nothing is kept. The sheet says so where you are, and no empty row is left behind.
- The same file twice is one receipt. The file is compared with what is already on the phone.
- After reading, the result is written together with taking the entry off the list, so nothing is made twice.
- A receipt is marked Received only when the paper says the goods were handed over or it is a receipt for what the person has. An invoice or an order still on its way is an order, not received.
- When a read finds an order number the paper prints, the paper joins that kept order by number and its own row goes away. A second photo of the same paper finds the same order the same way.
- On the page of a waiting receipt: it is kept on this phone and waits for the server, with **Take it out**. Taking it out removes the receipt and its file, with Undo.
- A waiting row shows "Receipt added today, 14:05" on the day it was added, and "Receipt of Tue 22 Dec, 14:05" from the next day on. Its second line is "Waits to be read".

## The small list

One table on each phone, one job, and one function for each kind that answers **done**, **server away** or **no use**. Receipts and order mails come first. Others move in when their screen is touched anyway.

| Question | Rule |
|---|---|
| What is kept at once | What the person gives: the file or the mail, as a row in its place, before anything is asked. What Caboose finds itself: only where the mail is, not its text |
| What waits | What it is, since when, how often it failed and when it is next. Not the request itself |
| Server away | A short check comes first. No answer: the round ends, nothing counts as a failure, and it can wait for weeks |
| One bad item | The server is there but this item gives an error, no use or 90 seconds of nothing. That counts. The next item goes at once |
| How often | A bad item is tried again after an hour, then after a day. Then it stops |
| Order | What the person gave before what was found, the oldest first. One at a time |
| App killed | The row is there already. An item that was being read counts one failure, so a file that crashes the reader stops after three |
| Same thing twice | One entry for each file or mail. The result is written together with taking the entry off the list |
| Remove | **Take it out** on its page, with Undo. The entry goes with it |
| Backup, two phones | The list is in the backup with its tries set to none. A receipt added by hand stays only on the phone where it was added |

### When it goes on

| When | Android | iPhone |
|---|---|---|
| App open | At once on opening, when a network or a VPN comes up, and when the next try is due | The same, also when the server comes back and at the next due time while the app stays open |
| App closed | A job that needs a network, after 1, 5, 15 and 60 minutes, then every 6 hours. Android may delay it and gives a run about 10 minutes | Only the background time iOS gives: up to 30 seconds at a time, longer only while the phone lies idle |

WorkManager runs the Android job and BGTaskScheduler plus the app's own run handles the iPhone. Starts come from events (app active, network or server back, the next due time), not from a polling loop.

## Order mails and the look

Both phones look for new order and parcel mails by arrival, not by the day in the mail's own header. The mailbox search starts two days before the last look, and mails already dealt with are left out. One list of search words is shared by both phones, "Paket" included: order, bestellung, shipping, shipped, dispatch, versand, parcel, paket, delivery, lieferung, tracking, sendung, invoice, receipt, refund, return, retoure, alert, alarm, preisalarm, preiswecker, price.

- Android no longer drops mails with a list header before reading their body; the model decides, as on the iPhone. Costs more readings.
- One bad mail neither ends nor empties a look. A mail that cannot be read or parsed goes on the dealt set and on the small waiting list, which tries it again; the next look does not read it again.
- iPhone marks a failed or unparseable mail as not done, and the look runs also without permission to notify.

## The screens of slice 1

| Screen | What it shows |
|---|---|
| Add to Your shopping | A receipt or invoice, a watch (later also an order mail and a parcel number). One list, flat |
| A receipt or invoice | The file stays on the phone; the server gets the picture once, to read it. Camera, Photos, File. Storage full and unreadable files are said here; the sheet closes as soon as the file is stored |
| Your shopping, file kept | The receipt stands where an order will stand: "Receipt added today, 14:05" and "Waits to be read". A quiet line on the sheet closed says "Receipt kept" with Undo |
| The waiting receipt, open | "It is kept on this phone and waits for your server." with **Take it out**. Later slices add Try now and Fill it in |
| Both phones | Light and dark, normal and largest text |

## Words

New strings in slice 1: "A receipt or invoice", "A photo or a PDF", "It stays on your phone. Your server gets the picture once, to read it.", "Waits to be read", "Receipt added today, 14:05", "Receipt of Tue 22 Dec, 14:05", "It is kept on this phone and waits for your server.", "Take it out", "This receipt is here already", "Receipt kept", "This phone has too little free space for the paper." and "Nothing was kept. Make some room, then add it again."

## Later slices

| Slice | What it adds |
|---|---|
| 1. Stop the losses | This page: receipt kept first, read later, the small list and its job, safe order look, one word list |
| 2. Waiting, said well | The status line with its causes, Try now, Fill it in, could not be read, many in one row, Your turn for a refused key |
| 3. The missing order | A parcel without an order, an order mail, a parcel number, honest Find them, mails that could not be read, Keep as an order |
| 4. Folder papers and health | Papers move onto the list, also without a mailbox |
| 5. Letters and bills in a chat | A waiting card in the chat, price alert mails |

## Tests

Shared vectors live in `android/app/src/test/resources/shopping.json`, read by both phones:

| Area | Cases |
|---|---|
| Receipts | `receipts`: received only when the paper says so, invoice with order number, product name refused as a number |
| Look | `lookTerms`: one word list with Paket; `lookWindow`: two days before the last look's local day, by arrival |
| Waiting | `waiting`: first failure waits an hour, second waits a day, third stops; due times; person-given before found and oldest first |

Each phone also tests its own store and job: the same file twice (also after reading a photo), a file kept while the sheet closes, a failed read, a kill during reading counts one failure, a kill during adding is repaired at start, take out with Undo, a paper with only a shop stops waiting, joining a known order by number, server away in the middle of a read and during the picture step, the job id in Info.plist and the add starting a round, two rounds writing one receipt once, a bad item's ladder and the away ladder, and the order look on a late or forwarded mail, a list header, one bad mail that does not end the look, a handled mail read once, an unparseable answer, and the look running without notification permission. Both phones open an old database with rows, migrate it, and read the rows back.
