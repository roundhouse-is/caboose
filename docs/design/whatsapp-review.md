---
type: Design
title: WhatsApp help, reviewed
description: An honest review of Caboose's WhatsApp help on Android after the owner used it, what the code does today, what Android and WhatsApp allow with sources, and a narrower design that stays quiet, keeps what the phone saw, and drafts and summarises only when asked, groups included.
status: draft
tags: [design, messages, whatsapp, privacy, consent]
---

# WhatsApp help, reviewed

Mock: `design/mocks/whatsapp-review.html`, today beside the proposal, light and dark, at the normal and the largest text size. It revises [Replies and call-backs on both phones](proactive-messages.md) where the two disagree, and builds on [Proactive help with messages and calls](messages.md) and [Message replies](../architecture/messages.md).

## The owner's report, 17 December 2026

| Point | Said |
|---|---|
| Groups | Not supported |
| Doubled notifications | Every message comes twice: once from WhatsApp, once from Caboose |
| Drafts | Usually useless. Make them on demand, not for every message |
| Group summaries | On demand would be great: "since my last unread", "the last 2 days" |

## Verdict

**Narrow it and keep it.** Today's feature is worth little: it doubles every notification, drafts from one line with no context, and ignores groups. Dropping it would also drop the one thing only Caboose can do on the phone: read the chats the person chose, on their own server, and answer about them later. So keep the listener as a quiet recorder, take away every Caboose notification for an incoming message, and offer two things when asked: **a summary for a range** and **a draft with the chat and the person's own words**. Groups get both. Auto-send for one person stays as built, the only path that still works on each message.

| Owner's point | Cause in the code | What changes |
|---|---|---|
| Groups not supported | `Rules.action` returns nothing for a group, and `take` passes no action for one (`messages/Policy.kt`, `messages/Runtime.kt`). The person page says "Groups get no drafts" (`messages/PersonUi.kt`) | Groups are kept and summarised like a person. A draft for a group says it goes to the whole group |
| Two notifications | `work` posts "Reply to Sam" for a draft and `tellMe` posts "Sam wrote" when no reply is needed (`MsgNotif` in `messages/Runtime.kt`) | Caboose posts nothing for an incoming message |
| Useless drafts | `parse` takes only the last line of the notification, and `Prompt` sends that one line with no earlier messages and nothing from the person (`messages/Prompt.kt`) | A draft is made on a tap, from the last messages Caboose kept for that chat, plus a line the person may type: "make it 8, not 7" |
| Summaries on demand | Nothing is kept: the incoming text lives only in memory and dies with the 30 minute notification (`Pending`, `MsgStore` holds no text) | The messages WhatsApp shows are kept on the phone for 7 days, so a range can be summarised |

## Who it is for

Someone in a few busy groups (family, school parents, a club) and with a few people who write often, who wants to catch up in ten seconds and answer well when they choose to. Not someone who wants answers written for every message.

## What exists today

### Android

The listener is declared only in the `full` manifest (`android/app/src/full/AndroidManifest.xml`); the `play` build reads nothing.

| Step | What the code does | Where |
|---|---|---|
| Which apps | `com.whatsapp`, `com.whatsapp.w4b`, and SMS apps in `full` | `Apps` in `messages/Runtime.kt`, `full/.../messages/SmsApps.kt` |
| What is read | `MessagingStyle` of the notification: only the **last** message, its sender, the conversation title for a group, `isGroupConversation`, and `shortcutId` as the chat id. Group summaries (`FLAG_GROUP_SUMMARY`) are skipped | `MessageListener.parse`, `take` |
| Who | An allowlist, matched by name and the bound chat id. Others only raise a daily count | `Matcher` in `messages/Policy.kt` |
| Your own line | After a reply WhatsApp posts again with your line last; that cancels drafts for the chat | `Names.own`, `answered` |
| Hidden by Android | From Android 15 a redacted notification gives a "Needs you" with no text, when the chat id is known | `messages/Hidden.kt` |
| On each message | One privacy check call (up to 30 a minute), then for a person one draft call (up to 6 a minute) to the person's server | `PrivacyCheck` in `messages/Privacy.kt`, `Drafter` |
| Groups | Privacy check only. Nothing is drafted; a "Needs you" comes only when the message looks private | `arrived` in `messages/Runtime.kt` |
| What Caboose posts | "Reply to Sam" with Send, Edit, Dismiss; "Needs you"; "Sam wrote" (low importance) when no reply is needed. Each lasts 30 minutes | `MsgNotif.draft`, `needsYou`, `tellMe` |
| Sending | Only by firing WhatsApp's own reply action with `RemoteInput`, while its notification is still posted. Otherwise the draft is copied and a "Not sent" notice says to paste it | `Replier.fire`, `MessageActionReceiver.act` |
| Kept | Allowlist, rules, counters and a log with no message or draft text, 7, 30 or 90 days, at most 300 lines, out of backups. Incoming text and drafts live only in memory and the notification | `messages/Store.kt` |
| Auto-send | Off by default. Per person, WhatsApp, never a group or SMS; an instruction, 24 hours of drafts first, 3 a day for one person by default (at most 10) and 20 in all, 2 minutes apart, quiet hours, no bot-like burst, a decision model and the drafting model must both agree, an undo window of 10 s to 10 min, two undos pause the person until tomorrow | `Gate`, `Limits` in `messages/Policy.kt`, `messages/Cover.kt` |
| Entry from other apps | "Ask Caboose" and "Summarise" in the text selection menu, and the share sheet | `PROCESS_TEXT` aliases in `android/app/src/main/AndroidManifest.xml` |

### iPhone

Nothing reads WhatsApp; iOS gives no app another app's notifications. The share extension (`ios/Share/ShareController.swift`) can take shared text into a chat. [proactive-messages](proactive-messages.md#iphone) designed a Shortcuts automation for Messages; it is not built.

## What Android and WhatsApp allow

Read on 17 December 2026. Nothing here was run on a phone for this page.

| Question | Answer | Kind | Source |
|---|---|---|---|
| What a notification holds | `MessagingStyle` keeps a list of messages, each with a sender `Person` (none for the person's own lines), a conversation title and a group flag. The platform keeps at most 25 | Documented | [1] |
| How many WhatsApp puts in | Not published. Developers report the last few unread from one chat | Reported | [2] |
| Earlier messages | `EXTRA_HISTORIC_MESSAGES` exists for context; whether WhatsApp fills it is unknown | Documented, unknown use | [1] |
| A stable chat id | `shortcutId`, used for conversations since Android 11 | Documented | [1] |
| Knowing the chat was read | `onNotificationRemoved` gives a reason: the app cancelled it (`REASON_APP_CANCEL`, as when the chat is opened) or the person swiped it (`REASON_CANCEL`) | Documented | [3] |
| A muted chat or group | Gets no notification, so a listener sees nothing | Documented by WhatsApp | [4] |
| WhatsApp Web or Desktop open | People report the alert goes to the computer and not the phone | Reported, 2019 | [5] |
| Adding a button to WhatsApp's notification | No API. Only the app that posts a notification sets its actions | Documented by absence | [3] |
| Replying without a tap in WhatsApp | A listener fills the `RemoteInput` and sends the reply intent; watch and auto-reply apps do this | Documented | [6] |
| Reply into a group | Same mechanism, goes to that conversation. Developers report failures when several chats are unread | Documented, failures reported | [6][7] |
| Reply after the notification is gone | A `PendingIntent` lasts until its maker cancels it; whether WhatsApp does is not public | Unknown | [8] |
| Android 15 redaction | Text that looks like a code is hidden from ordinary listeners; false positives on chats from numbers | Press, developer report | [9][10] |
| WhatsApp's terms | "Don't bulk message, auto-message, or auto-dial." Automated messaging is against the terms | Documented | [11][12] |
| WhatsApp's own summaries | Meta AI "Message Summaries" of unread messages, opt-in, launched June 2025 in US English | Documented | [13] |
| Play and notification access | No declaration form found for a listener; prominent disclosure applies | Documented by absence | [14] |
| Sideloaded app | Android 13 and later block notification access until "Allow restricted settings" in App info | Documented | [15] |

What a phone test must settle before building: how many messages WhatsApp puts in one notification and for how long; the group fields and each sender's name; whether `shortcutId` stays the same across restarts; how photos, voice notes, edits, deletes and the person's own replies show; the removal reason when a chat is read on the phone, on a computer, or swiped; whether a reply works after the chat was read; a reply into a group; how often Android 15 hides ordinary chats.

**What this means.** Caboose can only ever know what WhatsApp chose to show. A muted group, a chat read on a computer first, and everything the person types in WhatsApp itself are invisible. Summaries must say so every time. "Since my last unread" can be known well: it is the time WhatsApp last took that chat's notification away by itself. Auto-messaging is against WhatsApp's terms, which is one more reason to keep auto-send narrow.

### Assumptions the phone test must confirm

Steps 3 to 7 are built on what Android documents about `MessagingStyle` and grouped conversations, not on a measurement on a phone. These assumptions are covered by gap lines where they can fail:

| Assumption | What Caboose does if it is wrong |
|---|---|
| A `MessagingStyle` notification carries more than the last line, and each `Message` has its own timestamp | With only one line, the read tool and summary show what was seen; a count gap records how many WhatsApp said there were |
| WhatsApp puts the last unread lines in the notification and fills `Notification.number` with the conversation's new count | If the number is missing, no count gap is recorded; if it is present and higher than the parsed lines, the count gap says so |
| A group notification has `isGroupConversation` and a conversation title, and each sender has a `Person` name | A missing title falls back to the notification title or `Group`; a missing sender keeps an empty sender and a names gap says "Some names were missing in this group" |
| `shortcutId` is the same on the posted and removed notification, and stays stable across restarts | A removed notification with a different id cannot mark the chat read, so "since I last opened it" keeps more lines until the next cancel with the id |
| `REASON_APP_CANCEL` means the chat was opened or read, and `REASON_CANCEL` means a swipe | A swipe is not a read. If WhatsApp cancels for another reason, a read mark can be early; the gap line still reports what was kept |
| A listener disconnect is delivered before the process ends, and reconnect follows when access returns | If the process dies without a disconnect, that listening gap is not recorded; hidden and count gaps still are |
| Photo and voice notes arrive as media data with a MIME type, or as short text | A media line with no MIME type is kept as its shown text; a MIME type of image or audio becomes the placeholder `Photo` or `Voice note` |
| The reply action is still on the chat's notification when the person taps Send, also into a group | When the action is gone, **Copy and open WhatsApp** appears and the draft is copied instead of sent |
| Android 15 redaction hides only codes and unknown numbers for our listener | Every redacted notification from an added chat records a hidden gap and keeps no text |

The phone test also checks how long WhatsApp keeps a chat's notification and whether it reposts older lines, which the deduplication by chat, sender, time and text already tolerates.

## Options

| | A. Polish as is | B. Quiet recorder, on demand (recommended) | C. Drop it |
|---|---|---|---|
| Doubled notifications | Fewer: drop "Sam wrote", keep drafts | None | None |
| Groups | Summaries on a timer | Summaries and drafts when asked | None |
| Draft quality | A little better with a few lines of context | Context plus the person's words | n/a |
| Server calls | Two per message from each added chat | Only when asked, plus auto-send people | None |
| Kept on the phone | Nothing | The shown messages, 7 days | Nothing |
| Unique value left | Low | Summaries of chosen chats on the person's server, also from any chat with Caboose | None |
| Cost | Small | Five small builds, see below | Delete code and docs |

**Why B.** It answers all four points and costs fewer server calls than today. A keeps the behaviour the owner called useless. C throws away the listener, the allowlist and the reply path that already work, and leaves WhatsApp's own summaries, which need Meta AI and are not in every language, as the only choice.

## The design

### 1. Quiet by default

| Event | Today | Proposed |
|---|---|---|
| Message from an added chat | Privacy check, draft, a Caboose notification | Kept, nothing posted, no server call |
| No reply needed | "Sam wrote" | Nothing |
| Looks private | "Needs you" | Nothing: WhatsApp already showed it. Codes are never kept (see Privacy) |
| Hidden by Android | "Needs you" | A gap in that chat's record |
| Auto-send person | As built: countdown with Undo, receipt | As built |

Caboose is reached instead from:

| Entry | What it gives |
|---|---|
| **WhatsApp** page (today's Reply help) | The chats, newest first, each with "23 new since you opened it at 09:12" and **Summarise**, **Draft a reply** |
| Any chat with Caboose | "What did Family say about Sunday?", "Draft a reply to Sam saying 8 not 7". A read tool returns the kept messages for a chat and range; a draft comes as a card with Send, which asks as every send does |
| Text selection and share sheet | As today: select text in WhatsApp, **Ask Caboose** or **Summarise** |
| Your turn | Only a draft the person asked for and did not send, until sent, dismissed or a day old |

No new notification, no quick settings tile. Adding a button to WhatsApp's own notification is not possible on Android.

### 2. What is kept

| Rule | How |
|---|---|
| What | Each message in the notification of an added chat: chat id, sender name, time, text, or a placeholder such as "Photo". Deduplicated by chat, sender, time and text, because WhatsApp posts the same lines again |
| Read marks | The time WhatsApp took a chat's notification away by itself. A swipe is not a read |
| Gaps | When the listener was disconnected, a redacted notification, and when WhatsApp's count of new messages is higher than what Caboose saw |
| Where | App storage, sealed with a key from the Android Keystore, not in backups, never in a log |
| How long | 7 days, then deleted. **Clear** per chat and for all |
| Who | Only chats the person added. Everyone else is dropped in memory, as today |

### 3. Summaries on demand

- Ranges as one row of choices: **Since I last opened it** (default when there is new), **Today**, **Last 2 days**, **Last 7 days**.
- One call to the person's chat model with the kept lines, the range and the group name; the answer is three to six points, names only as they appear in the chat.
- Under it, always, one line about gaps: "Caboose was not listening from 02:10 to 06:30, and WhatsApp said 26 new where Caboose saw 23." With no gaps the line says "From 23 messages Caboose saw".
- Photos and voice notes count as "4 pictures came"; Caboose cannot see them.
- Buttons: **Draft a reply**, **Open WhatsApp**.

### 4. Drafts on demand

- The sheet shows the last messages kept for the chat, a field **What should it say?** (optional), and the draft.
- The prompt keeps the system text fixed and puts the chat lines, the person's words and their style line at the tail of the one user turn, as built.
- **Send to Sam** or **Send to Family (the whole group)** fires WhatsApp's reply action when its notification is still up. When it is gone, the button is **Copy and open WhatsApp**. A send is a tap, never automatic; a draft never repeats a code (`Echo`, as built).

### 5. When nothing was seen

| Case | Shown |
|---|---|
| Nothing in the range | "No messages seen today. Caboose sees only what WhatsApp shows as a notification. If this chat is muted, or you read it on a computer first, nothing reaches the phone. The last message it saw came on Mon 14 Dec." **Open WhatsApp** |
| A group that is muted | When adding: "A chat you muted in WhatsApp shows no notification, so Caboose sees nothing there." |
| Notification access off | The page says **Needs access** with the steps; kept messages stay until their 7 days end |
| A new chat | "Nothing yet. Caboose keeps messages from now on." |

## Privacy

| Rule | How |
|---|---|
| Text goes only to the person's own server | For a summary or a draft the person asked for, and for auto-send people. Nothing at arrival for anyone else |
| Text kept on the phone | Newly: up to 7 days, sealed, not in backups or logs. This changes the rule "no message text is stored" in [Message replies](../architecture/messages.md#stored-data); see decision 1 |
| Codes | A line that looks like a code is kept as "a code came", never its text |
| Prompt prefix | Untouched; chat lines go at the tail of the newest user message. The read tool is in the tool block whenever the WhatsApp page is on, never per turn |

## Edge cases

| Case | What happens |
|---|---|
| Server cannot be reached | "Your server did not answer, so there is no summary." The kept lines are listed instead, newest last |
| No chat model on the server | The WhatsApp page and the read tool are hidden. Nothing is hidden while the model list has not loaded |
| A person in a group and in a 1 to 1 chat | Two chats, by chat id |
| Two groups with the same name | Told apart by chat id; the second gets "Family (2)" until renamed |
| Auto-send person | Keeps working on each message as built; their chat is also kept for summaries |
| Screen reader | A chat row reads "Family, group, 23 new since 09:12. Summarise. Draft a reply." Range choices are a radio group. The gap line is read after the points |
| Largest text | Buttons wrap under the name; range choices wrap; the summary keeps the first point and the gap line on screen |
| Light and dark | Solid grounds; a gap is an amber card with words, never colour alone |
| iPhone | No change in what it can read. Share from WhatsApp to Caboose for a summary or draft, as in [proactive-messages](proactive-messages.md#iphone) |

## Decisions

Owner, 17 December 2026: build the proposal as designed, in the order below, with the recommended answers, except one: **auto-send is removed**, for every person and app. Every reply is sent by the person, which keeps Caboose clearly inside WhatsApp's terms against automated messaging. The auto-send parts of [Replies and call-backs](proactive-messages.md) are withdrawn with it.

## Order to build

Ranked by what the owner gets for the work. Each is one build.

| # | Build | Impact | Cost |
|---|---|---|---|
| 1 | Quiet by default: no draft, "Sam wrote" or "Needs you" for incoming WhatsApp; no privacy check or draft call at arrival; auto-send people as built | High: ends the doubled notifications and most server calls | Small |
| 2 | Phone test on the test phone: the questions in [What Android and WhatsApp allow](#what-android-and-whatsapp-allow) | Settles what 3 to 5 can promise | Small |
| 3 | Keep what WhatsApp shows: sealed store, 7 days, groups included, read marks, gaps; chat list with counts on the WhatsApp page | Needed by 4 and 5 | Medium |
| 4 | Summarise a chat for a range, with the gap line and the nothing-seen state | High: the owner's group ask | Medium |
| 5 | Draft on demand with chat context and **What should it say?**; send to a person or a group | High: fixes useless drafts | Medium |
| 6 | Read tool and draft card in chat | Medium: ask from anywhere | Small after 3 |
| 7 | An unsent requested draft waits in Your turn, a day at most | Low | Small |

## Decided

The owner, 20 December 2026: take the recommended answers.

| Question | Decision |
|---|---|
| May Caboose keep the messages WhatsApp shows, for the chats you added, for 7 days on the phone? | Yes: sealed, not backed up, cleared per chat. Without it there is no "last 2 days", only what is in the shade now. |
| Should "Needs you" go too? | Yes. WhatsApp already showed the message; a second notice that says "Caboose will not draft this" adds nothing. |
| Keep auto-send? | Yes, unchanged, for the one or two people it was set up for. It is the only part that must act on each message, and WhatsApp's terms against automated messaging argue for keeping it as narrow as it is. |
| Do SMS and the iPhone automation follow? | Yes: SMS in `full` becomes quiet and on demand the same way, and iPhone keeps the share sheet only and drops the per-sender Shortcuts automation, which would bring two notices per text. |
| Seven days, or a choice? | A fixed 7 days. One lever fewer; "last 7 days" covers the asks heard so far. |

## Sources

1. [`Notification.MessagingStyle`](https://developer.android.com/reference/android/app/Notification.MessagingStyle), accessed 17 Dec 2026
2. [Reading all messages from a notification, Stack Overflow answer](https://kiwix.lema.org/stackoverflow.com_en_all_2023-11/a/49181208), mirror of 2023
3. [`NotificationListenerService`](https://developer.android.com/reference/android/service/notification/NotificationListenerService), accessed 17 Dec 2026
4. [WhatsApp Help: mute notifications on Android](https://faq.whatsapp.com/655426345948308/?cms_platform=android), accessed 17 Dec 2026
5. [WhatsApp Web question, Android Central forum](https://forums.androidcentral.com/threads/whatsapp-web-question.951785), March 2019
6. [`RemoteInput`](https://developer.android.com/reference/android/app/RemoteInput), accessed 17 Dec 2026
7. [Reply to a notification from a listener, Stack Overflow](https://kaweah.freedombox.rocks/kiwix/stackoverflow.com_en_all_2023-11/questions/40369508/), mirror of 2023
8. [`PendingIntent.CanceledException`](https://developer.android.com/reference/android/app/PendingIntent.CanceledException), accessed 17 Dec 2026
9. [Android 15 sensitive notifications, Android Authority](https://www.androidauthority.com/android-15-sensitive-notifications-3416414), 2024
10. [Android 15: allow sensitive notifications, AutoResponder](https://www.autoresponder.ai/post/android-15-allow-sensitive-notifications), 29 Jan 2025
11. [WhatsApp Help: unauthorized automated or bulk messaging](https://faq.whatsapp.com/5957850900902049/), accessed 17 Dec 2026
12. [WhatsApp Messaging Guidelines](https://www.whatsapp.com/legal/messaging-guidelines), accessed 17 Dec 2026
13. [Catch up on conversations with private message summaries, WhatsApp blog](https://blog.whatsapp.com/catch-up-on-conversations-with-private-message-summaries), June 2025
14. [Permissions and APIs that access sensitive information, Play Console Help](https://support.google.com/googleplay/android-developer/answer/9888170), accessed 17 Dec 2026
15. [Restricted settings, Android Help](https://support.google.com/android/answer/12623953), accessed 17 Dec 2026
