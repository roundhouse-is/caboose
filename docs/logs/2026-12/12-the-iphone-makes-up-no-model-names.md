---
type: Log Entry
title: "The iPhone app makes up no model names"
description: "Only a name that a person chose or the server stated is sent."
tags: [log, update]
kind: Update
status: stable
---

A server without a model list was asked for `image`, `transcribe` and `tts`, which it may not have. On iPhone pictures and speech now wait for a name in Settings there. When a server stops listing `auto`, the chat asks for a model and does not move to the first one in the list. See [what the app offers](../../usage/capabilities-follow-the-server.md).
