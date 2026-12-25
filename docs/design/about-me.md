---
type: Design
title: About me
description: One page for what Caboose knows about the person, by topic and with its proof. Three words say how much a thing counts, what was turned down stays away, and all of it can be changed, taken back, saved or deleted.
status: stable
tags: [design, memory, privacy, android, ios]
---

# About me

**One page says what Caboose knows about the person, where it has it from and how much it counts.** It took the place of the page **Memory** on both phones on 25 December 2026 and keeps its store. For the person see [About me](../usage/about-me.md).

## The page

| Part | What it holds |
|---|---|
| Travel, Food, Shopping, Home, Other | The things of that topic, those that count always first, then the newest. Three of them, or four when there are just four, and **Show all** with the number behind that. A topic with nothing in it is not there |
| Each thing | Its words, its proof and **Always** when it counts always. No other mark, as **When it fits** is the usual case |
| Also here | **How Caboose talks to you** (the instructions), **Not for me**, **Payees from your bills**, and where all of it is stored with the last backup |
| The first visit | One sentence, **Tell Caboose something**, and that chats add to it |
| The menu | What Caboose may keep, **Save as a file**, **Delete everything** |

A tap opens one thing: its words, the proof, the three words with one sentence that says what the chosen one does, **Change** and **Delete**. The proof opens the chat when it is still there. The same sheet opens from the search on Chats and, on Android, from the side panel of a chat.

The page has no count, no notice and no "new" mark. It shows what is stored and guesses nothing.

## Proof

| Words | When |
|---|---|
| You said this on 24 Dec | It came from a chat, and the last message of the person says it. The decision model is asked, at 0.8 or more. Without one, at least half of the words that carry meaning stand in the message |
| From a chat on 24 Dec | It came from a chat, and that is not sure. Everything a model kept before this page has this |
| You added this on 24 Dec | Written on the page |
| Saved from an answer on 24 Dec | The person kept an answer |

Things from before this page have no chat to open, as it was not stored.

## The three words

| Word | What happens |
|---|---|
| **Always** | In the fixed start of every new chat. In an open one at the end of the next message, once |
| **When it fits**, with a decision model | Not in the start. At the end of a message when its topic or the thing itself fits, or when it shares a word with the message. When the decision model does not answer in 3 seconds, or a photo comes without words, the newest go along, so that a thing is rather there once too often than missing |
| **When it fits**, without a decision model | In the start of every new chat, as every memory was before. The page says so in these words |
| **Never** | It moves to **Not for me** and is not used. Its words still go to the server in two cases: an open chat that heard it before is told with each message that it no longer counts, and when a chat wants to keep a fact, a model compares the two so that it does not come back in other words |

The start takes 3, 8, 20 or 40 things by the size of the window, and one message at most as many that fit, what fits best first. Things under no topic are asked about one by one, and so are those of a topic that has more than may go along, so that an old allergy does not lose to newer dishes. When a thing has no place in the start the sheet says so. A thing goes along once in a chat, because the model reads the earlier messages again.

**The start of a chat never changes.** What was turned down, changed or deleted after the chat began is named at the end of each message from then on: "No longer counts for the user, do not use it". So is what an earlier message brought. The last word counts: what the person uses again is told again with the next message, and turning About me on again is said once.

## What was turned down

Before a fact from a chat is kept it is compared with **Not for me**.

| Case | Kept |
|---|---|
| The person asks in this message to remember it | Yes. It takes the same thing off **Not for me** |
| The decision model says at 0.5 or more that both say the same, or is not sure (above 0.2) | No |
| No decision model | The chat model is asked with one word |
| Nobody answers | No when it came from the same chat or shares a word, else yes |
| Something from this chat was deleted | No. The words are gone, so nothing can be compared, and the chat keeps nothing more by itself |

The tool tells the model which of these it was, so that the answer in the chat is true.

## What Caboose may keep

**What comes up in chats** or **Nothing**. With **Nothing** nothing is kept, nothing goes along and the search tool finds none of it. What is there stays, and the page says **About me is off**. An open chat is told with each message not to use what stands in its start.

## Nowledge Mem

With [Nowledge Mem](../architecture/memory-source.md) on, chats read that and not this page. The page says so on top, and that a new fact is kept here or, when the person allows it, in their Mem.

## The store

No second store and no copy: the table `memories` (Android, from database version 48) and the model `Memory` (iPhone) have new fields.

| Field | Meaning |
|---|---|
| `pinned` | Counts always. A pinned memory of an older version stays what it was. New on iPhone |
| `never`, `neverAt` | Turned down, and when |
| `topic` | travel, food, shopping, home or other. Empty until it is sorted |
| `chat`, `said` | The chat it came from, and whether the person said it there |
| `forgot`, on the chat | Something that came from this chat was deleted |

**Topics.** `memory_save` takes an optional topic from the fixed list, so its text is the same in every turn. What has none is sorted when the page opens, by the decision model, 20 at a time. Under 0.6 it stands under Other, and without a decision model all of it does. The person can move a thing under **Change**. No topic is about health, faith, money or people: such a thing stands under Other, as visible as it was.

**Backup.** The new fields are in the backup, on both phones under the same names. A backup from an older version brings its memories back as **Always** or **When it fits**. An older version reads a new backup, keeps every thing and does not know **Never**, so it uses those things again.

The rules are pure and the same on both phones: `agent/AboutMe.kt` and `Agent/AboutMe.swift`, fed by the shared cases in `about-me.json`. `AboutDesk` asks the models and writes the store.

## Decided by the owner

- The words **Always**, **When it fits** and **Never**.
- Diet, likes and dislikes live here, allergies in [Your health](health-folder.md).
- **Delete** here, and **Take it out** in the folders as it is.
- Caboose will look through trips and bills on the phone by itself, and shows one insight at a time with its proof. This is not built and the page does not offer it. It waits for the words in the privacy policy.
