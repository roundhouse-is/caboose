---
type: Log Entry
title: "Android makes up no model names"
description: "A server with an empty model list is asked only for the models that a person named."
tags: [log, update]
kind: Update
status: stable
---

A server that answered with an empty model list was asked for `image`, `transcribe` and `tts`, which it may not have. On Android, pictures and speech now wait there for a name in Settings. See [features follow the server](../../usage/capabilities-follow-the-server.md).
