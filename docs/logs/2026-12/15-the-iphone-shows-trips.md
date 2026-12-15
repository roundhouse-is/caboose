---
type: Log Entry
title: "The iPhone shows trips"
description: "A folder with two bookings shows the trip by itself on iPhone, as on Android, and adds it to the calendar after one yes."
tags: [log, update]
kind: Update
status: stable
---

A folder whose mails hold at least two bookings with a day and a place shows the trip by itself on iPhone. What comes next stands on top, with the mail it is from, and below it each day with its times, places, booking numbers and seats. Times are those of the place. A time that changed stands beside the old one, struck through, and a change that leaves less time for the next flight says so. Days that are over are folded away.

The bookings are read as on Android: the booking data of a mail first, then what the model read, held against the words of the mail. The shared trip cases in `folders.json` pass in Swift.

**Add to your calendar**, in the menu of a booking, shows the events on the card of the calendar tool and asks once. The menu at the top does it for the whole trip. Nothing is written before that yes.

Passes and tickets are not there, since the iPhone keeps no papers yet. [A trip](../../usage/folders.md#a-trip) says how it works for the user.
