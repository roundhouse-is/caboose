---
type: Log Entry
title: WhatsApp kept, summarised and drafted on demand
description: "Steps 3 to 7 of the WhatsApp review: a sealed 7-day store of shown lines with gaps and read marks, the chat list, summaries and drafts for a range, the read tool and draft card, 24-hour Your turn drafts, SMS in full, and the iPhone share-sheet path."
tags: [log, messages, whatsapp, sms, android, ios]
kind: Feature
status: stable
---

Built steps 3 to 7 of [WhatsApp help, reviewed](../../design/whatsapp-review.md#order-to-build) on both apps.

- **Kept lines and gaps**: Android stores the `MessagingStyle` messages of added WhatsApp and, in `full`, SMS chats in one sealed blob (`messages_kept.xml`, Keystore key, not in backups) for 7 days fixed, deduplicated, with codes masked to `a code came`. Read marks come from `REASON_APP_CANCEL`, and listener, hidden, count and missing-name gaps are recorded. Clearing removes a chat or all. Chat lines are never logged. The page lists the added chats newest first with new counts and **Summarise** and **Draft a reply**.
- **Summary and draft on demand**: a range row (Since I last opened it, Today, Last 2 days, Last 7 days), a summary in 3 to 6 points with the gap line always below it, the nothing-seen state, and a draft sheet with the last lines and **What should it say?**. Sending is only a tap, to a person or a group; when the notification is gone the draft is copied and WhatsApp opens.
- **In a chat and Your turn**: the `messages_read` tool returns kept lines for a chat and range, `messages_draft` draws the app's draft card, and an unsent requested draft waits under Today for 24 hours at most. `reply_draft` joins the shared Your turn rules and `messages.json`/`actions.json` vectors.
- **iPhone**: share sheet only for **Summarise** and **Draft a reply**, with no per-sender Shortcuts automation. The same pure retention, clearing, gap, range and prompt rules are in `Messages.swift` and tested against `messages.json`.
- **Phone test**: the design page now lists the assumptions the pending phone test must confirm, including message lists, counts, group names, `shortcutId` stability, removal reasons, media lines and reply actions.
- **Checks and shots**: tests with stand-in notifications and stand-in servers on Android and iPhone; a deliberate break of the gap line made `ChatLogTest` fail and was reverted. Screenshots of the chat list, summary with gap line, draft card and nothing-seen state in light and dark, normal and largest text are in the shared shots folder, with the iPhone draft card beside them.
