---
type: Log Entry
title: "The iPhone starts the model while you type"
description: "On the iPhone, a program on your own computer loads the chat model when you begin to type, as on Android."
tags: [log, update]
kind: Update
status: stable
---

With Lemonade, Ollama or LM Studio, the iPhone asks the computer to load the chat model with the first character you type, so the message does not wait for the load. It does this once for each state of a chat and again after four minutes, never on mobile data, while an answer is being written, in Live or for a picture, nor for a model that the program passes on to a service. It sends no text. Unlike Android it does not let the model read the chat early, so the first word of a long chat still waits for that. See [own computer](../../architecture/own-computer.md#on-iphone).
