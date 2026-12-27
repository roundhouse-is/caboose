---
type: Log Entry
title: "Undo of an added event stays after a restart"
description: "On iPhone the card of an event that went into a mail account's calendar keeps its Undo when the app was closed."
status: stable
kind: Fix
tags: [log, ios, calendar]
---

# Undo of an added event stays after a restart

The card said "Event added to your calendar" with **Undo**, and after the app was closed the button was gone: the way back of an event in an account's calendar was in memory only. It is [kept with the chat](../../architecture/calendar-events.md#undo) now, as on Android.

What somebody changed since stays, and the card says "Not taken back. Delete it in the Calendar app." Cards from before have no way back, so they have no **Undo**.
