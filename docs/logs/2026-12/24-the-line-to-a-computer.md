---
type: Log Entry
title: "The line to a computer is in the app"
description: "Debug builds of both apps hold the encrypted line of the desktop project, in Rust and switched off. No release has any of it."
tags: [log, desktop, rust, android, ios]
kind: Update
status: stable
---

[The line to a computer](../../contribution/computer-line.md) says what is copied, what is ours and what a build needs. Nothing in the app starts the line. Where it is switched on, **Settings**, **About** lists the packages it is made of on both phones, from a file that is made from the lock file. A release has neither the line nor that list, and is built without Rust.

On GitHub a job of its own builds and tests it, see [Checks on GitHub](../../contribution/ci.md).
