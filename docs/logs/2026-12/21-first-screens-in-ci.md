---
type: Log Entry
title: "First screens on a fresh simulator in CI"
description: "The iPhone check runs the first screens as a step of their own on a simulator that was just booted, with one more try, and leaves out a line of noise."
tags: [log, contribution, ci, ios, tests]
kind: Update
status: stable
---

[Checks on GitHub](../../contribution/ci.md) now says that `FirstRunTests` runs apart from the unit tests, on a freshly booted simulator, and that a test failing there gets one more try. A run on 21 December 2026 failed because the machine was short of processors, not because of the app. The README names what Caboose does now and shows the folders.
