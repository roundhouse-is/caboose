---
type: Design
title: Quick answers
description: Where the time goes between a message and its answer, measured on everyday messages, and what Caboose does about it.
status: stable
tags: [design, chat, speed, models]
---

# Quick answers

## Where the time goes

Measured on 2026-12-13 with the Android app on an emulator and a Roundhouse, one request at a time. The twelve messages: a greeting, a short fact, a rewrite, a translation from German, a sum in Spanish, a plan, a calendar question, a timer in German, a question about a photo, a follow-up in a chat of 58 messages, a document that is written and then changed, and a short message in Spanish. Most were asked six times, the photo three times and the last three four times. The server sends `auto` to one of two models: one thinks before each answer, the other does not.

| Cause | Seconds over all twelve | Whose |
|---|---|---|
| The model thinks | 14.5 | Model and prompt |
| The answer is written | 11.7, half of it the plan | Model |
| One of the two models reads a photo | 9.3: 28 seconds in one of three | Server |
| A tool call is written, mostly the text of a document | 7.7 | Model. The server hands on the call only when it is whole, so the document does not grow on the screen |
| The start of the prompt is not in the cache | 7.0 | Server. One model keeps it, the other never finds it again in a new chat |
| The prompt is read from the cache | 5.6 | Model |
| A round with tools that nobody needed | 3.0 | Model and prompt: memory, past chats, the files of the chat, the web |
| The app before the first request | 1.4, about 0.1 each | App |
| The app between two rounds | 0.2 | App |
| An answer that waits for the decision model | 0.1 | App. Its request takes 0.3 seconds and runs beside the answer |

Not counted: the wait for a person to allow a tool, and a web search. Titles are made without a model. The decision model is asked again after some answers, when nobody waits. No other work shares the chat model.

## What Caboose does

The system prompt says how much to think and when to use a tool: "Think only as much as the message needs. A greeting, a known fact, a translation or a short text needs none." and "Use one only when the answer depends on it, not to look around first". It is the same text in every chat, so the start of the prompt stays the same. A model with a small window keeps its shorter prompt, where this was not measured.

The same requests with the old and the new words, sent to the model that thinks:

| 18 everyday requests, 3 or 5 times each | Before | After |
|---|---|---|
| First word, on average | 1.7 s | 1.4 s. The gain lies between 0.02 and 0.6 s |
| End of the answer | 2.8 s | 2.5 s |
| Thinking | 324 characters | 249 characters |
| A tool that nobody asked for | 11 of 74 times | 6 of 74 times |

Another model compared 59 pairs of answers without knowing which was which: 28 times the new one was better, 23 times the old one, 8 were equal. Four puzzles that need thinking were solved as before, with about the same amount of it. 14 messages that do need a tool, three times each on both models, got it 80 of 84 times, before 79 of 84.

**The gain was seen in these replayed requests and not in the app.** Three rounds with the old and the new app showed no clear difference. `auto` switches between the two models by chance, and that changes the times more than the new words do.

### Enough in hand

A model that had found the answer in a mail still looked into a folder first and the calendar after, to check a booking whose day was in the mail. Three fixed texts stop that:

- The system prompt says: "Answer as soon as the results in hand answer the question: call a further tool only for what is still missing, and never check one source against another unless the user asked or the first is unclear."
- A mail search hit carries the sent date and up to 300 signs of its text around the words searched for, cut by the app, and the search tool says that a hit's own words answer most questions. See [email](email.md).
- The folder tool is for a folder that came with the message, and not to look whether there is one.

Ten invented questions on 2026-12-21, once each through `auto` with stand-in tools: seven a mail answers, one a folder answers, two the calendar answers.

| | Before | After |
|---|---|---|
| Tool calls | 18 | 11 |
| A folder call with no folder | 4 | 2 |
| Right answers | 9 of 10 | 9 of 10 |

Before, the rental question got the wrong agency: the first 160 signs of each mail looked the same. After, one calendar question was answered wrong from a right result. One run each, so this shows a direction and not a rate.

### While the model is silent

A line with a pulsing lamp says what the answer waits for: "Thinking", or more when the app knows more, such as "Thinking about the document" or "Reading your chat". It comes back after every step, since a finished step alone looks like the end. It is away while a step runs, while a question waits for the person, and as soon as words arrive. A screen reader finds it but does not read it out each time. In an open document, where the state is read out, it stays "Working" from the first step on.

## What does not help

- **Asking for less thinking in the request.** `reasoning`, `reasoning_effort` and `chat_template_kwargs` changed nothing on the model that thinks. On the other one `reasoning_effort: low` turned thinking on, and the first word came after 4.4 seconds and not after 0.2. The list of this server says only that thinking is not a must, and nothing at all for `auto`. So Caboose sends no such wish.
- **Reading the prompt while somebody types.** It helps with a program on one's own computer. On the measured server one model has the start in its cache anyway and the other does not find it again, also not in the same session.
