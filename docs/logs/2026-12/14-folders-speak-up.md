---
type: Log Entry
title: "Folders speak up"
description: "On Android, open folders look for their mails in the background, remind of what is due and have a mail ready when no answer came."
tags: [log, update]
kind: Update
status: stable
---

An open folder now looks for new mails by itself, about every 15 minutes. It tells you when it is your turn, the evening before an appointment, when a date or an amount changed, and when no answer came. There is at most one notice a day for each folder, none at night, and a locked phone does not show which folder it is. **Done**, **Later** and **Close folder** work from the notice.

Before Caboose says that nothing came, it looks in your mailbox. Then your server has written a short mail that asks for news, in the same thread and with the case number. You read it, change it, and send it or save it as a draft. Nothing goes out by itself.

The line on the card now says that Caboose looks in the background. Each folder has one switch for its reminders.

[Folders](../../usage/folders.md#reminders) says how it works for the user, [Folders](../../architecture/folders.md#reminders) how it is built.
