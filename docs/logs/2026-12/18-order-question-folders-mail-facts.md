---
type: Log Entry
title: "Order questions stay out of unrelated folders"
description: "A chat no longer joins an unrelated folder or asks before reading mail; mail reading gives Ships to, stated status only, and carrier tracking links."
tags: [log, folders, mail, orders, tracking]
kind: Fix
status: stable
---

Triage of backlog #26 (order update question, Android with auto mode on), then the fixes on Android and iPhone:

## Triage

| Item | Cause | Evidence before the fix |
|---|---|---|
| A. Chat attached to an unrelated folder and folder chosen | An empty folder name picked the only folder; a folder card in the chat made that folder active; reading a folder always showed a card in the chat | Android `FolderAsk.kt:34` returned the only folder for an empty name; `FolderTool.kt:109-117` made a single folder card active; `FolderTool.kt:139` showed a card on every read; `FolderTail.kt:57-58` used a single card as the active folder. iPhone `FolderAsk.swift:22`, `FolderTool.swift:72-77`, `ChatFolders.swift:15-16`, `ChatModel.swift:809-815` did the same |
| B. Model asked before reading mail | The read mail tools were not carried at the start on Android unless the decision model or an intent word added them, while the folder tool was carried by `FolderTool.given`; the system prompt had no rule that reads need no permission and no general "do not ask for permission"; the read tool descriptions did not say they run without asking | Android `Agent.kt:164`, `Plan.kt:10-14,79`, `FolderTool.kt:80`, `Context.kt:115-124` and `MailTools.kt:43,48`; iPhone `Prompt.swift:35-43` and `MailTools.swift:21,26` |
| C. Delivery address shown as "Delivered to" | Mail reading returned only raw text with link hosts; there was no app-computed order facts block, so the model labelled the address and status itself | Android `MailOps.kt:97-106`; iPhone `MailDesk.swift:131-134` |
| D. DPD number had no carrier tracking link | Mail reading listed only the mail's own links; no carrier URL pattern table existed | Android `MailOps.kt:97`; iPhone `MailDesk.swift:131` |

## Fixes

- **Folders**: `FolderAsk.pick` no longer turns an empty name into the only folder. A chat is active on a folder only from its `FolderChats` binding (`about`), never from a single card in the thread or a read result. The folder tool description says to search mail directly when no folder matches. Both apps.
- **Reads need no ask**: `MailTools.given` carries the read mail tools from the first turn while a mailbox may be read, and iPhone `ChatModel` carries `email_search` and `email_read` too. The fixed system prompt on both apps says the app asks before changes and reads need no permission, never ask whether to look. `email_search`, `email_read` and `email_verification_code` descriptions say they run without asking. The prompt prefix stays byte-stable; tests compare the system prompt and tool block bytes across turns.
- **Order facts**: `OrderMail` (`mail/OrderMail.kt`, `Mail/OrderMail.swift`) reads stated status labels and delivery address labels. A delivery address is labelled `Ships to` unless the mail states it was delivered (or uses a delivered label). Status appears only when the mail states it. `email_read` puts these lines in its result.
- **Carrier links**: `Tracking` has one table for DPD, DHL, Hermes, GLS, UPS, Deutsche Post and FedEx public tracking URL patterns. A number named with its carrier or present in a carrier link becomes a `tracking:` line in `email_read`, beside the original `links:` line with the shop link.
- **Tests and checks**: Shared invented cases in `orders.json` run in `OrderMailTest` and `OrderMailTests`; `OrderQuestionTest` and `OrderQuestionTests` use a stand-in model server and invented mail or a Leipzig trip folder for A to D. Android `TurnLoopTest` covers the folder read and the no-ask prompt. Deliberate break: changing `Ships to` to `Delivered to` in `OrderMail.kt` made `OrderMailTest.orderFactsLabelAddressAndKeepOnlyStatedStatus` and `aShopLinkStaysBesideTheCarrierLinkInTheReadResult` fail; restored, both pass. Android `make lint test` passed for both flavors, and `TurnLoopTest` passed on the emulator (8 tests). On iPhone the touched suites passed (149 tests in 6 suites); full `CabooseTests` ran once (1460 tests in 161 suites) with one unrelated `DocPictureTests` failure that passed alone (6 tests).
- **Docs and screenshots**: Updated [Folders](../../architecture/folders.md), [Email](../../architecture/email.md), [Mail guide](../../usage/email.md) and [Debug launch flags](../../reference/debug-flags.md). Screenshots are in the shared `order-shots` folder.
