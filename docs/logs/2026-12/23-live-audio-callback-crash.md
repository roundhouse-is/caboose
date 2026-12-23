---
type: Log Entry
title: "Audio callbacks and stopped engines are guarded"
description: "iPhone Live's audio tap and buffer completion callbacks run outside the main actor, sound and realtime parts count over when an engine is stopped, engine starts ignore other engines, and the realtime fallback to one at a time is tested against unreachable, refused and silent servers."
tags: [log, live, audio, ios, realtime]
kind: Fix
status: stable
---

[Realtime voice](../../architecture/realtime-voice.md) says Live goes to one at a time with its line when Talk anytime cannot open. On the iPhone the tap closure of `RealtimeAudio` was formed in a main-actor method, so the audio thread trapped at the actor check on an open Live session. The tap and the buffer completion now come from nonisolated helpers outside the actor, along with the remote command handlers and the speech authorization callback; each reads or returns to the main actor explicitly. The engine starts on its own configuration change notification, ignores changes of other engines, checks cancellation before starting after close, and guards `player.play()` while the engine is not running. `RealtimeVoice` takes its sound device through `RealtimeSound`, and its fallback line is tested against a stand-in server that is unreachable, refuses the upgrade or stays silent.

The read aloud and Live speaker starts a stopped engine before `player.play()`, tries to start it again on resume and on a new part, and counts queued parts played when the engine cannot start, so reading aloud and Live do not wait for ever. A realtime part on a stopped engine stops and drains at once, and a call interrupts queued realtime audio. The navigation bar ground comes from the nonisolated `Ink` colour, `LabelBeside` is a nonisolated layout, and the camera rotation KVO block is `@Sendable`.
