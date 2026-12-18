---
type: Log Entry
title: "Bills ask before keeping a payee"
description: "Both apps ask once on a bill before keeping a new payee and account, warn about a changed account only against kept payees, and list kept payees for removal."
tags: [log, update, bills, payments, privacy, android, ios]
kind: Update
status: stable
---

Both apps now ask once on a bill from a payee and account that are not kept yet: "Keep Musterstrom and this account for next time?" **Keep** stores the payee and account on the phone. **Not now** stores nothing and does not ask again on that card. The next bill from that payee asks again.

The account-changed warning and the **Kept payees** list use only kept payees. The list in Library on Android and Memory on iPhone lets the person remove one. Payees stored before this change stay kept without a question. Android and iPhone have tests that a new payee is not kept until Keep and that the warning only fires against kept payees.

[Pay a bill](../../usage/pay-a-bill.md), [Pay a bill on iPhone](../../usage/bills-on-iphone.md) and the [design](../../design/pay-a-bill.md) say how it works.
