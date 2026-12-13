---
type: Design
title: Finding by meaning
description: Where a search should find other words for the same thing, what was measured, how the numbers are stored, and what is left to words.
status: draft
tags: [design, search, chat, memory, library]
---

# Finding by meaning

Built on Android: past chats and Library, see [how it works](../architecture/past-chats.md#by-meaning). Not built: choosing memories for a message.

## What exists

| Search | How it finds | By meaning? |
|---|---|---|
| The tool for past chats | Words, rare ones count more. The model thinks of the words | Built. People ask in other words than they used then, and often in another language |
| The search field in Library | The typed text as it stands. Attached files by name only | Built, for chats, documents, attached files and memories. A request for each letter is too much, so it waits for a pause in the typing |
| Documents, in the tool for past chats | Words | No. The model picks the words, and it can read the document |
| Memory on the phone, for a message | Words it shares with the message, at most 3 | Little gain: it is a short list, and what is pinned always goes along |
| Nowledge Mem | Its server ranks | No. That is its work |

## Is a better query enough?

The question was whether the model can simply try more words. It was measured on the emulator with 135 made-up chats and 14 questions that use other words than the chat, half of them in another language.

| Way | The right chat |
|---|---|
| Words, as the model picks them | answered 2 of 14, often after 3 or 4 searches |
| Words, and the tool asks for 6 to 12 of them, also in other languages | 6 of the 12 that were asked. The model still gave about 3 words, and searched up to 5 times |
| Meaning of the model's words alone | first for 7 of 14: a single word such as "party" says too little |
| Meaning of the user's question with those words | first for 13 of 14, second for the other |
| The same in the app, with a chat model that picks the words | answered 11 of the 13 that were asked. For the other two the model did not look in the chats |

So a better query helps and is not enough. The numbers come from one small embedding model and from chats written for the test, so in real use they will be lower.

## In Library

People type one or two words there, not a question. That was measured with 22 made-up documents, files and memories beside 20 chats, and 22 searches such as "nut allergy", "Bewerbung" and "electricity bill". The words as typed were in one of them.

| Way | First | In the first two | In the first three |
|---|---|---|---|
| All kinds in one order | 10 | 12 | 17 |
| Each kind in its own order, what all rows have in common taken out first | 14 | 20 | 21 |

A short memory is near to every short search. "Prefers trains over flying" came first for "car", "school" and "running". Both steps act against that, and they do no harm when there are only a few entries.

Nothing in the numbers tells a search with a match from one without: the nearest stands out as much for "submarine", which is nowhere, as for a right one. So the app shows only two of each kind, below all that the words found, under "Similar". When no word matched it says so.

One row stands for a document or a file, with its name and its start. A part further down is found by its words in a document, and not in an attached file.

## How it is stored

One table in the database of the chats, with a row for each question and its answer, document, attached file and memory: the model, a hash of the text and the numbers. A row goes with its message, document or memory by a foreign key. All rows are compared in memory. With 1,024 numbers a row takes 4 KB, so 3,000 questions take 12 MB. A vector database would add a library to every phone and save nothing at this size.

## Choices

| Choice | Why |
|---|---|
| No setting, and no row in Settings for the model | Nobody can judge one embedding model against another. The first that the list calls one and that can read a whole text is taken, and it stays while it is listed |
| No limit below which a hit does not count | Each model has a scale of its own. The places are joined instead, and the model is told when no word matched |
| Not at a paid service | It bills each request, and nobody chose a model for it |
| Only the start of a long answer | Many home servers read 512 tokens at once. Words still find the rest |
