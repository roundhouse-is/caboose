---
type: Log Entry
title: "A folder's name is only a hint"
description: "A message that holds the name of a folder by chance no longer waits for new mails or shows the folder's card, on both phones."
tags: [log, folders, chat, android, ios]
kind: Fix
status: stable
---

- **No needless look**: a question about a "Studio Lisbon" vase looked for new mails of the trip Lisbon for up to eight seconds and put the card of the trip under the answer. The decision model now says whether the folder is meant and whether a new mail can matter. See [Which folder is meant](../../architecture/folders.md#which-folder-is-meant).
- **The line names the folder**: "Looking for new mails in Lisbon".
- **Old names**: a renamed folder is not found by the name that it had before.
- **Pictures in a folder's chat**: a question about a picture or file of its own does not wait for mails.
- **Live on the iPhone** waits three seconds for new mails, as on Android, and no longer eight.
