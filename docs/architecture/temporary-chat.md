---
type: Architecture
title: Temporary chat
description: How a temporary chat swaps the saved store for an in-memory one and closes each path to memory, files and telemetry.
status: stable
tags: [chat, privacy, storage]
---

# Temporary chat

A temporary chat is an ordinary chat run against a different store. The decision is fixed when the first message creates the chat, so the system prompt, the tool block and the prefix stay byte-stable (invariant 1). Behaviour for the user is in [Temporary chat](../usage/temporary-chat.md); the reasoning is in [the decision](../adr/0004-temporary-chat-uses-an-in-memory-store.md).

Code: `agent/TempChat.kt`, with hooks in `agent/Agent.kt`, `agent/Context.kt`, `agent/Tools.kt`, `agent/Sub.kt` and `ui/Vms.kt`.

## Store

`ChatVm.newTemporaryChat` opens `TempChat.start`: a Room database built with `inMemoryDatabaseBuilder` (same schema as `caboose.db`, never a file) and a folder `cache/temp/<chat>/`. `ChatVm.setTemporary` is the switch in the header. It works only while `TempChat.canSwitch` says that the chat has no id and no turn. The view model, the `Agent`, the `ContextEngine` and the `ToolRegistry` take that database instead of `AppDb.get`. Every turn captures its database and agent when it starts, so a late write from a turn cannot land in the saved database after the user has moved on.

## Closed paths

| Path | In a temporary chat |
|---|---|
| Conversation and message rows | Written only to the in-memory database. |
| What tools said in a turn | `turn_log` of the in-memory database. |
| Offline queue | `send_queue` of the in-memory database, and photos in the chat's folder. |
| Frozen system prompt | `ContextEngine.template(tier, temporary)` drops the `memory_save` sentence and says the chat is temporary. `freeze` reads no Working Memory and nothing from About me. |
| Tail of the newest message | `NoRecall` replaces the Mem search and what fits from About me. The time hint still applies. |
| Tools | `TempChat.offer` removes `memory_save`, `memory_search`, `chats_search` and both Mem tools in `ToolRegistry.all`. `planTools` ranks only tools that are present, so the rest keep their order. The parts of `delegate` get the same filtered list. |
| Mem switch | `TempChat.memActive` is false whatever the setting. |
| Mem thread sync | Reads only the saved database, so a temporary chat is never listed. The sync chip is not drawn. |
| Generated images, uploads, PDF pages, camera pictures, audio clips | Written under the chat's folder (`ToolEnv.mediaDir`, `ChatVm.filesDir`, `ChatVm.pageFiles`, `ChatVm.cameraFile`). Once the chat is closed the folder is not made again, so a clip or a page that is finished later is not written. Clips skip the shared audio cache and its trimming. |
| Sensor notes | Which tools the chat was given: `TempChat.Memo` in memory instead of the `sensor` preferences. |
| Telemetry | `Telemetry.last` is not set. |
| Memory actions in the UI | Pin, Save as decision, the Working Memory card and the memory suggestion are not drawn. `saveToMemory` refuses. |
| Notices about an answer | `turns/Away.kt` is told that the chat is temporary. The notice has no name, and its tap opens the app and no chat. A question is posted without what it is about. |
| The copy of an unfinished answer | `Turns.keep` is not called, so nothing of the answer is on disk. |
| Research job | `planResearch` and `startResearch` return at once and the chip is not drawn, because the job runs in WorkManager against the saved database and posts notifications. |
| Backups | The backup reads `AppDb.get` only. The cache folder is excluded from Android backups by default. |

## Discard

| Trigger | Action |
|---|---|
| `open` or `newChat` | Switch the store first, then wait for the running turn and close the database once none of the screen's flows reads it, ten seconds at most. Delete the folder. |
| `ChatVm.onCleared` (activity finished) | Cancel the turn and Live, delete the folder at once and close the database as soon as they have ended. |
| Process death | The database was never on disk. `CabooseApp.onCreate` deletes `cache/temp/`. |

An attachment makes a copy in the cache too: a shared picture, the pages of a PDF, a camera picture. Each is deleted once its message has its own file, and a message that was not sent has [copies of its own](storage.md). A draft of a new chat that turns temporary moves to `cache/temp/`. The next start of the app deletes the rest, and camera pictures after a day, because a camera app can be the reason that Android ended the process.

## Not covered

The browser lane's WebView storage, the gateway's own retention, the recent-apps thumbnail, the clipboard after Copy, and any file the user exports with Share.

## Tests

`TempChatTest` covers when a chat can switch, the tool filter and its order, planning with the filter, helper tools, the Mem switch, both prompts, `NoRecall`, the folder and its deletion, the media folder choice and the in-memory sensor notes. The turn loop and the view model need an Android context and are not covered by a unit test; the checks for them are manual.
