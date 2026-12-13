---
type: Log Entry
title: "A model in Ollama gets more room for long chats by itself."
description: "A model in Ollama gets more room for long chats by itself."
tags: [log, update]
kind: Update
status: stable
---

When Caboose loads a model in Ollama for a warm-up, it asks for a window of up to 32,768 tokens in place of 4,096. It takes a small step first, reads what the model really grew by, and goes on only if the larger window adds 4 GiB or less. Settings such as several answers side by side are in that number. A model that is loaded, and a window somebody set, stay as they are. Chats with Ollama use its own path, which keeps the window and refuses a chat that is too long. Lemonade chooses the largest window by itself. See [use your own computer](../../usage/own-computer.md).
