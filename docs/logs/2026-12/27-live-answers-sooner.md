---
type: Log Entry
title: "Live answers sooner"
description: "Live waits for no look at the tools, says a new event without one more round, and tells when the server still loads a model."
tags: [log, live, voice, android, ios]
kind: Fix
status: stable
---

A calendar order in a chat with 60 messages, spoken to a Roundhouse server that was warm, with 45 tools of a connected service. The event had to be found by the date of another one, so the chat model looked it up first. Adding events was allowed for good, so no card is in these times. Five runs each, from the end of the speech to the first sound that says it is done.

| | Before | Now |
|---|---|---|
| Median | 18.3 s | 11.9 s |
| Worst | 18.9 s | 17.9 s |

In four of the five runs the round for the wording was left out, which took 6 seconds here. In the fifth the decision model was not sure, and the chat model went on. On a real phone five spoken weather questions went from 9.3 to 6.6 s to the first sound (median; worst 10.0 and 8.5 s), because no look at the tools goes before them.

| Repaired | What it was |
|---|---|
| [The look at the tools](../../architecture/context-engine.md#which-tools-a-chat-carries) | A spoken question could wait 2.8 s for a decision about every tool that was not in the chat |
| [A round only for the wording](../../design/realtime-voice.md#how-soon-the-answer-comes) | After an event or a reminder was set, the chat model wrote a sentence that the voice model then said in its own words. Two questions to the decision model now say whether anything else was asked for. None of 85 tried messages with a second wish was missed |
| A second question of the voice model with nothing new said | It was worked on again, for about 10 s. Now the voice model gets the answer that is there |
| A model that still loads | Nothing said so. Live names the voice model or the chat model, and lets the chat model read the prompt when it opens |

## What stays

- Each round reads the chat again where the server keeps only the front of it. With this chat that was 6 s for the first round and 2 s for the next. Reading ahead when Live opens loads the model, but did not make the first round shorter on this server. Only the server can keep more.
- A decision model that is never sure leaves the round for the wording in. The answer is then as late as before.
