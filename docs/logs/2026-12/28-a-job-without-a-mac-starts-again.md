---
type: Log Entry
title: "A job that got no Mac starts again by itself"
description: "A small workflow starts a Mac job again when GitHub cancelled it for want of a machine, at most 4 times and only for the newest run."
tags: [log, contribution, ci, release, ios]
kind: Creation
status: stable
---

- **A lost Mac job is started again** 5, 15, 30 and 60 minutes after GitHub gave it up, with the jobs that need it. Red tests and cancelled jobs are left alone. See [When GitHub has no Mac](../../contribution/ci.md#when-github-has-no-mac).
- **Signing still waits for a person**, at each start.
