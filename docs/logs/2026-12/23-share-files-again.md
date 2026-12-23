---
type: Log Entry
title: "Files reach other apps again"
description: "Issue 83 on Android: the repair of file sharing of 22 December was lost the same day in a later change and is back, with a test that finds the folders in the code."
tags: [log, share, android]
kind: Fix
status: stable
---

Issue 83 (Android): no file that the app wrote to hand on reached another app outside a temporary chat. Documents, PDFs, long chats, charts, recordings, expense claims and the payment picture for a bank app all failed, and some buttons said nothing or blamed a missing app.

## The repair was lost

The fault was repaired on 22 December in `485697625` and `c3fb2be1b`. A few hours later `67cdbce04`, which reads bills and papers by the model, was built on an older state of the tree. It took both repairs back together with their test, so nothing went red. This entry brings them back on top of the code of today.

## What changed

- **The cause:** files are written to `cache/share`, and `file_paths.xml` lists that folder again, so Android gives them an address.
- **One way to hand on a file:** `ShareFiles.hand` makes the file, gives it an address and starts the other app. It tells three faults apart: no app takes it, the file could not be made, the payment picture could not be made.
- **One wording:** when no app takes a file, the share buttons named here and **Open in another app** say "No app on this phone can do that.", the line of [the entry before](23-no-app-takes.md). The older "can take it" and "opens this file" are gone.
- **The reason is said:** pictures in the viewer, recordings, skill exports, charts, papers, trip files, expense claims and the files of Library say what went wrong. When some of several files could not be made, Library says how many were left out.

## Tests

- `SharePathsTest` is back and asks the provider for a file from each folder. A second test finds the folders in the source: each place that the code names below the cache or files folder must be listed in `file_paths.xml`, or be named in the test as one that stays in the app. It is red when a folder is missing from the list, renamed or new.
- `HandOnTest` starts at the share of a recording, a picture and a bill, and ends at the bytes that the other app reads or the line that the person reads.
- On the emulator a document, a chat as a file and the payment picture of a bill went to a stand-in app, which read the bytes.
