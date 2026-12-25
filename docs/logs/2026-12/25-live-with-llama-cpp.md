---
type: Log Entry
title: "Live finds a voice model on your own computer"
description: "Adding a llama.cpp server offers Live voice at once, and Voice in Settings says what Live talks with, on both phones."
tags: [log, live, voice, servers, android, ios]
kind: Fix
status: stable
---

- **Found while you add it**: the page for adding a server looks for live voice and offers it with the other jobs. Before, a server that had no job yet was never looked at, so **Live voice** was missing in Settings. See [Realtime voice](../../architecture/realtime-voice.md).
- **Voice says what Live talks with**: the model and its server, with the choice one tap away. The line about a missing voice is about reading aloud, and is there only when no server has one. See [Voice in Settings](../../architecture/speech.md#voice-in-settings).
- **It reads aloud too**: a model on llama.cpp that has voices can read answers aloud, and is offered under **Who speaks**. It does so only when you pick it: what read aloud before stays.
- **Fewer empty answers**: on such a server the voice model is no longer told about tools that only the chat model has. LFM3-Audio said "I need to look that up" to plain questions.
