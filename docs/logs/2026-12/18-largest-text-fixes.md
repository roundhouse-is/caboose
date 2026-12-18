---
type: Log Entry
title: "Largest text fixes on Android"
description: "The Android screens stop breaking words and losing content at the largest text and display size, and the Tools list has one name."
tags: [log, android, ui]
kind: Update
status: stable
---

The Android screen audit at the largest text and display size found broken words, squeezed rows and content scrolled out of sight. The fixes are grouped by cause:

- Heading rows with an action (`Folders` and `New folder`, `Documents · 4` and `Select`, `What Caboose remembers · 4` and `Add`, `Services` and `Add`, the remembered chip and the skill "When to use") put the action on its own line under the heading when both do not fit on one line. The heading never shrinks or breaks a word.
- List rows with a leading icon and a trailing menu or chevron (folder cards on Chats, document rows in Library Files, the shared folder and document cards) move the icon above the words when the words beside it would be narrower than about 12 characters. The folder card date is no longer clipped.
- The composer placeholder stays on one line and ellipsizes when it must. The search source line under an answer stacks `show sources` under its line when they do not fit side by side.
- Opening a chat shows the start of the newest answer when that answer is taller than the screen, and brings the approval card's heading and question into view when it appears.
- Timetable run metadata wraps instead of truncating. Chat bar titles use two lines at the largest text before ellipsizing.
- The Tools page heading and the Settings row both say **Tools**; the Settings state (`3 need you`) stands on one line or wraps as a unit. The iPhone keeps **Connections**.
- Compose UI tests in `LargeTextUiTest` check the heading and row text layouts, the stacked source line, the opening position of a long answer, the approval viewport, the timetable metadata, the Settings name and the chat bar title. Audit shots before and after are in the audit and polish folders.

See [Connections](../../usage/connections.md) and [Design foundations](../../design/foundations.md).
