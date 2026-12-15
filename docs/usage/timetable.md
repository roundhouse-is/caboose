---
type: Guide
title: Timetable
description: How scheduled runs are drafted, edited, fired and approved.
status: stable
tags: [timetable, automation]
---

# Timetable

This page is about the Android app. [On iPhone](#on-iphone) says what differs there.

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

## Reminders

"Remind me on Friday at nine to call the dentist" sets a reminder after your OK. It is words and a time. At its time a notice comes, with no model and no server behind it, also while the phone sleeps. It stands under **Reminders** in the Timetable, and the bin deletes it.

| On the notice, and on the row once it is due | Effect |
|---|---|
| Done | The reminder is gone |
| Later | It comes again in an hour |

| Case | What happens |
|---|---|
| Locked phone | The notice says "Reminder" and "Unlock to read it". If you set Android to show everything on the lock screen, it shows the words |
| The phone was off or restarted | It comes when you first unlock the phone. One you did not answer comes back without a sound |
| Notices of Caboose are off | It only shows in the Timetable, which says so. Caboose asks for notices when you set the first one |
| You force-stopped Caboose | It comes when you open the app again |

A reminder comes once. For something that repeats, or that has to look something up, describe a run.

## History

A saved run lists its last 20 runs, newest first, on a phone in the box its row opens and in a wide window beside the board. Each shows the time, `done` or `failed`, and the start of the result or the error. **Open chat** opens the chat that run wrote, and is absent when there is none or you deleted it. Older runs drop off the list; their chats stay in Library. Deleting the schedule deletes its list.

## Notifications

| Notification | Buttons | Effect |
|---|---|---|
| Result | Reply, Snooze 1h | The result reads as in the chat: bold, italic, headings and bullets, a link as its words. Closed, it shows the first sentence. A long result ends with "…" between two words, and a tap goes to the chat the run wrote, where all of it is, or to the Timetable when the run failed. Reply goes on in that chat: the app opens there and sends what you typed, and a tool asks first as it does in any chat. A run without a chat, or whose chat you deleted, gets one that holds its result. Reply is there only when a server is set up. Snooze 1h runs the same instruction once more in an hour and leaves the schedule alone. Results of several runs fold under one Timetable row that names each |
| Approval (heads-up), titled with what would happen | Allow once, Not now | A scheduled run that reaches a tool needing approval waits for the answer. Allow once lets that one call through; Not now or dismissing it declines it. Without an answer within five minutes, or with notifications off, the action is not done, and the step says that nobody answered instead of that you refused. There is no "always" |
| Tap to finish | None, tap the notification | A run that sets an alarm or timer, opens an event, a text or a link cannot open another app while Caboose is in the background. It shows "Tap to set an alarm for 07:30", and the result says "Not done yet" |
| Reminder | Done, Later | See [Reminders](#reminders). A tap opens the Timetable |
| Live (ongoing) | Mute, End | Shows "On air" with a running timer while Live is active, and says whether the microphone is in use, muted, off during an answer, or stopped by an error |

## Calendar

A run that reads your [calendar](calendar.md#in-a-scheduled-run) needs Android's permission before it starts. Caboose asks for it when you add the run.

## Location

Android does not give a run your position, so a run cannot use [where you are](location.md). Name the town in its instruction. When a draft depends on the place, it says so.

## Exact times

Runs and reminders fire at the exact minute when the Alarms and reminders permission is granted. The Timetable says so, or shows one line and a button to the system setting when it is not. Without the permission a reminder can come some minutes late, and the runs go through Android's background scheduler and can land a few minutes late.

## On iPhone

**Timetable** is in Chats, above the list. Drafting, the repeats, the tools of a run and the last 20 runs are the same. What differs is the start, because iOS promises no app a time at which it may run by itself.

| What starts a run | When |
|---|---|
| The notification "It is time. Tap to run it now." | At the exact time. A tap runs it and opens its chat |
| iOS | At some moment after the time, or not at all. iOS decides, from how the iPhone is used, its battery and its network |
| Opening Caboose | At once, for every run that is due |
| Shortcuts | At the exact time, without a tap. The steps are on the page of the run, under **Start at the exact time** |

Whichever comes first runs it, once. The result then takes the place of the notification, without a second sound while the first one is still there.

Only the newest time that has passed is run, late. Earlier ones are not made up for: one line in the list of runs says how often it did not run. A paused run misses nothing.

| Status | Meaning |
|---|---|
| WAITING | Its time has come and it has not started, for example because your server does not answer |
| RUNNING | The answer is being written |
| NEEDS YOU | It stopped for your OK, or iOS ended it. Open it and it goes on from there. What it did is not done again |

The others are those of the board above. When the next time comes first, a run that still needs you ends as failed.

A run on iPhone asks first as a chat does, and there is nothing to approve in the notification itself. Its result notification shows the text without the marks of markdown, bullets as "•", and ends with "…" between two words when it is long. **Reply** on it opens the chat of the run and sends what you typed there, as on Android. It also cannot use Apple Maps or write a mail. Caboose asks for notifications when you add the first run. Without them nothing comes at the time, and a run starts when you open Caboose or with Shortcuts. Snooze 1h and Preview are not there.
