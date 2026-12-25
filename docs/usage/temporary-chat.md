---
type: Guide
title: Temporary chat
description: How to start a temporary chat, what it keeps and does not keep, and when it is discarded.
status: stable
tags: [chat, privacy]
---

# Temporary chat

A temporary chat saves nothing and syncs nothing. Use it for a question you do not want in your history, your memory or Nowledge Mem.

## Start one

| Where | How |
|---|---|
| New chat | Tap the dashed speech bubble in the header. Tap it again to go back to an ordinary chat. |
| Any chat | Long-press the plus button. A screen reader offers "New temporary chat" as an action on that button. |
| Home screen | Hold the icon of Caboose and tap **New temporary chat**. |
| Search with a keyboard (Ctrl K) | **New temporary chat**. |

The dashed bubble is there until the first message. After that a chat cannot change between ordinary and temporary. What you have typed stays when you tap it. Attachments stay when you turn it on, and are removed when you turn it off. If a message already waits in the new chat, your words come after it.

In a temporary chat the bubble is filled, the header reads "Temporary", and a note under it says: "Temporary chat. Nothing is saved or synced, and it is gone when you close the app or start another chat." A plain tap on the plus button closes the temporary chat and opens an ordinary new one.

## What it keeps

| Thing | In a temporary chat |
|---|---|
| Messages and the title | Held in memory only. No row in Chats, Library or search. |
| Nowledge Mem | Not read, not written. No Working Memory in the prompt, no matching memories on a message, and no Mem tools. |
| Your other chats | Not read. The tool **Look in past chats** is not offered, and in an ordinary chat it never finds a temporary one. |
| [About me](about-me.md) | Not read, not written. The tools **Keep in About me** and **Search About me** are not offered, and the prompt does not mention them. The [parts of a job](chat.md#a-job-in-parts) cannot search memory either. |
| Messages waiting for the gateway | Held in memory with the chat, and gone with it. They never join the saved queue. |
| Photos, the words of files, pages of a PDF and generated images or audio | Kept in a cache folder of this chat, which is removed when the chat closes or at the next start (a hard kill leaves them until then). They are not in Chats, Library or a backup. Saving an image to Pictures is not offered; Share still is. The same holds for a PDF or a text file of the chat: it is made for the app you share it with and goes with the chat. |
| Usage notes | The Settings line for the last turn is not updated, and the tool-choice notes of the optional decision model are held in memory. |
| Backups | Nothing from the chat is in them. |
| Notifications | None holds a name or a word of the chat. When you [leave during an answer](chat.md#leaving-while-an-answer-is-written) you see "Answer ready" or "Caboose needs your OK" and nothing else. There are also the Stop and "Caboose needs you" notices while the browser or [screen control](screen-control.md) runs, and the one you tap to finish a phone action when Caboose is not on the screen. |

## What still works

Tools, approvals, **Always for this tool**, auto mode, web search and reading pages, the **Research a question** tool, jobs in parts, searching the web and doing things on the phone, pictures and clips, Ask another model, asking about a part of an answer, sharing as text, voice, **Talk in this chat**, and compaction of a long chat. Compaction summarises the in-memory history and keeps the summary in memory.

## What is not offered

| Hidden | Why |
|---|---|
| Keep in About me, Save as decision | They write to About me or to Nowledge Mem. |
| Save this answer or the whole chat as a skill | A skill is kept after the chat is gone. |
| Remembering which model you asked with **Ask another model** | The pick would outlive the chat. A pick from an ordinary chat is still first in the list. |
| Working Memory card, "Remind me what you know about me" | They read what is known about you. |
| **Research a question** in the **+** menu (the background research job) | The job runs in the background, posts notifications and stores its report. The **Research a question** tool still works inside the chat. |

## What is not covered

In a temporary chat on Android, the in-app browser runs as a private task with no saved sign-ins and discards its cookies, storage and cache when the task ends; only the allowed site list still gates which hosts may open. The gateway sees the messages of a temporary chat like any other chat, and applies its own retention. Android may keep a thumbnail of the screen in the recent-apps view.

## When it is discarded

| Event | Result |
|---|---|
| Back to Chats, or the arrow to Chats | The temporary chat stays in memory as one dashed row on top of Chats, "Temporary chat, not saved", until another chat opens. An empty temporary chat adds no row. |
| Plain new chat, or opening another chat from Chats, Library, Timetable or a folder | The temporary chat is closed and deleted. An answer on its way is stopped, and so is Live in this chat. |
| Closing the app from recents, or backing out of Chats | Deleted. |
| The app process is killed, for example by low memory | Gone. The messages were never on disk, so they cannot come back, and the app reopens on an ordinary empty chat. |
| Pressing Home | The chat stays open until Android ends the process. An answer on its way is finished. |

Cache files left by a crash or a hard kill are removed when the chat closes or at the next start of the app.
