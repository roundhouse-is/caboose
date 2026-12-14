---
type: Log Entry
title: "The iPhone listens by itself"
description: "On iPhone, Live works on a server that only chats, with the speech model that Android has."
tags: [log, update, ios]
kind: Update
status: stable
---

When the server cannot listen, Live offers **Listen on this iPhone**: one download of 672 MB, after which the iPhone writes down what is said in 25 languages. The sound stays on the iPhone. **Who listens** in Settings shows who does it, with a choice where both can and **Delete**. Where the server listens, it goes on doing so, and the iPhone steps in with the same recording when the server fails.

Model, files, order and limits are those of Android. The runtime is sherpa-onnx in the release of its makers for iOS, the first code of others in the iPhone app. The app grew by about 9 MB to download and 25 MB on the iPhone. iPhones with less than 6 GB of memory are told that they cannot.

[Voice](../../usage/voice.md#who-listens) says how it works for the user, and [Speech](../../architecture/speech.md#the-iphone-listens) how it is built.
