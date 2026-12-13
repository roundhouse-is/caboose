---
type: Log Entry
title: "Release builds are five times smaller"
description: "R8 leaves out unused code and resources, and each release carries its mapping files."
tags: [log, update, android, release]
kind: Update
status: stable
---

A release APK went from 48.8 MB to 9.6 MB for the `full` flavor. Nearly all of it was code of libraries that the app never calls: 47.1 MB of code became 8.6 MB. Names stay readable.

- `android/app/shrink.pro` keeps two classes that Rhino looks up by name, each with its reason.
- The state of a mail account is stored under a written name, no longer under the name of a class.
- A release carries `Caboose.mapping.txt.gz` and `Caboose-full.mapping.txt.gz`. How to read a crash with them is in [Releases](../../contribution/releases.md#reading-a-crash).
