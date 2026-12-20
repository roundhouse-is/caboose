---
type: Log Entry
title: "A server that lists only model names picks the chat model"
description: "Both phones try each listed model with one word and keep the first that answers, showing a running card, the connected card with the model name, and a red card with Try again when none answers."
tags: [log, design, ux, models, onboarding, android, ios]
kind: Update
status: stable
---

Slice 12 of [Five UX hot spots, redesigned](../../design/ux-redesigns.md) is built on both phones. All data in the tests and shots is invented.

## Changes

| Phone | What changed |
|---|---|
| Both | `ModelProbe.rule` in `ui/ModelProbe.kt` on Android and `App/FirstRun.swift` on iPhone orders text models first, then the rest in the server's order. `model-probe.json` holds the shared cases: kept model, order tried and the card for each outcome. Each try is bounded at 60 seconds and stops when the key is refused |
| Android | `Rh.probe` reports answered, refused or failed. `ServerLogic.card` for names-only lists shows the running card, the green "Connected, N models / Chats use X." card or the red "No model answered" card; the old "Pick a model for each job" line is gone. Setup, the server page and a service's key show the same cards and progress line. Settings, Server has the note and **Name a model** under the chat model |
| iPhone | `Server.probe` uses a 60 second request timeout and reports refused separately. Setup, Home and Power show the running line, the green card with the model before the chat opens, and the red card with Try again. **What works** says how to name a picture or speech model on a names-only server, and Settings, Server has the note and **Name a model** under the chat model |

## Checks

- Shared cases read by `ModelProbeTest` on Android and `OnboardingTests.theModelProbeFollowsTheSharedCases` on iPhone; `ServerLogicTest` keeps the old line out of every card.
- Android: `ModelProbeUiTest.namesOnlyServerSaysWhichModelChats`, `Slice12ShotsTest`, then `make lint test`.
- iPhone: `OnboardingTests`, `FirstRunTests`, `Slice12ShotsUITests`, then the full `CabooseTests` suite.
- Screenshots are in `ux-shell-shots/slice12/`, light and dark, normal and largest text, on both phones.
