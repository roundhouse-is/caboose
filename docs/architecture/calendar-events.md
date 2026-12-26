---
type: Architecture
title: Calendar events
description: How several events are added after one OK, which calendar is picked, what makes the card ask, how days and time zones are written, and what Undo takes out.
status: stable
tags: [calendar, tools, permissions, approvals]
---

# Calendar events

Code: `calendar/CalendarAdd.kt`, with the rules as pure functions. Reading is in `calendar/CalendarRead.kt`. Calendars through a mail account and Proton links are in [Calendars by CalDAV and Proton links](caldav.md). What the user sees is in [Calendar](../usage/calendar.md#add-events).

## One call

`calendar_add` takes a list of events. A date without a time is an all-day event, and its `end` is the last day. `weekday` is the word that the source writes beside the date, and is left out when there is none. Its fixed description tells the model to send "add something to a folder or a trip" calls to `folder` instead, and to call `calendar_add` only when the user names the calendar.

| Step | What happens |
|---|---|
| `pin`, before the card | Asks for `WRITE_CALENDAR` with its reason, when it is missing and somebody is there. Settles the calendar and puts it in the arguments, so the card and the write use the same one |
| `summary` | The card. Title, time, place, note, what is at the same time, and what is doubtful |
| `run` | One batch: all events or none. What is there already is left out. A calendar through a mail account is written over CalDAV, and an event with a `uid` is changed there instead of added |
| Row in the chat | A message of the kind `events` holds the ids. It carries **Undo**, **Also add to ...** when added inside a folder chat that it fits, and is not sent to the model |

A "Not now" to the app's own question holds until the app starts again. Without the permission the calendar app opens for each event, one at a time, and the result says that nothing is saved yet.

## Which calendar

The phone's calendars and the writable calendars found through a mail account are both choices. The first that fits, among those that are writable and visible:

1. The one that the call names.
2. The one that Caboose used before (`Prefs.calendarTo`). Naming another for one call does not change it.
3. The one with the most events from half a year back to half a year ahead. With as many in two, the primary one of its account.

Nothing asks for it, since the card names it and the user can say another.

## What always asks

"Always allow" from a version that only opened the calendar app does not count for writing. After the update, and after a backup is restored, the first event asks once more.

A weekday that does not fit the date raises the card also in auto mode and for a tool that is always allowed. The weekday is compared in code, in 14 languages and that of the phone, and an unknown word counts as no statement. An event that is over and a time that the change of clocks skips are named on the card, and do not force one.

## Which day

An event whose weekday does not fit asks "The source says Friday, but the date is a Wednesday. Which day is it?" and shows its days as buttons (`DayPicks`, `CalendarAdd.others`): the date itself, the nearest day with that weekday (a day before or after, then two, then three), and the same date a year later or earlier when the weekday fits there. Only the date itself may be over.

| Rule | Detail |
|---|---|
| A pick | Moves start and end by the same days, keeps the clock time, and looks at the calendar again for what is at the same time |
| The main button | Waits until each such event has a day, and the card says "Pick the day of 1 event first." |
| What is written | `CalendarAdd.settled` gives the call with the picked days and without the weekday of those events. That call is written, and the model reads its dates in the result |
| No card to pick on | A notification only leads into the chat, and a scheduled run cannot ask. Neither writes the date in doubt |

There is no "Add anyway" any more, since a doubtful date is never written as it is.

## Days and time zones

| Case | Written as |
|---|---|
| All day | Midnight UTC, end on the day after the last one, time zone UTC, as the calendar provider wants |
| A time without an offset | The time zone of the phone, by its name, so the hour stays right over a change of clocks |
| `zone` given | That time zone, such as for a flight home |
| No end | One hour |

## One lookup for a day

`calendar_read` is one lookup behind one tool. It reads the calendar first. When the calendar has nothing for the days asked about, including when it was partly or wholly not read, it reads the dated entries of the folders for those days (journeys, stays, appointments and deliveries), filtered by the time range and by the words like calendar events. When the words match none of the day's entries, at most 10 of the day's entries are listed and mail is still searched, so both are shown. Unconfirmed entries are listed as not confirmed yet, never left out. Then it searches mail only when words were given, `email_search` is on, allowed without asking, and offered in this run's tool set. Mail is searched by those words over the 60 days up to the earlier of the asked day and today, never by the asked day alone; with no words, mail is not searched and the result says so. Temporary chats search neither folders nor mail.

The source that finds something names itself, a folder match gives its result, and when all three are read and empty the result is one line that says so. A calendar that failed or timed out, or every calendar in use that was missed, is not read, mail that was not searched is not searched, and neither is called empty. When one of several mailboxes was searched and another failed, the result names which was searched. A past asked day says the 60 days before it rather than the last 60 days, and a switched-off calendar is named once. Words that matched nothing keep the hint to try other words or leave them out. The tool text and schema stay fixed, with nothing per turn in the system prompt or the tool block. On Android `calendar_read` stays in a chat that carried it and is not gained mid-chat when a folder gains a dated entry. A health folder is read as any folder, as the lock is for the eye. The card in the chat keeps to the lock: with it on, a row from a health folder is saved as `An appointment`. The rules and the words are the same on both phones, with the shared cases in `lookup.json`.

The same day is also read through `Moments.between(from, to)`, a pure function over rows from folders, calendar, letters and orders on both phones, and the app's own reminders on Android, described in [One lookup for any day](../design/time.md). iPhone has no reminders source; the person's own reminders stay on Android while notices the app made for a letter stay out. The lookup keeps local dates, optional times and zones, merges the same train from the calendar and a ticket when the facts agree and the sources differ, marks doubtful entries not checked, keeps entries marked New and days that stand nowhere in their source in main's text as not confirmed yet but out of the new block, and names an unreadable source rather than calling it empty. A letter that is only in a chat on a locked health folder gives `An appointment` at its time, with no name, place or sender, and keeps its not checked mark. One that was kept in the folder is told as the folder is. In `calendar_read` the block is built first; when it has something, the text is built with that knowledge, not cut or searched afterwards. The block lists the moments that text does not already show, once by folder and entry id, up to 60, ending with the data line; it is headed `Also on these days, from folders, letters and orders:` on iPhone and `Also on these days, from folders, letters, orders and reminders:` on Android. Folders are built once per call and shared by folder, letter and order rows; on iPhone the stores are read and decoded off the main actor. Temporary chats give the old text and nothing more. Next stays on its own trip card until the Timetable part. The tool descriptions stay unchanged, and the shared cases of groups F and G are in `time.json`.

## Undo

For a calendar through a mail account, the event's address and ETag are kept, so Undo deletes only the object this call added. On both phones, each id of a phone calendar is deleted only while title and start are as they were written. The event's own address takes no conditions, so the delete goes to the list of events with the id as one of them. The row of the chat that held **Undo** then becomes a note, shown below the answer that added the events and kept there. The kept turn is changed too: the result of that `calendar_add` call, found by the call id that each written event carries, now says "Added, but the user took it out of the calendar again." When only some could be taken out, it names those that are still there. Only a stored result changes, so the system prompt and the tool block stay as they were.

## On iPhone

On iPhone, `CalendarRead.ask()` first shows the app's plain reason through `CalendarConsent`, then asks iOS. A no on our line keeps iOS's question for a later yes. `Agent/EventPlan.swift` makes the card and `Agent/Phone.swift` writes. The calendar of iOS answers from a service of its own, which can stall, and a call into it cannot be stopped. So every read and write leaves from the calendar's own queue, one after the other, and the app waits a bounded time.

| Wait | Bound | Then |
|---|---|---|
| The look before the card | 10 s for each event. After a look that gives nothing, the others are not tried | The card says "Clashes are not shown" |
| Adding events, a reminder, setting an alarm or a timer | 20 s | "I could not confirm it was saved." It is told neither as added nor as failed |
| Whether a receipt offers **Undo** | 10 s, asked once for each receipt by `TakeBacks` and never while it is drawn. Until the answer there is no **Undo** | The receipt stays without **Undo**, and VoiceOver says that the calendar did not answer in time |
| **Undo** | 20 s | "Not taken back. Delete it in the Calendar app." |

A write that was not confirmed may still land. `Unsure` (in `Core/Patience.swift`) keeps it, by title and time, until a new try has looked at it:

| The earlier write | The new try |
|---|---|
| Still under way | Waits for it within the same bound, else "I could not confirm it was saved" again. Nothing is written |
| Landed, and is still there | Writes nothing for it and says that an earlier try added it after all |
| Failed, or is gone again | Writes it |

It is looked up by its identifier. Access that can only add cannot look, and then what iOS answered is trusted. A timer is known by its length and label, since its end moves with each try.
