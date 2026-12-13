---
type: Log Entry
title: "Longer chats before a summary"
description: "A chat may fill 70% of the window of its model, and more or less of a large one as the model reads fast or slowly."
tags: [log, update]
kind: Update
status: stable
---

On Android a chat was summarized at a fixed step, which left up to two thirds of the window unused. It now fills 70% of it. In a window above 128k it stays at 92,000 tokens until Caboose has measured how fast the model reads, then it grows with that. Where reading is really slow, the summary comes earlier. Attached files and what tools said keep the room they had. See [How fast a model reads](../../architecture/context-engine.md#how-fast-a-model-reads) and [Long chats](../../usage/long-chats.md).
