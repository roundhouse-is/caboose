---
type: Log Entry
title: "Your bills finds the bills in the mail"
description: "Your bills looks through the whole span of each mailbox, forgets nothing that nobody could judge, and keeps bills that have a code or a link instead of an account."
tags: [log, bills, folders, mail, android, ios]
kind: Fix
status: stable
---

- **The whole span**: every mail of the chosen months is looked at, not the newest 50. The model first says which senders may send bills, so only their mails are fetched. A look that breaks off goes on where it was. See [How the look works](../../architecture/folders.md#how-the-look-works).
- **Nothing is dropped**: a list header no longer leaves a mail out, and a mail that the model is not sure about is kept with its words. A sender is left out only when the model has seen all its different subjects, and after the first look every new mail is judged by itself.
- **Slow and strange servers**: a slow model server gets fewer senders at a time, a mail it always refuses waits for the person, and a mailbox that numbers its mails anew at every sign-in waits and says why.
- **Few words kept**: sender and subject of a mail are gone from the list of the look once it is judged, and the senders of a mailbox once that mailbox is looked through.
- **Bills without an account**: a payment code, a link of the sender or the paper itself is a way to pay too. An amount that cannot be read is called missing. See [Ways to pay](../../architecture/folders.md#ways-to-pay).
- **After the update**: the span is looked at once more, and mails that gave no bill are read again. What the person decided stays.
- **Old bills**: one that is found more than 30 days past its day, without a reminder, says "Paid? Not known". It is not called late, gives no notice, and is not in Your turn or the sum of the month. The person can say that it is paid, or that it is not paid yet. A paper added by hand says what it says.
- **A new page**: Your bills goes by what there is to do: To pay next, Have a look, the month, Subscriptions and All bills. The papers of a bill stand on its page. Concept B, sections by kind, is replaced. See [The page](../../design/bills-folder.md#the-page).
- **One tap when unsure**: a sender that may have sent a bill is asked about once, an amount or a day can be typed, and a mail that was missed can be searched for. The answers go to the model as examples and block nobody.
- **A true question**: the sum of a bill is asked about only for a reason, which its page names. A bill that prints one sum is to pay next, also when nothing else on it confirms it. What was paid before is taken off, and when only the rules on the phone read the sum, each other sum on the paper has to fit it. The bills kept with a question by an earlier version are looked at once, after the update. See [How it works](../../architecture/folders.md#ways-to-pay).
