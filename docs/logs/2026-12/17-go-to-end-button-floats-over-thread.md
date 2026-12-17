---
type: Log Entry
title: "Go to the end button floats over the chat"
description: "The iPhone way back to the end of a chat is over the thread above the composer, without a solid band or a change in composer height."
tags: [log, ios, chat, layout]
kind: Fix
status: stable
---

Fixed backlog 22 on iPhone: the **Go to the end** button no longer sits in the composer's solid row, where it covered the bottom of the answer with a band. It floats over the thread at the bottom right, just above the composer, keeping its circle, surface, edge and VoiceOver label, so text shows around it in light and dark at every text size. The chips row appears only for its switches, the composer height stays the same when the button comes and goes, and the thread's bottom inset lets the last line scroll clear of the button. Updated [Caboose on iPhone](../../design/iphone.md).
