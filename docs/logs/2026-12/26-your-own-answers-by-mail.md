---
type: Log Entry
title: "Caboose sees your own answers by mail"
description: "A mail that is found or read brings its conversation with the person's own answers, also from sent mail, in chats and folders, on both phones."
tags: [log, email, folders, android, ios]
kind: Fix
status: stable
---

| Before | Now |
|---|---|
| A search looked in the inbox alone | It looks in the inbox and sent mail |
| A mail came alone, so days that were offered could be taken for agreed | Its conversation comes with it, each mail marked as written by the person or by others |
| "There is no answer" could mean that sent mail was not looked in | The result says which folders were looked in |
| Quoted lines read like the words of who sent the mail | They stand apart, marked as quoted |
| A folder read "the 27th suits me" without the offer, and guessed the month | Both are read together, and the day is checked against the offer |
| A folder of a mailbox without an all-mail folder never got sent mails | The answers in its threads come from sent mail |
| An answer from an alias at Gmail, or from a second connected mailbox, counted as written by others | It is the person's own |
| The page of a sent mail had no buttons | **Ask about it** and **Add to a folder** are there |
| "The appointment I agreed with my dentist" ended at past chats, or with a guessed day | The mail is searched before the chat gives up, and wider when the first words find nothing |
| On Android a chat with a model of 64k had no way to the mailbox | `more_tools` is there, as on iPhone |

See [Conversations](../../architecture/email.md#conversations) and [folders](../../architecture/folders.md#looking-again).
