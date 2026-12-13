---
type: Log Entry
title: "The app asks for one decision at a time"
description: "The app asks for one decision at a time"
tags: [log, update]
kind: Update
status: stable
---

Two decisions at the same moment, for example from two chats, could be answered by two different models. The second one gave higher chances, so a picture or a search could start that nobody asked for. [Decisions](../../architecture/model-routing.md#decisions) now wait for each other.
