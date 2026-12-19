---
type: Log Entry
title: "Shopping round 1a on Android, design review"
description: "Order timelines show only new lines, late and missing rows offer I have it, writing a mail leaves a receipt and a no-reply banner, Add to calendar spans every expected day, and a delivered order never offers Track."
tags: [log, android, shopping, orders]
kind: Fix
status: stable
---

Applied the round 1a rows of the [design review of the remaining build](../../design/shopping.md#design-review-of-the-remaining-build) to the Android order pages.

The order and receipt pages draw only timeline lines that the facts above do not already show, each with a plain label. Late and missing order rows offer **Write the mail** and **I have it**, with **Later** in the late row menu; **I have it** clears "It did not come". Opening the mail app marks the order as asked and the order page shows "Marked as asked" with **Undo**. A no-reply sender puts "Add the shop's address" in a banner in Caboose while the mail app opens, never in the mail body. **Add to calendar** makes one all-day event across every expected day. A delivered order no longer offers **Track**, as part of UX finding 10. Docs, the `asked` and `noreply` debug seeds, unit tests and Compose tests are updated, with screenshots in light and dark, normal and largest text.
