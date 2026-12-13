---
type: Architecture
title: Scheduling
description: How timed runs are computed and fired, and how approvals reach a background run.
status: stable
tags: [scheduling, workmanager, alarms]
---

# Scheduling

Pure rules live in `surfaces/Schedule.kt` and are unit tested. The Android glue is `work/Work.kt` and `surfaces/Receivers.kt`.

## Next run

Built from the local date and the wall-clock time in the device zone, never by adding 24 hours, so a daylight-saving change keeps 07:30 at 07:30. A time inside the spring-forward gap moves to the first valid instant after it. The search covers nine days, enough for a weekly repeat that has just passed.

The repeat is stored in the existing `kind` column: `daily`, `weekdays`, `once`, or `weekly:<n>` with the ISO weekday (Monday is 1). No schema change.

## Firing

| Condition | Mechanism |
|---|---|
| Exact alarms allowed | `AlarmManager.setExactAndAllowWhileIdle`; the receiver enqueues the worker at once |
| Not allowed, or the platform refuses | WorkManager with an initial delay and a network constraint |
| Nothing to run next | Both are cancelled |

The worker schedules the following run when it finishes. It writes only the outcome to the schedule, onto the row as it is at that moment, so an edit or a pause made during the run stays. A one-off ends when its own time came, not after Run now. A run started by an alarm has its own work name, so that setting the next time does not stop it. Alarms are lost on reboot and on update, so a boot receiver puts them back on `BOOT_COMPLETED`, `MY_PACKAGE_REPLACED` and when the exact-alarm permission changes. WorkManager restores its own work.

## Snooze

Snooze 1h enqueues one extra worker an hour out under its own name. It carries the "now" flag, so finishing it does not move the regular schedule.

## Waiting for the gateway

With the app closed, Android blocks its network until the system's own job for the work starts. WorkManager runs the worker inside the app before that; on a Sony phone the gap was 19 seconds. Every connection until then is refused at once although the phone is online. `Reach` makes the worker try for a connection every two seconds, up to 60 times, before it runs anything. It counts tries and not time, because Android can freeze a closed app. A run started by an exact alarm is expedited, so its job and its network start at once. If there is still none, the work goes back to WorkManager and is tried again after 1, 2, 3 minutes and so on, up to seven more times. Only then does the run report that it failed. Run now does not wait for another try: someone is watching, so it says so at once.

## Tools of a run

A run is offered only the tools its draft showed. `RunTools` keeps the list per run in the `run_tools` settings file, with a hash of the prompt so that a list never passes to another run under the same id. The worker passes it to the agent as `only`, which filters what is offered before anything is chosen and gives the run every listed tool from the start. Neither the decision model nor `more_tools` can add another, and the parts of `delegate` get only tools of this list. That is why a draft that names `delegate` lists the search and the reading of pages too, where the user sees them and can take them out. A list from before this, also one in a backup, gets the two when it is read, because its parts had them anyway. `research` brings nothing along: searching and reading the web is what it does, its entry in the list says so, and it asks first. A backup carries the lists. A run without a list gets its tools [as a chat does](context-engine.md#which-tools-a-chat-carries).

## What a run leaves

The chat of a run holds the instruction, the answer, and each image and memory note it made (`agent/MadeRows.kt`). Live stores the same. Cards are offered only in the chat screen, so neither is given that tool.

## Approvals for background runs

The worker runs the agent as a scheduled action but lets it raise its approval gate. The gate becomes a heads-up notification and the run suspends on the answer. Allow once completes the gate with yes. Not now, a dismissal, a timeout of five minutes or a missing notification permission complete it with no. `Answer` says which it was, so the step and the agent say that the user refused only when that is what happened. A tool set to always, or auto mode, needs no yes. The draft card and the run's details say which of these applies (`RunTools.access`). A tap on the notification itself opens the whole request with the same two buttons, and leaving that answers nothing.

## Phone actions with nothing on the screen

Since Android 10, the oldest version the app supports, the system [may drop an activity started by an app with no visible window](https://developer.android.com/guide/components/activities/background-starts), and the app is not told. Saying Allow once on a notification does not change that. The calendar, alarm, timer, text, link and email draft tools all open another app, so they go through `surfaces/PhoneStart.kt`:

| Caboose is | What happens | Result of the tool |
|---|---|---|
| On the screen | The other app opens | As before |
| In the background, notifications allowed | A notification "Tap to set an alarm for 07:30". Android allows the start that comes from the tap | "Waiting for your tap", and that it is not done yet |
| In the background, notifications off | Nothing | The step fails and says why |

A run with a waiting action reports "Not done yet. Tap the notification to ..." before anything the model wrote. A timer starts at the tap, not at the time of the run. The same holds for a chat that is still answering after the user left the app.

## Permissions a run cannot ask for

`calendar_read` needs `READ_CALENDAR`. `ToolEnv.attended` is false in a run, so `CalendarAccess.ensure` only looks and never opens its question, also while the app is on the screen. The Timetable asks when a run with that tool is saved. If the permission is still missing the step fails, and `CalendarAccess.report` puts that line before what the model wrote, so it is the first line of the notification.

## No position in a run

Android gives an app its position only while it is on the screen or runs a foreground service of the type location that was started from there. A run is neither, so the agent and `RunTools.available` leave out the tools in `PlaceTools.needScreen`. `maps_open` needs no position and stays, as a tap to finish. See [Location](../design/location.md).

## Live notification

`LiveService` shows "On air" with a chronometer. Mute and End are service intents that go through `LiveBus` to the Live view model, and the view model's mute state comes back to rebuild the notification.
