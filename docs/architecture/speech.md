---
type: Architecture
title: Speech
description: "How an answer becomes sound: the words a voice says, parts a speech model can take, and what happens when it refuses one."
status: stable
tags: [architecture, voice]
---

# Speech

Read aloud, clips and Live send their text to `/v1/audio/speech` through the same code in `audio/`.

| Step | Code | What it does |
|---|---|---|
| Words | `Speakable` | Uses the parser that draws the answer. A heading, list item, table row or line ends like a sentence. A link is read by its words and a bare address by its host. Code blocks, emoji, source numbers and the source list are left out. |
| Numbers | `SpokenNumbers`, `IcuNumbers` | Writes numbers as words in the language of the text. See below. |
| Parts | `ReadAloud.parts` | Cuts at a line, sentence, clause or word. The first part is short so that sound starts soon, and each next one is up to three times larger. |
| Places to breathe | `ReadAloud.breaths` | Puts a comma in a stretch that is too long, at a dash, bracket or word near its middle. It changes marks, never words. |
| Refusals | `SpeechMaker` | Asks again with more places to breathe, then in smaller pieces, at most eight refusals for a part. What worked is kept until the reading ends. A part that is still refused is skipped. |

## Why a stretch has a limit

Some speech models split a text at punctuation and refuse it when one piece is too long. One engine was measured by looking for the longest text that it takes without a mark:

| Text | Longest that worked |
|---|---|
| English words | 215 characters |
| German words | 80 |
| Arabic words | 65 |
| Digits | 42 |
| Malayalam, Chinese, emoji | under 20 |

This fits a limit of about 50 tokens. Only `, . ; : ! ?` started a new piece. A line break, a dash, a bracket, the single character for three dots and Arabic or Chinese marks did not. So lengths are counted as a cost, where a digit or a letter of another script counts for more than an English letter. The start value suits English. Other languages meet at most a few quick refusals, once for each reading.

## Numbers

A model can also go wrong without an error. The engine measured above stopped at "1.6 million", read 1962 as 1990, left out the rest of the sentence after 7:40 and even after 42, while the same values in words were right. The app cannot see that, so `SpokenNumbers` writes numbers as words first. The chat and the Live caption keep them as they were written.

| Form | Read as |
|---|---|
| 1.6, 694,000, 12.5%, 42 km, $2.50 | The value, with the sign or unit as a word |
| 1962, 1980s, 21st | A year, a decade, an ordinal |
| 7:40, 2026-12-05 | The time and the date |
| 12/05/2026 | Its numbers in their order, because the month may be the first or the second |
| 10-15 | Both numbers with a pause |
| 0042, phone numbers, 7 digits or more | Digit by digit |
| 1.2.3 | Each number, with the word for the point |
| A single digit, B12, 24/7, addresses, file names | Unchanged |

The words come from the phone's own language data through `android.icu.text.MessageFormat`. The language is told by the phone's text classifier from the whole answer, or in Live from the question and all that was said so far. The phone's own language counts only when the classifier leans the same way. It also decides the marks: 1.600 is sixteen hundred in German. When the language is not known, or the phone has no words for it, only a run of four digits or more changes, to digits with a space between.

## What is not tried again

Only the answers 400, 413 and 422 can change with a shorter text. A wrong key, a voice the server does not have and a server that cannot be reached end the reading at once. When the first three parts are refused in every form, the reading stops. The message is always in the app's own words, never the engine's.

## iPhone

The iPhone app has the same rules and tests for cutting the text. It does not say numbers as words yet, and it has no samples and no speed. `Speakable.swift` holds the words, `Speech.swift` the rest. Read aloud and Live use them, and it makes no clips.

## The three users

| User | Difference |
|---|---|
| Read aloud | Makes the next part while one plays. Stop cancels both. |
| Clips | Joins all parts into one clip, and says so when a part is missing. |
| Live | Speaks each sentence as it arrives. Words that turn out to be [thinking](context-engine.md#thinking-that-comes-as-text) end the speech, and the answer is spoken instead. A code block is left out from its first fence to its last, and so is a card that the model wrote as text: the voice waits until an open object is whole. |

## Voice and speed

`Voices` holds the one voice of all three. It keeps a voice that the server lists, and reads the list once more when the server refuses the voice. Most servers have one list for all models. A [known service](service-sign-in.md) names the voices with each model, so a change of model can change the voice there. The speed is the player's: one server refused every `speed` but 1 with a 400, and `AudioTrack` can play faster without a higher pitch. See [Voice](../usage/voice.md).
