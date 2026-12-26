---
type: Log Entry
title: "Live keeps a second question"
description: "Speaking again while Live looks something up no longer loses the first question, on both phones."
tags: [log, live, voice, android, ios]
kind: Fix
status: stable
---

- **The first question is answered**: who spoke again while Live looked something up was asked to say it again, and nothing was answered. Now the answer comes, and then the second question has its turn. See [Words during a look-up](../../architecture/realtime-voice.md#words-during-a-look-up).
- **A remark changes nothing**: "This is the best." to somebody beside you is no question.
- **"Never mind" ends the look-up**, and "No, I meant the bakery" looks that up instead.
