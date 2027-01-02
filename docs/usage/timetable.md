---
type: Guide
title: Timetable
description: How scheduled runs are drafted, edited, fired and approved.
status: stable
tags: [timetable, automation]
---

# Timetable

This page is about the Android app. [On iPhone](#on-iphone) says what differs there.

Timetable opens on your day: what is booked and what waits for you, in one list by day, with **Watching** (when you have any watches) and saved **Runs** below it. Chats, the [widget](home-widget.md) and [Live](voice.md) read the same list. The Timetable tab badge shows how many items are in **Waiting for you**, **Overdue** and **Today**; when any of them is overdue, its lamp turns red. A booking is nothing to do, so it does not count.

## Watching

When at least one [standing](standing-watch.md) or [price](shopping.md#watches) watch exists, **Watching** appears between **Your turn** and **Runs** on both Android and iPhone (hidden when empty; still reachable from chat, a shared link, or `... -> Watches`). The top-bar `+` button stays **New run**, while **Add a watch** sits inside **Watching** and the pushed **All watches** screen.

- **Your turn** shows watch items that need you (`ACTION`, `BLOCKED`, `FAILED`, price drops, and quiet or older **Still watching** check-ins) once, never repeated inside the **Watching** strip below it.
- The **Watching** strip shows unread `FYI` updates (`NEW`) plus one summary count line (quiet, in **Your turn**, paused or past), **Add a watch**, and **All watches**.
- **All watches** groups watches into **Needs you**, **New updates**, **Quietly watching**, and **Paused & past**. When there are more than 5 watches or more than one type, filter chips (`All`, `Pages & topics`, `Prices`, `Ended`) appear. Price watches show alongside non-price watches and open their existing price watch page, while **Your shopping**, gift-idea watches, and price-drop rows in **Your turn** stay intact with no duplicates.
- An immediate `ACTION` watch notice (for example at `08:12`) marks its morning key as already said, so a later watch digest (for example at `08:20`) carries only unsaid `FYI` updates and the `09:00` [notice of the morning](#the-notice-of-the-morning) skips it. Every watch notice on a locked screen hides names, sites, and quotes.

## The list by day

**Chats** shows the first three things of this list on top. The next booking is always one of them.

The next booking of today is a card with its time, place, number and **Directions**, **Call** or **Show ticket**. From 18:00 a flight, the return of a car or a check-out of the next day is that card when nothing of today is left, with "Tomorrow" over its time. What has begun gives way when it is time to leave for the next one. The other bookings are one line each; a tap opens the folder at that booking. A booking that was cancelled stands on top in red until its old time, or until you tap **Done**. One that is over and not closed stands in grey under **Earlier today** with its button, such as **On board**. While you look at the list its order does not change.

Rows point at the source that raised them (a chat or run approval, a folder's open steps or `You decide` question, a folder waiting with no reply, a letter card, a bill, or a reminder). Every open step of a folder has its own row; when a mail asks you a question its button is **Reply**, with **Done**, **Later** and **Open the folder** in the menu. The step for a train that your ticket does not cover has **I have one** in place of **Done**. Nothing is copied: **Done**, **Later** and approvals change the original and leave an **Undo** bar for steps and bills. Tomorrow and Later appear in the list without adding to the tab badge. What comes later is one row that opens with a tap, such as "4. Next: Sat, Return the car".

| Group | What lands here | Main button |
|---|---|---|
| Waiting for you | Live chat approvals, runs that stopped for your OK and runs that asked you something | Inline **Allow once** / **Not now** / **Always for this tool**, **Go on** for a stopped run, or **Reply** for one that [asked you something](#what-a-run-is-told) |
| Overdue | Dated items from earlier days, longest overdue first | **Done**, **Open**, **Check the mail** or **Write the mail** |
| Today | Items due today, timed before untimed | **Done**, **Open**, **Check the mail** or **Write the mail** |
| Tomorrow | Steps, bills and letters due tomorrow | **Done** or **Open** |
| Later | Dated items two or more days away, then undated steps and folder `You decide` questions | **Done**, **Reply** or **Open** |

On the last day of a bill its button is **Pay**.

A draft of a reply that you asked for and did not send waits under **Today** for 24 hours at most. **Open** goes to its card or the WhatsApp page; **Dismiss** removes it. It never becomes overdue.

Approvals in the list keep the same gate choices as a chat (never **Allow all**). Future reminders wait for their own day instead of appearing in Tomorrow or Later. If a letter is kept in a folder and lists the same next step, the list keeps the letter step so it is not listed twice.

A run is a saved instruction plus a repeat. Say it in plain words and Caboose drafts it; nothing runs until you add it. The drafted instruction says what to do in one run and leaves out when and how often, which the repeat and the time hold.

## What a run is told

However it starts, at its time, late, by **Run now**, by Snooze or by Shortcuts, the model is told that the message is one run of a saved task: do it once, now, ask nothing in words, and say what is missing. A tool that asks first still asks. A message that you write in that chat later does not carry this, and you do not see it. Its place in the prompt is in [the context engine](../architecture/context-engine.md#rules).

After the answer, a decision model is asked whether the answer did the task or only asks or refuses.

| The answer | What happens |
|---|---|
| Did the task, also when it ends with a question such as "Shall I look further?" | Done |
| Stands under something the run made to look at: a document, a picture, the weather, entries in the calendar | Done, and the model is not asked. A question there is an offer |
| Only asks, and the run has changed, sent and paid nothing | One more try in the same run, never a second one. When the server fails in it, the first question stands |
| Only asks again, or asks after the run did something | The run **needs you**. The notice is titled "Morning reading needs you" and shows what is asked. Reply on it answers, and **Reply** on the Timetable opens the chat to write in. Your next message in that chat settles it; opening it or a later run does not |
| As likely one as the other, no answer in 10 seconds, or no decision model | Done, as the answer stands |

## Draft card

| Row | Meaning |
|---|---|
| When | The repeat and the time, for example "Weekdays 07:30" |
| Does | The tools the run may use, or "It answers from what the model knows, without tools." **Change tools** adds or removes one, also from a connected server. A run never gets a tool that is not listed here |
| Access | "Read only. No sending.", or what the run may touch and whether it asks first. It follows your settings: a tool set to always, or auto mode, runs without asking, and the line says so |
| Next run | The date and time of the first run, or "Never" when a one-off time has passed |

A run that works at [your computer](../design/your-computer.md) follows the same setting: with auto mode on it starts there without a tap, and without it, it asks first. Auto mode counts as it is when the run starts. Something that shows a sum, has no name or an unknown kind, presses by mouse, or needs the real terminal of the computer always waits for your tap, and you get the notice. The run is then over, and the card in its chat keeps the question. Release builds include the computer tools for scheduled runs on the phone; handing planned tasks off to run on the computer while the phone sleeps is not built yet.

The same two lines are in the details of a saved run. A run saved before the list was kept may use any tool, and says so. Edit it and pick its tools to limit it.

**Preview** asks the model to describe what a run would do. It calls no tool, so nothing is read or changed, and the result is labelled "nothing was done".

When the answer of the model is no plan, Caboose asks once more by itself. If that does not help either, or the server does not answer, it says so and opens the form with your words in it, so that you can fill in the rest.

## Repeats

Daily, Weekdays, Weekly (you choose the weekday) and Once. A saved run opens from its row: Run now, Edit, Pause or Resume (not shown for a once-run that has run), Delete, which has **Undo** for a few seconds. Edit changes the name, what to do, repeat and time.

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
| Several things on one morning | One notice, see [The notice of the morning](#the-notice-of-the-morning) |
| Locked phone | The notice says "Reminder" and "Unlock to read it". On the iPhone iOS puts a word such as "Notification" in the place of what it says. If you set the phone to show everything while it is locked, it shows the words |
| A reminder of a bill | It says who it is to, the sum and the day: "Water works, 84.20 EUR, due today". A medical bill, or one of Your health while its lock is on, says only "A bill is due today" |
| The phone was off or restarted | It comes when you first unlock the phone. One you did not answer comes back without a sound |
| Notices of Caboose are off | It only shows in the Timetable, which says so. The OK of the first reminder says it shows a notice, then Android asks once |
| You force-stopped Caboose | It comes when you open the app again |

A reminder comes once. For something that repeats, or that has to look something up, describe a run.

## The notice of the morning

At 9:00, once a day at most, and only when waiting longer would cost you something.

| What | When it rings |
|---|---|
| A step with a day, from a folder or a letter | The day before, and on the last day |
| A bill | On its day, and once on the day after. Three days before, it only stands in the Timetable |
| A medicine to order | On the day to order it |
| A purchase to return, a parcel to pick up, a subscription to cancel | On the last day |
| A gift | Once, three days before. From two weeks before, it stands in the Timetable |
| No answer yet, a promised day that passed, an order that is late or did not come | Never. It stands under **Your turn** |

The title is the most urgent thing itself: "Send the signed form today", with its folder below. What is late comes first, then today, then tomorrow. Other things that are close stand under it, and the last line says how many can wait: "4 more can wait". A bill is named with who it is to, the sum and the day.

| | One thing | Several |
|---|---|---|
| Tap | Opens it | Opens **Your turn**, in the same order |
| Buttons | Its own, such as **Done**, **I paid it** or **Keeping it**, and **Later** | **Later**, for all of them |

**Later** on something that ends today comes back at 18:00 the same day. All else comes back tomorrow morning. A reminder with a time that you set, an appointment and a booking keep their own notices.

## History

A saved run lists its last 20 runs, newest first, on a phone in the box its row opens and in a wide window beside the board. Each shows the time, `done`, `failed` or `needs you`, and the start of the result or the error. **Open chat** opens the chat that run wrote, and is absent when there is none or you deleted it. Older runs drop off the list; their chats stay in Library. Deleting the schedule deletes its list.

## Notifications

| Notification | Buttons | Effect |
|---|---|---|
| Result | Reply, Snooze 1h | The result reads as in the chat: bold, italic, headings and bullets, a link as its words. Closed, it shows the first sentence. A long result ends with "…" between two words, and a tap goes to the chat the run wrote, where all of it is, or to the Timetable when the run failed. Reply goes on in that chat: the app opens there and sends what you typed, and a tool asks first as it does in any chat. A run without a chat, or whose chat you deleted, gets one that holds its result. Reply is there only when a server is set up. Snooze 1h runs the same instruction once more in an hour and leaves the schedule alone. Results of several runs fold under one Timetable row that names each |
| Approval (heads-up), titled with what would happen | Allow once, Not now | A scheduled run that reaches a tool needing approval waits for the answer. Allow once lets that one call through; Not now or dismissing it declines it. Without an answer within five minutes, or with notifications off, the action is not done, and the step says that nobody answered instead of that you refused. There is no "always" |
| Tap to finish | None, tap the notification | A run that sets an alarm or timer, opens an event, a text or a link cannot open another app while Caboose is in the background. It shows "Tap to set an alarm for 07:30", and the result says "Not done yet" |
| Reminder | Done, Later. For a bill on Android: I paid it, Later | See [Reminders](#reminders). A tap opens the Timetable |
| Live (ongoing) | Mute, End | Shows "On air" with a running timer while Live is active, and says whether the microphone is in use, muted, off during an answer, or stopped by an error |

## Calendar

A run that reads your [calendar](calendar.md#in-a-scheduled-run) needs Android's permission before it starts. Caboose asks for it when you add the run.

## Location

Android does not give a run your position, so a run cannot use [where you are](location.md). Name the town in its instruction. When a draft depends on the place, it says so.

## Exact times

Runs and reminders fire at the exact minute when the Alarms and reminders permission is granted. Once a run exists, the Timetable says so, or shows one line and a button to the system setting when it is not. Without the permission a reminder can come some minutes late, and the runs go through Android's background scheduler and can land a few minutes late.

## On iPhone

**Timetable** opens from **Chats**, above the list, and **Chats** opens directly with **Today**, the first three things of the list by day (**See all** opens the rest). The count says what it counts: `N for today`, with `, M overdue` when any are late. An empty non-temporary new chat also shows one button with the live count (`Your turn: N for today` or `Your turn: N for today, M overdue`) when items need you today or earlier. The Timetable row in Chats shows the live count and overdue status, and the app badge tracks it too. Caboose asks once for notices, at the first item that comes due. Drafting, the repeats, the tools of a run and the last 20 runs are the same. What differs is the start, because iOS promises no app a time at which it may run by itself.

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
| WAITING | Its time has come and it has not started, for example because your server does not answer. Or iOS or a lost server stopped it in the middle: it goes on by itself, or when you open it, and does nothing twice |
| RUNNING | The answer is being written |
| NEEDS YOU | It stopped for your OK, or iOS stopped it three times. Open it and it goes on from there. What it did is not done again. Or it was stopped in the middle of a step, such as sending a mail: its chat then says "This may have been done already." with **Do it again**, and you look first. Or [its answer only asks](#what-a-run-is-told), and then it waits for your words |

The others are those of the board above. When the next run begins first, one that waits for your OK or was stopped ends as failed. One that asked you something keeps its question.

A run on iPhone asks first as a chat does, and there is nothing to approve in the notification itself. Its result notification shows the text without the marks of markdown, bullets as "•", and ends with "…" between two words when it is long. **Reply** on it opens the chat of the run and sends what you typed there, as on Android. It also cannot use Apple Maps or write a mail. On Android, a new run asks for notices when it is saved, inside the run sheet, with "A run tells you what it did with a notice.", not on **Describe a new run**. Without them nothing comes at the time, and a run starts when you open Caboose or with Shortcuts. Snooze 1h and Preview are not there.
