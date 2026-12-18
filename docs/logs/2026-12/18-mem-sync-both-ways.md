---
type: Log Entry
title: "Folders and your Mem, both ways"
description: "The owner's decisions on the Mem sync design: one default space with a move, off only stops syncing, suggestions from Mem that wait for a tick, and an explicit choice for a shared Mem."
tags: [log, design, memory, mem, folders, decision]
kind: Update
status: stable
---

[More than chats in your Mem](../../design/mem-sync.md) now carries the owner's decisions of 18 December 2026. Every folder goes to one default space, and **Move to another space** moves a folder and all it sent with Mem's move calls, or by copy then delete with a receipt. Turning keeping off only stops syncing; **Remove from your Mem** is its own action. Sync goes both ways: Mem's links, edits and finds come back as suggestions with their source that change a folder only after the person's tick, and what the person decides goes back to Mem. A Mem that other people can see asks who may see each folder before anything is sent.
