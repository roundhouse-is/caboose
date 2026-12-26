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
| `WidgetLogic` | Pure: automations, setup flag, Live flag, lock-screen flag, `Your turn` count and overdue count, the booking that stands now (`DayList.glances`: kind, day and time only) and the clock in; a `WidgetModel` of plain text and flags out. Unit tested. It reuses `Plan.nextRun`, `Plan.nextIndex` and `ActionRules.widgetLine` |
| `WidgetSync` | Reads the automation table, builds the model, updates every widget. Triggered by the provider, by a collector on the automation table and the setup flag, by a capability change, by `TextSizeWork` and by the hourly platform update |
| `TextSizeWork` | One WorkManager job with a content trigger on the `font_scale` setting. It draws the widget and sets the next watch. Started by `onUpdate`, ended when the last widget is removed |
| `CabooseWidget` | The provider, registered in the manifest |

## Text size

The launcher inflates the widget and enlarges its words by itself. Which lines have room is decided in `WidgetLogic.fit` when the app draws, because a layout resource can be chosen by the size of the screen but not by the size of the text. Only a running process hears of a configuration change, so the job scheduler of Android watches the setting instead. A trigger serves one change. A second change while the widget is being drawn is caught by the next change or by the hourly update.

## State

What stands goes on with the time, so each drawing plans the next one with an alarm that does not wake the phone, for the moment at which another booking comes up, today begins or one is over. No line counts minutes.

The widget keeps one flag for whether Live is offered, on iPhone the kind and time of the next bookings with from when until when each stands (`TurnBadge.Next`, a timeline entry at each change), and the numeric `Your turn` count (`ActionsStore.count` on Android, App Group `TurnBadge` via `group.is.roundhouse.caboose` on iPhone). On iPhone, tapping the count button triggers `OpenYourTurn` (`Wish.yourTurn`). Item titles, prompts, results and chat text are never written to shared widget storage or shown in the widget.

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
