---
type: Log Entry
title: "The bill card asks only if you paid, and Android shows the letter"
description: "Back from the bank app the card asks one question with It did not work under it, Paid also teaches the way, and the Android letter card opens its pages."
tags: [log, update, bills, letters, android, ios]
kind: Update
status: stable
---

Back from the bank app the Android card asked two questions, first about the details or the code and then about the payment. Now both phones ask only "Did you pay it?", with **It did not work** as a small action under **Not yet** and **Paid**. On Android **Paid** also keeps that the way works for this bank app, **It did not work** keeps that it failed, and **Not yet** keeps nothing. [Bills](../../architecture/bills.md#handing-over) has the table. Cards of 0.15.2 that wait for the old answer show the new question.

Three things changed with it on Android. An answer no longer teaches a bank app that was chosen after the hand-over, nor the chosen one after a public link. A public link that failed can be said to have failed. **Open again** uses the same way as before. The iPhone keeps nothing about a way, since the person picks the app in the share list each time, and so it does not promise another way for the next bill.

**Show the letter** is on the Android card of [a letter](../../usage/what-a-letter-wants.md) too, in the place it has on the iPhone. A letter kept in a Health folder opens after the lock, and its open pages close when the app comes back after the five minutes. The iPhone opened such a letter without asking and does the same now. On Android the open pages also outlive a turn of the phone while the lock is open.

The app switcher of the iPhone showed the open letter, because the cover lay under the viewer. The cover now has a window of its own over every sheet and viewer, so papers opened from a health folder are covered too. On Android closing the pages in a health chat no longer brings the picture of that chat back into the app switcher.
