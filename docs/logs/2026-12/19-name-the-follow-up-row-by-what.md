---
type: Log Entry
title: "The follow-up row names the ask"
description: "On both phones a folder waiting for news says Ask who for news, the wait and folder on the second line, and Check the mail or Write the mail. The folder card and the notice use the same words, and sending the draft is one ask."
tags: [log, fix, android, ios, folders]
kind: Fix
status: stable
---

A folder waiting for news showed "No news since 16 December." with the folder under it and a button "Read it". Behind it was a follow-up mail that was already drafted, so the row read like a status with no action.

Now the row says "Ask Kestrel Laptops for news", "No news since 16 December · Laptop repair" and "Check the mail" when the draft is ready, or "Write the mail" when it is not. A mail reminder uses the same ask with the title it has today. The folder page's card and the notice's action use the same words. Opening the draft shows From, To, the subject and the text with **Send it**, and no second "Send this email?" question. A screen reader reads title, second line, then the button.

The words are in the shared rules of both apps, with cases in `actions.json`.
