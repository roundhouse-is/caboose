---
type: Log Entry
title: "Open health pages close when the lock shuts"
description: "Papers, letters, sheets and the PDF of a health folder that were open when the app was left are not seen again without the lock, and what was typed is kept."
tags: [log, update, health, lock, android, ios]
kind: Update
status: stable
---

A page of a locked Health folder that was open when the app was left could be seen without the lock when the app came back after more than five minutes. The folder page and the letter card closed, but on the iPhone a paper opened from a mail of the folder did not, nor on both phones the paper of a medical bill, and several sheets stayed readable. On Android a letter that was open in a health chat opened by itself after the next unlock when the screen was made again meanwhile.

Now everything that opens over a page and can show something of a health folder goes through one gate on each phone, described in [the lock](../../design/health-folder.md#slice-11-one-lock-one-switch). Papers, letters and the shared PDF close. Sheets wait behind the lock and still have what was typed. Within the five minutes nothing changes. A test on each phone reads the sources and fails for a new sheet or viewer that does not use the gate.

On the iPhone a medical bill with several papers opened them without asking for the lock. They ask now, as the paper of a single bill did, and its mails do too. On both phones the same papers and mails also ask when they are opened from the lists in **Your bills**, and so does a PDF of a folder that holds them. While the lock is shut their rows have no small picture and only the name of the bill. The same invoice in a second mail is under the lock with that mail, and an ordinary bill that came in one mail with a medical one does not ask. On Android a reply, a mail that asks for news and a mail that cancels a subscription keep the warning that they may have gone out, so none is sent twice. The cover of the app switcher now waits until a viewer that the lock closes is gone, however the app becomes active, and lets go after three seconds at the latest. A letter whose card went away while it was open no longer counts as open, so the five minutes begin.
