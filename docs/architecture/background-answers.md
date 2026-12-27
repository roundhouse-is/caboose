---
type: Architecture
title: Answers without a screen
description: How an answer goes on after the user left, which Android service keeps it alive, what is posted, and how Live joins an open chat.
status: stable
tags: [chat, live, notifications, android]
---

# Answers without a screen

An answer belongs to its chat, not to a screen. Behaviour for the user is in [Leaving while an answer is written](../usage/chat.md#leaving-while-an-answer-is-written).

## Parts

| Part | Role |
|---|---|
| `turns/Turns.kt` | `Turn` is the answer of one chat: its job, what the screen draws of it, how it ended. `TurnBook` runs them in the scope of the process, finds a running one by chat, and knows which chat is on the screen. |
| `turns/Away.kt` | Starts the service when the app leaves the screen with an answer on its way. Posts and takes back the notices. Passes on questions. |
| `turns/AnswerService.kt` | The foreground service. It holds no work: it watches `TurnBook.running` and ends itself. |
| `turns/Journal.kt` | Writes the text and steps of an answer, and [what its tools said](context-engine.md#what-tools-said-stays-in-the-chat), to `no_backup/answers` about once a second, so that a killed process loses a second and not the answer. Words that turn out to be [thinking](context-engine.md#thinking-that-comes-as-text) leave the file at once. |
| `turns/NoticeOffer.kt` | The one question whether Caboose may post notifications. |

`ChatVm` holds the `Turn` of the open chat and draws `Turn.live`. A turn captures its database, agent and `Turn` when it starts, so opening another chat swaps the `Turn` and cancels nothing. Only Stop, deleting the chat and closing a temporary chat cancel one.

## What Android does without the service

Measured on an Android 15 emulator, with a test server that writes one word a second and is reached over the network.

| The user | Without the service | With it |
|---|---|---|
| Goes home, or turns the screen off | The connection is cut 5 to 8 seconds later. The process lives on, but Android closes the network of an app that is not in use | The answer is finished |
| Leaves while a [home computer](own-computer.md) loads the model | Cut as above | Finished |
| Leaves while the model is silent | The request hangs, and the chat says "Thinking" for long after | Finished |
| Has battery saver on | Cut as above | Finished |
| Leaves the phone until it dozes | Cut as above | Finished. Android lets a foreground service use the network in doze |
| Swipes the app away | Cut as above | Finished |
| The process is killed | The answer is gone without a word | The text so far is kept, "Answer cut off" is posted within seconds |
| Uses up the time Android allows | Does not apply | The text so far is kept with a card, "Answer cut off" is posted |

## Answers asked for after a first one

An answer that [Ask another model](queue-and-ladder.md#ask-another-model) asked for is a turn like any other: it runs in `TurnBook`, writes to the `live` of its own `Turn` and to the journal, and posts the same notices.

| Concern | Handling |
|---|---|
| Whose answer it is | The tag with the model and the server is in the journal too, so a part that was saved by any way of ending, also a killed process, is stored under its model and not as a first answer. |
| The card | Its `mediaPath` is `cut:` or `none:` and the tag. `Fault.asked` reads it. Try again asks that model on that server, and `AskAnother.stale` names the rows that go. It is hidden when the server is no longer in Settings. Go on is never offered. |
| The service said why | One card, of the kind a first answer gets, with the server that was asked, and Try again for the same model. Between `none:` or `cut:` and the tag stands `service:`, the reason and the server. It is written whether the chat is on the screen or not. |
| Nothing came | A line at the foot of the chat if the chat is on the screen, else a card in the chat. No notice is posted, as for a first answer that never began. |

What an answer cost so far is in the journal as well, so it is stored once, with the words that were kept and in their chat.

## The service

Type `dataSync`: the request is sent by the user, the server works on it, and the app receives the result. What Google Play asks for it is in [Google Play policy by feature](../reference/play-policy.md).

| Choice | Reason |
|---|---|
| Not `shortService` | It ends after about 3 minutes. A home server may need that long to load a model, and a question may wait for longer. |
| Not a user-initiated data transfer job | Android 14 and later only, and the running request would have to move into the job. |
| Not `specialUse` | Play reviews it case by case and points to the type that fits. |
| Started at `ON_STOP` of the app, not with the answer | Nothing is shown to somebody who stays. Android allows the start because the app was on the screen a moment ago. If it refuses, the answer goes on for as long as Android lets it. |
| Ends itself when the list of answers is empty or the app is back | Nobody else stops it, so a start can never be followed by a stop before the notice is up, which Android answers with a crash. |
| Sticky | A process that was killed is started again. The service then has no intent, reads the journal, posts "Answer cut off" and ends. After a restart of the phone or an update of the app `BootReceiver` does the same, unless the app is already on the screen. |

| Limit | Handling |
|---|---|
| Six hours in 24 for an app that targets Android 15, counted anew each time the app is on the screen | `onTimeout` cancels the answers with `SystemStop`. The card says that Android stopped Caboose. |
| Processor sleep with the screen off | A partial wake lock while at least one answer is not waiting for a person. It is let go with the last answer and ends by itself after an hour. |
| The notice is delayed by about 10 seconds on Android 12 and later | Wanted: a short answer shows none. Android 10 and 11 show it at once. |

## Notices

A chat counts as out of sight one second after it left the screen, so turning or folding the phone posts nothing. `Turn.end` is `Ready`, `Cut` or null. Null means that there is nothing to tell: the answer failed before it began, waits in the queue, or was stopped by the user.

| Notice | Held back from the lock screen | Taken back |
|---|---|---|
| Answer ready, Answer cut off | The name of the chat, since it is the start of the first message | When the chat is on the screen |
| Writing your answer, with "1 of 3 parts done" while [a job in parts](research-and-subagents.md#the-list) runs | Nothing to hold back, it has no name, and the parts are not named | With the service |
| A question | As for [timed runs](scheduling.md) | When it is answered, or when its card is on the screen |

### Folded rows

Android folds several notices of one app into one row, where the buttons are gone and a tap only opens the app. Since Android 16 it also does that to groups without a summary. So `Shade` posts every notice with a row of our own over it (`Pile`), except the ongoing ones of a service.

| Pile | Holds | A tap on the folded row |
|---|---|---|
| `Mail` | Mail that matched a rule, reminders, faults | The mail when all are about one. Else the page of the mailbox, or Tools with several mailboxes |
| `Replies` | Drafts and questions of [message replies](messages.md) | The log of Reply help, where waiting drafts can be sent |
| `Timetable` | Results of timed runs | The chat when all have the same one, else the Timetable |
| `alone` | An answer, a question, research, a missed call, anything else | Never folded with others. Android shows the notice itself |

A tap on a row takes the notices away only when it opened what they are about. `Shade.cancel` takes the row back with the last notice, because Android leaves it. A row ends with the longest of its notices.

A question is `Approvals.ask` with a wait of one hour. Without permission to post, the card waits in the chat. An answer that used [screen control](screen-lane.md) posts no "Answer ready", because screen control reports by itself.

## Live in an open chat

`ChatVm.talkHere` gives `LiveVm` a `TalkIn`: the database, agent, `Turn` and title of the open chat. Live from the bar has none and makes a chat. `TalkIn` is fixed while a session runs.

| Concern | Handling |
|---|---|
| The server has read the chat before | `Agent.run(inChat = true)` sends the same system prompt and tool block as a typed turn, so the cached prefix is used again (invariant 1). |
| The chat is past its working size | `Agent.prepare` compacts as soon as Live opens, while the user speaks. The turn waits for it. Live turns also compact after the answer, as typed ones do. |
| An answer is on its way | The button is hidden. If one is running all the same, the spoken turn waits for it. |
| Cards | Stored in the chat as a typed turn stores them. If the model says nothing beside it, Live says "I put it in the chat." |
| A temporary chat | Its own database and agent, so nothing is saved. Closing the chat ends Live. |
| Coming back | Live is closed with a pop of the back stack. The list keeps its place unless the reader was at the end. |
| A question while Live runs with the screen off | The same notice as for a typed turn. |

## Tests

`ShadeTest` covers where a folded row leads and when it ends. `TurnsTest` covers two chats at once, which ends are told, the second of grace, and what a locked screen shows. `JournalTest` covers a killed process, unfinished files, steps that were running, and when Go on is offered, and the mark of a second answer. `AskAnotherTest` covers what Try again takes away. `LiveWhereTest` covers the first line in Live. The service, the notices and the time limit need a device and are checked by hand: `adb shell device_config put activity_manager data_sync_fgs_timeout_duration 15000` makes the limit 15 seconds.

## On iPhone

`ios/Caboose/App/Away.swift` holds all of it.

| Part | Role |
|---|---|
| `Stay` | Carries one answer or one piece of [research](research-and-subagents.md#on-iphone), from its first moment to its last. It takes the half minute that every app gets, and asks for longer work once the answer has run for `Away.after`, so a short one never shows a Live Activity. Research asks at the tap that starts it, and its progress is counted. iOS takes the request only from an open app. While [Live](speech.md#live-on-iphone) is on it asks for nothing and the end of the half minute ends nothing, because the sound keeps the app running. |
| `LongerTask` | A `BGContinuedProcessingTask`, which iOS has since version 26 for work that a person started. iOS draws its Live Activity from a title, a line and a progress. The progress moves with every word and finished step and never reaches its end, because nobody knows how long an answer gets. iOS ends first what does not move. |
| `Bell` | The notices, the one question for them, and the tap on one. On iPhone the notice offer comes when the person returns after leaving an answer, as Android does, not when they leave. Both apps record the notice offer in the shared suggestion ledger, with the reason before the system question. A chat has one notice: the next one takes its place, so an approval that nobody gave in time turns into an answer that was cut off. They have the words of Android and nothing of the chat, but for a question: it says what it is about and has its buttons when iOS hides previews on a locked phone, see `Bell.content`. A button runs in the app without opening it. `Router.answer` finds the approval by its id, and one that is gone is answered with a notice that leads to the chat, because iOS lets no button of this kind open the app. |
| `Chat.half`, `Chat.halfTurn` | The words so far, written every two seconds, and the steps with what the model said and was told, written before each step and after it. A start of the app that finds some puts them into the chat with the red card, see `Store.keepHalves`. **Go on** then does no step twice. One that was cut in the middle and may have been done says so, see [a run that iOS stops](scheduling.md#a-run-that-ios-stops). |

Live writes into the chat it was opened from. `ChatModel.prepare` makes a long chat shorter as it opens, and an answer that is only a card is said as "I put it in the chat." In Live no notice says that an answer is ready, because it is heard. One that needs an OK is told as always.

When the time is up the answer is stopped, its words stay and the card offers Go on. If that happens while Caboose is on the screen, the answer goes on, because it needs no leave then. The only thing to declare is the name of the work under `BGTaskSchedulerPermittedIdentifiers` in Info.plist. Research that runs out of time waits and goes on when Caboose is open.

What Apple's documentation leaves open, and what only a real iPhone can show, is in [the design](../design/iphone.md#an-answer-after-leaving). `AwayTests` covers our side with a stand-in for iOS, because the simulator has no longer work.
