---
type: Log Entry
title: "Several events with one OK"
description: "On Android, Caboose adds events to the calendar itself, all of them after one OK, with Undo."
tags: [log, update]
kind: Update
status: stable
---

One card lists every event with its weekday, what is at the same time, and the calendar. A weekday in the source that does not fit the date is named, and then Caboose always asks. Android's permission to change the calendar is asked for at that moment. Without it the calendar app opens as before.

[Calendar](../../usage/calendar.md#add-events) says how it works for the user, [Calendar events](../../architecture/calendar-events.md) how it is built.
