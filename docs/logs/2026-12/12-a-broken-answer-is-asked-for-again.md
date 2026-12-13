---
type: Log Entry
title: "A server fault before the first word is tried once more"
description: "When a server reports a fault before anything of an answer came, Caboose asks once more by itself, and then says in plain words that it failed."
tags: [log, update]
kind: Update
status: stable
---

When a server reports a fault before anything of an answer came, Caboose sends the message once more by itself. If that fails too, the [card](../../usage/chat.md#when-an-answer-fails) says so in plain words. Before, it showed the bare words of the server, such as "missing array ]".
