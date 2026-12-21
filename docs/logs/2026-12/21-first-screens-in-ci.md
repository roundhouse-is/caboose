---
type: Log Entry
title: "First screens as a step of their own in CI"
description: "The iPhone check runs the first screens as a step of their own with one more try, and leaves out a line of noise."
tags: [log, contribution, ci, ios, tests]
kind: Update
status: stable
---

[Checks on GitHub](../../contribution/ci.md) now says that `FirstRunTests` runs apart from the unit tests, and that a test failing there gets one more try. A run on 21 December 2026 failed because a lookup of a text field did not return while the app sat idle. A restart of the simulator before these tests was tried, took 2 min 40 s and made them no faster, so it is gone. The README names what Caboose does now and shows the folders.
