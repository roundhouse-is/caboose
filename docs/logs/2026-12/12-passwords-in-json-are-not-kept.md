---
type: Log Entry
title: "Passwords in JSON, and those sent to a connected server, are not saved with a chat."
description: "The rules for saved steps now find secrets in JSON and in the arguments of calls, and earlier chats are gone over once more."
tags: [log, update]
kind: Update
status: stable
---

A password, code or key in JSON from a connected server is not saved with a chat, and neither is one that was sent to such a server. Chats from before are gone over once after the update. See [what is not kept](../../architecture/context-engine.md#what-is-not-kept).
