---
type: Log Entry
title: "Live waits for a model that loads"
description: "Live says Starting while the server loads the voice model, and no longer gives up after 15 seconds."
tags: [log, live, voice, android, ios]
kind: Fix
status: stable
---

A voice model that is not in memory can take longer than 15 seconds. Live now says "Starting" as long as the server says that the model loads. Closing Live ends the wait. After three minutes Live says that it did not start. See [Realtime voice](../../architecture/realtime-voice.md#the-session).
