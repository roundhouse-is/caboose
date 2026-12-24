---
type: Log Entry
title: "A scheduled run is told that it is one"
description: "The message of a run says that it is one run of a saved task, an answer that only asks gets one more try and then needs you, and a drafted run leaves out when and how often."
tags: [log, timetable, prompt, android, ios]
kind: Fix
status: stable
---

A run whose text begins "Every morning" was answered with "Shall I set this up?", which nobody could answer, and it still counted as done.

| Part | Now, on both phones |
|---|---|
| Prompt | The message of a run carries [a fixed line in its tail](../../usage/timetable.md#what-a-run-is-told). The system prompt is unchanged |
| Answer | A decision model says whether it only asks. One more try if nothing was changed, sent or paid, then **needs you** |
| Draft | The text says what to do in one run. The repeat and the time hold the rest |
| Your next message | Settles a run that needs you in that chat |

The words and limits are in `run-told.json`, which the tests of both apps read.
