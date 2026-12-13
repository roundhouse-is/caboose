---
type: Log Entry
title: "The Google client comes from the build"
description: "The id of the app at Google is no longer in the sources. A build without one does not show Google Drive."
tags: [log, update, android, backup, email, release]
kind: Update
status: stable
---

Google's terms do not allow the client id of an app in public sources. A build now gets it from `caboose.googleClient` or `CABOOSE_GOOGLE_CLIENT`, and a release from a variable of the repository. A build without one hides the backup to Google Drive. A Google client that a person typed for mail works as before. See [Google Drive](../../usage/build-and-run.md#google-drive).
