---
type: Log Entry
title: "The pages talk to real computers"
description: "In a debug build, both apps pair with a real computer, look into its folders and fetch files over the encrypted line. No release can."
tags: [log, desktop, android, ios]
kind: Update
status: stable
---

The pages of [Your computer](../../design/your-computer.md) work over [the line](../../contribution/computer-line.md#talk-to-a-computer) with the door `line`, on both phones. A release has no door and never opens a line, and a test on Android holds that.

| What | How it is now |
|---|---|
| A computer that also has an AI, or services | Only its folders are offered. The phone has an AI of its own, and the person turns on that of the computer later |
| A pause | The list stays, and a file on its way is fetched anew after it |
| What is too large to send | The app says so and sends nothing |

A talk with two pretend computers runs on both phones. CI has no such computer, so it skips the talk.
