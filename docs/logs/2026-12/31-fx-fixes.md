---
type: Log Entry
title: "Realtime reasoning, form fixes and bills polish"
description: "Updated realtime voice, Fill a form, bills docs and What's new for issues #474 to #477."
tags: [log, live, voice, forms, bills, design, architecture, usage, android, ios]
kind: Documentation
status: stable
---

- Updated [Realtime voice](../../architecture/realtime-voice.md) and [Realtime voice in Live](../../design/realtime-voice.md) for issue #474: `ask` handles reasoning, calculation, planning, general knowledge, current facts, tools and actions while small talk stays local; after-answer judgement catches direct substantive answers; **One at a time** keeps the chosen chat model for reasoning while the realtime model stays voice only.
- Updated [Fill a form](../../design/form-filling.md) for issues #475 and #476: detail sheet top-row whole-word wrapping at the largest text size in light and dark, mixed-language source selection from the first differing field, empty `finish == "stop"` batch replies classified as offline, and safe abbreviation-pair matching so numbered or masked labels do not collide.
- Updated [Your bills](../../design/bills-folder.md), [Folders architecture](../../architecture/folders.md) and [Folders usage](../../usage/folders.md) for issue #477: short merchant display names on duplicate compare rows (keeping printed legal names in details, receipts and bank checks) and short bill-line evidence beside **Change** when a category comes from bill text.
- Added `0.28.2` **Fixed** lines in `WHATS-NEW.md`, leaving `0.28.0` untouched.
