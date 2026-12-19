---
type: Log Entry
title: "Finding realtime voice on any server by probing"
description: "Realtime voice is found implicitly on any OpenAI-compatible server: a server level WebSocket probe, a bounded model probe when the list states nothing, provenance in Live info, tests on both phones and screenshots."
tags: [log, voice, live, realtime, android, ios]
kind: Feature
status: stable
---

On 19 December 2026 the owner decided that realtime voice is found implicitly on any OpenAI-compatible server, not through a table of known providers. A realtime model reached over `/v1/responses` or chat completions is not used for voice; only a real `/v1/realtime` session counts. Where no realtime session works, Live stays the loop.

- **Server probe**: After the model list loads, in the background, each server and key is asked once whether it has a WebSocket endpoint at `{base}/v1/realtime`, using the chat path's prefix rules. A 404 or a refused upgrade means no; an upgrade, or an error that names the model or the session, means yes. It closes at once, never sending audio or `session.update`. Results are kept like refusal memory: 401 and 403 until the key changes, anything else a day; a timeout is unknown and the next list asks again.
- **Model probe**: When the server has the endpoint and the list states nothing, candidates are chat rows plus rows whose stated modalities include audio. Audio modalities come first and names only order the rest; at most 6 models are probed per list, one at a time with a short gap. Each opens a session and closes at `session.created` with no audio or response. A model that opened a session is marked realtime as if the list stated it, so `Caps.live` is true and Live offers **Talk anytime**. An unchanged list is never probed twice.
- **Stated facts win**: Roundhouse `caps.realtime`, its `voice` alias and `/realtime` paths mark models with no probe at all.
- **Live info**: The way sheet's small print says "Listed by your server." or "Found by checking your server." in plain words. No new setting.
- **Tests and shots**: Unit tests on both phones against local fake servers cover a 404 server, a server with one realtime model among chat models, a 401, a timeout, a stated list with no probe and an unchanged list with no second probe, plus the shared probe vectors in `realtime.json`. Screenshots of Live with a probed realtime model in light and dark, normal and largest text are in `rt-probe-shots`.
- **Docs**: Updated [Realtime voice in Live](../../design/realtime-voice.md) and [Realtime voice](../../architecture/realtime-voice.md), with the owner's decision dated 19 December 2026.
