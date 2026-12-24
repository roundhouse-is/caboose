---
type: Log Entry
title: "Live with a server that hears no turns"
description: "A server that states no turn detection, such as llama.cpp, was refused for Live. Now the phone finds the end of speech itself."
tags: [log, live, voice, realtime, android, ios]
kind: Update
status: stable
---

The [realtime voice](../../architecture/realtime-voice.md#a-server-without-turn-detection) page has a new section on a server without turn detection: the phone sends only what the person says, says where it ends, and puts the chat's turns in the instructions. A session that states no turn detection is no longer a refusal by itself.

Settings and Live now say when a model did not start and another way or model is used.
