---
type: Log Entry
title: "Standing watch approved design, usage, and architecture docs"
description: "Added the approved standing watch design, user guide, and architecture docs, plus cross-links from Timetable, Watch by one tap, Scheduling, Storage, and Temporary chat."
tags: [log, watching, design, usage, architecture, android, ios]
kind: Documentation
status: draft
---

- Added [Standing watch](../../design/watching.md) covering the approved "Keep an eye on" design (issues #544 and #546 to #549): watch types, Slice 1 RSS/Atom/JSON Feed and parent blog-index discovery, timestamp normalization, quote/new-URL grounding, `ACTION` vs `FYI`, ADR 0003 consent, Timetable integration on both phones, deduplicated notices, privacy boundaries, lifecycle, slices 1 to 4, and acceptance specs 1 to 8.
- Added [Standing watch](../../usage/standing-watch.md) as the user guide with invented examples, and [Standing watch](../../architecture/watching.md) covering the `watches`/`watch_sources`/`watch_events` schema, check pipeline, Android `WorkManager` and iPhone round-robin scheduling, backups, `RunTimes`, and shared `watch-rules.json` vectors.
- Updated [Timetable](../../usage/timetable.md), [Watch by one tap](../../design/watch-by-one-tap.md), [Scheduling](../../architecture/scheduling.md), [Storage](../../architecture/storage.md), [Temporary chat](../../architecture/temporary-chat.md), and the design, usage, and architecture index pages with cross-links.
