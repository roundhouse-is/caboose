---
type: Guide
title: Calendar
description: Ask what is on or when you are free, add, change or take out several events with one OK, connect calendars through a mail account or a Proton link, how to allow both, which calendars are read, and what a scheduled run does.
status: stable
tags: [calendar, tools, permissions]
---

# Calendar

Caboose reads the calendars Android already syncs, so a Google, Microsoft or CalDAV calendar that shows in your calendar app works without another sign-in. It can also read calendars through a mail account over CalDAV, using the same app password, and a Proton calendar by its share link, read only.

| Ask, for example | What happens |
|---|---|
| "What is on tomorrow?" | It lists the events of that day. An event that repeats is on each of its days |
| "When am I free on Thursday?" | It reads that day and works out the gaps. An event you declined or marked as free is told apart |
| "Find my dentist appointment" | It looks in titles, places and notes, from today to a year ahead |
| "When is my train tomorrow?" | If the calendar has nothing for that day, it reads the dated entries of your folders (journeys, stays, appointments, deliveries), then your mail by the words you gave, over the 60 days up to the earlier of that day and today. When no folder entry matches the words, mail is searched too and both are shown. Unconfirmed entries and entries whose day stands nowhere in the paper stay in that text as not confirmed yet, as before. The text keeps main's words; when it does not already show them, a block below it lists the moments from the app's own stores (letters, orders for deliveries, pick-up and return days, and on Android reminders) once by row id, up to 60 and saying when it cuts. The block is headed `Also on these days, from folders, letters and orders:` on iPhone and `Also on these days, from folders, letters, orders and reminders:` on Android. A doubtful entry stays marked not checked, the same train from the calendar and a ticket is one moment with both sources, including a train number in the event title when the places differ on the same day and minute, what is in Your health is told in the answer and its card shows only `An appointment` until you unlock, and an unreadable source is named rather than called empty. The answer names where it came from and says when a source was not read or not searched, and which mailbox was searched when another was not; one plain line says when all were read and have nothing. Temporary chats search neither folders nor mail and show only the calendar answer. A letter that is only in a locked chat is told without its words |
| "Add dinner with Sam on Friday at 7" | It shows the event, and saves it after your OK |
| "Put all the dates of this letter in my calendar" | One card lists them all, and one OK saves them |
| "Add the place to those two", "Move the dentist by an hour", "The coffee is off" | One card shows what changes, and one OK does it |

The days come on a card, where each entry opens and free time between two entries is shown. See [what was looked up](rich-chat.md#what-was-looked-up).

Reading changes nothing. Times are those of the time zone your phone is in. An event whose repeat rule Caboose cannot read rightly is shown once, on its first date, marked "(repeat could not be read)". If that repeat began before the days you ask about, or its first date was moved or taken out, the answer names it instead: "A repeat that began on 5 Jan 2026 in Work could not be read." at most three times, then "And N more.", never only that there is nothing. A start date that is not itself one of the repeat's dates is left out and not counted; a rule Caboose cannot read still shows it.

## Calendars through a mail account

When you add a mail account with an app password, Caboose looks for its calendars with the same password. iCloud, Fastmail and Kagi Mail start at their own calendar host. For another domain it asks the host that the domain names for calendars, or the domain itself (RFC 6764). The password goes only to your mail provider. When a calendar server of someone else answers, the account page asks first: "Send your mail password to calendar.example.org?" Until you answer, Connections shows "Needs you" at that mailbox. Your answer is kept while the mail server stays the same. A Google mailbox is not searched, because Google calendars do not open with an app password. A calendar that fails does not stop mail: the account page says the calendar was not found.

The account page then lists each calendar with a switch: **Work**, **Family**, and whether it is read only. A calendar that is shared with you read only is never written to. **Read and search**, **Send** and the calendar switches can be changed there. Removing the account removes its calendars too; the app password is sealed on the phone like the other keys and is not in a backup.

Reading a calendar through an account expands repeats on the phone, keeps each event's own time zone and all-day dates, and shows them in the calendar tools, a scheduled run and the dates a letter or trip puts into the calendar. Adding or changing an event goes through the same card as the phone's calendar, and the card names the calendar. **Undo** takes back what was added. A calendar that cannot be reached is named in the answer while the others still answer.

## Proton calendar by link

Proton does not let other apps in from a phone, so a Proton address step says so and offers **Paste calendar link**, and **Paste calendar link** is also under **Calendars** in Tools. In Proton Calendar on the web, open the calendar's menu, choose Share, Share with anyone, and copy the link. Caboose checks the link, names the calendar, and keeps the link sealed like a password. It is read only and never asks for an approval; it is listed with the other calendars under **Calendars**, marked "Proton calendar · read only, by its link" so it is told apart from a calendar of the same name. When Proton stops sharing it, the row says "Proton no longer shares this calendar." and **Replace link** takes a new one.

## Add events

The first time, Caboose says why it wants to add events, and then Android asks. After that it writes the events itself, once you said yes to the card.

| On the card | What it says |
|---|---|
| Calendar | Its name and the reminder, in the last line |
| Each event | Title, weekday with date, time or "all day", place and note. When the source names no end, it says "1 hour is assumed", and **Add a place** when there is none. A map link becomes the name and address of the place |
| Same time as | What is in your calendars at that time, those through a mail account or Proton link included |
| Which day is it? | The weekday in the source does not fit the date, such as "Friday 20 January" on a Wednesday. Caboose then always asks, also in auto mode or when the tool is always allowed. The event shows the days it can be as buttons: the date itself, the nearest day with that weekday, and the same date in another year when the weekday fits there. None of the others is over already. Pick one, and the event moves with its end and is checked for the same time again. The main button waits until a day is picked for each such event |
| Check | The event is over already, or the hour does not exist because the clocks change |
| New York time | Your message or the mail gives the time in another zone, or the event is abroad. The time where you are stands beside it. Otherwise a time is always in the zone your phone is in |
| Already in your calendar | It is not added a second time. A new place, end or note goes into the event that is there |

Caboose picks the calendar by itself: the one it used before, or else the one with the most events of yours among those that can be written to. Name another in the chat, and it takes that one for these events.

### Put it right first

Everything on the card can be changed with a tap before you say yes. Only that event changes, and nothing is in your calendar until you tap **Add**.

| Tap | To change |
|---|---|
| The day | The day, in the calendar of your phone |
| The time | Start and end, 15 or 30 minutes earlier or later, how long, or all day |
| The title or the place | What it says |
| **Private** | The event is called "Appointment", and its note stays out of your calendar. Switch it on where others see your calendar |
| The last line | The reminder: what your calendar gives, none, 15 minutes, 1 hour or the evening before. For a whole day: what your calendar gives, none or the evening before. **Always add without asking** is there too |
| The tick beside one of several | Leaves that one out |

"Reminder up to the calendar" means that Caboose sets none and your calendar does not say whether it adds one of its own. Some calendars through a mail account do say, and then the card shows it.

You can also say it at once: "Dentist on Thursday at 3, remind me an hour before and keep it private". Another time works in words too, such as "remind me at 8 in the morning" for a birthday. The card shows both as set, and nothing is written before **Add**.

If the question comes as a notification, or anywhere else that cannot show the days, it only leads into the chat. A date that is in doubt is never written without a day picked there.

### The event in the chat

The answer shows the event as it stands in your calendar now. Tap a part of it to change it: the day, the time, the title, the place or the reminder. It is saved at once.

| On the card | What it does |
|---|---|
| **Undo** | Takes back your last tap. When there is none left, it takes out what was added |
| **Take it out** | Behind the line with the reminder, from the next day on |
| **Directions** | Opens your maps |
| **Add it again** | When you deleted the event in your calendar |
| **Make it 16:15** | When the mail or your message has another time than Caboose took |
| **Save and tell 2** | When other people are invited, since your calendar may write to them |

Caboose looks at the day and the time before it writes them. When they do not fit your words or the mail, it corrects itself, and the steps above the answer say so. When it stays with another day than your source has, it asks you, also in auto mode.

**Undo** leaves an event alone that was changed since. An event that a version before 0.21.0 changed has no **Undo**: change it back in your calendar. A short note below the answer then says that they are out, and the next answer knows that they are not in the calendar, and which are, if some could not be taken out. Caboose does not invite guests or set repeats. Asking to add something to a folder or a trip puts it in the [folder](folders.md#ask-and-tell) instead, unless you also name the calendar; when an event is added to your calendar inside a folder chat, its receipt offers **Also add to ...**.

Say **Not now** to the question about adding, and it goes as before: your calendar app opens with each event filled in, one after the other, and you save it there. **Allow adding** on the Calendar row in Tools changes that later.

## Change events

Ask in your own words, for one event or several, also for events that Caboose did not write. The card names each event with what is before and after, and nothing happens without your OK, unless you turned on auto mode or allowed it for good.

| The event | What the card says |
|---|---|
| Repeats | "Only this day changes." or that all its days change. Say "all of them" for the whole series. Caboose moves a whole series only to another time on the same days. For anything else it offers single days |
| Has other people | How many are invited. Caboose writes to nobody. Your calendar may tell them about the change |
| Is in a calendar that you can only read | The answer says so, and nothing changes |

Only what you asked for changes: guests, repeats and alerts stay. **Undo** under the answer puts everything back as it was, except what was changed again since. On iPhone, a single day that was taken out of a series comes back as an event of its own. When other people are invited, your calendar may write to them, also after **Undo**, and the card says so. That is why Caboose asks before it changes such an event, also when it may add events without asking. Only auto mode does not ask.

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

When you let a run add events without asking, it still leaves an event with other people alone, since you cannot say yes there. Its result starts with "Not done, it needs your OK" and names the event. Open the chat and tap **Go on**.

## On iPhone

The questions and the answers are the same. These parts differ:

| Part | On iPhone |
|---|---|
| Which calendars | Every calendar iOS syncs or holds, also one that is hidden in the Calendar app, because iOS does not tell apps which are hidden. Calendars through a mail account and Proton links work the same as on Android, on the mailbox page and on Calendars |
| Allow it | The first answer that needs the calendar shows our plain reason first, then iOS asks. That answer is the consent, so **Read the calendar** runs by itself afterwards. **Not now** keeps iOS's own question for a later yes |
| After "Don't Allow" | iOS does not ask again. Allow **Full Access** in the Settings app, under Caboose, Calendars. An event that could not be added has **Open Settings** under it |
| Access that can only add | Enough for **Add to calendar**. The first question about your events asks for full access |
| Level and calendars | Settings, **What Caboose may do**. **Calendars** has a switch for each one |
| Adding events | Caboose writes them itself after your approval, one or up to 40 at once, see [below](#several-events-with-one-ok) |
| Runs | A [scheduled run](timetable.md#on-iphone) can read it. Caboose asks for the access when you add the run |

### Several events with one OK

Photograph a letter, attach it or ask about a mail, and say "put the dates into my calendar". One card lists every event with its day and weekday, time, place and note, and each can be [put right first](#put-it-right-first). **Add** writes all of them, or none when iOS refuses one.

| The card says | When |
|---|---|
| "The source says Thursday, but the date is a Friday. Which day is it?" | The weekday beside the date is another one. You pick the day: the date, the nearest Thursday, or the same date in another year when that is one. **Add** waits for it, and it is asked in auto mode too |
| "At the same time" and what is there | Something in your calendar has that time, including calendars through a mail account or Proton link. Declined events, what is marked as free, holidays and birthdays do not count. An unread repeat shows its mark only when its shown first date has that time |
| "This is already in your calendar." | An event with that name and start is there |
| "This is over." | The time has passed, which can mean a wrong year |
| "Where it is" with day and time | The event is in another time zone. The other line is your time |
| "Clashes are not shown" | Caboose may only add to your calendar, or not read it yet. Ask what is on, and iOS asks you for full access. On iPhone also when the calendar did not answer in time |

**Undo** under the answer takes them out again. When Caboose may only add, that works until the app is closed, and iOS asks for full access only if it does not let go of them.

## Limits

One look covers at most 366 days and lists at most 60 events, and the answer says when there is more. Guests and system reminders are not read. Caboose cannot invite or remove guests, or set how an event repeats.
