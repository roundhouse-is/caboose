---
type: Log Entry
title: "Changing the text size no longer closes the app"
description: "On Android, what was typed and the cursor stay when the text size of the phone changes with a text field open."
tags: [log, accessibility, android]
kind: Fix
status: stable
---

- **Text size while you type**: changing the text size of the phone while a page with a text field was open closed the app. A field has one line at the usual sizes and several at the largest, and Android could not carry the one over into the other. What was typed, the cursor and the focus stay now.
