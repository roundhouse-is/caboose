---
type: Architecture
title: Calendar events
description: How several events are added, changed, moved and taken out after one OK, which calendar is picked, what makes the card ask, how days and time zones are written, and what Undo puts back.
status: stable
tags: [calendar, tools, permissions, approvals]
---

# Calendar events

Code: `calendar/CalendarAdd.kt` and `calendar/CalendarChange.kt`, with the rules as pure functions. Reading is in `calendar/CalendarRead.kt`. Calendars through a mail account and Proton links are in [Calendars by CalDAV and Proton links](caldav.md). What the user sees is in [Calendar](../usage/calendar.md#add-events).

## One call

`calendar_add` takes a list of events. A date without a time is an all-day event, and its `end` is the last day. `weekday` is the word that the source writes beside the date, and is left out when there is none. Its fixed description tells the model to send "add something to a folder or a trip" calls to `folder` instead, and to call `calendar_add` only when the user names the calendar.

| Step | What happens |
|---|---|
| `pin`, before the card | Asks for `WRITE_CALENDAR` with its reason, when it is missing and somebody is there. Settles the calendar and puts it in the arguments, so the card and the write use the same one |
| The card | Title, time, place, note, what is at the same time, what is doubtful, and the reminder. Each can be put right there, see [the card](#the-card) |
| `run` | One batch: all events or none. An event that is there with the same name and start takes the new place, end or notes, see [change](#change-move-and-take-out). With nothing new it is left out. One event with the name and the day of one that Caboose made in this turn or the one before, which was for all day or at an overlapping time, becomes a change of that one, see `EventEdits.corrects` |
| The result | What was written is kept with the answer, and its [card](#the-result-is-the-event) reads the calendar again. It is not sent to the model |

A "Not now" to the app's own question holds until the app starts again. Without the permission the calendar app opens for each event, one at a time, and the result says that nothing is saved yet.

### Complete at the first try

A mail search gives the model a part of each mail, and an address in a signature is often not in it. So `calendar_add` says to read the mail first. When a call has an event without a place, and the turn searched mail and read none, the call is answered once with that and nothing is shown to the person (`CalendarAdd.unread`, `EventPlan.unread`). The next call goes through as it is, so a mail that names no place holds nothing up. `chats_search` names the mail when no chat has the words, because models look there first, see [past chats](past-chats.md#what-is-searched).

The same way, a new event with the name of another on that day is answered once with that event and its id (`first`, `EventEdits.kin`): "choir starts at 20:00 on Monday" means the choir that is there. A call that is answered so gets steps of its own, so that the turn does not end on them. A time zone that nobody named is dropped before that, see [days and time zones](#days-and-time-zones).

The card says what the source left open: "1 hour is assumed" under the time, and **Add a place**. The answer does not ask for either of them.

A map link as the place is settled in code before the card: its words take its place, see [page reading](page-reading.md#map-links). A model does not have to open it.

## The card

`EventCard` (Android) and `EventPlan` (iPhone) hold what is on the card, outside of any view. The view draws it and has no argument of its own. A tap and a spoken change go the same way, and both apps run the cases of `event-card.json`.

| Part | What it does |
|---|---|
| `change(EventChange)` | Changes the day, start, end, length, title, place, reminder, Private, or leaves one of several out. It answers at once with one sentence of what is new, or why not, and then nothing has changed |
| `EventChange` from JSON | The same change by voice: `event`, `day`, `start`, `end`, `minutes`, `by`, `all_day`, `title`, `place`, `reminder` (minutes, a time like `08:00`, `evening`, `none`, or `own` for what the calendar gives), `private`, `out` |
| `look` | Looks at the calendars again for what changed. The iPhone does it by itself |
| `spoken`, `facts` | The card as one hears it, with and without the question. The screen reader hears `facts` |
| `add(revision)` | The yes. It gives the call that is written, once. With the `revision` that was read aloud it counts only while nothing has changed since |
| `close` | The no |
| `told` | What the model reads beside the result, as it only knows its own call |
| `ready` | False while a day is open or every event is left out |

```mermaid
flowchart LR
  tap[Tap] --> change
  voice[Spoken change] --> change
  change --> state[State, revision + 1]
  state --> view[Card]
  state --> spoken
  view -->|Add| add
  yes[Spoken yes] -->|revision| add
  add --> call[The call that is written]
```

Only `add` leads to a write, and it does not write itself. `run` does that with the call it gives, so what is written is what the card showed. Auto mode and "Always add without asking" write without a card, as before.

| Rule | Detail |
|---|---|
| The end | Moves along with the start. A new end changes the length. Of an event of several days, a new end changes the hour of the last one |
| Time zone | An offset or zone of the call stays, and its clock is the one that is changed |
| Private | The title becomes "Appointment", or what the person writes then, and the note stays out. The model is told to keep it so. Off brings both back |
| An event that is there | Its new place, end or note is shown as before and after and cannot be edited here. An event that was edited is never turned into a change of one that is there |
| Several | A place, a reminder or Private without `event` is for all that are not left out. Else the change asks which one |
| Said in the chat | A call carries `reminder` and `hide_title`, when the person asked for them in words. The card shows both as set, and each can be taken back. In auto mode they are written as they are, and the receipt and the result name them. A reminder that cannot be read is answered to the model, so it is never lost in silence |
| In the call that is written | The title and the note are the private ones already, so `hide_title` is gone |

To use the card elsewhere, make the state from a call in the form of `calendar_add`, show `EventCardBody` (Android) or `EventPlanView` (iPhone) in a frame with a question and two buttons, and write what `add` gives. The calendar sheet of a trip does that.

### Reminders

The card names the reminder that the event will have. Where nobody can know it, the card says "Reminder up to the calendar": many calendars add one of their own later, so "No reminder" would be a guess. Nothing is remembered from the last choice.

| Calendar | What it gives a new event | Written without a choice |
|---|---|---|
| Of the phone, Android | Cannot be read: the calendar provider has no field for it | None by Caboose |
| Of the iPhone | Cannot be read: EventKit does not tell it | None by Caboose |
| Through an account | `default-alarm-vevent-datetime` and `default-alarm-vevent-date` of CalDAV, where the server states them. The first reminder of each counts, and `ACTION:NONE` is "No reminder" | That one, also without a card, since a calendar server leaves it to the app that writes |

What the person asks for is written in each of them. The calendar app that opens without the permission takes no reminder, so the card and the result say to set it there.

| Asked for | Meant |
|---|---|
| A time, with a time of the event | The last such time before the start |
| A time, for a whole day | On the day itself |
| "A day before" a whole day | The evening before, at 18:00, and not midnight |
| "An hour before" a whole day | Asked back, as a whole day has no hour |

The field is called `hide_title`, because models read `private` as a kind of event and set it for a bin collection. With 20 invented wishes that name no reminder, two models set one in 0 or 1 of them: "I must not forget the vet". The card shows it.

## Change, move and take out

`calendar_change` takes up to 40 changes in one call: the `id` of an event with what becomes another (`title`, `start`, `end`, `location`, `notes`), or `remove`. It has a permission of its own, asks by default, and auto mode grants it like the rest. The code is `calendar/CalendarChange.kt`, `EventEdit.kt` and `IcalEdit.kt`, and `Agent/CalendarChange.swift`, `EventEdit.swift` and `IcalEdit.swift`. The shared cases are in `calendar-change.json`.

| Part | Rule |
|---|---|
| The id | A short name such as `hurjc-wer9`, given with each event that `calendar_read`, `calendar_add` or `calendar_change` shows: its start, and a check over the event and its title. Nothing is stored. It is looked for in the calendar anew before the card and before the write, so an event that somebody moved or renamed meanwhile is not found and not touched. After a change by Caboose, the name from before still finds it while the app runs |
| Never to a person | Screens and notices leave ids out (`CalendarText.shown`), and the texts for the model say not to ask for one |
| The card | For each event its name, "Before" and "Now" for the time, the old and the new place, what is added to the notes, or "Goes out of the calendar." |
| Other people | The card says how many are invited and that the calendar may write to them. It says so too when somebody else made the event. Where `calendar_add` runs without asking, it still asks when it would change an event with other people, except in auto mode. A scheduled run has nobody to ask, so it leaves that event alone. Its result begins with what was not done, in the words of the app and not of the model, and **Go on** asks again. On iPhone the run waits for the OK |
| A series | One day by default. `series: "all"` means each day, and the card says which it is. All days move only to another time on the same days, and only while none was changed alone, none is named by its date and the rule names no hour. The last day of the repeat moves with them, or it would be lost |
| Small models fill all fields | An end at the start is no end, so the length stays. Midnight beside a place or a note is a day without a time. A name in other letters is new only when nothing else is asked for |
| Read only | "is in a calendar that can only be read", with its name. Nothing is written |
| Nothing new | A step that is done, "Nothing to change", without a card and without a fault (`NothingToDo`) |
| All or none | A fault puts back what the same call had changed before it |

Only what changes is written, in each of the three ways:

| Calendar | Written |
|---|---|
| Of the phone, on Android | The columns that change. One day of a series is an exception of the calendar provider |
| Of the iPhone | The fields of the `EKEvent` that change, with the span of one day or of all |
| Of the phone, one day of a series | Android sets a day apart only when the series has a name from its account, or the other days vanish from every calendar app. In a calendar that is only on the phone Caboose gives it one. Else the person is told to try again when the account has it |
| Through an account | The lines of the event as the server has it. Invited people, repeats, alarms, days changed alone and unknown `X-` lines stay byte for byte. `SEQUENCE` goes up. With a new place the old point on a map goes (`GEO`, `X-APPLE-STRUCTURED-LOCATION`), or a phone would lead to the old one. Times are read and written in the zone that the text means, also one it describes itself (`Ical.zone`). A text with single days of a series and no series is what an invited person has, and only the day that is meant changes. When the answer of the server is lost, the event is read again to say what happened. The write names the ETag, so what somebody changed meanwhile is not written over |

Until December 2026 a change through an account wrote a whole new event over the old one, which lost people, repeats and alarms. The stand-in server of `CalendarChangeTest` and `CalendarChangeTests` holds an event with all of them.

**Undo** puts back what was, all changes of the card at once: the old columns or fields, the old text of the event under the ETag of our write, or the event that was taken out with its alerts. An event of an account comes back with its people, and the card says that the calendar may write to them again. One of the phone comes back without them, and the card says that too. In a chat from the backup of another phone, Undo leaves alone what is not the same there. Something that was changed since stays, and the receipt says so. For an event of the phone that is its title and its time, and also the place, the note and the end that Caboose wrote: when one of them is no longer what it wrote, the person wrote there, and Undo leaves the event alone. When an account cannot be reached, Android keeps Undo on the card and says to try again when online. What was changed since stays on the card with it, so that the last note names it. A second tap while the first one works does nothing. iOS cannot put a day back into its series, so that day comes back as an event of its own, and the card says so before.

## Which calendar

The phone's calendars and the writable calendars found through a mail account are both choices. The first that fits, among those that are writable and visible:

1. The one that the call names.
2. The one that Caboose used before (`Prefs.calendarTo`). Naming another for one call does not change it.
3. The one with the most events from half a year back to half a year ahead. With as many in two, the primary one of its account.

Nothing asks for it, since the card names it and the user can say another.

## What always asks

"Always allow" from a version that only opened the calendar app does not count for writing. After the update the first event asks once more, and so it does after a backup of that time, which the page after the restore says. A newer backup keeps the "Always allow", and the page before the restore says that what was always allowed there is allowed here.

A weekday that does not fit the date raises the card also in auto mode and for a tool that is always allowed. The weekday is compared in code, in 14 languages and that of the phone, and an unknown word counts as no statement. An event that is over and a time that the change of clocks skips are named on the card, and do not force one.

## Which day

An event whose weekday does not fit asks "The source says Friday, but the date is a Wednesday. Which day is it?" and shows its days as buttons (`CardEvent.days`, `CalendarAdd.others`): the date itself, the nearest day with that weekday (a day before or after, then two, then three), and the same date a year later or earlier when the weekday fits there. Only the date itself may be over.

| Rule | Detail |
|---|---|
| A pick | Moves start and end by the same days, keeps the clock time, and looks at the calendar again for what is at the same time |
| The main button | Waits until each such event has a day, and the card says "Pick the day of 1 event first." |
| What is written | `add` gives the call with the picked days and without the weekday of those events. The model reads the dates in the result |
| No card to pick on | A notification only leads into the chat, and a scheduled run cannot ask. Neither writes the date in doubt |

There is no "Add anyway" any more, since a doubtful date is never written as it is.

## Days and time zones

| Case | Written as |
|---|---|
| All day | Midnight UTC, end on the day after the last one, time zone UTC, as the calendar provider wants |
| A time without an offset | The time zone of the phone, by its name, so the hour stays right over a change of clocks |
| A `zone` or an offset that the chat bears out | That time zone, such as for a flight home. The card shows the time here beside it |
| A `zone` or an offset that nobody named | Left out: the time counts in the zone of the phone |
| No end | One hour |

Models make zones up: one took the example of the tool for a call in Berlin, one took London from a phone that is set to English (UK). So `EventZones` looks at every zone and offset of `calendar_add` and `calendar_change` that shows another hour than here, before the card and before anything is written:

1. A text names it at a time ("9 am PT", "10:00 New York time", "UTC+9"). The texts are the person's messages in this chat and what tools read in it, without the answers of the calendar tools.
2. The model worked the time out, as 17:00Z for "9 am PT": no text has that hour, and one has the hour that it is here or in a zone that a text names. The offset stays, since the time is wrong without it.
3. Else the small chat model copies the place of the event out of the texts, or says that there is none. The words must stand in a text. When they are not the city of the zone, the model of the chat is asked whether clocks there show that time, so Kyoto stands for Tokyo and Hamburg does not for London. Unsure counts as no.
4. When no answer comes, the city of the zone must stand in a text.

The question in two steps was measured on 57 sentences. The decision model and a model of 9B asked in one step said yes to a dentist without any place; copying the place, the same small model was wrong once in 35 plain sentences.

Nothing in the prompt gives a region as a zone: the tail of the message says the zone and the offset of the phone, and the country only for places and postcodes. iPhone has offsets only. The shared cases are in `event-zones.json`.

## One lookup for a day

`calendar_read` is one lookup behind one tool. It reads the calendar first. When the calendar has nothing for the days asked about, including when it was partly or wholly not read, it reads the dated entries of the folders for those days (journeys, stays, appointments and deliveries), filtered by the time range and by the words like calendar events. When the words match none of the day's entries, at most 10 of the day's entries are listed and mail is still searched, so both are shown. Unconfirmed entries are listed as not confirmed yet, never left out. Then it searches mail only when words were given, `email_search` is on, allowed without asking, and offered in this run's tool set. Mail is searched by those words over the 60 days up to the earlier of the asked day and today, never by the asked day alone; with no words, mail is not searched and the result says so. Temporary chats search neither folders nor mail.

When `from` and `to` are times of at most 16 hours apart, without words, the result begins with the answer, worked out by code (`AskedTime`), and the list of the whole day follows. A model that had to work it out from the list said that a free hour is taken, because of the event after it. The cases are in `asked-time.json`.

| What is known | First line of the result |
|---|---|
| Nothing is on at that time | "15:00 to 16:00 on Tue 15 Dec 2026 is free. Next: 16:00 to 16:30 Choir." |
| Something is on | "13:00 to 14:00 on Tue 15 Dec 2026 is taken: 12:30 to 14:00 Lunch." and what comes next |
| Nothing is on, and the phone's calendars are not permitted or the calendar of a mail account waits for a yes | The same "is free". Below the answer the app itself adds one line, once in a chat, such as "Caboose cannot see the calendar of a mail account, so it left that out." (`AskedTime.unseen`). The model is told nothing of it: asked to say it, the model of the automatic choice mostly left it out |
| Only an event that lasts all day is on, and it is not marked as free | "Nothing with a time is on from 15:00 to 16:00 on Tue 15 Dec 2026, but it is not known to be free: this is on all day, Trip to Kornmark." Without these words the answer was a plain "Yes, free" on a business trip |
| Nothing was found, but a calendar that is on was not read in full, or the list was cut | "Nothing was found for ..., but it is not known to be free:" and why. The same when no calendar was read at all |
| An entry before it has no end | The same, with the entry: nobody wrote when it ends |

A calendar that the person switched off for Caboose is their choice. It does not count, and the line does not speak of it. An event that is marked as free, one that was declined and the app's own reminders take no time. An all-day entry of a folder, such as a hotel, is named beside the answer and does not make the time taken. A time of a ticket in another time zone counts at the hour that it is on the phone.

The source that finds something names itself, a folder match gives its result, and when all three are read and empty the result is one line that says so. A calendar that failed or timed out, or every calendar in use that was missed, is not read, mail that was not searched is not searched, and neither is called empty. When one of several mailboxes was searched and another failed, the result names which was searched. A past asked day says the 60 days before it rather than the last 60 days, and a switched-off calendar is named once. Words that matched nothing keep the hint to try other words or leave them out. The tool text and schema stay fixed, with nothing per turn in the system prompt or the tool block. On Android `calendar_read` stays in a chat that carried it and is not gained mid-chat when a folder gains a dated entry. A health folder is read as any folder, as the lock is for the eye. The card in the chat keeps to the lock: with it on, a row from a health folder is saved as `An appointment`. The rules and the words are the same on both phones, with the shared cases in `lookup.json`.

The same day is also read through `Moments.between(from, to)`, a pure function over rows from folders, calendar, letters and orders on both phones, and the app's own reminders on Android, described in [One lookup for any day](../design/time.md). iPhone has no reminders source; the person's own reminders stay on Android while notices the app made for a letter stay out. The lookup keeps local dates, optional times and zones, merges the same train from the calendar and a ticket when the facts agree and the sources differ, marks doubtful entries not checked, keeps entries marked New and days that stand nowhere in their source in main's text as not confirmed yet but out of the new block, and names an unreadable source rather than calling it empty. A letter that is only in a chat on a locked health folder gives `An appointment` at its time, with no name, place or sender, and keeps its not checked mark. One that was kept in the folder is told as the folder is. In `calendar_read` the block is built first; when it has something, the text is built with that knowledge, not cut or searched afterwards. The block lists the moments that text does not already show, once by folder and entry id, up to 60, ending with the data line; it is headed `Also on these days, from folders, letters and orders:` on iPhone and `Also on these days, from folders, letters, orders and reminders:` on Android. Folders are built once per call and shared by folder, letter and order rows; on iPhone the stores are read and decoded off the main actor. Temporary chats give the old text and nothing more. Next stays on its own trip card until the Timetable part. The tool descriptions stay unchanged, and the shared cases of groups F and G are in `time.json`.

## The result is the event

The answer shows the event itself and no line that says "Added 1 event". `EventResult` holds the rules, with the cases of `event-result.json` for both phones. `EventDesk` on Android and `EventCardDesk` on iPhone read, save and take back.

| Case | What stands in the chat |
|---|---|
| Several calls in one answer | One card. What was added and taken out again by the same answer is not on it |
| The next answer changes the event that was just added | The same card, under the newer answer |
| Several events | One card with a row for each. What is the same for all stands once on top |
| A look in the calendar, the mails or the contacts for something that the answer then did | In the steps, behind **Show them**. The list stands under the answer only when it is the answer |

The card reads the calendar each time it comes to the screen, so it says how the event stands and not how it was written:

| The calendar says | The card |
|---|---|
| It is there | "In your calendar", and each part can be changed |
| It is another one now | As it is now, with "Changed in your calendar since. It was 16:15." |
| It is gone | "Not in your calendar any more", with **Add it again** |
| It cannot be read, or not without permission | "This is how it was added. It may be different by now.", with **Allow calendar** where that helps |
| Somebody else invites to it | Nothing can be changed, and it says who invited |
| Other people are invited | A change waits for **Save and tell 2**, since the calendar may write to them |

A tap saves at once. The last line then says what it was before, and **Undo** takes back the last tap, then the one before, and in the end all that the answer did. It stands there on the day of the change. Later **Take it out** is behind the line with the reminder. Before each save the event is read once more: when somebody changed it meanwhile, nothing is saved and the card shows it. What a tap changed goes to the model at the end of the next message, once, with the name that `calendar_change` takes.

## Undo

For a calendar through a mail account, the event's address and ETag are kept, so Undo deletes only the object this call added, and only while nobody changed it. They are kept with the message of the chat, so Undo is there after a restart too (`Written` on Android, `Step.adds` on iPhone). A server that gives no ETag after the write is asked for it, and once more at the Undo: without a tag the event goes only while its UID, title and start are as they were written and it has no guests and no repeat. When that gives none either, a change is not taken back, and an event that was taken out is only written where none stands by now. An event on the phone that has other people or repeats by now is no longer what Caboose added, and it stays. Each id of a phone calendar is also deleted only while title, time, place and note are as they were written, on the iPhone by the call of the step. Each event is looked at by itself: the others of the card go, and the note names those that stay. The event's own address takes no conditions, so the delete goes to the list of events with the id as one of them. The row of the chat that held **Undo** then becomes a note, shown below the answer that added the events and kept there. The step of the answer says "Taken out of your calendar again" from then on instead of "Added", or "Not all taken back" when some stay (on iPhone with their names), also after a restart. On Android the step and the note are written in one go, so that a restart between them leaves neither without the other. When an Undo goes through only in part because one event of a mail account could not be reached, the card and Live say on both phones which are taken back and which are not ("Taken back: Lesson 1. Not taken back: Lesson 2 and Lesson 3. The calendar of your mail account cannot be reached. Try Undo again when you are online."), the kept turn reads "The user took it back, but only in part." with the same words (on Android the step of the answer says "Not all taken back" too, in one write with the note), and the card keeps **Undo** for the rest. When nothing went because the calendar cannot be reached, from the start or at a second try, the card says "Nothing was taken back." and why, and never that something was changed since; the step and the kept turn stay as they were. For a change through a mail account the iPhone tells the two apart: only the answer of the server that the event is not as it was read (412) means that somebody changed it since, and the card then says "Not all of it was taken back, because it was changed since."; any other failure of the write counts as not reached. Both phones read the same cases for these words (`undoInPart` in `event-result.json`, for one, two and three events). A change that was made again since is named in the same way on the iPhone ("The rest was changed since, or could not be reached."), and on Android it is counted ("1 of 2 are as before") with those that stay. Both count the events that were taken out before the one that failed. In Live the words of the undo stand in the place of the answer until somebody says something new, and the card no longer says that the event was added. It does not say that an event is there which somebody deleted in the calendar meanwhile either. The words of the answer in the chat stay as they were said. The kept turn is changed too: the result of that `calendar_add` call, found by the call id that each written event carries, now says "Added, but the user took it out of the calendar again." When only some could be taken out, it names the others, which may be changed or deleted since. Only a stored result changes, so the system prompt and the tool block stay as they were.

### Several cards about one event

One chat can add an event, move it and take it out, each with a card of its own. Any order of their **Undo** ends with the calendar as it was. `UndoChain` on Android and `EventChain` on iPhone read all cards of the chat at each tap, so this holds after a restart too.

| Case | What a tap does |
|---|---|
| A later card did something to the same event | It is taken back too, the last first. That card says "Your calendar is as it was before." and has no **Undo** any more |
| The later card also did something to another event | It keeps **Undo** for that one, and its lines and count say only what still holds |
| The event was added and is taken out by now | Nothing is written, and it does not come back. Both cards are done |
| An earlier card still stands | The words say what came back, not that the calendar is as it was: "The event is back in your calendar." or "This change is taken back." |
| The person changed the event by hand, after the last card or between two | The event stays as the person left it, and the note names it. For one that Caboose added it says "Ask here to take out what is left." |
| An earlier card left the event alone | "This change is taken back.", not that all is as it was |
| Another chat did something to the event | It counts as a change since, so the event stays. Undo in that chat still works |
| All days of a series on the phone were changed, and one was changed alone or taken out since | The series stays, and the card says that it was changed since. Its old time or place would leave that day twice, or with the new place. This holds also after the day was taken back, since the calendar keeps it apart |
| A series on the phone was taken out after a day was changed alone | "The series is back, without the days that were changed alone." The card about that day has no way back then |

A change by hand is seen by the ETag before and after each write for an account. On the phone the title, time, place, note and end are compared with what the card wrote. A server without ETags shows less: there it is the title and the start. On the phone every change of a series on iPhone, and a change of one day of a series on Android, stands for itself, since iOS gives all days one name and Android gives a changed day a new number. So a change of all days keeps which days stood for themselves (Android) or how many belonged to the series (iPhone), and Undo looks again.

### Cards from before 0.21.0

Up to 0.20.0, `calendar_add` could also change an event of an account, and its card then said "Added 1 event" as for a new one. How the event was before is kept nowhere, so such a change cannot be put back, and a delete would take the person's own event.

| The old card | Proof that Caboose added it | Undo |
|---|---|---|
| Event on the phone | Old versions only added there | Takes it out |
| Event through an account, its `uid` ends in `@caboose`, its call is still in the chat, and no call of the chat named that `uid` | Each version made the `uid` of a new event that way | Takes it out. Without a stored ETag the event is looked at first |
| Any other event through an account | None | Not offered. On a card with several events, the others are taken out and this one stays |
| An event through an account, on iPhone | None. The way back was held in memory only, until the app closed | Not offered |

Where a tap still comes, nothing is deleted, and one line says that the event was changed before 0.21.0 and has to be changed back in the calendar. A card of this version says itself that it added the event (`Written.added`). `CalendarAdd.undoes` decides it, and the cases are the rows of a real 0.20.0 in `calendar-cards-0200.json`.

## On iPhone

On iPhone, `CalendarRead.ask()` first shows the app's plain reason through `CalendarConsent`, then asks iOS. A no on our line keeps iOS's question for a later yes. `Agent/EventPlan.swift` makes the card and `Agent/Phone.swift` writes. The calendar of iOS answers from a service of its own, which can stall, and a call into it cannot be stopped. So every read and write leaves from the calendar's own queue, one after the other, and the app waits a bounded time.

| Wait | Bound | Then |
|---|---|---|
| The look before the card | 10 s for each event. After a look that gives nothing, the others are not tried | The card says "Clashes are not shown" |
| Adding events, a reminder, setting an alarm or a timer | 20 s | "I could not confirm it was saved." It is told neither as added nor as failed |
| Whether a receipt offers **Undo** | 10 s, asked once for each receipt by `TakeBacks` and never while it is drawn. Until the answer there is no **Undo** | The receipt stays without **Undo**, and VoiceOver says that the calendar did not answer in time |
| **Undo** | 20 s | "Not taken back. Delete it in the Calendar app." The same when none of them is as it was added |

A write that was not confirmed may still land. `Unsure` (in `Core/Patience.swift`) keeps it, by title and time, until a new try has looked at it:

| The earlier write | The new try |
|---|---|
| Still under way | Waits for it within the same bound, else "I could not confirm it was saved" again. Nothing is written |
| Landed, and is still there | Writes nothing for it and says that an earlier try added it after all |
| Failed, or is gone again | Writes it |

It is looked up by its identifier. Access that can only add cannot look, and then what iOS answered is trusted. A timer is known by its length and label, since its end moves with each try.
