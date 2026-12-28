---
type: Log Entry
title: "A pause between two sentences loses nothing"
description: "Live takes what is said after a pause into the same order, in both ways of talking, and asks for one answer instead of up to 30."
tags: [log, live, voice, android, ios]
kind: Fix
status: stable
---

"Add dinner with Clara tomorrow at seven." A pause. "And a run with Tom on Friday at eight." The second sentence, or both, could get lost.

| Way | What it was |
|---|---|
| Talk anytime | With a pause of about half a second the second sentence began before the server had closed the first. The app asked for an answer into it, the server cut the words where they were, and every piece made the app ask again |
| One at a time | The microphone shut after 1.1 seconds of quiet and opened after the answer. What was said between was not heard |

The [rules](../../architecture/realtime-voice.md#going-on-after-a-pause) are the same on both phones. Tried on the Android emulator with a Roundhouse server, a synthetic voice and an invented calendar:

| Orders of two or three parts, or with "No, Friday." | Done whole before | Done whole now |
|---|---|---|
| Talk anytime, pause of 0.4 s | 1 of 7, up to 30 requests for an answer | 9 of 9, at most 4 requests |
| Talk anytime, pause of 0.5 to 3 s | 13 of 17, up to 13 requests | 13 of 13, at most 5 requests |
| One at a time, pause of 0.5 s | 1 of 1 | 2 of 2 |
| One at a time, pause of 1 to 3 s | 0 of 4 | 10 of 10 |

Of the four that failed with a longer pause, two were stopped too early by the test itself and one was a mistake of the chat model. Ten of the 13 tries of now ran before the last repair, the two calls for one order.

"Yes." and then "And make it ten." while a card waits is taken as one change, or, when the yes was done already, as the next request. Nothing was added twice in any try.

The same kind of orders was then given to the iPhone app in the simulator, with sound files as the microphone. Talk anytime did 10 of 10 with pauses of 0.4, 1 and 2 s, and each event was there once. One at a time did 10 of 11 with pauses of 0.4 to 6 s; in the other one the app was not sure of the weekday and asked.

Nothing waits longer. With Talk anytime the first sound came 7.4 s after the end of the words, before and now, for a plain sentence and for an order in two parts (medians of 7 to 9 tries each on Android). The chat model takes 5.8 s of it. It also makes the slow tries, up to 19.6 s, when it asks for a tool a second and a third time. One at a time took 8.7 s before (median of 2) and 8.8 s now (of 5).

## A room that never gets quiet

With a television beside the phone the answer waited until it stopped, or for good. Now an answer that is ready waits 15 s at most, and one order begins anew at most four times. Three more faults of Talk anytime, all older than this change, are gone on both phones:

- A word that began just as a look-up started kept its answer back for ever, since the server never heard the end of it.
- What was said during a look-up went to the server in one burst. After half a minute of it the voice model of the server stopped for everybody. That the burst did it is likely, not proven. More than 10 s now go at four times the pace of speech.
- When a server stops without a word, Live closes the talk after 10 s of quiet and goes on one at a time. Before, it listened for ever.

## What stays

- When an answer is stopped, Roundhouse refuses the app's note that its call did not run. The words from before and after the pause are still both in the talk, and all 10 such orders were done whole.
- On a phone with Android 12 or older whose own speech recognition listens, Live one at a time does not hear while it thinks, since that recognizer does not say when words begin.
