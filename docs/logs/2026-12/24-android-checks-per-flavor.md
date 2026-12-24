---
type: Log Entry
title: "Android checks on GitHub, one machine for each flavor"
description: "The Android checks ran out of memory on GitHub, so each flavor is checked on its own machine with a smaller Kotlin heap, the build cache is no longer saved, and the gate refuses a job skipped by a fault."
tags: [log, contribution, ci, android]
kind: Update
status: stable
---

- **Memory**: four compiles of the app at once filled the 8 GB of the Kotlin daemon. The `android` job now runs once for each flavor, with the same checks. The numbers are in [Checks on GitHub](../../contribution/ci.md#memory-of-the-android-checks).
- **Downloads**: the saved build cache took 6 GB and pushed the saved libraries out, so a run fetched them again and Maven Central refused. It is no longer saved.
- **Gate**: a job that was skipped counts as passed only when nothing of it changed.

On a computer nothing changes: `make android/check` runs the same tasks as before.
