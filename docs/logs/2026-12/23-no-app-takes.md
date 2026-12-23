---
type: Log Entry
title: "A button that no app takes says so"
description: "Issue 85 on Android: the rows of a held chip, the draft of a late order and the buttons that open a page, a map, a contact or a chat app end with No app on this phone can do that. when nothing takes them."
tags: [log, chips, share, android]
kind: Fix
status: stable
---

Issue 85 (Android): buttons that hand something to another app did nothing, with no word, when no app on the phone took it. The held-chip sheet (Call, Open in Maps, Write an email, Add to calendar) was one; others opened a page or a map and ended the same way, and one ("Learn more" in the mail setup) closed the app.

## What changed

- **Held chip:** the sheet stays open and reads "No app on this phone can do that." under the rows. It is announced by a screen reader. Nothing is marked done, and nothing is stored.
- **Late-order draft in Timetable:** the mail was already copied when no mail app was there, but the note said only "Copied the mail". It now says the line, then "The mail is copied." The order is still not marked as asked.
- **The same line, as a short note, at the buttons that open a page (gift link, parcel tracking, practice page and form, booking, doctors' sites, Kagi and search key pages, the link ask, mail "Learn more"), a map of a doctor, a practice's app, Save as a contact and Open WhatsApp or Messages.**
- `ShareFiles.start` now also gives false when the other app refuses the hand-over, and adds the new-task flag when the context is no activity. In the chip sheet the line goes when another row is tapped.
- One helper, `ShareFiles.startOrSay`, built on `ShareFiles.start`; the line is `ShareFiles.NO_APP`.

## Tests and shots

- `NoAppTakesTest` (Robolectric) taps each row of the sheet on a phone where nothing takes the intent, and the doctor's map, the draft's app, the contact and the helper. Seen red with the line removed, green with it.
- Shots in light and dark at the largest text, and light at normal size, in `no-app-takes-shots`.
