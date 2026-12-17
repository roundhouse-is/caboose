---
type: Log Entry
title: "Built Your turn in one place"
description: "Implemented Option A Your turn on Android and iPhone with shared vectors, gathered morning notices, live pointer mutations and a count-only widget."
tags: [log, android, ios, actions, widget]
kind: Feature
status: stable
---

Implemented Option A of [Your turn, in one place](../../design/actions.md) across Android and iPhone, following the 17 December decisions:

- **Option A placement**: Android [Timetable](../../usage/timetable.md) opens on **Your turn** (`Waiting for your OK`, `Overdue`, `Today`, `Tomorrow`, `Later`, `No day`) with saved runs below and a Timetable tab badge covering OK + Overdue + Today. On iPhone, **Your turn** stands at the top of **Chats** (top 3 plus **See all N**), in full on **Timetable**, and as a one-line count button in an empty non-temporary new chat.
- **Live pointers, no copies**: Rows point straight to the original folder, letter card, bill, reminder, chat approval or stopped run. **Done**, **Later** and inline approval choices (`Allow once`, `Not now`, `Always for this tool`, with no `Allow all`) mutate the original record and keep an **Undo** bar for steps and bills.
- **Morning notices and widget**: Same-day 09:00 reminders collapse into one `"N things for you"` notice (`Reminder` / `Unlock to read it` when previews are hidden), and the home widget shows only `"Your turn: N"` (or `"Your turn: N, M overdue"`), never item text.
- **Tests and screenshots**: Shared vectors in `android/app/src/test/resources/actions.json` drive both Android (`ActionRulesTest`, `ActionsMutationTest`, `WidgetLogicTest`) and iOS (`ActionsTests`). Light, dark and largest-text screenshots were verified on both the Android emulator and the iPhone simulator using `seed_actions` and `CABOOSE_SEED_ACTIONS`.
