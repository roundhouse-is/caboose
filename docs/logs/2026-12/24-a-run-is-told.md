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
| Something to look at | A run that made a document, a picture or the like is done, and its answer is not judged |
| Failed second try | The first question stands, and the run needs you |
| Your turn and App status | Say that the run asked you something, not that it waited for your OK. The button is **Reply**. The group is called **Waiting for you**, which is true for an OK and for a question |
| Draft | The text says what to do in one run. The repeat and the time hold the rest |
| Your next message | Settles a run that asked you something in that chat, also when a later run has begun. One that missed an OK still waits |

The words and limits are in `run-told.json`, which the tests of both apps read.
