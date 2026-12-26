---
type: Log Entry
title: "No tool markup in Live"
description: "A tool call that a model writes as text is not shown and not read aloud, also when it is only a part of one."
tags: [log, live, voice, android, ios]
kind: Fix
status: stable
---

Pieces such as `<parameter=text>` could reach the screen and the voice when a model wrote a call as text. They are taken out before both. See [Model routing](../../architecture/model-routing.md).
