---
type: Guide
title: Calendar
description: Ask what is on, when you are free or when an event is, how to allow it, which calendars are read, and what a scheduled run does.
status: stable
tags: [calendar, tools, permissions]
---

# Calendar

Caboose reads the calendars Android already syncs, so a Google, Microsoft or CalDAV calendar that shows in your calendar app works without another sign-in.

| Ask, for example | What happens |
|---|---|
| "What is on tomorrow?" | It lists the events of that day. An event that repeats is on each of its days |
| "When am I free on Thursday?" | It reads that day and works out the gaps. An event you declined or marked as free is told apart |
| "Find my dentist appointment" | It looks in titles, places and notes, from today to a year ahead |
| "Add dinner with Sam on Friday at 7" | It opens the new event in your calendar app. You save it there |

Reading changes nothing. Times are those of the time zone your phone is in.

## Allow it

The first question that needs the calendar brings up why, and then Android's own question. **Allow** for Calendar, in Tools under **Android access**, does the same ahead of time. If you said no, **Allow calendar** stands under the answer. Once it is allowed, the question is answered again.

| State | What you see |
|---|---|
| Allowed | A green lamp on the Calendar row |
| Not allowed | A grey lamp and **Allow**. An answer that needed the calendar says that it was not read |
| Android no longer asks, after you said no twice | The same question leads to the app settings. Allow Calendar there under Permissions and go back: the answer goes on |

## Level and calendars

In Tools, **Look at this phone** runs by itself once Android allows it. You can set it to ask first each time, or switch it off. **Read the calendar**, behind **More** there, can have a level of its own. The same page lists your calendars, each with a switch. A calendar that is hidden in your calendar app is not read and not listed. The switches are not in a backup.

## In a scheduled run

A [run](timetable.md) such as a morning brief can read the calendar. Android cannot ask anything during a run, so Caboose asks when you add a run that has this tool. Without the permission the run goes on, and its result starts with "Calendar not read" and where to allow it.

## On iPhone

The questions and the answers are the same. These parts differ:

| Part | On iPhone |
|---|---|
| Which calendars | Every calendar iOS syncs or holds, also one that is hidden in the Calendar app, because iOS does not tell apps which are hidden |
| Allow it | iOS asks the first time an answer needs the calendar. That answer is the consent, so **Read the calendar** runs by itself afterwards |
| After "Don't Allow" | iOS does not ask again. Allow **Full Access** in the Settings app, under Caboose, Calendars. An event that could not be added has **Open Settings** under it |
| Access that can only add | Enough for **Add to calendar**. The first question about your events asks for full access |
| Level and calendars | Settings, **What Caboose may do**. **Calendars** has a switch for each one |
| Adding an event | Caboose writes it itself after your approval |
| Runs | A [scheduled run](timetable.md#on-iphone) can read it. Caboose asks for the access when you add the run |

## Limits

One look covers at most 366 days and lists at most 60 events, and the answer says when there are more. Guests and reminders are not read. Caboose does not change or delete events.
