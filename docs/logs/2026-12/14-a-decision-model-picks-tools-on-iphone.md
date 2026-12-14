---
type: Log Entry
title: "A decision model picks tools on iPhone"
description: "Where a chat on iPhone lacks a tool, the decision model says before the first round which one the message needs."
tags: [log, update]
kind: Update
status: stable
---

Most chats on iPhone have every tool from the start, and for them nothing changes. With more tools of services than fit, or in a small window, some were only named in `more_tools`, and the measurements show that a chat model seldom asks for one. Where the server of the chats has a decision model, it is now asked first, with the questions and limits of Android.

A tool that was added stays in the chat, so the prompt keeps its bytes between turns. Without a decision model nothing is asked and no words are searched for hints.

[The context engine](../../architecture/context-engine.md#which-tools-a-chat-carries) says how it works.
