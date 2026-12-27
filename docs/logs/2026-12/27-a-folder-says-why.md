---
type: Log Entry
title: "A folder says why it needs you, and new mail rises"
description: "The row of a folder names its reason first, new mail stands before steps that are far off and is counted by its own name, on both phones."
status: stable
kind: Fix
tags: [log, android, ios, folders]
---

# A folder says why it needs you, and new mail rises

A folder whose look for mail had stopped counted as "needs you", but on Android its row said only "Their turn". New mail counted as "needs you" too, and stood behind every step of the person, however far away.

The row now says [the reason first](../../design/ux-redesigns.md), then where the matter stands. New mail comes before steps that are more than 7 days away. By itself it is "New mail", in the count on Chats and as a heading on the page Folders. On the page of a folder, the conversation with the new mail has the same mark.

A look that stopped is no longer a job for the person. Caboose [takes it up again](../../architecture/folders.md#a-look-that-stopped) when the app is opened, when the network or the server is back, and with the usual round. Until then the row says "Still looking for new mails". Only a wanted sign-in, a refused key, or three tries over at least a day that came to nothing count as "needs you". A fault of one folder stands in its row. What a mailbox or the server wants is said once above the folders, with a button that leads there, and counts as one thing.
