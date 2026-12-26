---
type: Log Entry
title: "Faults that the evaluation found"
description: "Folder cards have the price and say that they are a part, a wrong half hour goes back to the model, an answer cannot say that a reminder is set when it is not, folders keep their room in a 64k window, and bills know French months."
tags: [log, chat, folders, tools, bills, android, ios]
kind: Fix
status: stable
---

An evaluation of whole turns with three sets of models found these. Each is repaired where it came from, on both phones:

- The card of a folder left out what else holds now, such as a price, and told the model to answer from it alone. See [the folders](../../architecture/folders.md).
- A friend named in any chat brings their lines of Your people.
- "Um halb acht" was set as 20:30, and an answer said that a reminder was set when no tool had run. See [the two checks](../../architecture/model-routing.md).
- With all tools of the phone on, a window of 64k had no way to reach the folders or a connected service. See [small windows](../../design/small-windows.md).
- "10 janvier 2027" on a bill was no date. The month names are now those of the folders, in 13 languages.
- A model that thinks before it answers used up the small limit of a side question, so mails were not judged and bills not read. It now has room for that, and an answer that never began is a fault and not an empty one.
- Whether a run only asks was judged with a limit that fits one decision model. Now the likelier of two answers counts.
- One server puts null where a part of an answer has nothing to say, and Android lost the answer over it. Null now means the same as a field that is left out.
- On a server without a decision model a mail that confirms a payment was taken for a bill, and a bill that thanks for an earlier payment could be left out. See [how the look works](../../architecture/folders.md#how-the-look-works).
