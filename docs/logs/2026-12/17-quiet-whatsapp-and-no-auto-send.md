---
type: Log Entry
title: "Quiet WhatsApp arrivals and no auto-send"
description: "Step 1 of the WhatsApp review: incoming WhatsApp and SMS notifications stay quiet with no server call, and auto-send is removed."
tags: [log, messages, whatsapp, consent]
kind: Change
status: draft
---

Step 1 of [WhatsApp help, reviewed](../../design/whatsapp-review.md#order-to-build) is built on Android: incoming notifications from added chats are recorded quietly with no Caboose notification and no server call on arrival. Following the owner's decision, auto-send is removed across code, settings, limits UI, and [Message replies](../../architecture/messages.md), with [Replies and call-backs on both phones](../../design/proactive-messages.md) updated where auto-send remained.
