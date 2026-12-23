---
type: Log Entry
title: "An automatic reply is no word of the others, again"
description: "The repair that keeps automatic replies from changing whose turn it is was lost the day it landed, when a later change took it back by accident. It is back on both phones, with its tests and a case for folders that stored the wrong step."
tags: [log, folders, mail, android, ios]
kind: Fix
status: stable
---

The repair landed on 22 December and was lost on both phones: the change that lets the model read bills and papers took it back, with its tests, and did not say so. Until now an out-of-office reply could again replace what the person had to do. The repair is back, on top of what came after it, and no longer takes a notice or a bill that a program sent for an absence, as the first one did. See [Folders](../../architecture/folders.md#many-mails).

## Changes

| Part | Now |
|---|---|
| Reading | An automatic reply that somebody is away gives the absence and the person to go to instead, never a step or a promise |
| Notices, tickets and bills | Sent by a program as well, they keep their steps, days and amounts |
| Your word | A step that you corrected or confirmed is always shown |
| Whose turn | A step of the other side takes the place of the person's only when it is the same task, or when the person said **Done** since |
| Absence | One sentence on the page, until its day has passed or the sender writes themselves |
| News and replies | A mail that asks for news never goes to somebody who is away; a ticket system can still be asked |
| Mail card | A step is named by what it asks, such as **To answer**, not by the model's label |
| Stored folders | A step of yours that had given way to one of the others is open again when the folder is next read, also with no new mail. The old step of an absence stays as a card below it, since nothing stored tells it from a promise of a ticket system. Steps that became one when folders were put together stay one |
| Tests | The shared cases in `auto-reply.json` are back, with a stored folder that is put right on both phones |
