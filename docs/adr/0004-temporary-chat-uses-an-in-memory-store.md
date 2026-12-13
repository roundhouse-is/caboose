---
type: Decision
title: Temporary chat uses an in-memory store
description: A temporary chat runs the normal turn loop against an in-memory database and a cache folder, and does not survive process death.
status: stable
tags: [adr]
---

# Temporary chat uses an in-memory store

## Decision

A temporary chat is chosen when the chat is created. It runs the same code as a saved chat against an in-memory Room database and a per-chat cache folder. Memory tools are left out of its tool block and its prompt, and no read or write of Nowledge Mem or local memory happens. It is discarded when the chat is closed or the app task ends, and it is lost, by design, if the process dies.

## Why

- A flag checked at each write is easy to miss at one of many call sites; a different store has no path to the saved database.
- The turn loop, tools, approvals, compaction and the rendering code stay the same, so the chat behaves as usual.
- The choice is fixed at creation, so the prompt prefix and tool block stay a pure function of the chat.

## Consequences

- No restore after a crash or a low-memory kill. This is stated in the usage page.
- The background research job and anything else that opens the saved database by itself is not offered in a temporary chat.
- Anything new that writes outside the turn loop must take the chat's store or be hidden in a temporary chat.
