---
type: Architecture
title: Screen lane
description: "How the full flavor drives other apps through an accessibility service: one tool, the allow-list, approvals, what is never read, pause, stop and revocation."
status: draft
tags: [automation, safety, tools, flavors]
---

# Screen lane

In the `full` flavor the agent can open another installed app, read its screen and act on its controls. Android offers no direct way to control apps such as Chrome or Firefox, so the one route is an accessibility service that the user switches on in Android. The `play` flavor has none of this: see [Build flavors](build-flavors.md). The design is in [Browser and automation](../design/browser-and-automation.md); this page describes what the code does. It follows the same rules as the [in-app browser lane](browser-lane.md).

```
chat turn -> screen tool -> ScreenEngine -> direct route (ScreenIntents + PackageManager)
                               |             | (no route / failed, when app named)
                               |             v
                               |          ScreenDevice (ScreenService) -> app in front
                               |
                               +-> ScreenUi state -> overlay, notification, task card in chat
```

## The tool

One tool, `screen`, with an `action`: `open`, `read`, `tap`, `type`, `enter`, `scroll`, `back`, and fixed optional fields `app`, `route`, `target`, `subject`, `time`, `element`, `text`, `direction`. Its text and schema are compile-time constants (Invariant 1): no installed app list enters the prompt or tool block. Every screen action returns the new screen, so a separate read is seldom needed.

| Rule | How |
|---|---|
| It exists only while the service is on | `ScreenLane.tools` adds it to a chat that starts with the service connected and the four setup steps done. |
| The decision is made when the chat starts | The chat id is kept in the lane's settings file, or in memory for a temporary chat. Switching the service later changes no existing chat, so the prompt prefix holds. With the service off, the tool says so. |
| It is not in the tool registry | The Tools screen does not list it, helpers and scheduled runs never get it, and Live does not offer it. |
| It joins like a built-in tool | A chat it exists for carries it from the start on a large window, else when a message needs it or after **Do something on this phone**, see [which tools a chat carries](context-engine.md#which-tools-a-chat-carries). `ScreenTool.intent` holds the words used when no decision model answers. The words live in `src/full`, so `play` does not carry them. |
| A task may take more rounds | Once the tool is used, a turn may run up to 30 rounds, fewer on a small window: half the window divided by the size of one screen. |
| It needs a model that can call tools | The same capability check as the other phone tools. |

## Direct routes first

When `action` is `open` with a `route` (`link`, `maps`, `url`, `dial`, `mail`, `message`, `alarm`, `timer`, `calendar`, `share`) or a URI `target`, `ScreenEngine` tries a direct Android intent or deep link via `ScreenIntents` before opening `app` on screen.

| Rule | Where |
|---|---|
| Resolution uses Android `PackageManager` (`queryIntentActivities` exported activities and `resolveActivity`) only, never a hardcoded list of app names. | `ServiceDevice.resolve`, `ScreenIntents.pick` |
| Caboose itself, `ScreenPolicy.blocked` packages, and apps marked *Off* are filtered out. Dangerous URI schemes (`file`, `content`, `intent`, `javascript`, `data`, `android-app`, `blob`, `about`) are rejected. | `ScreenIntents.parse`, `ScreenIntents.pick` |
| Opening a view (`maps`, `url`, custom `link`) runs without asking; communication schemes passed under `route="link"` upgrade to their gated kind (`dial`, `mail`, `message`). | `DirectKind`, `ScreenIntents.parse` |
| Sending, dialing, sharing, alarms, timers, and calendar inserts ask with the screen-lane card (`Not now`, `Always in this app`, `Allow once`) and honour per-app `trusted` and auto mode (ADR 0003). Declining stops the step without falling back. | `ScreenEngine.tryDirect`, `ScreenIntents.card` |
| The trace card (`ScreenLane.TaskCard`) and saved tool step (`ScreenLane.stepTitle`) show which route ran, such as `"Opened Maps at 12 Harbour Road"` vs `"Used the screen"`. | `ScreenRoute`, `ScreenLane` |
| When no allowed handler resolves or launching the intent fails and `app` was named, the trace records `"No app opens this directly"` (as a done step) or `"Direct route failed"` and falls back to `openScreen`. | `ScreenEngine.tryDirect`, `ScreenEngine.openScreen` |

## Reading a screen

`ServiceDevice.capture` copies the tree of the app window in front, with any menu above it from the same app, into plain data. `Screens.read` turns that into text lines and numbered elements in reading order, at most 60 elements and 4,000 characters.

- The text reaches the model fenced as `<untrusted_page app="...">`, after a fixed notice that it is data. The fence and hidden characters are cleaned with the browser lane's `PageText.clean`.
- Numbers are not reused within a task. A number from an earlier screen still means the element it meant then. The element is looked up again before each action; if it has gone, or can no longer be told from its look-alikes, nothing is done and the new screen is returned.
- The text of a password field is dropped while the tree is copied. Code and card fields are found by their hint, label or id, and four or more one-character boxes count as a code. All three are listed as hidden, with no value, and cannot be typed into.

## Safety rules in code

| Rule | Where |
|---|---|
| Only allowed apps are read. If another app comes to the front, its screen is not read and the agent is told to go back or to ask. | `ScreenEngine.observe`, `follow` |
| Each app is *Ask first*, *Allowed* or *Off*. An app that is not on the list asks with its own card, unless auto mode is on. An app that is off is reported as not there. | `ScreenRules`, `permit` |
| Settings, Caboose, the permission and install dialogs, password managers, code apps, banking and wallet apps can never be allowed. Money apps are found by package and by name, which is a best effort. | `ScreenPolicy.blocked`, `BankApps.names` |
| In an app that is not known as a bank, a screen with a field for an IBAN, or an IBAN whose checksum is right, asks before the button that sends or pays, also in auto mode. | `ScreenPolicy.transfers` |
| Submit, buy, post, send and delete ask, with every field value on the card. What a control does is judged by a model, see [What a control does](browser-lane.md#what-a-control-does). *Enter* in a field is judged the same way. | `ScreenControl`, `ControlJudge`, `facts` |
| A tap into a text field is free. So is a row with three or more pieces of text, such as a mail in a list, when the screen shows at least three such rows and the row names no amount: its words belong to whoever wrote the mail. | `ScreenControl.isRow` |
| An approval is bound to its card. The screen is read again after the tap; a changed value asks once more, then drops the step. | `ScreenEngine.press` |
| Captchas, sign-in, codes, card entry, Android permission dialogs, unreadable screens and two actions without effect stop the agent and hand over to the user. | `Attention` |
| A touch anywhere outside the overlay pauses the agent. After *hand back* the pending action is dropped and the agent gets the new screen. | `ScreenOverlay`, `clear` |
| Actions go to a control of the app in front, never to a point on the glass. The engine reads application windows only, so the agent cannot see or press the overlay or a card. | `ServiceDevice` |
| No stop control, no task. | `begin` |

Consent follows [Approvals are the user's to set](../adr/0003-approvals-are-the-users-to-set.md). Every card has an *Always* choice: *Always allow this app* sets the app to *Allowed*, and *Always in this app* lets submits and sends run there without asking. Auto mode grants the start card of every app that may be used, for the task, and the submit cards, except on a screen with an IBAN. The control is still judged then, so that the closing line can say what was sent. It does not add an app to the list, and an app that is *Off* or that can never be allowed stays out.

## States

`ScreenUi.on` is the whole state machine, a pure function of the state and an event.

| State | Entered by | Left by |
|---|---|---|
| WORKING | the first step of a turn, a hand back, an answer | all below |
| NEEDS OK | a card | an answer, Stop |
| YOUR TURN | a touch, or a moment that is the user's | hand back, Stop |
| DONE | the end of the chat turn | the next task |
| STOPPED | Stop on the overlay, the notification or the chat, or a cancelled turn | the next task |
| OFF | the service was switched off in Android | the next task, once it is on |

When the task ends and the user is still in the other app, the stop control turns into a line for ten seconds: *Done. See the answer*, *Ended without an answer. See why* or *Stopped. Open Caboose*. A tap opens the chat that asked. It says *Done* only when the turn wrote its answer. While the chat itself waits for an answer, for a tool that has nothing to do with the screen, *NEEDS YOU, tap to answer* stands beside Stop, and a touch does not pause the task. Nothing of this shows while Caboose is on the screen. The line lasts longer when Android is set to give more time, and 30 seconds with a screen reader on, which reads it out. It needs no notification permission.

A task is one chat turn. Permission given for a task ends with it. Stop cancels the pending step, removes the overlay, answers an approval card that still waits in that turn with "the user pressed Stop" (`Gates`), and holds for the rest of the turn. One chat uses the screen at a time, and no task starts on a locked phone.

## The service

`ScreenService` asks Android for no events, so it is told nothing about what happens on the phone. It reads a window only when a task takes a step. It declares no gestures. The overlay is an accessibility overlay window, which needs no extra permission.

The allow-list and the chat ids are in `screen_lane.json` in the no-backup folder. A temporary chat adds nothing to it. The steps shown during a task are held in memory; the tool steps of a saved chat stay in the thread like those of any tool.

## Not built

- Small screen captures in the trace, and the ring on the element about to be used.
- Controls that expose nothing to accessibility, such as games and canvas pages. There is no tapping by position.
- *Enter* on Android 10. Android added the action in version 11.
