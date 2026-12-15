---
type: Log Entry
title: "Trips remind on iPhone"
description: "A folder on the iPhone tells you of each booking the evening before, and of a later mail that moves or cancels one, as on Android."
tags: [log, update, ios, folders]
kind: Update
status: stable
---

A folder on the iPhone now tells you of a flight, a train or a stay the evening before: "Flight NV 412 tomorrow, gate closes 07:35". iOS shows it at its time, because Caboose plans it ahead with the other reminders. When a later mail moves or cancels a booking, the next look says so: "Flight NV 412 tomorrow moved from 08:05 to 08:40" or "Flight SL 808 tomorrow is cancelled". A change that leaves less time for the next flight or train says that too. When a booking changes in its last 24 hours, there can be one more notice that day, and the switch **Reminders** says so.

On a locked iPhone that names nothing, the notice only says "A booking from a folder is tomorrow" or "A booking from a folder has changed".

The rules are those of Android, and the shared trip reminder cases in `folders.json` pass in Swift.

[Folders](../../usage/folders.md#on-iphone) says how it works for the user, [Folders](../../architecture/folders.md#on-iphone) what is different on iPhone.
