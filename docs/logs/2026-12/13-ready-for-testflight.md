---
type: Log Entry
title: "The iPhone app is on TestFlight"
description: "Make targets for the archive, the export and the upload, a guide, and the first build."
tags: [log, update]
kind: Update
status: stable
---

`make ios/archive` builds the iPhone app for a real iPhone, `make ios/export` lets Apple sign it, and `make ios/upload` sends it to App Store Connect. The first build was sent on 13 December 2026, and Apple had nothing to say against it. The app was marked for iPad too, which is corrected. The steps, the answer on encryption and the texts are in [TestFlight](../../contribution/testflight.md).
