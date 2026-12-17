---
type: Log Entry
title: "Caboose helps set itself up and fix itself"
description: "A design for answering questions about the app itself from its real state, with fixes behind the usual gate."
tags: [log, design, settings, approvals]
kind: Update
status: stable
---

[Caboose helps set itself up and fix itself](../../design/self-help.md) is the design for questions such as "Why does search not work?" or "Why did my morning run not come?". A read tool, `app_status`, gives the model the state of one part of the app from the code that draws its screen, with its last fault. The app shows the same facts as a card with the fix and the way to the screen. Fixes said in words go through the usual gate, and a key or a sign-in is only ever taken on its screen. Nothing about the state goes into the system prompt or the tool block.
