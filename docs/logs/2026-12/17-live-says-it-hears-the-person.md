---
type: Log Entry
title: "Live says it hears the person"
description: "A Live turn tells the model the person is talking by voice on their phone, through the tail of the loop's message and the instructions of a realtime session, on both apps."
tags: [log, fix, android, ios, live, voice]
kind: Fix
status: stable
---

A tester asked Live "Can you hear me right now?" and the model answered "I only get the text you type; I have no microphone or audio input." Live wrote down what the person said and read the answer aloud, but nothing told the model that.

Now a spoken turn of the Live loop adds one fixed line at the tail of its user message, in the style of the other [tail lines](../../architecture/context-engine.md#rules): the person is talking by voice in Live on their phone, their words were heard through the microphone and written down by speech recognition, the answer will be spoken aloud, so answer as in a spoken conversation, briefly, and never say it cannot hear them, and a word that looks wrong may be misheard. A realtime session adds the same meaning once to its instructions, which stay fixed for the session, never to the frozen prompt of the chat.

A saved `[Spoken]` placeholder, from a realtime turn whose transcript was not written down, reads to the model in history as "[The person spoke in Live, and speech recognition did not write down their words.]", so it is not taken for typed text. The words are the same bytes on both apps, with the shared cases in `live.json`.
