---
type: Log Entry
title: "Answer a mail from Your turn, and several open steps per folder"
description: "A question from a folder mail becomes a Reply row with choices and a checked draft, and a new question no longer hides an older open step on either phone."
tags: [log, folders, mail, timetable, approvals]
kind: Feature
status: stable
---

A folder about an invented new job has two mails: one asks the person to e-sign the contract, and a later one asks whether they join onboarding in Hamburg or want the hardware sent to Munich. Work on both phones.

## Changes

| Part | What changed |
|---|---|
| Several open steps | `FolderState.settle` makes a newer step of the person take the place of an older one only when it is the same task, using `FolderRead.SAME`; without an answer both stay open. A step said in a chat keeps its precedence. Each open step is its own folder card with its own Done, and the Timetable has a row per open person step. Where it stands names the count when there are several |
| Reply reading | A step carries `reply` and up to four `options` with their quotes, from the same reading request. The app checks the step is a sure step of the person from a mail and drops an option whose quote is not in the mail; fewer than two leaves none. A question without choices still has Reply; a paper's step stays plain |
| Reply row | New `folder_reply` kind in Your turn with **Reply**, and **Done**, **Later** and **Open the folder** in the menu. The blank sheet chooses an option or own words, writes with the thread language and tone, checks the draft like a follow-up mail, keeps it in `FolderTold.replies`, and sends to the sender only through `email.send` and its gate |
| Nothing can send | With Send off the sheet offers Save as draft, Open in mail app and Copy with the line about Connections; a signed-out or gone mailbox offers Open in mail app and Copy; no mail app offers Copy |
| Both apps | Android `FolderReply.kt`, `FolderReplyUi.kt`, `ActionRules.kt`, `ActionsStore.kt` and iPhone `FolderReply.swift`, `FolderReplySheet.swift`, `ActionRules.swift`, `ActionsDesk.swift`. Database version 24 adds `reply` and `options` on `folder_entries` |
| Shared vectors | `folders.json` gains `replies`, `replyDrafts` and `turns.open`; `actions.json` gains `folder_reply` buttons and a board case |

## Checks

- Android unit tests for the shared vectors, reply draft and recipient rules, state and actions passed, and Android lint and both unit test flavors passed (3139 full, 3010 play). The new `FolderReplyUiTest` passed on the emulator: both open steps on the folder and the Timetable, Reply, choose, draft, send gate and no-send fallback.
- iPhone unit tests passed: `FolderTests`, `FolderCorrectionsTests`, `ActionsTests` and `FolderReplyTests` (112 tests). The full `CabooseTests` ran 1542 tests with one unrelated WebKit cookie check that passed alone. The new `FolderReplyUITests` passed: two open steps and Reply through the send gate, and the no-send fallback in light and dark, normal and largest text.
- Screenshots of both phones are in `answer-shots/`, light and dark, normal and largest text: the folder with two open steps, the Timetable with both, the Reply sheet with options, the draft, the send gate and the no-send fallback.
