---
type: Log Entry
title: "Live says only what was done"
description: "Live no longer says that a reminder is set when nothing was set, and the day it says is the day of the reminder."
tags: [log, live, voice, android, ios]
kind: Fix
status: stable
---

- **Nothing is claimed**: when an answer says that something is set, sent or changed and nothing was, the model gets it back once before it is spoken. When it says so again, Live says "That did not work. Nothing was set, sent or changed."
- **The day is the right one**: an answer that names another day than the reminder has gets the day of the reminder.
- **A second request counts too**: "that is set too" is checked against what was really set in the talk.
- **What waits for a tap is not done**: Live says so, such as for a timer while the phone is locked.
- **Your own words count**: the time that you said goes to the chat model beside what the voice model made of it. "Quarter past eight" had become 4:30.
- **Tomorrow is the next day**: it was the day after in some answers.
- **It waits only where it has to**: a plain answer is spoken as it comes. A reminder is spoken when its day is checked.

See [Model routing](../../architecture/model-routing.md).
