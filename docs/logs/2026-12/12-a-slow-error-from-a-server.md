---
type: Log Entry
title: "A slow error from a server no longer closes the app."
description: "A slow error from a server no longer closes the app."
tags: [log, update]
kind: Update
status: stable
---

A slow error from a server no longer closes the app. Answers were closed on the main thread, where Android forbids network reads, so tapping Sign in on a server could end the app or report that the server does not register apps. See [MCP sign-in](../../architecture/mcp-auth.md).
