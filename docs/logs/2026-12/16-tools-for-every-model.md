---
type: Log Entry
title: "Tools for every model"
description: "Tools go in strict mode where the server says it holds calls to their schema, and a model that takes no tools gets them in words."
tags: [log, update, android, ios, tools]
kind: Update
status: stable
---

Where the list of a server states that a model holds its answers to a schema, as Roundhouse does with `caps.structured_output` for a local model and OpenRouter with `structured_outputs`, the tools now go in strict mode: every object closed, every property required, an optional one as nullable. Calls then come well formed. A server that refuses the word gets the same request once more without it, and the phone remembers that for a day. The block is the same bytes in every turn.

A model that takes no tools, because its list says so or its server refused them, now gets them in words: a fixed part of the system prompt says how to write a call and lists the tools. The calls run with the usual approvals, and the results go back as a message. The words are made once for a chat and its model, so the head of the prompt stays the same. A model whose tools were refused in the first round of a turn gets them in words in that same turn.

The line "This model can't use tools here" now stands only when even that failed twice in a day. Both phones do the same, with the same bytes.

[Tool calling for any model](../../architecture/tool-calling.md) says how it works, and [features follow the server](../../usage/capabilities-follow-the-server.md#a-model-without-tools) what you see.
