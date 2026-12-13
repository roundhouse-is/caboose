---
type: Log Entry
title: "A release goes to TestFlight"
description: "The release workflow sends the iPhone app to TestFlight, with the same approval as the signing of the APKs."
tags: [log, update]
kind: Update
status: stable
---

A release now builds the iPhone app as well and sends it to TestFlight. The build sees no key. The job that signs it runs no code of the repository and waits for the same approval as the one for the APKs. See [Releases](../../contribution/releases.md).
