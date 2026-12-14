---
type: Log Entry
title: "The iPhone tests run in two halves"
description: "One failed test made Xcode repeat the whole run on GitHub, which did not fit into the time limit. Two Macs now share the tests."
tags: [log, update]
kind: Update
status: stable
---

One interface test failed on GitHub. Xcode then repeated all tests and not only that one, and the job was stopped at its limit of 90 minutes. The tests now run in two halves at the same time, so that a half fits in twice. See [Checks on GitHub](../../contribution/ci.md).
