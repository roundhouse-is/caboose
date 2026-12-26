---
type: Log Entry
title: "Live does the look-up it promised"
description: "When a voice model says it will look something up and does nothing, Caboose has it ask the chat model, and the answer is spoken, on both phones."
tags: [log, live, voice, servers, android, ios]
kind: Fix
status: stable
---

- **A promise is kept**: small voice models on your own computer said "Let me check your calendar", and then nothing came. Now each answer without a look-up is judged while it is heard. One that still owes you something is looked up by your chat model, and you hear the result. See [A promise without a call](../../architecture/realtime-voice.md#a-promise-without-a-call).
- **You see that it works**: Live shows Thinking and the step while it looks. Speaking or tapping stops it, and what changes something asks first, also with auto mode on, unless you clearly asked for it in your own words.
- **A question back waits for you**: "Which Anna?" or "Shall I send it?" is not taken for a promise.
- **Ending Live keeps the last exchange**, also when the answer was not finished.
- **Models that look things up by themselves** are left alone after three such turns.
- **Live voice is looked for only on servers in use**: a server that has no job, or a spare that waits for your yes, is not asked.
