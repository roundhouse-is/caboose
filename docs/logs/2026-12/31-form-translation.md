---
type: Log Entry
title: "Form translation approved v3 design docs"
description: "Updated Fill a form design and usage docs for the approved v3 translation pipeline (issues #468 to #472)."
tags: [log, forms, translation, design, usage, android, ios]
kind: Documentation
status: stable
---

- Updated [Fill a form](../../design/form-filling.md) and [Fill a form usage](../../usage/form-filling.md) for the approved v3 form translation design (issues #468 to #472): column-aware OCR and stable field IDs, cached extraction split from text-only batched translation with a shared glossary, **Translate at once** concurrency (Auto 3 gateway, 1 local, 1 to 5 advanced), validation pills (**Not translated**, **Check translation**), separated retry actions (**Translate again**, **Retry**, **Try again**), truncated-reply copy, internal model roles, measured Roundhouse baseline, and default-on opt-out on-device translation (Apple Translation on iPhone, ML Kit Translation on Android).
- Updated the design and usage index descriptions for `form-filling.md`.
