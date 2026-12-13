---
type: Log Entry
title: "A backup holds documents, and one that was being written survives a restart."
description: "A backup holds documents, and one that was being written survives a restart."
tags: [log, update]
kind: Update
status: stable
---

A backup holds the documents of the chats with their versions, and older backups still open. When Android closes Caboose while a document is being written, what was written is kept as "Not finished", and "Go on" adds the rest. See [how documents work](../../architecture/written-documents.md).
