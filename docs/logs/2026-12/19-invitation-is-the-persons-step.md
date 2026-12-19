---
type: Log Entry
title: "An invitation is the person's step"
description: "A mail asking the person to come to a place on a day becomes their step with its place in the folder and Your turn, on both phones."
tags: [log, folders, turn, visit]
kind: Fix
status: stable
---

When a mail invites the person to come somewhere on a day, such as "Please come to our office at Speicherweg 12 in Nordhafen on Tuesday 5 January at 09:30 for your onboarding", it is now their step with label `visit`, its day as `last_day` and the place from the appointment. It stands on the folder page and in **Your turn**. A polite look forward without an appointment gives no step.

The fixed reading prompt also names coming, attending and being somewhere on a day, the place fields to copy for an appointment, and the `travel` and `stay` promise labels. The `FolderRead.OWNER` check includes coming to a place or attending, so a step misread on the sender's side still turns to the person. Only place fields that stand in the mail are kept, and a visit step needs an appointment of the same mail on its day. A visit step leaves by itself from the day after its date; a reply alone does not end it. Android stores the place as JSON in `folder_entries.place`, added by database version 26; the iPhone keeps `FolderEntry.place` as `TripPlace?` without a schema change.

Shared cases are in `folders.json` under `visits`. The touched Android and iPhone tests, Android lint and the tests of both Android flavors passed. Light and dark screenshots at normal and largest text of the folder page and the Your turn row are in `trip-s1-shots/`.
