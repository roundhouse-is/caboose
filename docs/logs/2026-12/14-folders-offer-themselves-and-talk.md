---
type: Log Entry
title: "Folders offer themselves, answer at once and work in Live"
description: "A quiet line under an answer offers a folder, a page begins a chat about its folder, the card of a folder rides with the message, and Live notes and takes back."
tags: [log, update]
kind: Update
status: stable
---

Step 7 of [folders](../../design/dossiers.md) is in the Android app. After an answer about several mails of one matter, one line asks **Keep track of this?**, once for each matter. The facts of the mails and the decision model of the server decide, see [the line under an answer](../../architecture/folders.md#the-line-under-an-answer).

**Ask about this** on the page begins a chat about the folder. A short card of the folder goes with a message that is about it, so the answer needs no call first. It is at the tail of the newest message and is not sent again until the folder changes, so the prompt prefix stays as it was.

The tool `folder` has a new action `undo`, for "take that back". Its text changed once for that, so each server reads the tool block of an open chat anew one time. [Live](../../usage/voice.md) shows what was noted with **Undo**, and says that mails are picked on the card in the chat.
