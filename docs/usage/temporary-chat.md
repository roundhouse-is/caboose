---
type: Guide
title: Temporary chat
description: How temporary chat works, what the Privacy sheet and switches control, how redaction and metadata stripping run, and what still leaves the phone.
status: stable
tags: [chat, privacy]
---

# Temporary chat

A temporary chat saves nothing and syncs nothing. Use it for a question you do not want in your history, your memory or Nowledge Mem. For design rationale and settled decisions, see [Temporary chat privacy](../design/temporary-chat.md).

## Start one

| Where | How |
|---|---|
| New chat | Tap the dashed speech bubble in the header. Tap it again to go back to an ordinary chat. |
| Any chat | Long-press the plus button. A screen reader offers "New temporary chat" as an action on that button. |
| Home screen | Hold the icon of Caboose and tap **New temporary chat**. |
| Search with a keyboard (Ctrl K) | **New temporary chat**. |

The dashed bubble is there until the first message. After that a chat cannot change between ordinary and temporary. What you have typed stays when you tap it. Attachments stay when you turn it on, and are removed when you turn it off. If a message already waits in the new chat, your words come after it.

In a temporary chat the bubble is filled, the header reads "Temporary", and a plain **Privacy** `(i)` button sits beside it. A plain tap on the plus button closes the temporary chat and opens an ordinary new one.

## Privacy button and status line

Directly under the header, one short status line shows what is active right now, for example:

`No save · Web on (SearXNG) · Readers off · Tools off · Redact on`

It updates live when you change a switch, such as `Web off` when web search is turned off.

Tap **Privacy** `(i)` to open a short sheet with three groups:

| Group | What it lists |
|---|---|
| **Stays on this phone** | Messages, uploads and backups stay off disk; **About me**, **Nowledge Mem** and past chats stay off; photo and file metadata is stripped; locked form fields are masked first where feasible; app-switcher preview is covered when you leave the app |
| **Can leave this phone** | Your chosen AI server sees what you send; search provider sees search words when **Web search** is on; page readers and visited sites see URLs when enabled; your IP address and app version are visible without a proxy |
| **Still limited** | OS or TestFlight crash logs follow platform rules; copy or share moves text outside this chat; earlier ordinary chats may still exist at your AI provider |

From the same sheet you can open **This chat** switches, the **Search provider** card and **Memory summary**.

## Switches for this chat

Changes apply to this temporary chat only:

| Switch | Starts as | What it does |
|---|---|---|
| **Web search** | **On** (remembers your last choice) | Searches the web when needed. The status line always shows `Web on` or `Web off`. |
| **Page reading** | **Off** | Turns off free page reader fallbacks (**Parallel**, **Firecrawl**, **Exa**). |
| **Research and tools** | **Off** | Blocks browser, mail and phone actions. Allowed local tools stay available. |
| **Local only** | **Off** (shown when an on-device model is ready) | Runs the whole turn on this phone so nothing leaves it. |
| **Hide personal details** | **On** | Checks outgoing message text and search queries before sending and asks you to review replacements. |

Tap **Use Private mode** inside **This chat** to apply the same safe defaults to new ordinary chats. Existing chats do not change.

## Hiding personal details before sending

Before a temporary chat message or search query leaves your phone, **Hide personal details** looks for names, emails, phone numbers, card, IBAN and account numbers, tax and social-security IDs, and street addresses.

- A review card asks before sending, for example: `Hide 4 details before send?`
- Each detected item appears beside a placeholder such as `[NAME_1]`, `[EMAIL_1]`, `[PHONE_1]` or `[IBAN_1]`.
- Tap **Edit** to change a replacement, **Keep** to send the original value, or **Turn off for this chat** to send text as typed.
- The link between placeholders and real values stays in memory only. It is never written to disk, a backup or logs.
- Displayed answers put your real values back on this phone. Follow-up turns keep sending placeholders unless you type a real value again.
- **Attachments**: each attached PDF, photo or file has its own **Redact** toggle, starting **Off**. Attachments are never silently redacted.

Tap `(i)` on the review card for **What is hidden?**:

| Hidden first | Still leaves |
|---|---|
| Names and emails | Sentence meaning |
| Phone numbers | Unflagged words |
| Cards, IBAN, accounts | Handwriting in photos (and photos when attachment **Redact** is off) |
| Tax and social IDs | Dates and amounts |
| Street addresses | IP address without a proxy |

Automatic detection can miss unusual formats. Check the preview before sending.

## Photos, files and metadata

Photos and files lose location and hidden data before sending. Images are re-encoded from pixels (keeping the right orientation) to drop EXIF, GPS and device tags. PDFs and files strip author, title and creation metadata before words are sent. Locked form fields are masked before images or words leave the phone where feasible; when a whole-page scan is needed first, the form screen says so.

## Search provider, IP and proxy

When **Web search** is on, the **Search provider** card shows who sees your search words and notes retention and training terms (check your real provider's terms for current details):

- **Own SearXNG (Recommended)**: runs on your server with no provider training. Check your own server logs.
- **Hosted search**: retention and training depend on the provider's terms.
- **Free page readers**: start **Off** in temporary chat to limit who sees URLs.
- **IP address**: your IP address is visible without a proxy. Ephemeral or no-log headers are sent where supported, but they do not hide your IP.
- **Network & proxy**: open this row to use an optional proxy or relay you control.

## Memory summary and reset

Temporary chats ignore **About me**, **Nowledge Mem** and past-chat search. Open **Memory summary** from the **Privacy** sheet (or Settings) to see what ordinary chats use and how many facts are saved.

- **Reset memory** sets **About me** to **Nothing** and deletes all saved facts on this phone together.
- It does not delete chats in **Chats** or items in **Nowledge Mem**, and it does not touch temporary chats.
- Earlier ordinary chats sent to your AI provider may still exist there.
- Tap **Individual switches** if you want to change one memory control at a time.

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

Tools (when **Research and tools** is turned on), approvals, **Always for this tool**, auto mode, web search (controlled by **Web search**), page reading (controlled by **Page reading**), the **Research a question** tool (when **Research and tools** is on), jobs in parts, pictures and clips, Ask another model, asking about a part of an answer, sharing as text, voice, **Talk in this chat**, and compaction of a long chat. Compaction summarises the in-memory history and keeps the summary in memory.

## What is not offered

| Hidden | Why |
|---|---|
| Keep in About me, Save as decision | They write to About me or to Nowledge Mem. |
| Save this answer or the whole chat as a skill | A skill is kept after the chat is gone. |
| Remembering which model you asked with **Ask another model** | The pick would outlive the chat. A pick from an ordinary chat is still first in the list. |
| Working Memory card, "Remind me what you know about me" | They read what is known about you. |
| **Research a question** in the **+** menu (the background research job) | The job runs in the background, posts notifications and stores its report. The in-chat **Research a question** tool follows **Research and tools**. |

## Copy, share, screenshots and limits

- **Copy or share warning**: copying or sharing from a temporary chat asks first (`Copy outside chat?`): other apps and your clipboard may keep that text or file after the chat closes.
- **Screenshots work**: Caboose does not block screenshots in a temporary chat.
- **App switcher preview**: when you leave or switch apps, a cover hides the temporary chat in the recent-apps preview, and the snapshot is cleared where the OS allows.
- **In-app browser**: runs as a private task with no saved sign-ins and discards its cookies, storage and cache when the task ends; only the allowed site list still gates which hosts may open. Websites still see your IP address and browser user agent.
- **AI server**: sees the messages you send like any other chat and applies its own retention.
- **Platform limits**: OS or TestFlight crash logs, Android Safe Browsing and the ML Kit document scanner (when turned on) follow Apple and Google rules, not Caboose.

## When it is discarded

| Event | Result |
|---|---|
| Back to Chats, or the arrow to Chats | The temporary chat stays in memory as one dashed row on top of Chats, "Temporary chat, not saved", until another chat opens. An empty temporary chat adds no row. |
| Plain new chat, or opening another chat from Chats, Library, Timetable or a folder | The temporary chat is closed and deleted. An answer on its way is stopped, and so is Live in this chat. |
| Closing the app from recents, or backing out of Chats | Deleted. |
| The app process is killed, for example by low memory | Gone. The messages were never on disk, so they cannot come back, and the app reopens on an ordinary empty chat. |
| Pressing Home | Cache is wiped where the OS allows and the preview is covered. On Android, if the chat stays in memory until the process ends, an active answer finishes. |

Cache files left by a crash or a hard kill are removed when the chat closes or at the next start of the app.
