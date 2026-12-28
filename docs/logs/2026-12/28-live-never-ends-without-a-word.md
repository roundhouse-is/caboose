---
type: Log Entry
title: "Live never ends without a word"
description: "Live no longer says that something is in your calendar when it is not, and an answer that does not come ends in a plain sentence."
tags: [log, voice, realtime, calendar, android, ios]
kind: Fix
status: stable
---

- **Said, so done**: an order with a pause in the middle, such as "Put a haircut in my calendar on Thursday. At three in the afternoon.", got "I've added a haircut" and no event. The check for that now goes by what you said, and also looks at what the voice model says by itself. See [realtime voice](../../architecture/realtime-voice.md#a-promise-without-a-call).
- **An answer or a sentence**: when the model ends without a word, or the server answers with an error, Live says what it knows, or "I could not answer that. Please say it again."
- **Earlier words are not lost**: the answers of the chat reach every realtime server again when Live starts, also one that takes only the person's messages as items.
