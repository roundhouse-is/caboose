---
type: Log Entry
title: "Fixed what helpers may use and what comes back from them"
description: "Helpers of a scheduled run keep to its list of tools, text from others is marked, and no answer or task is lost without a word."
tags: [log, update]
kind: Update
status: stable
---

Fixed four faults of [helpers](../../architecture/research-and-subagents.md#sub-agents-and-the-fusion-rule). The helpers of a scheduled run could search and read the web and use skills, also when its list of tools had none of these. Pages reached helpers, and their answers the chat, without the mark for text from others. On a small window the answer of the middle helper was cut out. A fourth task was dropped without a word.
