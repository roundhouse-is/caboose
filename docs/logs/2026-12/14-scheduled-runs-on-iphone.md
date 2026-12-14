---
type: Log Entry
title: "Scheduled runs on iPhone"
description: "The iPhone app has the Timetable: a run is described in a sentence, sends a notification at its time and keeps its last runs."
tags: [log, update]
kind: Update
status: stable
---

A person describes a run in plain words, sees the draft and adds it. At its time a notification comes, and a tap runs it. iOS may start it by itself after that, opening Caboose does too, and a Shortcuts automation starts it without a tap. Each time is run once. Missed times are one line in the list of runs. A run that needs an OK waits and goes on when it is opened. See [Timetable on iPhone](../../usage/timetable.md#on-iphone) and [how it is built](../../architecture/scheduling.md#on-iphone).

The keys of the server and of a search service can now be read on a locked iPhone after its first unlock, because a run can start then.
