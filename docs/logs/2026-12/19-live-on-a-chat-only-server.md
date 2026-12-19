---
type: Log Entry
title: "Live on a server that only chats"
description: "Live was checked end to end with fake servers that list only chat models, one on chat completions and one only on Responses, and the hearing gaps were fixed."
tags: [log, voice, live, speech, android, ios]
kind: Fix
status: stable
---

Live on a server with only chat models was checked end to end on both phones with a stand-in ear and a recorded 16 kHz clip:

- **Fake server, two routes**: The list has one chat model on `/v1/chat/completions` and one served only on `/v1/responses`. Live and the microphone are offered; the phone hears the clip, the chat model answers in a stream, the phone's own voice speaks, and the turn is in the chat. Android has instrumented tests for both routes. On iPhone a UI test runs both routes and an integration test checks the phone's voice and saved turn.
- **A download that cannot start**: When all the model files are here but the model fails to start, Android offered the download again and iPhone offered **Start it**, both of which could only fail again. Both now offer **Delete download**, and the fault says to delete it and download it again. Android also remembers that the model has started, so files that never started are not taken as ready after a restart.
- **Words where the ear cannot run or the download fails**: Where Parakeet cannot fit and the phone has no speech recognizer of its own either, the screens say that a server which can listen will do, never offer a download. A failed download whose files are not all here says what to do, and the free-space and save faults say to free up space and try again.
- **Docs**: [Speech on the phone](../../design/speech-on-the-phone.md) recommendation item 2 now records that keeping speech on the phone was not an owner rule; the measured facts stay. The launch flags are in [Debug launch flags](../../reference/debug-flags.md) and the user words in [Voice](../../usage/voice.md).
