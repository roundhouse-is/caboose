---
type: Log Entry
title: "Five restrictions went or got looser"
description: "Links, recipients, long mails, auto mode and mail servers at home: what stopped people and protected nobody is gone, on both phones."
tags: [log]
kind: Update
status: stable
---

# Five restrictions went or got looser

On 25 December 2026 five restrictions that served nobody were changed:

- **Links.** A link whose address only names a sign-in is kept. It is blanked only when it also carries a random value, or a value in a field such as `token` or `code`. A link that a person could tap in an earlier answer stays a source.
- **Recipients.** A mail goes to up to 50 addresses, not 5. From 6 on the card says how many there are and shows all of them with a tap.
- **Long mails.** A mail no longer ends after 4,000 letters. A part is as large as the window of the model allows, and the model can read on to the end.
- **Auto mode in apps.** On Android it opens any app that may be used, for the task. Banks, password apps and Settings stay out, and so does an app that is off.
- **A mail server at home.** Its own certificate is shown once and then trusted exactly, see [A server at home](../../architecture/email.md#a-server-at-home).

[Approvals are the user's to set](../../adr/0003-approvals-are-the-users-to-set.md#where-auto-mode-asks) now says that auto mode grants, and lists every place where it still asks, with the reason.

On 26 December 2026 six of those places stopped asking in auto mode: the download of Python, the download of what the phone needs to listen, the check of a search service that bills each search, a link in a mail that leads to another site, the days of a letter for the calendar, and **Ask again**. Without auto mode nothing changed.
