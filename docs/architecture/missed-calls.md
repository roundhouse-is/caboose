---
type: Architecture
title: Missed calls
description: "How the full flavor recognises a missed call from a notification, holds it, posts a follow-up card and hands over to the user's own apps."
status: draft
tags: [calls, notifications, privacy, flavors]
---

# Missed calls

Design: [Calls](../design/calls.md), slice 1. Use: [Missed calls](../usage/missed-calls.md). Code: package `calls/` in `src/full`. In `src/play` the package holds one empty object, `CallLane`.

## Flow

```
MessageListener -> CallLane.posted -> MissedCalls.classify -> match -> hold -> card -> user's own app
```

| Step | Behaviour |
|---|---|
| Hook | `MessageListener` passes every notification to `CallLane` before its own switch is checked. With Calls off, `CallLane` returns before it reads anything. A fault in it does not reach Reply help. |
| Source | The default phone app, Android's `com.android.server.telecom`, or WhatsApp. |
| Classify | `MissedCalls`, pure. Input is `CallSignals`: package, category, channel id, call type, flags, and whether a person or a number is present. Category `missed_call` or a channel id containing "missed" is a missed call. Title words are never used. |
| Match | The name is read only for a missed call. The whole name must match, and a `tel:` number must match the stored one when there is one. |
| New or repeated | `CallSightings` compares the notification key and time. A notice posted again, or one more than 10 minutes old, is not a new call. |
| Hold | `FollowUp.step`, pure: wait, card or drop. The hold lives in memory and an exact alarm ends it. During a hold the listener also compares WhatsApp and SMS sender names, without reading the text. A message whose sender Android hides cannot end a hold. |
| Card | One tagged notification per person. The count of calls is read back from the posted notification. |
| Hand-over | Each button opens an activity, which starts `smsto:`, `https://wa.me/` or `tel:` with the number stored for the person, never one from the notification. There is no `SEND_SMS` and no `CALL_PHONE`. |
| Reminder | Stored, with an alarm that is set again after a restart or an update. |

## Recognition is unproven until seen

What phone apps put in their notices differs and is not documented. Every assumption sits in `MissedCalls`, and the state shown to the user depends on what was recognised, not on the switch.

| Stored | Use |
|---|---|
| Time of the last recognised missed call, per package | No entry for the phone app in use gives "Not tried yet", never "On". Another default phone app starts unconfirmed. |
| Missed calls today whose caller Android hid | A number only. While it is above zero the screen gives that as the reason, see [hidden notifications](messages.md#flow) |
| Time of the last name match | The screen says when no recognised call named a picked person |
| The last three phone app notices that were neither ongoing nor recognised | Three with none recognised give "Cannot read calls". Package, category and channel id only, with long digit runs cut |

Debug builds log one line per notification from a source package under the tag `CabooseCall`. See [Debug launch flags](../reference/debug-flags.md).

## Gateway

Only "Write one for me" makes a call, on a tap. The system text is a constant, and the name and local time sit in the one user turn. The number is never in the request. On any failure the template stays.

## Stored data

Everything is in `messages.xml`, next to the [message replies](messages.md) allowlist and left out of backups, under keys of its own. The calls log is separate from the message log so that `play` needs no call events in shared code. Both use the same limit and retention.
