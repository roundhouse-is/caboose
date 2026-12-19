---
type: Log Entry
title: "Reading mail for a folder"
description: "A design for how every folder reads its mailboxes, with a mailbox choice for Your shopping and Your health, one status line and reading that resumes and tries again by itself."
tags: [log, design, folder, mail]
kind: Update
status: stable
---

[Reading mail for a folder](../../design/mail-reading.md) is new. Your shopping read every mailbox in one go that had to end in 20 seconds, and showed raw addresses in amber when it did not. Now each mailbox is off until turned on, a mailbox is called by its provider, one line at the top says how the reading goes with one action, and the reading goes in small steps that are kept, resume where they stopped and try again after 1, 5, 15 and 60 minutes, then every 6 hours.
