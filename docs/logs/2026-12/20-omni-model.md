---
type: Log Entry
title: "One omni model"
description: "Design evaluation of running Caboose on one small omni model (LFM3-Omni-2B) on the phone or on the user's own server, revising on-device-models.md with a conditional spike path."
tags: [log, design, omni, on-device, models, voice, servers, routing]
kind: Creation
status: stable
---

Added [One omni model](../../design/omni-model.md) and updated sections 1 and 7 of [On-device models](../../design/on-device-models.md) with a dated 20 December 2026 revision note and trigger row.

The page compares `LFM3-Omni-2B`, its LFM3 siblings, and small omni models from other makers (`Gemma 4 E2B`, `Qwen2.5-Omni-3B`, `MiniCPM-o 4.5`), settles the 32K vs 128K context length discrepancy, evaluates mobile runtimes and store rules, maps self-hosted server support (`llama.cpp`, `vLLM`, `vLLM-Omni`, `SGLang`, `Lemonade`, `LocalAI`, `LM Studio`, and the hosted Liquid API; Ollama excluded), identifies Caboose's multi-job and audio chat gaps, and defines a two-phase pass-or-fail spike plan with kill criteria.
