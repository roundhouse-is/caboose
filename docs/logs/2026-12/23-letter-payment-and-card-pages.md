---
type: Log Entry
title: "Payment reminders keep their amount and Pay it"
description: "A payment letter shows the sums it prints and asks for one tap to confirm, the confirmed sum is the bill, and chat finds the pages of its letter and bill cards."
tags: [log, update]
kind: Update
status: stable
---

A payment reminder scanned with **Scan a bill or letter** counts as owing, with or without a money item, and keeps **Pay it** when an account, a biller or a payment code was found. The card shows the amounts of the pay sentence and of the line of the total, each with its currency and the line it stands in.

An amount that the app found itself is never shown as sure. One amount is a **Confirm €84.30** button, several are a button each, and **Change amount** takes a wrong tap back. The one amount that the app showed as sure before stays sure. An amount with a gap that cannot be read safely is never shown in part: its line stays and the person types the sum. Earlier drafts tried to tell from the sentence which sum is the right one. They kept giving wrong sums as sure, so the person decides.

The confirmed sum is the amount of the bill. When the paper reads another one, the bill marks its amount to compare and never replaces the confirmed sum in silence, also after **Try again**, a second `bill_read` or a backup. The amount, its compare mark and the code or link that pays it change in one place on both phones: a changed amount drops the old code and link, so only the sum on the card can be paid. When the code and the print differ, the bill pays the sum of the one that the person picks, and a UPI or Swiss code without a sum of its own stays with a changed amount.

`letter_read` and `bill_read` look at the user's papers and at this chat's letter and bill card pages in one list, newest first, at most twelve together, without another chat or a locked Health folder. A short line in the tail of the newest user message says which card is above it, with no sender, amount or account, and only when one of the two tools is offered in that turn. The prompt prefix stays byte for byte the same.

At the largest text the heading of the letter and bill cards on the iPhone wraps between words.

See [Letters](../../architecture/letters.md), [Bills](../../architecture/bills.md), [Bills on iPhone](../../architecture/bills-on-iphone.md) and [What a letter wants](../../usage/what-a-letter-wants.md).
