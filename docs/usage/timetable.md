---
type: Guide
title: Timetable
description: How scheduled runs are drafted, edited, fired and approved.
status: stable
tags: [timetable, automation]
---

# Timetable

A run is a saved instruction plus a repeat. Say it in plain words and Caboose drafts it; nothing runs until you add it.

## Draft card

| Row | Meaning |
|---|---|
| When | The repeat and the time, for example "Weekdays 07:30" |
| Does | The tools the run may use, or "It answers from what the model knows, without tools." **Change tools** adds or removes one, also from a connected server. A run never gets a tool that is not listed here |
| Access | "Read only. No sending.", or what the run may touch and whether it asks first. It follows your settings: a tool set to always, or auto mode, runs without asking, and the line says so |
| Next run | The date and time of the first run, or "Never" when a one-off time has passed |

The same two lines are in the details of a saved run. A run saved before the list was kept may use any tool, and says so. Edit it and pick its tools to limit it.

**Preview** asks the model to describe what a run would do. It calls no tool, so nothing is read or changed, and the result is labelled "nothing was done".

When the answer of the model is no plan, Caboose asks once more by itself. If that does not help either, or the server does not answer, it says so and opens the form with your words in it, so that you can fill in the rest.

## Repeats

Daily, Weekdays, Weekly (you choose the weekday) and Once. A saved run opens from its row: Run now, Edit, Pause or Resume (not shown for a once-run that has run), Delete. Edit changes the name, what to do, repeat and time.

## Board

| Status | Lamp | Meaning |
|---|---|---|
| NEXT | amber | The single next run on the board |
| ON | green | Enabled, will run |
| FAILED | red | The last run failed. The row has Retry and Edit |
| PAUSED, DONE | grey | Disabled, or a one-off that has run |

Each row shows its next-run date.

## History

A saved run lists its last 20 runs, newest first, on a phone in the box its row opens and in a wide window beside the board. Each shows the time, `done` or `failed`, and the start of the result or the error. **Open chat** opens the chat that run wrote, and is absent when there is none or you deleted it. Older runs drop off the list; their chats stay in Library. Deleting the schedule deletes its list.

## Notifications

| Notification | Buttons | Effect |
|---|---|---|
| Result | Snooze 1h | A tap on the notification goes to the chat the run wrote, or to the Timetable when the run failed. Snooze 1h runs the same instruction once more in an hour and leaves the schedule alone |
| Approval (heads-up), titled with what would happen | Allow once, Not now | A scheduled run that reaches a tool needing approval waits for the answer. Allow once lets that one call through; Not now or dismissing it declines it. Without an answer within five minutes, or with notifications off, the action is not done, and the step says that nobody answered instead of that you refused. There is no "always" |
| Tap to finish | None, tap the notification | A run that sets an alarm or timer, opens an event, a text or a link cannot open another app while Caboose is in the background. It shows "Tap to set an alarm for 07:30", and the result says "Not done yet" |
| Live (ongoing) | Mute, End | Shows "On air" with a running timer while Live is active, and says whether the microphone is in use, muted, off during an answer, or stopped by an error |

## Calendar

A run that reads your [calendar](calendar.md#in-a-scheduled-run) needs Android's permission before it starts. Caboose asks for it when you add the run.

## Location

Android does not give a run your position, so a run cannot use [where you are](location.md). Name the town in its instruction. When a draft depends on the place, it says so.

## Exact times

Runs fire at the exact minute when the Alarms and reminders permission is granted. The Timetable says so, or shows one line and a button to the system setting when it is not. Without the permission the runs go through Android's background scheduler and can land a few minutes late.
