---
type: Log Entry
title: "The ticket is there when the inspector is"
description: "On the day of the train the first card of a trip folder has the code and Show ticket; the full screen has its name, all its trains and everyone on it; a train that the ticket does not cover has I have one."
tags: [log, folders, trips, tickets, android, ios]
kind: Update
status: stable
---

Issue #95, on Android and iPhone. The rules are in [Boarding passes and travel tickets](../../design/trip-folder.md#boarding-passes-and-travel-tickets).

| Part | Now |
|---|---|
| Next booking card | It shows the code of the journey and **Show ticket**, for a flight **Show pass**, until the arrival. The ticket card below has only the other tickets |
| One code | It has every train that it covers. It is over two hours after the last one arrives |
| Several codes | They are matched only by what their paper says itself. One that is not clear names no train and nobody, and says "Compare: this code may be for something else.", also when the paper has a concert or a hotel beside its trains |
| Vouchers | The code of a voucher for a hotel, a car, a table or an event is no ticket for the train of its mail, unless the paper prints the day and the time of that train |
| Name | "Way out, today", from what the terms read. "1 of 2" is only for a screen reader |
| Full screen | Everyone on the ticket with coach and seats, and **Also have ready** with a photo ID and the order number. It holds on to the ticket when the list changes |
| First ticket | By time: out in the morning and back in the evening opens the way back in the afternoon |
| Web links | A link printed beside the code of a ticket is no ticket |
| Time to go | **Show ticket** in place of **Directions**, when the code of the journey is kept. It asks for the unlock and opens the full screen |
| A train that is not covered | No **Show ticket**. Its step has **I have one**, on the page and in **Your turn** |

`TicketDesk` decides which ticket belongs to a booking, for the list by day as well. Shared cases for both phones are in `boarding-passes.json` and `actions.json`. `TicketKept` reads for a notice what the scan kept, and never scans.
