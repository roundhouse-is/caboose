---
type: Architecture
title: "Message replies"
description: "How the notification listener records allowed senders quietly on arrival, and sends only on a user tap."
status: draft
tags: [messages, privacy, consent]
---

# Message replies

Design and copy: [WhatsApp help, reviewed](../design/whatsapp-review.md) and [Proactive help with messages and calls](../design/messages.md). Code: package `messages/`. Decision: [Phone actions ask first](../adr/0002-phone-actions-ask-first.md).

## Flow

```
notification -> allowlist -> quiet record (no notification, no server call)
```

| Step | Behaviour |
|---|---|
| Picker | `MessageListener.writers` reads the notifications that are up now, only while the Add page is open. `Writers.offer` leaves out people who are allowed and sorts the rest. Nothing is stored until one is chosen. |
| Listener | `MessageListener` runs only when the user switched Reply help on, finished the consent screens and granted notification access. Packages other than WhatsApp and, in the `full` flavor, the common SMS apps are dropped. |
| Allowlist | Name and conversation id must both match once an id is bound. The id is kept per app and is bound on the first match, or when the person is picked from the shade. Names are compared by `Names.same`, which ignores case, invisible marks and the way a phone number is written. Unmatched notifications only raise a number, the daily ignored count, unless the user pressed "Ask me for 1 hour": then one notification per new sender offers to add them. |
| Arrival | `Arrival.onMessage` logs `Event.Read` for an allowed person or group and stops. Caboose posts no notification of its own and makes no server call when a message arrives. |
| Hidden | From Android 15 the system replaces the name and text of a notification it marks sensitive. `Hidden` knows it by the system's own line. A bound conversation id still says who wrote (`Arrival.onHidden`), which logs `Event.Read` quietly. Anything else raises the daily hidden count. Only a notice from the last 2 minutes counts, because apps post old ones again. |
| Own line | After a reply the messaging app posts its notification again with the user's line at the end. That cancels any waiting user-requested draft for that chat. |
| Privacy check | `PrivacyCheck` asks the [decision client](model-routing.md#decisions) whether a message should get no drafted reply when the user asks for one. With no decision API the small chat model answers yes, no or unsure. When no model can be reached the word list `Sniff` decides. At most 30 checks a minute. |
| Draft | `Drafter.ask` makes one call to the user's gateway when the user requests a draft, at most 6 a minute. The system text is a constant; sender, style and message text sit in the one user turn at the tail. Any error, timeout or unparsable answer is not ok. A draft that repeats a code from the message is dropped and the message counts as sensitive (`Echo`). |

## Sending

The only send path is the original notification's reply action with its own `RemoteInput`. There is no `SmsManager`, no accessibility service, and no auto-send.

| Path | Needs |
|---|---|
| Send or Edit on a draft | A tap (`Consent.UserTap`). Tapping the body opens the log and never sends. |

### After a restart

Android can end the process while a requested draft is still up. Each button carries what it needs in its own intent (`Kept`): the person, the app, the key of the original notification and the draft. The system holds that with the notification and drops it with it. The incoming text is not in it. A tap waits up to 5 seconds for the listener to connect, finds the original notification by its key and uses its reply action.

| Button | After a restart |
|---|---|
| Send, Edit | Sends when the original notification is still up. If not, a "Not sent" notification holds the text, which is also copied |
| Dismiss | Cancels the notification and logs `Dismissed` |

"Open chat" goes through `OpenChatActivity`, which has no screen: Android does not let a receiver start another app after a notification tap.

`Outbox.send` takes `Consent.UserTap` only; there is no path that sends without the person.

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
| Allowlist with each person's style, the two daily counts | `messages.xml` preferences | Until removed. Excluded from backups. |
| Activity log | Same file, at most 300 entries, retention 7, 30 or 90 days | Holds sender name, app, event and note. No message text, no draft text. |
| Incoming text | Memory only | Dropped after matching. |
| Drafts | Memory, the posted notification and its buttons | Gone when the notification ends (30 minutes). |

Debug logs carry a hash and a length. Exception text is scrubbed of the message and sender before it is logged.

## Visibility

The Settings row shows only when `Caps.drafting` is true: some text model that may call tools exists, or the model list has not loaded. The listener does nothing until access is granted.
