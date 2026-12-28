---
type: Log Entry
title: "The iPhone tests of a release can run on a rented Mac"
description: "The iPhone tests of a release pull request go to a rented Mac first, while a repository variable allows it, and back to GitHub when none comes."
tags: [log, contribution, ci, ios]
kind: Creation
status: stable
---

- **About 20 minutes in place of about 80**, for less than 2 USD. When no rented Mac comes, GitHub takes over. See [Rented Macs](../../contribution/ci.md#rented-macs).
- **Off until `CI_RUNNERS` is `avrea`.** Everyday runs and all builds that ship stay on machines of GitHub.
