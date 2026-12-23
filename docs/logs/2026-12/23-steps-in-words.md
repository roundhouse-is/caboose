---
type: Log Entry
title: "Steps in words, papers that move and bills read two ways"
description: "Both phones say in a sentence what a step did, keep the facts of a paper that moves, read health values again, mark a bill amount read two ways, hand over only the sum on the card, say why a page failed and keep the question in Live."
tags: [log, chat, folders, bills, health, live, tests, android, ios]
kind: Fix
status: stable
---

- **Steps**: a step under an answer says what it did in a sentence, with no `key: value`, id or server address. A change that did not happen reads "Asked to". Android no longer shows "auto" as the name of a model above an answer. See [context engine](../../architecture/context-engine.md).
- **Papers that move**: when a mail leaves a folder and a copy of its paper stays, the words and the facts stay with the copy, once. See [folders](../../architecture/folders.md).
- **Read it again** in a health folder reads the health values as well and keeps what the person confirmed or took out.
- **Next step**: the step of a folder keeps its links to the answered steps when entries are joined or read anew.
- **Bills**: an amount that the rules and the model read in two ways is marked to compare. A payment uses the sum on the card, and a printed code with another sum is not handed over. See [pay a bill](../../design/pay-a-bill.md).
- **Pages**: a page that could not be read says why also after a timeout, a refused or unsafe connection and other refusals. See [page reading](../../architecture/page-reading.md).
- **Live**: the question that is worked on stays on the screen while the next words are said. See [realtime voice](../../architecture/realtime-voice.md).
- **Tests**: each stand-in server on iPhone has a port of its own and marks its answers. A turn on each phone reads the pages of a wiki server by their id.
