---
type: Guide
title: Calendar
description: Ask what is on or when you are free, add several events with one OK, how to allow both, which calendars are read, and what a scheduled run does.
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
| "Add dinner with Sam on Friday at 7" | It shows the event, and saves it after your OK |
| "Put all the dates of this letter in my calendar" | One card lists them all, and one OK saves them |

Reading changes nothing. Times are those of the time zone your phone is in.

## Add events

The first time, Caboose says why it wants to add events, and then Android asks. After that it writes the events itself, once you said yes to the card.

| On the card | What it says |
|---|---|
| Calendar | Its name, in the question: "Add 3 events to Family?" |
| Each event | Title, weekday with date, time or "all day", place and note |
| Same time as | What is in your calendars at that time |
| Which day is it? | The weekday in the source does not fit the date, such as "Friday 20 January" on a Wednesday. Caboose then always asks, also in auto mode or when the tool is always allowed. The event shows the days it can be as buttons: the date itself, the nearest day with that weekday, and the same date in another year when the weekday fits there. None of the others is over already. Pick one, and the event moves with its end and is checked for the same time again. The main button waits until a day is picked for each such event |
| Check | The event is over already, or the hour does not exist because the clocks change |
| Already in your calendar | It is not added a second time |

Caboose picks the calendar by itself: the one it used before, or else the one with the most events of yours among those that can be written to. Name another in the chat, and it takes that one for these events.

If the question comes as a notification, or anywhere else that cannot show the days, it only leads into the chat. A date that is in doubt is never written without a day picked there.

**Undo** stands in the chat under what was added. It takes out those events, except for one that was changed since. A short note below the answer then says that they are out, and the next answer knows that they are not in the calendar, and which are, if some could not be taken out. Events come without an alert, and Caboose does not invite guests, set repeats, or change or delete other events.

Say **Not now** to the question about adding, and it goes as before: your calendar app opens with each event filled in, one after the other, and you save it there. **Allow adding** on the Calendar row in Tools changes that later.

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
| Allow it | The first answer that needs the calendar shows our plain reason first, then iOS asks. That answer is the consent, so **Read the calendar** runs by itself afterwards. **Not now** keeps iOS's own question for a later yes |
| After "Don't Allow" | iOS does not ask again. Allow **Full Access** in the Settings app, under Caboose, Calendars. An event that could not be added has **Open Settings** under it |
| Access that can only add | Enough for **Add to calendar**. The first question about your events asks for full access |
| Level and calendars | Settings, **What Caboose may do**. **Calendars** has a switch for each one |
| Adding events | Caboose writes them itself after your approval, one or up to 40 at once, see [below](#several-events-with-one-ok) |
| Runs | A [scheduled run](timetable.md#on-iphone) can read it. Caboose asks for the access when you add the run |

### Several events with one OK

Photograph a letter, attach it or ask about a mail, and say "put the dates into my calendar". One card lists every event with its day and weekday, time, place and note. **Allow once** writes all of them, or none when iOS refuses one.

| The card says | When |
|---|---|
| "The source says Thursday, but the date is a Friday. Which day is it?" | The weekday beside the date is another one. You pick the day: the date, the nearest Thursday, or the same date in another year when that is one. **Allow once** waits for it, and it is asked in auto mode too |
| "At the same time" and what is there | Something in your calendar has that time. Declined events, what is marked as free, holidays and birthdays do not count |
| "This is already in your calendar." | An event with that name and start is there |
| "This is over." | The time has passed, which can mean a wrong year |
| "Where it is" with day and time | The event is in another time zone. The other line is your time |
| "Clashes are not shown" | Caboose may only add to your calendar, or not read it yet. Ask what is on, and iOS asks you for full access. On iPhone also when the calendar did not answer in time |

**Undo** under the answer takes them out again. When Caboose may only add, that works until the app is closed, and iOS asks for full access only if it does not let go of them.

## Limits

One look covers at most 366 days and lists at most 60 events, and the answer says when there are more. Guests and reminders are not read. Caboose does not change events, and deletes only what it added, with **Undo**.
