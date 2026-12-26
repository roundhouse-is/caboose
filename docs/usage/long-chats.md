---
type: Guide
title: Long chats
description: What happens when a chat grows past what the model handles well, and what the context meter and the summary marker mean.
status: stable
tags: [chat, context, compaction]
---

# Long chats

You do not have to watch the length of a chat.

The chat also remembers what its tools found, such as the pages and mails it read, so you can ask about them later without another search. This takes a small part of the room, and the oldest goes first. Codes, passwords and your exact position are not kept.

Once the chat fills about 70% of what its model can read at once, the app drops older tool results first. If that is not enough, it summarizes the older messages after your reply, with your chat model or with the one a Roundhouse has for such short jobs, and keeps the latest few as they were. A line reading "Earlier messages summarized" marks where this happened. Your messages stay in the thread; only what the model receives changes.

A model on a slow computer can take minutes to read a long chat. The app measures this and summarizes earlier there. With a model that has a very large window and reads fast, a chat can grow much longer before anything is summarized. There is nothing to set.

Kept as it was, not summarized: skills loaded earlier (by name, so the model can load them again), the names of attached files (it can still read their pages), an unfinished research brief, pinned memories, your standing instructions and your approvals. Approvals are settings, so "always allow" and auto mode are unaffected.

If the server refuses a turn as too long, the app drops older tool results, then summarizes once, and sends the turn again. If it still does not fit, you get an error and the chat is left as it was: start a new chat. A model with a larger window, set in Settings before you start it, holds more. The app remembers the limit the server named for that model for a week.

When a chat moves to a model with a smaller window and is past the point where that model's chats are summarized, the app summarizes first, before the next message is sent.

A [temporary chat](temporary-chat.md) is summarized in memory only. Nothing of it is saved.

On iPhone it is the same. When a message has to wait for the summary, the chat says "Summing up the older messages".

Settings, **About** shows how much the last answer read and how much of what fits that was. On iPhone it shows how much was read.
