---
type: Log Entry
title: "Intents and deep links as first route in screen control"
description: "Android full flavor now tries resolvable intents and deep links before driving an app on screen, with PackageManager resolution, ADR 0003 approvals, route visibility, and screen fallback."
tags: [log, automation, android, safety, tools]
kind: Feature
status: stable
---

Built backlog #5 in the Android `full` flavor: intents and deep links as the first route in screen control.

- **Design**: Added draft subsection 3.1.1 to [Browser and automation](../../design/browser-and-automation.md) covering direct routes (`link`, `maps`, `url`, `dial`, `mail`, `message`, `alarm`, `timer`, `calendar`, `share`), `PackageManager` resolution, approvals, route visibility, fallback, and prompt-prefix stability.
- **Direct routes and resolution**: Added `ScreenIntents` and `ServiceDevice.resolve` / `startDirect` using `PackageManager` (`queryIntentActivities` exported activities and `resolveActivity`) and manifest `<queries>`, never a hardcoded list of app names. Caboose itself, `ScreenPolicy.blocked` packages, and *Off* apps are excluded, and dangerous URI schemes (`file`, `content`, `intent`, `javascript`, `data`, `android-app`, `blob`, `about`) are rejected.
- **Approvals and fallback**: View routes (`maps`, `url`, non-communication `link`) open without asking, while `link` upgrades communication URIs (`tel`, `mailto`, `smsto`) so approval gates cannot be bypassed. Send/change routes (`dial`, `mail`, `message`, `alarm`, `timer`, `calendar`, `share`) show the ADR 0003 card (`Not now`, `Always in this app`, `Allow once`) and honour per-app trust and auto mode; declining ends the step without falling back. Unresolved or failed direct launches fall back to screen control when an `app` is named.
- **Tool stability and UI**: Added fixed optional schema fields (`route`, `target`, `subject`, `time`) on `ScreenTool` so the tool block stays byte-stable across turns. Updated `ScreenLane.TaskCard` and `ScreenLane.stepTitle` to show the route (`Opened Maps at 12 Harbour Road` vs `Used the screen`), with `seed_screen_route` debug screenshots in light and dark mode at normal and largest text.
- **Tests and checks**: Added `ScreenIntentsTest` and expanded `ScreenEngineTest`, `ScreenStateTest`, and `ScreenToolTest` using fakes for `PackageManager` handlers, approvals, and fallback; verified a purposeful approval-gate break failed `ScreenEngineTest` before restoring it. Passed `make lint test` across both `play` and `full` flavors.
- **Docs**: Updated [Screen lane](../../architecture/screen-lane.md), [Screen control](../../usage/screen-control.md), and [Debug launch flags](../../reference/debug-flags.md).
