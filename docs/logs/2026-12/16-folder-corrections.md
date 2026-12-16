---
type: Log Entry
title: "Folders keep what the person put right"
description: "A folder tells the model which files came with a mail and what the folder knows already, a corrected number stays as written, and a step without its sentence is not kept."
tags: [log, folders]
kind: Fix
status: stable
---

A [folder](../../usage/folders.md#when-something-is-not-right) undid the person's corrections with each new mail of a thread, and read a picture that came with a mail as something to send. Fixed in both apps:

- The model is told which files came with each mail, and a file is read as one that came, from the one who sent it.
- The model is told what the folder knows already: its numbers and people, and what the person corrected, took out or did. It goes at the end of the request, so the start of the request stays the same.
- A number or name that the person corrected, or that is known for sure, shows once, as the person wrote it. Where a later mail names it again, under another label or with a doubt, it is not shown again.
- A step the person marked done stays done when a later mail asks for it again in the same words.
- A step whose sentence is not in its mail is not kept. One whose sentence is there and whose day differs still says **Compare**.
- A number of the kind **Other** has a name that the person can write, such as "Complaint ID".
