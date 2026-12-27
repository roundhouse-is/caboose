---
type: Log Entry
title: "Undo takes back only its own"
description: "What you added or changed after a card stays when you tap Undo on it."
status: stable
kind: Fix
tags: [log, android, ios, undo, folders, calendar, skills]
---

# Undo takes back only its own

Some cards took out more than they had put in:

- **Set up from a link** took out a server or a skill with the same address or name, also one that you added yourself later. The card now keeps what it added, see [Set up from a link](../../design/set-up-from-link.md). A card from before this version does not know that, so it offers no Undo and says where to remove the thing by hand.
- **A changed event** of the phone's calendar got its old place and note back over newer ones of yours. Undo now leaves it alone and says so, see [Undo](../../architecture/calendar-events.md).
- **Several added events** of which you moved or renamed one: the others go, and the note names the one that stays.
- **A moved mail** came back into the old folder also when you had taken it out of there before.
- **Undo without a connection** said on Android that nothing was taken out, and the button was gone. It now stays, with a line that says to try again when you are online. A quick second tap does nothing.
