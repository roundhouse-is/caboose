---
type: Log Entry
title: "Tools and prompt in small windows, measured"
description: "What the head of a chat takes at each window, where it is rewritten, and four options for small windows."
tags: [log, design, context, tools]
kind: Update
status: stable
---

[Tools and prompt in small windows](../../design/small-windows.md) is new. At 4k the head takes close to half the window and no tool can be added; every added tool rewrites the head in windows up to 32k. It proposes counting what is really sent, short written descriptions, a head frozen per chat with later tools called by reference, and all tools at once where they fit.
