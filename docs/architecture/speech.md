---
type: Architecture
title: Speech
description: "How an answer becomes sound: who speaks, the words a voice says, parts a speech model can take, and what happens when it refuses one."
status: stable
tags: [architecture, voice]
---

# Speech

Read aloud, clips and Live send their text through the same code in `audio/`, to `/v1/audio/speech` or to the speech engine of the phone.

## Who speaks

`WhoSpeaks` gives the order, and `WhoSpeaks.maker` builds the `SpeechMaker` of one answer from it.

| Case | First | Then |
|---|---|---|
| The server has a voice | Server | Phone |
| **This phone** is chosen, or the server of that job is known to be down | Phone | Server |
| Only one can | That one | Nobody |

The second one steps in at the first failure of any kind: no connection, an error, a voice that is missing or a text that stays refused. It reads that text and all that follow in the answer, because one change of voice is easier to hear than several. When both fail, the first fault is told.

`PhoneVoice` is the engine behind Android's `TextToSpeech`:

| Part | What it does |
|---|---|
| Voices | Only those where `isNetworkConnectionRequired` is false and that are installed. The list is saved, so Live opens from a shortcut before the engine has started. It is read again when the app starts and when the Voice settings open |
| Choice | The chosen voice of the language, else the one the engine takes for it, else the first. A text in a language without a voice is not read in another one |
| Language | Told by the text classifier: from the whole answer for Read aloud, and in Live from the answer so far. When that is too short to tell, the question is added |
| Sound | `synthesizeToFile` into the cache folder. The file is deleted once it is read, and the player gets the same PCM and rate as from a server, so speed, captions and Stop are one code |
| Engine | Started for the first text and let go after a minute without one. When the system ended it meanwhile, it is started once more. Its speed is set to normal, because the player has the speed |

On the test phone a sentence took 0.15 to 0.3 seconds to make, and the engine 0.25 seconds to start. `PhoneVoiceTest` runs on a device.

## From text to parts

| Step | Code | What it does |
|---|---|---|
| Words | `Speakable` | Uses the parser that draws the answer. A heading, list item, table row or line ends like a sentence. A link is read by its words and a bare address by its host. Code blocks, emoji, source numbers and the source list are left out. |
| Numbers | `SpokenNumbers`, `IcuNumbers` | Writes numbers as words in the language of the text. See below. |
| Parts | `ReadAloud.parts` | Cuts at a line, sentence, clause or word. The first part is short so that sound starts soon, and each next one is up to three times larger. |
| Places to breathe | `ReadAloud.breaths` | Puts a comma in a stretch that is too long, at a dash, bracket or word near its middle. It changes marks, never words. |
| Refusals | `SpeechMaker` | Asks again with more places to breathe, then in smaller pieces, at most eight refusals for a part. What worked is kept until the reading ends. A part that is still refused goes to the second voice, or is skipped when there is none. |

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
| 7:40, 2026-12-05 | The time and the date. In German the day has the ending that goes with the word before it: "am fünften Mai", "der fünfte Mai" |
| 3:58:07 | Hours, minutes and seconds |
| 1 km, $1.50 | The one stays a digit. "Eins Euro" is no German, and a voice reads "1 Euro" as it should |
| 12/05/2026 | Its numbers in their order, because the month may be the first or the second |
| 10-15 | Both numbers with "to" or "bis" between them. With a pause in other languages, and when the second is smaller, as in a score |
| 0042, phone numbers, 7 digits or more | Digit by digit |
| 1.2.3 | Each number, with the word for the point |
| A single digit, B12, 24/7, addresses, file names | Unchanged |

Read by the voice of the phone, 21 sentences in English and 22 in German with times, dates and prices were written down by a speech recogniser and compared. All values were right.

The words come from the phone's own language data through `android.icu.text.MessageFormat`. The language is told by the phone's text classifier from the whole answer, with the question when the answer is too short, or in Live from the question and all that was said so far. The phone's own languages count only when the classifier leans the same way. It also decides the marks: 1.600 is sixteen hundred in German. When the language is not known, or the phone has no words for it, only a run of four digits or more changes, to digits with a space between.

## What is not tried again

Only the answers 400, 413 and 422 can change with a shorter text. A wrong key, a voice the server does not have and a server that cannot be reached end the reading at once, or hand it to the second voice. When the first three parts are refused in every form, the reading stops. The message is always in the app's own words, never the engine's.

## iPhone

The iPhone app has the same rules and tests for cutting the text. `Speakable.swift` holds the words, `Speech.swift` the rest. Read aloud and Live use them, and it makes no clips.

Numbers follow the same rules, in `SpokenNumbers.swift`. Both apps run the cases of `spoken-numbers.json`. `NumberWords.swift` gets the words from `NumberFormatter`, `MeasurementFormatter` and the currency names of iOS. Their interface has no years, ordinals and percent sign, so those are built from its numbers for English and German. In other languages a year is said like any other number, and the voice reads the sign itself.

The speed is that of `AVAudioPlayer`, which keeps the pitch. A backup takes it along.

Who speaks follows the same table, in `WhoSpeaks.swift`. `PhoneVoice.swift` is the voice of the iPhone:

| Part | What it does |
|---|---|
| Voices | What `AVSpeechSynthesisVoice` lists. Those are on the iPhone, so nothing that is read leaves it. Novelty voices are left out. The list is read again each time the app opens. Until it was read, nothing is hidden |
| Language | Told by `NLLanguageRecognizer`, with the same limits and the same help from the question |
| Sound | `AVSpeechSynthesizer.write` gives pieces of PCM, which are joined and played like those of a server |

## The three users

| User | Difference |
|---|---|
| Read aloud | Makes the next part while one plays. Stop cancels both. |
| Clips | Joins all parts into one clip, and says so when a part is missing. |
| Live | Speaks each sentence as it arrives. Words that turn out to be [thinking](context-engine.md#thinking-that-comes-as-text) end the speech, and the answer is spoken instead. A code block is left out from its first fence to its last, and so is a card that the model wrote as text: the voice waits until an open object is whole. |

## Voice and speed

`Voices` holds the one voice of the server for all three. It keeps a voice that the server lists, and reads the list once more when the server refuses the voice. Most servers have one list for all models. A [known service](service-sign-in.md) names the voices with each model, so a change of model can change the voice there. The speed is the player's: one server refused every `speed` but 1 with a 400, and `AudioTrack` can play faster without a higher pitch. See [Voice](../usage/voice.md).
