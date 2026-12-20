---
type: Log Entry
title: "Tidy up all folders and the chat"
description: "The Folders page row reads every open folder in one run that outlives the page, and the folder tool moves by hand or starts Tidy up in a chat without changing anything until Make changes."
tags: [log, android, iphone, folders]
kind: Update
status: stable
---

**Tidy up all folders** sits at the top of the folders on the Folders page on both phones. It reads every open folder, shows "Reading N of M folders" with a bar while it runs, keeps going when the page is closed, and leaves "Tidy up: N changes to look at" on the Folders page to reopen the list. It is hidden without a decision model.

The `folder` tool gains `move` and `tidy`. A chat can move a mail, paper or entry to another folder or a new one, or out of every folder, with Undo on the card. Tidy up in a chat changes nothing and shows a card with the count and **Look at the changes** that opens the list; only **Make changes** changes folders, also in auto mode. The fixed tool text names the new actions and fields, keeping the prompt prefix byte-stable across turns.
