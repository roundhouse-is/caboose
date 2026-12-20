---
type: Log Entry
title: "Trip receipts come from the decision model alone"
description: "The decision model is asked about mails on a trip's days instead of a word list, and a receipt moved out of a trip joins notReceipts so it is never offered again."
tags: [log, android, iphone, folders, trips, expenses]
kind: Update
status: stable
---

Trip receipt offers no longer start from a word list. Every mail found in the trip window is put to the decision model with the trip's places and days and the mail's merchant, place, day and amount. A receipt moved out of the trip, with Not this or to another folder, joins notReceipts so it is never offered again. Without the decision model nothing is offered.
