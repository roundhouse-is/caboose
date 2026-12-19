---
type: Log Entry
title: "Folder turn for a question and an edit that keeps other steps"
description: "A question to the person is their turn, and changing one folder entry no longer merges it with or hides another open step in the folder and Timetable."
tags: [log, folders, edit, turn]
kind: Fix
status: stable
---

Triage of two defects seen on Android in a folder about an invented new job, with an earlier mail asking the person to e-sign the contract and a later mail asking whether they join onboarding in Hamburg or want hardware sent to Munich.

## Triage

| Item | Cause | Evidence before the fix |
|---|---|---|
| A. A question addressed to the person showed as their turn | `FolderRead.entries` asked the model for `todo` with `who: owner` or `others`, but its rule named only answer, choose, send, bring and pay, and gave no example of a question that asks the person to tell or confirm something. The model returned a step with `who: others`. `FolderRead.parsed` maps every value outside its owner aliases to `them`, and `FolderState.next` trusts `entry.who`, so `NextStep.yours` was false. No decision-model check looked at a step whose owner the model put on the other side. Shared vectors only carried the model's `who` back through parsing | Android `FolderRead.kt:30,250`; iPhone `FolderRead.swift:31,284`; Android `FolderState.kt:93-106`; iPhone `FolderState.swift:128-143`; `folders.json` entries |
| B. Editing the question to the person's turn merged it with the contract and dropped the contract action | `FolderState.settle` gives a newer sure step the place of every older step of that kind, regardless of side or task. The new `them` step therefore set `replacedBy` on the older person's contract step before the edit. Editing only that entry (`FolderWork.correct`) sets `fix = MINE`, `fixedAt` and `was` to the entry's own old words. `FolderState.before` then treated the old contract as the previous same-side step the edited entry took the place of, so the folder drew the contract struck through under "You wrote this". `FolderState.repeats` did not match the edit's `was`, so nothing restored the contract. The contract stayed `replacedBy`, left the folder timeline as current and never reached `NextStep` or the Timetable action built from it | Android `FolderState.kt:59-60,223,289-312`; iPhone `FolderState.swift:61-63,239-243,303-315`; Android `FolderWork.kt:562-574`; iPhone `FolderWork.swift:506-513`; Android `ActionsStore.kt:251-268`; iPhone `ActionsDesk.swift:157-176` |

## Fixes

- The reading prompt says a question or request to the folder owner for an answer, choice, confirmation or information is the owner's `todo`, even when the mail says "we" or "us", and the decision model checks every step the reading put on the other side. If the decision model says the owner has to do it, the step is the owner's. Both apps.
- A step the person set with **Not right** or added does not take the place of an older step of theirs unless it asks for the same words; a step they said in a chat keeps its precedence. `settle` still replaces ordinary newer steps, so existing history stays as it was. Both apps.
- The Timetable row builder emits every open person step of a folder, not only the single first one, so an older open step stays an action beside a newer one. Both apps.

## Checks

- The shared `turns` cases and the unit tests for both apps failed before the fixes, then passed. Android lint and the unit tests of both flavors passed (3113 tests in the full flavor). The new Android `FolderTurnEditUiTest.editKeepsOtherStep` passed on the emulator and changes the turn through **What is right?** while checking that both open steps stay open without a struck line.
- The touched suites and full `CabooseTests` passed on iPhone: 1535 tests in 168 suites.
- Screenshots before and after the edit, light and dark, normal and largest text, are in `turn-edit-shots/`.
