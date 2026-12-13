---
type: Log Entry
title: "The iPhone app can be archived for TestFlight"
description: "Make targets for the archive and the upload, a guide, and the app is marked as iPhone only."
tags: [log, update]
kind: Update
status: stable
---

`make ios/archive` builds the iPhone app for a real iPhone, and `make ios/upload` is there to send it to App Store Connect. No build was sent. The app was marked for iPad too, which is corrected. The steps, the answer on encryption and the texts are in [TestFlight](../../contribution/testflight.md).
