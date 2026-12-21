---
type: Log Entry
title: "Trust stated vision on pool aliases"
description: "Android Router.vision now trusts image input declared by a Roundhouse pool alias in /v1/models instead of forcing Tri.Unknown."
tags: [log, models, vision, routing, android]
kind: Fix
status: stable
---

- Updated `Router.vision` in `android/` to return `Tri.Yes` for Roundhouse pool aliases when the model list reports `vision == true` (while preserving `vision` and `ocr` defaults, `Tri.Unknown` when unstated, and manual Settings check precedence).
- Keeps `Router.looker` on vision-capable pool aliases like `auto` instead of diverting picture reads to `vision`.
- Updated `docs/architecture/model-routing.md` and `RouterTest`.
- A photo that such an alias refused is remembered and beats the list, as for any other model and as on iPhone.
