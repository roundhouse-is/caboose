---
type: Log Entry
title: "A no is a no, and a search finds more"
description: "After a no nothing stands in the chat as done, and a mail search with too many filters finds the nearest mails, on both phones."
tags: [log, email, chat, android, ios]
kind: Fix
status: stable
---

| Repaired | What it is |
|---|---|
| [After a no](../../architecture/model-routing.md) | An answer said "I've added your appointments" though the person said no to the card. It is taken back now |
| Mail search | "All" as the account was an error. It means every account now |
| [Too many filters](../../architecture/email.md) | A search in which one word did not fit found nothing. Now it gives the mails with the most of the words and says so |
