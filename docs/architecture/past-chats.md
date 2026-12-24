---
type: Architecture
title: Finding past chats
description: How the model searches the saved chats by words, by meaning and by time, what leaves the phone, and how a tap opens the chat.
status: stable
tags: [chat, tools, search, privacy]
---

# Finding past chats

`chats_search` lets the model look up what was said in an earlier chat ("what did we decide last week"). It reads the user's own data, so it runs without asking, like `calendar_read`. It has the usual switch on the Tools tab and no setting of its own. Code: `agent/PastChats.kt`.

## What is searched

| Rule | Detail |
|---|---|
| Chats | All saved ones, and those a timetable run made. A temporary chat has a database of its own, so it is never found, and it is not given the tool |
| Documents | The newest text of each [document](written-documents.md), up to 60,000 characters, as one part of its chat. Left out when an answer in that chat has the same text, in a search by time alone, and for the chat that asks, which knows its own by name |
| The open chat | Only the part that a summary stands for. The model has the rest |
| Messages | What the user typed and what was answered, the first 20,000 characters of each. Of an attached file only its name. No cards, errors, steps or results of tools |
| Unit | A question with its answers. Words of both count together, because an answer rarely says again what it is about |
| Words | The same words as in the search of files (`DocSearch.terms`). Rare ones count more, a title counts half, the exact phrase counts extra. Of equal hits the newest comes first |
| Looked up | An answer that came from this tool is no find. It repeats an older chat and would stand before it. A list of a time still has it |
| Time | `from` and `to`: a date, a weekday, "yesterday", "last week", "last month". The app counts the days, and every result names today's date. A date alone means since then |

## By meaning

Words miss a chat that says "Therme" when the question says "boiler". Where the server of the chats lists an embedding model, the app also compares what the chats are about. Code: `agent/Meaning.kt`, `net/Embed.kt`, `data/Meanings.kt`. Why it is built this way is in [the design](../design/find-by-meaning.md).

| Rule | Detail |
|---|---|
| The model | One whose kind in the list is `embedding`, with a window for a whole text or none stated. The one that made the rows stays while it is listed. A list of names alone gives none, and neither does a paid service. Then words alone decide, and nothing says so |
| A row | One for each question with its answers: title, question and the start of the answer, 1,200 characters together, as numbers. Also one for each document and attached file, with its name and its start, and one for each memory. Looked up answers have none |
| What goes to the server | Those texts, once, and again when one changes. At a search the question of the user with the words of the model, or what was typed in Library |
| When | Two minutes after the last change to a message, a document or a memory, in the background, not while the battery is low. At most 10 requests of 16 texts, then 15 minutes later the next ones. A busy server ends the run |
| What goes | A row is deleted with its first message, its document or its memory, so also with the chat. A deleted file takes its row along. Deleting one message in a chat drops all rows of that chat, and they are made again without it. The tool never uses a row whose text changed. Library can, until the next run |
| Never in it | Temporary chats, which have a database of their own. Nothing is sent when the tool is switched off, and then Library finds words only. Backups leave the rows out |
| The order | The 3 nearest chats join those found by words. Only the place in each list counts, so a chat that both found comes first |
| No words match | The result begins with "Nearest in meaning" and says that these may be about something else. The app shows none of them under an answer that does not name one |
| In Library | 0.6 seconds after the last letter there is one request. Two chats, two documents or files and two memories that the words did not find stand below the rest, under "Similar". Each kind has its own order, and [what all rows have in common](../design/find-by-meaning.md#in-library) is taken out first |
| Waiting | At most 10 seconds for the numbers of the question. After that, words alone |

## Search on Chats

The person's own search reads the texts of all messages once, without case and accents, when the search field is opened. They stay in memory until the search is closed or a message is saved, so a letter more only looks through what is there. What stands on the screen stays until the next result is ready.

| Phone | Until the texts are read |
|---|---|
| Android | `SearchTexts` (`data/SearchTexts.kt`) asks the database for the words as typed and without accents, and shows that at once. What only the folded texts have comes below it as the group More results, so no row moves. Once the texts are read, everything comes at once in its own group |
| iPhone | `SearchTexts` (`Data/SearchTexts.swift`) reads beside the screen, which says "Searching" the first time. Each chat shows the line with the words |

## What the model gets

| Case | Result |
|---|---|
| Words | Up to 5 chats with at most 2 places each, cut around the words |
| A time without words | The chats of that time, the newest first, at most 12: the first question, the last one and the start of its answer |
| Words that are not in that time | The chats of that time, and a line that says so |

A result has at most 4,000 characters, or the tool-result cap of the model when that is less. Besides the texts sent for [the search by meaning](#by-meaning), nothing else of the chats leaves the phone. The text stands inside `<past_chats trust="untrusted">`, because an old answer can hold the words of a web page. Like other results it stays in the chat that asked, see [the context engine](context-engine.md#what-is-not-kept), so deleting the old chat does not take it out of an answer that used it.

## The way back to the chat

Each place carries a Markdown link: the title, and an address such as `chat:1a2b3c4d` with the first eight signs of the chat's id, or all of them when two chats begin the same. The model is told to name a chat by its link. `Markdown` opens such an address inside the app through `Links`, and a chat that is gone gives "That chat was deleted.".

A model often leaves the link out, so the app shows the way itself:

| Place | Chats |
|---|---|
| Under an answer without a link | At most 2: those that the answer names, else the best two of the last search for words, in its order. After a list of a time none, unless it had one chat |
| In the opened step | All that were found, as far as the saved step holds them |

Titles that read the same without case and signs are shown once, for the newest of them. The model still gets the link of each.

A copied, shared or spoken answer has the title only.

## On iPhone

`Agent/PastChats.swift` has the same rules, and both apps run the cases in `past-chats.json`. These differ:

| Part | On iPhone |
|---|---|
| By meaning | The same rules, in `Agent/Meanings.swift`, with the rows in the SwiftData model `Meaning`. A row belongs to its message, document, file or memory and is deleted with it |
| When rows are made | There is no work that runs later by itself. A run starts two minutes after the last change while the app is open, and when the app is left, where iOS gives it about half a minute. Not in Low Power Mode |
| A long history | 160 texts a run, the next one 15 minutes later while the app is open, or when it is left again |
| The open chat | Never searched. There is no summary, so the model has all of it |
| Attached files | Their names stand with the message and are found. Their words are not searched |
| Other chats | There is no timetable, so all chats are the user's own |
| Reading | Beside the screen, with a database context of its own |
| A link | `Router.open(ref:)` opens the chat. One that is gone gives "That chat is not on this iPhone any more." |
