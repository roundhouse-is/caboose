---
type: Architecture
title: "Message replies"
description: "How the notification listener reads allowed senders, drafts a reply and sends only after a tap, or after an undo window for opted-in contacts."
status: draft
tags: [messages, privacy, consent]
---

# Message replies

Design and copy: [Proactive help with messages and calls](../design/messages.md). Code: package `messages/`. Decision: [Phone actions ask first](../adr/0002-phone-actions-ask-first.md).

## Flow

```
notification -> allowlist -> rules -> privacy check -> draft call -> gate -> notification
```

| Step | Behaviour |
|---|---|
| Picker | `MessageListener.writers` reads the notifications that are up now, only while the Add page is open. `Writers.offer` leaves out people who are allowed and sorts the rest. Nothing is stored until one is chosen. |
| Listener | `MessageListener` runs only when the user switched Reply help on, finished the consent screens and granted notification access. Packages other than WhatsApp and, in the `full` flavor, the common SMS apps are dropped. |
| Allowlist | Name and conversation id must both match once an id is bound. The id is kept per app and is bound on the first match, or when the person is picked from the shade. Names are compared by `Names.same`, which ignores case, invisible marks and the way a phone number is written. Unmatched notifications only raise a number, the daily ignored count, unless the user pressed "Ask me for 1 hour": then one notification per new sender offers to add them. |
| Hidden | From Android 15 the system replaces the name and text of a notification it marks sensitive. `Hidden` knows it by the system's own line. A bound conversation id still says who wrote, which gives a "Needs you" without a draft. Anything else raises the daily hidden count. Only a notice from the last 2 minutes counts, because apps post old ones again. |
| Own line | After a reply the messaging app posts its notification again with the user's line at the end. That is no message to answer: it ends the drafts and the undo window for that chat. |
| Rules | A rule is sender, optional keyword, and one action: draft or tell me. A rule never sends. Groups are never drafted. |
| Privacy check | `PrivacyCheck` asks the [decision client](model-routing.md#decisions) whether the message, in any language, should get no drafted reply. Private or unsure ends in a "Needs you" notification with no draft call. With no decision API the small chat model answers yes, no or unsure. When no model can be reached the word list `Sniff` decides, and only an answer from the decision model itself lets a message be auto-sent. At most 30 checks a minute. Wording, limits and measured results: [design](../design/messages.md#privacy-check). |
| Draft | One call to the user's gateway, at most 6 a minute. The system text is a constant; sender, instruction, style and message text sit in the one user turn at the tail. The system text asks for a draft also when there is no instruction: without that line the models left the reply empty. The answer is one JSON object. Any error, timeout or unparsable answer is not ok. A draft that repeats a code from the message is dropped and the message counts as sensitive (`Echo`). |
| Gate | `Gate.decide` returns `Ask`, `Notify`, `SendAfterUndo` or `Drop`. It is pure and fails toward `Ask`. |

## Sending

The only send path is the original notification's reply action with its own `RemoteInput`. There is no `SmsManager` and no accessibility service.

| Path | Needs |
|---|---|
| Send or Edit on a draft | A tap. Tapping the body opens the log and never sends. |
| Auto-send | Contact switch on with a non-empty instruction, 24 hours since it was turned on, 1 to 1 WhatsApp only, under the contact and global caps, outside quiet hours, 2 minutes since the last auto-send, no earlier reply to the message, no bot-like burst, judged not private by a decision model (not the small chat model or the word list), not marked sensitive by the drafting model, the model says the instruction clearly covers the message with confidence of 0.7 or more, the decision model agrees ([`Cover`](../design/messages.md#does-the-message-fit)), Android allows exact alarms, the reply action still posted. |
| Undo window | 10 s to 10 min. The gate runs again when the alarm fires. Undo, a reply in the other app or pause ends in no send. After a process restart nothing is sent without a tap, see [after a restart](#after-a-restart). Two undos in a row pause the contact until tomorrow. |

### After a restart

Android can end the process while a draft is still up. Each button carries what it needs in its own intent (`Kept`): the person, the app, the key of the original notification and the draft. The system holds that with the notification and drops it with it. The incoming text is not in it. A tap waits up to 5 seconds for the listener to connect, finds the original notification by its key and uses its reply action.

| Button | After a restart |
|---|---|
| Send, Edit, Send now | Sends when the original notification is still up. If not, a "Not sent" notification holds the text, which is also copied |
| Undo, Dismiss | As before |
| Draft anyway | Reads the message again from the original notification. Without it, says to open the chat |
| The undo window runs out | The draft is offered again and says that it was not sent. If the original notification is gone, the draft goes too |

"Open chat" goes through `OpenChatActivity`, which has no screen: Android does not let a receiver start another app after a notification tap.

`Outbox.send` takes a `Consent`: `UserTap`, or `UndoElapsed` which is honoured only if the window ran out uncancelled and the gate still says send.

SMS auto-send, calls and the default SMS role are not available.

## SMS by flavor

The SMS apps the listener may read come from one object, `SmsApps`, that each flavor defines. `full` names the common ones. `play` names none, because [Play does not allow SMS data to be derived through notification access](../reference/play-policy.md).

| | `full` | `play` |
|---|---|---|
| SMS notifications | Read for allowed senders | Dropped on arrival, like any other app |
| SMS in the consent text, the sender form and the SMS role row | Shown | Not shown |
| An SMS sender stored by a `full` build | Listed | Kept in the store, not listed, counted or matched |

The set is the switch: the screens follow it, so naming packages in the `play` object turns SMS reading on there.

## Stored data

| Data | Where | Kept |
|---|---|---|
| Allowlist with each person's style, rules, caps, undo streaks, the two daily counts | `messages.xml` preferences | Until removed. Excluded from backups, so auto-send is off after a restore. |
| Activity log | Same file, at most 300 entries, retention 7, 30 or 90 days | Holds sender name, app, event, the instruction that applied and the model alias. No message text, no draft text. |
| Incoming text | Memory and the posted notification only | Gone when the notification ends (30 minutes) or the process dies. |
| Drafts | Memory, the posted notification and its buttons | Gone when the notification ends (30 minutes). |

Debug logs carry a hash and a length. Exception text is scrubbed of the message and sender before it is logged.

## Visibility

The Settings row shows only when `Caps.drafting` is true: some text model that may call tools exists, or the model list has not loaded. The listener does nothing until access is granted.
