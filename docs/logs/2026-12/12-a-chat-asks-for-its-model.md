---
type: Log Entry
title: "A chat asks for its model when nobody named one"
description: "On a server without a model list, Android no longer sends the name auto by itself."
tags: [log, update]
kind: Update
status: stable
---

On a server without a model list, a chat with no chosen model was sent to `auto`, which the server may not have. The app now asks for a name and sends nothing before that. See [features follow the server](../../usage/capabilities-follow-the-server.md).
