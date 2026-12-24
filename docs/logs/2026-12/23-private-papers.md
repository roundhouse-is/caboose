---
type: Log Entry
title: "Make a paper private"
description: "On both phones a paper, a photo or an attached file can be made private from its menu, and then opens only with the screen lock in every folder, chat, card, list and search."
tags: [log, folders, chat, library, lock, android, ios]
kind: Update
status: stable
---

[Private papers](../../design/private-papers.md) is built on Android and iPhone (issue #153).

| Part | Now |
|---|---|
| The menu of a paper, photo or attached file | **Make private**, and **Not private any more** in the same place |
| While the lock is shut | The name, a lock and "Private". No picture, no line of its words |
| Opening, **What it says**, the sentence that a fact was read from, sharing, the folder as PDF, an expense claim | Ask for the screen lock. One unlock opens Your health and every private paper, for five minutes after leaving |
| The same file elsewhere, a turned photo, a copy that Caboose made | Private too |
| Medical bills in Your bills | Their papers ask by themselves as before, until the person takes it off. The line "Papers of a medical bill are kept as safe as Your health." is gone |
| The page of a bill | Its papers say Private, one row **Unlock to open the papers** stands for all of them when each is private, and the picture beside a missing sum and the sentences of a contract go while the lock is shut. The menu of the page has **Make private** and **Not private any more**, as Your bills has no list of papers any more |
| Search | Finds a private file by its name and not by its words, and no chat by them |
| Chats | Answer from a private paper as before, and never show the page |
| Backup | Carries the marks, and both apps read those of the other. A restore joins them with those of the phone, private wins, and no paper opens by it |
| A paper that comes back without its file | Stays private by its words, also in the search. The file that is fetched later is private too, and **Not private any more** opens both |
| Bill card | The cut-outs of a private bill go while the lock is shut |
| A paper left open when Android ended the app | Is not drawn again before its mark is read |
| iPhone | **Show the letter** and **Show the bill** open in the viewer that folders use |

The store of Android is version 47 with the table `private_papers`. Papers from before have no word and open as they did. Shared cases for both phones are in `lock.json`.
