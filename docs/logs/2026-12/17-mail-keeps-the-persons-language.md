---
type: Log Entry
title: "Mail keeps the person's language"
description: "German, French or Malayalam mail no longer changes the language Caboose writes in. One setting, as the phone by default, goes into the stable part of every prompt that makes text for the person, on both apps."
tags: [log, fix, android, ios, folders, context]
kind: Fix
status: stable
---

Scanning mail in another language could switch folder names, "Where it stands", steps, reminders and answers to the language of the mail. The folder name asked for the language of the mail outright, the other folder prompts named the phone's language once in the middle of a long request, and the timetable and the research report named none.

Now one language holds, set under **Language** in the instructions section of Settings, as the phone by default. Its line ends every prompt that writes for the person and sits in the frozen system prompt of a chat, so the prefix stays byte-stable. Names, case numbers, addresses and quotes stay as written, and mail to the other side stays in its language. A folder's "Where it stands" is written again once after a change. See [the person's language](../../architecture/context-engine.md#the-persons-language).

`person-language.json` holds the cases of both apps: the lines, the prompts that must hold them, and German, French and Malayalam mail read for an English person and the reverse through a stand-in model.
