---
type: Log Entry
title: "A run that Android stops goes on where it was"
description: "A run of the timetable on Android that is stopped in the middle goes on in the same chat and does nothing twice. A step that may have been done already is shown with Do it again."
tags: [log, timetable, android]
kind: Fix
status: stable
---

| Repaired | What it was |
|---|---|
| [A run that Android stops](../../architecture/scheduling.md#a-run-that-android-stops) | Android ends a long job, or the whole app, and starts the run again. It began from the top in a new chat, so a reminder or a calendar entry could be made twice. Now it goes on in the same chat from what was said and done |
| A step that was cut | One that only reads is done again. One that changes something, such as a mail, is not: the chat says "This may have been done already." with **Do it again** |
| A server that went away in the middle | The run ended as "did not run". Now it waits and goes on from its steps. A refused key ends it at once |
| A run that never ends | It was started again without a limit. After three starts Caboose gives it up and says so |
