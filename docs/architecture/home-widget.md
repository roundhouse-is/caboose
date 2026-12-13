---
type: Architecture
title: Home-screen widget
description: How the 4x2 widget is drawn from local data, what it stores and how its taps reach the app.
status: stable
tags: [android, widget, surfaces]
---

# Home-screen widget

The widget is an `AppWidgetProvider` that draws `RemoteViews`. Jetpack Glance is not a dependency and the layout is small, so it adds none. Code is in `widget/`; the user view is in [Home-screen widget](../usage/home-widget.md).

| Piece | Role |
|---|---|
| `WidgetLogic` | Pure: automations, setup flag, Live flag, lock-screen flag and the clock in; a `WidgetModel` of plain text and flags out. Unit tested. It reuses `Plan.nextRun` and `Plan.nextIndex` |
| `WidgetSync` | Reads the automation table, builds the model, updates every widget. Triggered by the provider, by a collector on the automation table and the setup flag, by a capability change and by the hourly platform update |
| `CabooseWidget` | The provider, registered in the manifest |

## State

The widget keeps one value of its own: whether Live is offered, a boolean in a private preferences file written from `Caps.live` by `MainActivity`. The default is true, so nothing is hidden before the model list loads. The run title, time and fault flag are read from the database at every draw and are not copied anywhere. The prompt, the last result and chat text are never read.

## Taps

Each tap is a `PendingIntent` to `MainActivity` carrying a link.

| Link | Handling |
|---|---|
| `is.roundhouse.caboose://timetable` | Existing navigation deep link |
| `is.roundhouse.caboose://live` | Existing navigation deep link. The activity opens first, then Live asks for the microphone if needed and starts. The widget never starts the microphone service |
| `is.roundhouse.caboose://ask` | `WidgetSync.handle` offers an empty `Prefill` through `Handoff`, the same path as the Ask tile. It is skipped on a recreated activity and on a launch from recents, so rotation does not open another chat |
| none | Plain launch, used when setup is not finished |

## Lock screen

A host that reports the keyguard category gets `Scheduled run` in place of the run name. The widget is declared for the home screen and keyguard categories.
