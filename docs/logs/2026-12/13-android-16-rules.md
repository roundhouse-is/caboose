---
type: Log Entry
title: "The Android app follows the rules of Android 16"
description: "targetSdk is 36, and a page says what Android 17 will need."
tags: [log, update, android]
kind: Update
status: stable
---

`targetSdk` went from 35 to 36. The app already drew behind the system bars, had no fixed orientation and used the new way of going back, so no screen had to change.

What has to be done before 37 is in [Android versions](../../architecture/android-target.md#what-android-17-will-ask). The main part is the permission for the local network, without which no server at home can be reached.
