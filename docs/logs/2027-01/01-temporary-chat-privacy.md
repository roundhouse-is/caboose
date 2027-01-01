---
type: Log Entry
title: "Temporary chat privacy approved design docs"
description: "Added Temporary chat privacy design doc and updated usage, architecture and index pages for issues #478 to #484."
tags: [log, update, privacy, chat, design, usage, architecture, android, ios]
kind: Update
status: stable
---

- Added [Temporary chat privacy](../../design/temporary-chat.md) (draft) recording the approved design for issues #478 to #484 and the owner decisions of 1 January 2027: web search starts **ON** and remembers the last choice with a live status line, per-attachment **Redact** defaults to **OFF** while text and search redaction start **ON**, and Android uses a pause-only app-switcher overlay with no `FLAG_SECURE` so screenshots keep working.
- Updated [Temporary chat usage](../../usage/temporary-chat.md) and [Temporary chat architecture](../../architecture/temporary-chat.md) for the **Privacy** info sheet, status line, per-chat switches, **Use Private mode**, redaction review/placeholder restore, metadata stripping, provider and IP limits, copy/share warning, pause-only recents cover, memory summary/reset and OS crash/diagnostic limits.
- Updated the design, usage and architecture index pages.
