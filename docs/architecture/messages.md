---
type: Architecture
title: "Message replies"
description: "How the quiet recorder keeps what WhatsApp and SMS notifications showed for 7 days, summarises and drafts on demand, and sends only on a user tap."
status: draft
tags: [messages, privacy, consent]
---

# Message replies

Design and copy: [WhatsApp help, reviewed](../design/whatsapp-review.md) and [Proactive help with messages and calls](../design/proactive-messages.md). Code: package `messages/` on Android; `ios/Caboose/Messages/` for the shared rules and the share-sheet path on iPhone. Decision: [Phone actions ask first](../adr/0002-phone-actions-ask-first.md).

## Flow

```
notification -> allowlist -> quiet record (no notification, no server call)
                                    |
          WhatsApp page, chat tool --+--> summary or draft on demand (one gateway call)
                                    |
                   a tap by the person -> WhatsApp or SMS reply action, else copy and open
```

| Step | Behaviour |
|---|---|
| Picker | `MessageListener.writers` reads the notifications that are up now, only while the Add page is open. `Writers.offer` leaves out chats that are allowed and sorts the rest. Nothing is stored until one is chosen. |
| Listener | `MessageListener` runs only when the user switched Reply help on, finished the consent screens and granted notification access. Packages other than WhatsApp and, in the `full` flavor, the common SMS apps are dropped. |
| Allowlist | Name and conversation id must both match once an id is bound. The id is kept per app and bound on the first match, or when the chat is picked from the shade. Names are compared by `Names.same`, which ignores case, invisible marks and the way a phone number is written. Unmatched notifications only raise a number, the daily ignored count, unless the user pressed "Ask me for 1 hour": then one notification per new sender offers to add them. |
| Kept lines | For an allowed chat each line of the Android `MessagingStyle` list is parsed: sender, own line flag, time, text, and whether it is a photo or voice note placeholder. Codes are masked to `a code came` before storing. Lines are deduplicated by chat, sender, own flag, time and text. Only the last line is used when `MessagingStyle` has no list. |
| Groups | `isGroupConversation` and `conversationTitle` mark a group. A group line without a sender keeps an empty sender and adds a gap with the words "Some names were missing in this group". Groups get summaries and drafts, and a group draft says it goes to the whole group. |
| Gaps | A listener disconnect and reconnect records a listening gap on every chat. A redacted notification (`Hidden`) records a hidden gap. When `Notification.number` is higher than the non-own lines Caboose saw in that notification, a count gap keeps the said number. Missing history and only the newest lines surface through the same gap line. |
| Read marks | `onNotificationRemoved` with `REASON_APP_CANCEL` marks the chat read at that time. A swipe (`REASON_CANCEL`) is not a read. |
| Arrival | `Arrival.onMessage` records allowed lines, logs `Event.Read` once per new notification, and makes no server call. Caboose posts no notification of its own when a message arrives. An own line cancels requested drafts for that chat. |
| Hidden | From Android 15 the system replaces the name and text of a notification it marks sensitive. `Hidden` knows it by the system's own line. A bound conversation id still says who wrote, keeps a hidden gap, and logs `Event.Read` quietly. Anything else raises the daily hidden count. Only a notice from the last 2 minutes counts, because apps post old ones again. |
| Own line | After a reply the messaging app posts its notification again with the user's line at the end. Own lines are kept too, and any requested draft for that chat leaves Your turn. |
| Privacy check | `PrivacyCheck` remains for callers that judge a message on demand. It asks the [decision client](model-routing.md#decisions) whether a message should get no drafted reply. With no decision API the small chat model answers yes, no or unsure. When no model can be reached the word list `Sniff` decides. |
| Summary | `Summariser.ask` makes one call to the chat model with the fixed summary system text and one user turn holding the chat name, group flag, range title and kept lines. It answers 3 to 6 points. Any failure is not ok and the screen lists the kept lines instead. |
| Draft | `Drafter.askChat` makes one call to the chat model with the fixed draft system text and one user turn holding the last kept lines, the person's style line and "What should it say?". Any error, timeout or unparsable answer is not ok. A draft that repeats a code from the lines is dropped and counts as sensitive (`Echo`). |

## Pages and tools

| Entry | What it does |
|---|---|
| WhatsApp page (`MessagesActivity`) | Lists the added chats newest first, each with its new count since the read mark and **Summarise** and **Draft a reply**. The page title is WhatsApp, or WhatsApp and SMS in the `full` flavor |
| Chat page | Range choices Since I last opened it, Today, Last 2 days and Last 7 days. A summary for the range with the gap line below it, the nothing-seen state when the range is empty, the draft sheet with the last lines and **What should it say?**, **Open WhatsApp** and **Clear this chat** |
| `messages_read` tool | Returns the kept lines for an added chat and range to a chat with Caboose. It is in the built-in tool block whenever the model can call tools, never added per turn |
| `messages_draft` tool | Calls the chat model once and stores a requested draft and a draft card row (`msgdraft`) in the chat. The card says Send to the person or Send to the group, or Copy and open when the notification is gone. The model sees only a fixed result line, not the draft |
| Your turn | A requested draft that was not sent waits under Today for 24 hours at most, with **Open** and **Dismiss** |

## Sending

The only send path is the original notification's reply action with its own `RemoteInput`, fired by a tap in `DraftSend`. There is no `SmsManager`, no accessibility service, and no auto-send.

| Path | Needs |
|---|---|
| Send on a draft card or draft sheet | A tap (`Consent.UserTap`) and the chat's notification reply action still posted |
| Copy and open | The notification is gone: the draft is copied and WhatsApp or the SMS app opens. Nothing is sent by Caboose |

`Outbox.send` takes `Consent.UserTap` only; there is no path that sends without the person. The old pending-notification button helpers remain for the draft receiver but no code posts a draft notification on arrival.

## SMS by flavor

The SMS apps the listener may read come from one object, `SmsApps`, that each flavor defines. `full` names the common ones. `play` names none, because [Play does not allow SMS data to be derived through notification access](../reference/play-policy.md).

| | `full` | `play` |
|---|---|---|
| SMS notifications | Kept and offered for summaries and drafts like WhatsApp | Dropped on arrival, like any other app |
| SMS in the consent text, the sender form and the SMS role row | Shown | Not shown |
| An SMS sender stored by a `full` build | Listed and kept | Kept in the store, not listed, counted or matched |

The set is the switch: the screens follow it, so naming packages in the `play` object turns SMS reading on there.

## Stored data

| Data | Where | Kept |
|---|---|---|
| Allowlist with each person's style, the two daily counts | `messages.xml` preferences | Until removed. Excluded from backups. |
| Activity log | Same file, at most 300 entries, retention 7, 30 or 90 days | Holds sender name, app, event and note. No message text, no draft text. |
| Kept lines, read marks and gaps | `messages_kept.xml`, one sealed blob under the Keystore key (`ChatVault`) | 7 days fixed, then deleted when read or written. Cleared per chat or all. Excluded from backups. Never in logs. |
| Requested drafts | Same sealed blob | At most 24 hours, or until sent, dismissed or replaced by an own line |
| Draft card rows | `messages` table, kind `msgdraft` | In the chat until the person deletes it or the chat; left out of backups. Temporary chats keep it only in memory. After a day the card offers no send |

Debug logs carry a hash and a length. Exception text is scrubbed of message lines and sender before it is logged. Prompts keep the fixed system text byte-identical; chat lines appear only in the newest user turn.

## iPhone

iOS gives no app another app's notifications. The app keeps the share sheet only: a shared text can be added as a chat draft, or sent as a request to summarise or draft a reply with the user's server. There is no per-sender Shortcuts automation and no reply notification. `Messages.swift` holds the same pure retention, clearing, gap line, range and prompt rules as Android, checked against `messages.json`; the requested-draft store and draft card row can show a draft that was asked for.

## Visibility

The Settings row shows only when `Caps.drafting` is true: some text model that may call tools exists, or the model list has not loaded. The listener does nothing until access is granted.
