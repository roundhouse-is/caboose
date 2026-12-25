---
type: Log Entry
title: "Invoices you sent, and receipts with all their fields"
description: "An invoice that the person sent is no bill to pay, and a receipt keeps its name, sum and day."
tags: [log, bills, folders, mail, android, ios]
kind: Fix
status: stable
---

# Invoices you sent, and receipts with all their fields

Your bills showed an invoice that the person had sent to a customer as a bill to pay, and it had no name. Plain receipts had none either, nor a sum or a day.

The model had read all of it. It gave the fields as keys of the one entry of the paper, and the app read them only as entries of their own, so they were lost. The reading now asks for the keys and finds the line of the paper that each stands in.

The reading of many mails does not notice who wrote an invoice. So each open bill is looked at once more, with the addresses that its mail went to. When these leave a doubt, Caboose asks "Did you send this invoice?", and keeps the answer for that company. See [An invoice that you sent](../../design/bills-folder.md#an-invoice-that-you-sent).

An invoice whose mail says that the card was charged is paid, and one that will be charged is a direct debit.

A bill that nobody could name now asks to be looked at before it is paid. Its name leaves out the address of the shop, sums have a comma at the thousands, and two mailboxes with the same words before the @ are told apart by their domain.
