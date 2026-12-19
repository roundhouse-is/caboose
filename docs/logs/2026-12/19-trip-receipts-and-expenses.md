---
type: Log Entry
title: "Trip receipts judged by the decision model, dismissals stick, refunds stay out of totals"
description: "Trip receipt offers need the decision model to see a travel cost on the trip days, Not these removes the card at once and never brings those mails back, and trip expenses count only trip dates with refunds shown as money back."
tags: [log, android, iphone, folders, trips, expenses]
kind: Fix
status: stable
---

Trip receipt offers on Android and iPhone now use a word match only to pick candidates. The decision model decides whether a candidate is a travel cost of this trip: taxi, ride, hotel, rail, flight, restaurant, parking, fuel or public transport, dated on a trip day or the day after, at a trip place or from a travel merchant. Online shops, subscriptions, software and home bills are left out, and without the decision model nothing is offered.

**Not these** hides the receipt card at once and keeps those mails dismissed, including when a mail has no Message-ID or a look was already under way. Expenses on a trip count only items dated from the first trip day to the day after the last, and a refund is shown as money back under its day outside the totals. The debug trip seed and screenshots use invented data only.
