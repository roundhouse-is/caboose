---
type: Usage
title: WhatsApp and SMS help
description: Keep what WhatsApp and SMS notifications showed for 7 days, summarise a chat for a range, draft a reply on demand, and send only yourself.
status: stable
tags: [usage, messages, whatsapp, sms]
---

# WhatsApp and SMS help

Caboose stays quiet when a message arrives. It keeps what WhatsApp, and SMS in the `full` build, shows in its notification for the chats you add, sealed on this phone for 7 days. It posts no notification of its own when a message comes in.

Settings, **Reply help** opens the page. Turn it on, add chats you care about, and grant notification access when asked. The page lists each added chat newest first with how many messages are new since you last opened it.

| On a chat row | What it does |
|---|---|
| **Summarise** | Opens the chat page and asks your server for a summary of the chosen range |
| **Draft a reply** | Opens the draft sheet with the last kept lines and **What should it say?** |
| The name | Opens the chat page and its settings |

## Summary and ranges

A range is one row of choices: **Since I last opened it**, **Today**, **Last 2 days**, **Last 7 days**. Since I last opened it is the default when there is something new.

A summary has 3 to 6 short points, written by your chat model from the kept lines only. Under it is always one line about what Caboose could not see: a listening gap, a hidden message, missing names, or how many more messages WhatsApp said it had than Caboose saw. With no gap it reads `From 23 messages Caboose saw`. Photos and voice notes count as lines that came; Caboose cannot see them.

When the range has nothing, the page says **No messages seen today** (or the chosen range) and explains that Caboose sees only what WhatsApp shows as a notification. It names the day of the last message it saw, or says that it keeps messages from now on for a new chat, with **Open WhatsApp**.

## Draft a reply

The draft sheet shows the last kept messages, a field **What should it say?**, and the draft. The reply is written from the chat's context and your words, not from one line. A draft that repeats a code is thrown away.

**Send to Sam**, or **Send to Family (the whole group)** for a group, fires WhatsApp's own reply action when its notification is still up. When it is gone the button says **Copy and open WhatsApp**: the draft is copied and WhatsApp opens; Caboose sends nothing. In a chat with Caboose, the same draft comes as a card with the same buttons.

## In a chat

Ask Caboose what a kept chat said, or to draft a reply. Caboose reads the kept lines for the added chat and range with the read tool. A requested draft appears as a card in the chat and waits on the Timetable under **Today** for a day at most until you send it or dismiss it.

## What is kept and cleared

Only chats you add are kept. Each line has the sender, time, text (or a placeholder for a photo or voice note), deduplicated so reposts do not count twice. A line that looks like a code is kept as `a code came`. Read marks, gaps and requested drafts are kept in the same sealed store. Nothing goes into a backup or a log.

**Clear this chat** deletes that chat's lines and gaps; clearing all removes everything. Lines older than 7 days and drafts older than a day are deleted when the store is read or written.

## On iPhone

iOS gives no app another app's notifications. In the share sheet, share a message to Caboose and tap **Summarise** or **Draft a reply**, or **Add** to keep it as a chat draft. The app opens and asks your server when you open it. There is no per-sender Shortcuts automation and no reply notification.
