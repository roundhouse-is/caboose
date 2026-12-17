---
type: Log Entry
title: "Deeper, grounded research shipped on Android and iPhone"
description: "Implemented parallel research lines, quote and support claim grounding, other-side searches, Quick/Normal/Deep depth selection, comparison tables and charts, Light report marking, uncut report titles, Research model selection in Settings, shared vectors, and debug seed fixtures on both apps."
tags: [log, research, grounding, android, iphone]
kind: Update
status: stable
---

Built [Deeper, grounded research](../../design/deep-research.md) across Android and iPhone after recording the six approved design decisions.

- **Research model setting**: Added `Action.Research` (Android) and `Job.research` (iPhone) under Settings -> Models, defaulting to Same as chat, shown only when a server offers multiple chat models, never ranking models by name, size or price, and recognising server-declared deep-research models.
- **Grounded parallel engine**: Both apps split a question into parallel sub-question lines with per-line avenues and per-line Stop, advance past empty pages, extract atomic claims with verbatim quotes checked in code against the fetched page text (`ResearchGround.quoteFound`), check support via a decision model or the research model, run an other-side search pass, and assemble reports strictly from verified claims with comparison tables, charts where tabular numbers fit, uncut titles, source kinds and dates, unknowns, disagreements, and `Light report` marking with **Run deeper** and **Choose a research model**.
- **Shared test vectors and verification**: Added `research-depth.json`, `research-ground.json`, `research-claims.json`, `research-light.json`, `research-report.json`, and `research-runs.json`, verified `DeepResearch` engines with stand-in servers and pages (including a deliberate quote-check break test on Android confirming 4 tests fail when quote matching is bypassed), passed full Android `make lint test` and iPhone `CabooseTests` (1280 tests in 132 suites), and inspected 24 screenshots across light/dark themes and normal/largest text sizes using `rh_research_seed` and `CABOOSE_RESEARCH_SEED`.
