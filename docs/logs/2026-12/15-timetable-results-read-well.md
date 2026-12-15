---
type: Log Entry
title: "Timetable results read well and take a reply"
description: "The notice of a scheduled run shows its result formatted, cuts nothing inside a word, and has Reply, on Android and iPhone."
tags: [log, update, android, ios, timetable, notifications]
kind: Update
status: stable
---

The notice of a scheduled run no longer shows the marks of markdown. On Android the result is bold and italic where the model wrote it, with headings as bold lines and bullets as "•". On iPhone the marks are taken away. The closed line is the first sentence, and a long result ends with "…" between two words. A tap opens the chat, where all of it is.

**Reply** goes on in the chat of the run: the app opens there and sends what you typed, and a tool asks first as in any chat. A run without a chat gets one that holds its result. Reply is only there when a server is set up. Results of several runs fold under one Timetable row that names each.

Reminders, folder, mail and research notices use the same rules, so none cuts a word in half.

[Timetable](../../usage/timetable.md#notifications) says how it works for the user, [Scheduling](../../architecture/scheduling.md#result-notice) how it is built.
