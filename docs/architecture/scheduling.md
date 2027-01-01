---
type: Architecture
title: Scheduling
description: How timed runs are computed and fired, and how approvals reach a background run.
status: stable
tags: [scheduling, workmanager, alarms]
---

# Scheduling

Pure rules live in `surfaces/Schedule.kt` and `actions/ActionRules.kt`, and are unit tested against shared vectors (`android/app/src/test/resources/actions.json` for **Your turn**). The Android glue is `work/Work.kt`, `surfaces/Receivers.kt`, `actions/ActionsStore.kt` and `actions/MorningAlarm.kt`.

## Your turn and morning notices

**Your turn** keeps no copy or Room table of its own:

- `ActionRules` (`actions/ActionRules.kt` on Android, `ios/Caboose/Actions/ActionRules.swift` on iPhone) classifies active pointers into `Waiting for you`, `Overdue`, `Today`, `Tomorrow`, `Later` and `No day`, sorts within each group and counts only `OK + Overdue + Today`.
- `ActionsStore` (`Android`) and `ActionsDesk` (`iPhone`) aggregate live pointers from open gates (`Gates.openFlow` / `ChatModel.approval`), runs that stopped or asked something (`status = open` or `asks` / `RunEnd.open`, with `asks` for a question), folders (`next`, `asks`, `silence`), letter steps (`LetterBook`), bills (`BillStore`) and reminders (`PlainReminder`, `Mail` reminders). **Done** and **Later** mutate the original store (`LaterStore` stores only opaque IDs and when each comes back, for what has no folder that remembers it: letters, bills, orders and gifts).
- `MorningNotice.plan` makes the [one notice of the morning](../usage/timetable.md#the-notice-of-the-morning) from `MorningCandidate`s, and `MorningWords` gives each thing its words. Both are the same on both phones, held by `morningNotices`, `morningWords` and `morningLater` in `actions.json`.

| Part | Rule |
|---|---|
| `rings` | True for what costs something when it waits. The rest is only counted in "4 more can wait", or stands under the title when it is late, today or tomorrow. A wait for an answer and a late order never ring, also not when **Later** brings them back |
| Title | The most urgent thing that rings: late, today, tomorrow, the rest. Things with the same words and place share a line with their number |
| `own` | A thing of a folder. When it is the only one, the folder says it in its own notice, with the line of what can wait |
| Locked screen | "Reminder" and "Unlock to read it": the public version on Android, the placeholder of hidden previews on the iPhone |
| **Later** | `MorningNotice.later`: 18:00 of the same day for what ends today, else 09:00 tomorrow. A folder keeps it in `FolderTold.moved`, the evening under `<about>:evening`, which an earlier version passes over. All else is in `LaterStore` |

A bill is named by `MorningWords.bill` in every notice. The words of the reminder of a bill card stay without a name in the database, because reminders are also in a backup without a password; `BillTold.words` puts in the name when it is shown. After a restore the card names it again; without its chat the notice says "A bill is due on 5 January."

An Android restart or an update of the app takes every notice away. `MorningAlarm.restore` puts the one of today back without a sound, with what is still to do, unless the person wiped it away. A phone that was off at 9:00 or 18:00 says it once it is on.

| | Android | iPhone |
|---|---|---|
| When | `MorningAlarm.gatherForFolders`, with every mail check and at the folder alarm, which is armed for the next 09:00 while anything could ring and for 18:00 after **Later** | `MorningBell.gather` plans each day ahead with its own words, for as long as `PlannedNotices` has room. Something done plans again without it |
| Once | `MorningNotice.speaks`: once a day at most, never in the quiet hours, and only when a thing in it was not said yet or its `again` day has come. `MorningAlarm` keeps the day and the ids, no words | Each thing has fixed mornings. A gift, and a parcel that needs the person, rings once: `ShopDesk.rowFirst` keeps the morning it was given, and one that is found late gets the next |
| What can wait | Counted when it rings | An answer or an order counts only when it is overdue now, because it can still come. When the others owe nothing, see [Folders](folders.md), nothing waits for them on either phone |

On Android the gathered notice marks a folder's rows said only when it names all of the folder's notice keys; a step's change that says the same goes with its turn, while one with words of its own such as a fee stays for `FolderWatch` and comes on its own. On iPhone `Planned.stands` holds the names of the notices that the gathered one takes the place of, so what it said counts as said. [Standing watch](watching.md) `ACTION` alerts share these deduplication keys: an immediate alert (for example at `08:12`) records its key as `said` in `MorningAlarm` (Android) or `Planned.stands` (iPhone), so a later watch digest (for example at `08:20`) includes only unsaid `FYI` updates and the `09:00` `MorningNotice` skips it. On iPhone, watch digest and `dueDay` reminder slots share the 64-notice `PlannedNotices` ceiling. Until the gift calendar has been read in this run, planned `shoprow:shop:gift:` notices stay as they are. An update brings no pile: what was said before keeps its keys, and there is one notice a day.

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

## Result notice

Code: `work/Work.kt` (`Notif`), `work/RunReply.kt`, `surfaces/NoticeText.kt`. The text of a run is markdown of the model. `NoticeText` reads it with the parser of the chat (`ui/MarkdownText.kt`) and gives styled text: bold and italic spans, a heading as a bold line, a bullet as "•", a link as its words, code as plain text. The closed line is the first sentence of the first paragraph or item. Nothing is cut inside a word: the open text ends at the last space before 1200 characters, with "…". Reminders, folder notices, mail notices and research results use the same helper.

| Button | When | What it does |
|---|---|---|
| Reply | A chat model is set up | A `RemoteInput` on a `PendingIntent` to `RunReplyActivity`, which is not exported, so no other app can start it. It writes the chat `auto-<id>-<time>` with the question and the result when there is none, puts the words in its send queue and opens it. The chat sends them, so approvals are those of a chat |
| Snooze 1h | Always | See below |

There is no Open button, because a tap opens the chat or the Timetable. Results fold under one row (`Shade`), whose lines name each run, newest first. On a locked phone the row is as private as the most private of them.

On iPhone, `NoticeText.swift` takes the marks away, because iOS draws a notice in one style. **Reply** is a `UNTextInputNotificationAction` in the category of a result, with `.foreground`. `Timetable.reply` opens the chat of the run, or makes one that holds the result, and submits the words there.

## Snooze

Snooze 1h enqueues one extra worker an hour out under its own name. It carries the "now" flag, so finishing it does not move the regular schedule.

## Waiting for the gateway

With the app closed, Android blocks its network until the system's own job for the work starts. WorkManager runs the worker inside the app before that; on a Sony phone the gap was 19 seconds. Every connection until then is refused at once although the phone is online. `Reach` makes the worker try for a connection every two seconds, up to 60 times, before it runs anything. It counts tries and not time, because Android can freeze a closed app. A run started by an exact alarm is expedited, so its job and its network start at once. If there is still none, the work goes back to WorkManager and is tried again after 1, 2, 3 minutes and so on, up to seven more times. Only then does the run report that it failed. Run now does not wait for another try: someone is watching, so it says so at once.

## A run that Android stops

Android does not let the job of a run go on for as long as it likes. One started by an exact alarm is expedited: the system promises it 3 minutes and allows 10 at most. An ordinary one, such as the next start, gets 10 minutes and up to 30. In a trial on Android 15 with the screen off they were stopped after 10 and after 24 minutes. Then, or when the process was killed, WorkManager starts the work again under the same id. The run goes on in the same chat and does nothing twice. Code: `work/Work.kt` (`AutomationWorker`, `RunSteps`), `agent/StepBook.kt`, `data/WorkSteps.kt`.

| What | How |
|---|---|
| Table | `work_steps` with the work, the step, its state, how often it was begun, when it is due again and a short result. The work is `run:` and the id of WorkManager, a step is the round and the number of the call. The row with an empty step is the run itself, and holds its chat |
| Before a step | What the model said, with its calls, goes into the turn log of the message, then the row is written. After it the result and `done` are written in one transaction |
| The next start | Takes the rounds from the turn log and sends the same bytes again, so the model is asked only for what it has not said yet. A last answer that was not in the chat yet is taken as it is |
| A cut step that only reads | Is done again without a word |
| A cut step that looks first | A reminder, an event and a job at the computer are found by their words and time or by their number, and not made again |
| Any other cut step that changes something | Is not done again by itself, also not when the model asks for the same. The step says "This may have been done already." with **Do it again**, and the run waits in **Your turn** as `unsure`. Its chat says "Needs a look" in Chats until it is opened, also when a later run went well |
| A yes that was given | Counts for this very call only. A tool that was set to always, or Auto mode, is looked at again at the next start. Without a yes the step is `unsure` |
| A run that something takes the place of | Run now, the next day's alarm, an edit or a pause end the work without telling it. `RunSteps.sweep` writes into its chat how far it came and records it, `unsure` with a notice when a step is. Planning all alarms anew leaves a run alone that waits for its next start |
| Stop in a chat, or the app closed in an answer | The turn log says from the moment a call begins that nobody knows. The step is `unsure` in the same cases, by the table `ends` in `cut-step.json`. After Stop a new reminder or event is too, because nothing goes on that would find it |
| After three starts | The run is given up. The notice and the chat say so, and what it did until then is in the chat |
| When the rows go | With the end of the run, and after 7 days at the latest unless WorkManager still has the run. Not in a backup |

A server that is away or busy, or a lost network, in the middle of a run is a stop like any other: the run waits for the network and goes on from its steps, inside the same three starts. Only what will not change, such as a refused key or a model that is gone, ends it at once, with what it did in the chat. Run now does this once it has done something; before that it answers at once. A try that ends because the server cannot be reached before the run begins is not a start.

## Plain reminders

Code: `remind/Reminders.kt`. A reminder is a row with words and a time, and an alarm of its own. No worker, no model and no network is part of it.

| Step | How |
|---|---|
| Set | `reminder_add` with a title and a local time. It asks first like the other phone actions. A time that is over, or a date without a time, is an error. The row always goes to `caboose.db`, also from a temporary chat |
| Alarm | `setExactAndAllowWhileIdle` with the Alarms and reminders permission, else `setAndAllowWhileIdle`. Both ring in Doze |
| Ring | The alarm goes to `ActionReceiver`. `claim` marks the row only once and only after its time, so the alarm and a start of the app cannot both ring |
| Done, Later | Deletes the row with its alarm and notice, or moves it to an hour from now. The notice of a bill has **I paid it** in place of **Done**, which marks the bill as paid |
| Plan again | `restore` runs after a restart, an update of the app, a change of the exact alarm permission, and at each start of the app, since a forced stop takes the alarms away |

After a restart the app cannot read its data until the first unlock, so a reminder waits for that. The notice is private, with a public version that has none of the words, on a channel of its own.

The [two notices](folders.md#reminders) of what is booked have one alarm of their own in the same way, planned anew from the folders each time.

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

On Android a new run asks for notification permission when it is saved, inside the run sheet, with one plain reason; opening **Describe a new run** asks nothing. The Timetable shows **Allow exact times** only once a run exists.

Android gives an app its position only while it is on the screen or runs a foreground service of the type location that was started from there. A run is neither, so the agent and `RunTools.available` leave out the tools in `PlaceTools.needScreen`. `maps_open` needs no position and stays, as a tap to finish. See [Location](../design/location.md).

## Live notification

`LiveService` shows "On air" with a chronometer. Mute and End are service intents that go through `LiveBus` to the Live view model, and the view model's mute state comes back to rebuild the notification.

## On iPhone

`ios/Caboose/Timetable` holds all of it. The rules for the next run, the draft, the tools of a run and the history are those above, and `TimetableRuleTests` has the cases of the Android tests.

### What iOS gives

| Way | What Apple says |
|---|---|
| `BGAppRefreshTask` | [The system decides the best time](https://developer.apple.com/documentation/backgroundtasks/choosing-background-strategies-for-your-app), and the app gets up to 30 seconds |
| `BGProcessingTask` | [Minutes](https://developer.apple.com/documentation/backgroundtasks/bgprocessingtask), only while the device is idle, and ended when the person starts using it |
| `earliestBeginDate` | [Not before this date, and no promise that it begins then](https://developer.apple.com/documentation/backgroundtasks/bgtaskrequest/earliestbegindate) |
| `BGContinuedProcessingTask` | [Only from the open app, for something that a person started](https://developer.apple.com/documentation/backgroundtasks/performing-long-running-tasks-on-ios-and-ipados) |
| A local notification | [Comes at its time](https://developer.apple.com/documentation/usernotifications/scheduling-a-notification-locally-from-your-app) whether the app runs or not, and runs no code of the app |
| Shortcuts | An automation that the person makes starts an App Intent at a time of day. No app can make one |

The same background task looks after open [folders](folders.md#on-iphone), price watches, and [standing watches](watching.md#background-scheduling-and-notice-deduplication). For standing watches, each wake processes a round-robin batch of 3 to 5 oldest-due watches (persisted via `last_attempted_at` per watch) so checks stay within the 30-second budget; the rest run on the next wake or when the app opens. So the notification keeps the time, and the run follows with the first of five starts: the tap, a background task, opening the app, a timer while the app is open, or the intent `RunFromTimetable`.

### One run for each time

`Automation.due` is the next time that has not been run. `Timetable.start` takes it, moves it on and writes the run as running, all before anything waits, so a tap and a background task at the same moment are one run. The second start gets the chat of the first. A start that nobody asked for looks for the server first and leaves the time where it is when there is none.

When more times have passed, `catchUp` keeps the newest as due and writes the others as one row with a count. The due time is worked out again at each start while it lies ahead, because the time zone may be another one.

### Notices

A notice has the name of its entry and its time, and the result is posted under the same name. [iOS alerts again for a notice that replaces another](https://developer.apple.com/documentation/usernotifications/unusernotificationcenter/add(_:withcompletionhandler:)), so a result whose notice is still unread is [passive](https://developer.apple.com/documentation/usernotifications/unnotificationinterruptionlevel/passive): it stands in its place without a sound and without lighting the screen. The nearest 60 times of all runs are offered, and `PlannedNotices` plans the nearest 64 notices of runs, bills, letters, folders, standing watch digests and `dueDay` reminders together, because iOS keeps no more than that. One that Shortcuts started the last time gets its notice a minute after the time, so it only comes when Shortcuts did not.

All notices of the timetable share one `threadIdentifier` (`RunBell.stack`), so results of several schedules stand in one stack, as they fold under one row on Android. Each carries its schedule's name as `summaryArgument`, and the categories give `categorySummaryFormat` "%u more from %@", so the summary line names the schedules. The hidden-preview placeholder stays, and **Reply** stays on the result category.

Nothing runs in Caboose at the moment of a notice. When somebody ignores them for days and iOS never starts the app, the notices of those days stand in one group until it does.

### A run that cannot end alone

The chat of a run carries `ChatModel.Run`: its title, its tools, and what to do about an approval. With nobody there the turn ends at once, like one whose time is up, and the run is `open`. What its tools did is kept with the question, as after every stopped answer, so opening the chat sends "Go on from where you stopped." and repeats nothing.

### A run that iOS stops

iOS ends a run when the half minute of the background is over, or ends the whole app. The run then gets its next try by itself, with the meaning, the words and the limit of [Android](#a-run-that-android-stops). `cut-step.json` holds the words and the table of tools for the tests of both phones. Code: `Agent/CutStep.swift`, `Store.keepHalves` and `keepRuns`, `Timetable.wake`.

| What | How |
|---|---|
| Written | `Chat.halfTurn`, before each step and after it: the steps, the rounds with their results, and which step began the newest round. It becomes the answer and the kept turn of its question at the next start |
| The next try | `AutomationRun.goesOn` is the time from which it may go on. `Timetable.wake` does it when the app opens, when the server is back, when iOS starts the app, or at that time in the open app. It sends "Go on from where you stopped." in the same chat |
| A cut step that only reads, or looks first | Is made again when the model asks for it. A reminder with the same words and time is found in Reminders |
| Any other cut step that changes something | Is `unsure`: "This may have been done already." with **Do it again**. The turn that goes on gets the same answer for the same call and nothing runs. An event counts here too, because iOS may let Caboose add to the calendar without letting it look |
| The run at its end | Is `unsure` when a step is. The notice says "needs a look", it stands in Your turn, and its chat says "Needs a look" until it is opened |
| After three tries | One that iOS stopped waits for the person, because nothing ends it in the open app. One whose server stayed away ends as "did not finish" |
| A server that is away or busy | Is a stop like any other, with a minute before the next try and a minute more after each. A refused key or a model that is gone ends the run at once |

**Do it again** makes that one call without a model. It asks as any other call, and the step and what the model reads of it later say what came of it.

A run may begin while the iPhone is locked. The keys in the Keychain can therefore be read from the first unlock after a restart, on this device only.

### How late it runs

iOS does not say when it will start the app, so the iPhone keeps a record of it. It shows how much a run on time from somewhere else would be worth. Code: `Timetable/RunTimes.swift`, `UI/RunTimesPage.swift`.

| Kind | Planned time | Written by |
|---|---|---|
| Timetable run | The time of the run (`slot`) | `Timetable.start`, `ended`, and `catchUp` for a time that never ran |
| Look for new mail | 15 minutes after the last look of the folders | `FolderDesk.once`, when it looks |
| Price watch | The `earliestBeginDate` of the daily check | `ShopCheck.scheduleNext`, `ShopDesk.checkAllWatches` and `checkWatchesIfStale` |
| Standing watch (`watching`) | Next due check of each watch batch | Standing watch scheduler and open refresh; see [Standing watch](watching.md#background-scheduling-and-notice-deduplication) |

Each planned time is one row: the kind, the planned time, when it began (none when it was missed), what began it (`background`, `app`, `notice`, `shortcut`) and how it ended (`done`, `cut` by iOS, `failed`, `waiting` for an OK). There are no names, no text and no ids but a counter. It is a file, `run-times.json`, beside the store, left out of iCloud and of Caboose's own backups, kept for 30 days and at most 4,000 rows, and never sent. A wish for a mail look or a price check that passes more than 15 minutes without a start, and is then asked again, is a miss.

**Background runs** under Settings, More settings, About sums it up per kind: on time, late, only when opened, missed, how late (median and worst), cut short by iOS and failed. On time is a start at most 15 minutes after the planned time: the folders look every 15 minutes, and iOS does not start an app for a refresh more often than that, so a closer bar would count the platform's own spacing as late. Late began later in the background or by Shortcuts; only when opened began later because the app was opened or its notice tapped. The row is in debug builds and in builds from TestFlight (`AppTransaction` in the sandbox), not in the App Store. To read it, a tester leaves the build installed with a few runs set up for some days, then opens the page; a screenshot of it is the whole report. The rules are in `android/app/src/test/resources/run-times.json`, which `RunTimesTests` reads. Android keeps no such record yet: there a run starts by an exact alarm when the phone allows them, see [Firing](#firing), and the shared vectors are ready for it.

`TimetableTests` covers the starts, the notices and the ends with a stand-in for iOS. `ActionsTests` tests `ActionRules`, `MorningNotice`, `MorningBell`, `TurnBadge` and pointer mutations against `actions.json`. The simulator starts no background task, so when iOS does it is only seen on a real iPhone.
