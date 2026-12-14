---
type: Log Entry
title: "The phone listens by itself"
description: "On Android, dictation and Live work on a server that only chats, with a speech model that the phone loads once."
tags: [log, update]
kind: Update
status: stable
---

When the server cannot listen, the microphone and Live offer **Listen on this phone**: one download of 672 MB, after which the phone writes down what is said in 25 languages. The sound stays on the phone. **Voice** in Settings has **Who listens**, with **Delete**. Where the server listens, it goes on doing so, and the phone steps in with the same recording when the server fails. Both flavors have it.

The model is Parakeet TDT 0.6B v3 by NVIDIA, chosen from published numbers, on sherpa-onnx. It runs in a process of its own, so a model that hangs is ended without the app. The app grew by about 10 MB. Phones with another chip than 64-bit ARM or less than 6 GB of memory are told that they cannot.

[Voice](../../usage/voice.md#who-listens) says how it works for the user, [Speech](../../architecture/speech.md#who-listens) how it is built, and [Speech on the phone](../../design/speech-on-the-phone.md#hearing-as-built) why this model.
