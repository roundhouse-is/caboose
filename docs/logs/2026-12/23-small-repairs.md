---
type: Log Entry
title: "Small repairs on both phones"
description: "The address on the set-up card at the largest text, voice settings for whoever can speak or listen, true words when a file or a sound does not go, no disk reads as Your shopping opens, a press in the browser that waits for its page, calendar days west of Greenwich, birthdays in the morning notice, and waits that end."
tags: [log, set-up, voice, share, browser, calendar, shopping, notices, sign-in, tests, android, ios]
kind: Fix
status: stable
---

Small repairs that were waiting, each with a test. None adds a screen.

## What a person notices

- **Set up from a link (both):** the card names the address also at the largest text. See [the design](../../design/set-up-from-link.md).
- **Voice in Settings (both):** the section is there when the server or the phone itself can speak or listen. On iPhone it was missing on a server without voice models, and with it the iPhone's own voices, the speed and the Delete of the download that listens. On Android it was missing where something only listens. Where nobody can speak, nothing of speaking is shown. See [Voice](../../usage/voice.md).
- **Files that are gone (Android):** to open one says "This file is no longer on this phone.", to share one "Could not make the file to share.". Before, another app opened on nothing, nothing was said, or an app was blamed. This holds for papers, trip files, pictures, skills, the files of a chat and Files. A bill for the bank app says that its paper is gone. A second tap opens no second share sheet. Leaving the Skills page while the export runs says nothing.
- **Sound (Android):** "The sound could not be played." instead of a player that just goes away, in the chat that is open. A sound started again is no longer ended by its own older playback.
- **Your shopping (Android):** the page no longer waits for the mailboxes on the main thread as it opens.
- **The browser (both):** after a press the agent gets the page that comes, not the old one, and does not wait for a picture that never answers. See [the browser](../../architecture/browser-lane.md).
- **Calendars (iPhone):** an all-day event stays on its day west of Greenwich. **(Both):** a repeat that cannot be read is no longer shown once its count has run out, and one place in a list of one date is read. See [CalDAV](../../architecture/caldav.md).
- **Morning notice (iPhone):** a birthday stays in the gathered notice when iOS starts the app without a screen.
- **Folders (iPhone):** VoiceOver says all that a row shows: the name, what comes next and the new mails. A locked folder says no more than its row.
- **Menus of a folder (Android):** the action that was picked runs when its sheet is gone, not after a fixed time.
- **Speech (iPhone):** asking iOS which recognizer to use counts within the limit of a recording.
- **Sign-in (iPhone):** the listener for the way back ends with the sign-in, also when the app came back just then.

## Tests and checks

- Two cases in which a page address still went out to a reader were closed before this. Both have a test now.
- Two iPhone tests of hostile mail measure how the work grows with the mail, and no longer seconds.
- The probe of the shared dispatch queue is gone from the iPhone tests and from the workflow, after three green runs on GitHub.
- A chat about no folder, on a phone without Your shopping, has a test: a mail for a folder does not go to the reader of orders.
