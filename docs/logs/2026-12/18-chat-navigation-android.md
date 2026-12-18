---
type: Log Entry
title: "Chat navigation on Android"
description: "The Chat tab gets the chat list under the open chat, predictive back to the list, recent chats from the Chat tab, row marks and the one back rule in Live."
tags: [log, chat, navigation, live, accessibility, android]
kind: Feature
status: stable
---

On Android the Chat tab now has [Chats](/design/chat-navigation) as its root and the open chat above it. Back from a chat shows the list with the predictive back preview, and only back from the list leaves Caboose. The chat bar's menu icon is a back arrow named "Back to chats". A chat opened from Library, Timetable, a folder, an answer or a notice returns where it came from, and a folder's **Ask about this** returns to the folder. Library keeps Memory and Files.

An empty new chat adds no row and keeps the draft. A temporary chat with messages stays as one dashed row on top of Chats until another chat opens. Rows show a dot for an unseen answer, a writing lamp, the folder's name on a chat about a folder, and mark the chat just left.

A drag up of at least 32 dp from the Chat tab, a long press on the tab or its **Recent chats** screen reader action opens a sheet with the six chats used last, then **Search chats** and **All chats**. In Live, back closes an open sheet first, never answers a waiting question, and otherwise ends the talk like End: an open chat returns to that chat and a talk of its own lands on Chats with the saved row marked. See [chat](/usage/chat#chats), [temporary chat](/usage/temporary-chat) and [moving between chats](/design/chat-navigation).
