---
type: Log Entry
title: "Folders do not ask about a mail that plainly does not fit"
description: "A private mail of somebody who is in two folders is no longer a question in each of them, and an empty reply says what it is, on both phones."
status: stable
kind: Fix
tags: [log, android, ios, folders, mail]
---

# Folders do not ask about a mail that plainly does not fit

A person who was in two folders made a question in each with every mail, also with an invitation to a weekend. The model was never asked about such a mail.

| Before | Now |
|---|---|
| Each mail of the sender waits in both folders | One that is about something else goes, when two models agree. One that could fit is asked about once, [in the folder that fits better](../../architecture/folders.md#what-belongs) |
| Mails that waited for this reason stay | They are placed again at the next look, without a notice. What you decided stays |
| A reply without a subject is "Re:" and "On Monday ... wrote:" | The subject of its conversation, and its papers or "No text of its own" |

**Tried with 40 invented mails** in six folders, German and English, and 58 more that the rules were not made with. The first model alone lost five mails of a matter that were kept or asked about before. With what the folder has and a second opinion, none of them is lost. Without a decision model none is lost either, but more questions stay.
