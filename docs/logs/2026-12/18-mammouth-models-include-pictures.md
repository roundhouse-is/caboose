---
type: Log Entry
title: "Mammouth models include pictures and modes"
description: "Mammouth's list states each model's kind in mode, its chat and image models are offered, and max_input_tokens gives the window."
tags: [log, models, mammouth, android, ios]
kind: Fix
status: stable
---

Caboose now reads LiteLLM's `mode` in a model list, on both phones. Mammouth's `/v1/models` states `chat`, `completion`, `responses`, `image_generation`, `embedding`, `audio_transcription`, `audio_speech`, `rerank` and `moderation` there. A row with `mode: responses` is a chat model served only in the Responses format, so its `wires` become `responses` and Caboose talks to it at `/v1/responses`. `max_input_tokens` gives the context window after the fields already read. Name fallback is unchanged.

**Mammouth** now offers **Chat model** and **Image model**. Its image endpoint works for the models its list names, and its list gives their kind, so a Mammouth key finds both. Speech to text and text to speech stay hidden because those endpoints answer 404. Decisions are not offered.

The shared `models.json` vector holds invented Mammouth-shaped rows for each mode and context field. [Model servers](../../usage/model-servers.md#what-a-service-costs) says what Mammouth offers now, and [model servers architecture](../../architecture/model-servers.md#lists) lists the fields.
