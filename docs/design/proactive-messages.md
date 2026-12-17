---
type: Design
title: Replies and call-backs on both phones
description: How Caboose offers a drafted reply or a call-back, always asking first, on Android and iPhone; drafts for each message are superseded by on-demand drafts after the owner's feedback of 17 December 2026. What each platform and Google Play allow, with sources, where a suggestion shows (its notification and the Your turn list), turning it on per app and per person, auto-send as a choice for one person, what iPhone gets instead, privacy, edge cases and open questions.
status: draft
tags: [design, messages, calls, iphone, privacy, consent]
---

# Replies and call-backs on both phones

Mock: `design/mocks/proactive-messages.html`, light and dark, at the normal and the largest text size. It builds on [Proactive help with messages and calls](messages.md) and [Calls](calls.md), whose rules, limits, privacy check and undo window stay as they are. This page adds what those two leave out: a suggestion that outlives its notification, a choice per app beside the choice per person, and the iPhone. Backlog item 6 asks for it.

## Revised by the owner's feedback, 17 December 2026

After using WhatsApp help the owner reported doubled notifications, drafts that are usually useless, and no groups, and asked for drafts and group summaries on demand. That feedback supersedes the always-draft part of this page; [WhatsApp help, reviewed](whatsapp-review.md) holds the new design. What changes here:

| Part of this page | Now |
|---|---|
| A draft for each message from an added person, as a notification | Gone. Caboose posts nothing for an incoming message and makes a draft only when asked, from the chat's kept messages and the person's own words |
| "Needs you" for a message Caboose will not draft | Gone for messages: the other app already showed it |
| Draft rows in Your turn | Only a draft the person asked for and did not send, until sent, dismissed or a day old |
| Per person **Draft replies** switch | Gone. Adding a person or a group means Caboose keeps their chat for summaries and drafts on demand |
| Groups get summaries only | Groups get summaries for a range and drafts on demand |
| Kept on the phone, open question 1 | The messages the other app showed, for the added chats, 7 days, sealed, not backed up |
| iPhone Shortcuts automation that drafts every text | Not offered. The share sheet, on demand, stays |
| Auto-send for one person, call-backs, per-app switches | Unchanged |

The sections below are kept as they were accepted, for the parts that still hold; where they disagree with the table above, the table wins.


**Owner, 17 December 2026:** auto-send is removed; every reply is sent by the person. See [WhatsApp help, reviewed](whatsapp-review.md#decisions).

## Verdict

**Recommendation: one suggestion, two places, the same three choices.** A drafted reply or a call-back comes as a notification, as today, and also stands in the [Your turn](actions.md) list under **Today** until it is answered, dismissed or a day old. The person turns it on per app with one switch each, and per person by adding them. Nothing is sent without a tap, except for one person whose page says so, on Android, in WhatsApp, inside the limits that exist. iPhone cannot read other apps, so it gets a Shortcuts automation for Messages that the person makes once per person, and the share sheet for every other app. iPhone gets no call-backs and no auto-send.

| Lever | Where | Default |
|---|---|---|
| Reply help on or off | Settings, **Replies and calls** | Off |
| One switch per app | The **Apps** section of that page | Off for every app |
| Add a person | **People** on that page | Nobody |
| What Caboose does for this person | The person's page: **Draft replies**, **After a missed call** (Android `full`), **Send without asking** (Android, WhatsApp) | Drafts and missed calls on once added. Send without asking off |

Everything else Caboose decides by itself: whether a message gets a draft or a "Needs you", the wording, when a suggestion leaves the list.

## Who it is for

A person who gets many short messages from a few people, such as a partner, a parent or a child's school group, and wants to answer in a few seconds instead of opening the app and typing. And a person who misses calls at work and forgets to ring back.

## What exists today

| | Android | iPhone |
|---|---|---|
| Reading notifications | `MessageListener`, declared only in the `full` manifest (`android/app/src/full/AndroidManifest.xml`). The `play` build declares none and reads nothing | Not possible |
| Apps read | `MsgApp` is `WhatsApp` or `Sms` (`messages/Policy.kt`). SMS packages are listed only in `full` (`full/.../messages/SmsApps.kt`); `play` has an empty set | None |
| Per person | `Contact` with apps, conversation ids, style and `AutoSend` (`messages/People.kt`, `messages/Policy.kt`), on the **Reply help** page (`messages/MessagesUi.kt`, `messages/PersonUi.kt`) | None |
| Privacy check and draft | `PrivacyCheck` and `Cover` against the server's decision model, then a draft from the chat model (`messages/Privacy.kt`, `messages/Cover.kt`, `messages/Prompt.kt`) | None |
| Missed calls | `calls/` in `full` only: `CallRules.kt`, `FollowUps.kt`, `CallSheet.kt`. Text, Call back, Remind me | None |
| Your turn | `actions/ActionRules.kt` and `Actions/ActionRules.swift` with nine kinds, none of them a reply or a call. [actions.md](actions.md) leaves message drafts out on purpose | Same |
| Share a message in | `share/ShareSheet.kt` puts shared text in a chat | `ios/Share/ShareController.swift` does the same. No reply flow |
| Shortcuts | n/a | `ios/Caboose/App/Shortcuts.swift`: Ask Caboose, Run from the timetable (runs in the background), and others. None takes a message |

So on Android `full` the hard part is built. What is missing is a suggestion that waits past 30 minutes, more apps than WhatsApp and SMS, and anything on iPhone.

## What each platform allows

Read on 17 December 2026 from the pages in [Sources](#sources). Nothing here was run on a phone for this page; the Android rows that were measured are in [What Android hides](messages.md#what-android-hides).

### Android

| Need | Allowed | How, and the cost |
|---|---|---|
| See a message from another app | Yes | A notification listener. The person turns it on in system settings, and Android warns that the app can read all notifications [1]. The listener can ask for conversation notifications only (`default_filter_types` `conversations`) [1] |
| Reply from the notification | Yes | The other app's reply action carries a `RemoteInput`. A listener fills it and fires it, which is what a watch does [2]. Works only while that notification is still posted |
| Read a code in a message | No | From Android 15 the system redacts a notification with a one-time code for an untrusted listener [3] |
| Sideloaded app gets the listener | After a step | Restricted settings: the person must allow it in App info first [8] |
| Notice a missed call | Yes, indirectly | The phone app's own notification, read by the same listener. No call log permission [4][9] |
| Screen unknown callers | Yes | The call screening role. It sees numbers not in contacts, before the phone rings [4] |
| Send an SMS without a tap | Only with `SEND_SMS` | See [Calls, slice 4](calls.md#7-slice-4-busy-text). Not part of this page |
| Open a draft in the other app | Yes | `smsto:` for SMS, `https://wa.me/<number>?text=` for WhatsApp. The person presses Send there [10] |

### Google Play

| Item | What the policy says | For Caboose |
|---|---|---|
| SMS and call log permissions | Only for the default SMS, phone or assistant app [5] | Not used |
| A listener that reads SMS or missed calls | "You may not use alternative methods ... to derive data attributed to Call Log or SMS related permissions" [6]. "SMS or phone notification enhancement and alerts" is named as a use that does not qualify [5] | `full` only, as today |
| A listener on WhatsApp and other chat apps | No rule names notification access. The User Data policy wants a disclosure in the app right before the request, and a clear yes [7] | Possible in `play`, unconfirmed. See open question 5 |
| Message text to a server | Counts as collected data in the Data safety form, even when the person owns the server ([play-policy](../reference/play-policy.md#notes)) | A Data safety entry if it ever ships in `play` |

### iPhone

| Need | Allowed | What there is instead |
|---|---|---|
| Read another app's notifications or messages | No. No API gives an app the notifications or the message store of another app | A Shortcuts automation for Messages, and the share sheet |
| Run on an incoming iMessage or SMS | Yes, through the person's own Shortcuts automation. The **Message** trigger, with **Sender** and **Message Contains**, can run without asking [11][12] | The automation calls a Caboose action with the message. iOS shows a notification each time an automation runs [12] |
| Pass the message text into the action | Reported yes: an automation can take the content of the incoming text [13]. Not seen in Apple's own pages | Assumption to check on a phone first |
| Run on a WhatsApp or other chat message | No. The Message trigger is for the Messages app [13] | The share sheet from the message |
| Send a message without a tap | No, for an app. The message sheet is filled in and the person presses Send [14] | The message sheet with the draft. A person can build a sending automation in Shortcuts themselves; Caboose does not offer one |
| Filter SMS | Only from unknown senders, and only to sort them into junk or not [15] | Nothing. A filter cannot reply |
| Know about a missed call | No. `CXCallObserver` tells an app about calls while it runs, with no caller [16]. A Call Directory extension only blocks and labels numbers [17] | Nothing. Not offered |
| React to a Focus | An app learns when a Focus with its filter turns on and can change what it shows [18] | Not needed: iOS already lets the person allow or silence Caboose's notifications in each Focus |
| Offer actions to Shortcuts | Yes, App Intents, also in the background [19] | **Draft a reply**, a new action |

## Where a suggestion shows

Three kinds, all from people the person added, all one to one. Groups get summaries only, as in [Messages](messages.md#52-summary).

| Kind | Comes from | Notification | Your turn row | Its one button | In the menu |
|---|---|---|---|---|---|
| Draft reply | A message, Android or an iPhone automation | "Reply to Sam", with the message and the draft. **Send**, **Edit**, **Dismiss** | "Reply to Sam" and the draft, under **Today** at the time of the message | **Send** | **Edit**, **Open WhatsApp**, **Dismiss** |
| Needs you | A message Caboose will not draft | "Needs you: Sam" and why. **Open chat**, **Draft anyway**, **Dismiss** | "Sam wrote, Caboose did not draft this" and why | **Open chat** | **Draft anyway**, **Dismiss** |
| Call back | A missed call, Android `full` | "You missed Sam". **Text**, **Call back**, **Remind me** | "Call Sam back", with the time of the call | **Call back** | **Text**, **Later**, **Dismiss** |

### In the Your turn list

This changes one line of [actions.md](actions.md#what-counts), which left drafts out because they "come and go within minutes". A reply that waits for an hour is still the person's turn, and today it is lost when the notification times out after 30 minutes.

| Rule | How |
|---|---|
| Group | **Today**, at the time of the message or call. A suggestion never makes **Overdue**: after 24 hours it leaves |
| Leaves the list | The person replies, in Caboose or in the other app (the app's own line comes in, as [today](../architecture/messages.md#flow)); taps **Send**, **Call back** or **Dismiss**; or 24 hours pass. A call-back leaves when the person calls that number |
| **Send** after the notification is gone | The reply action died with it. The button turns into **Open WhatsApp**, which opens the chat with the draft filled in when the person's number is known, and copies it when not. For SMS, **Open Messages** with `smsto:` |
| Count | Counts as **Today**, so the tab and the iPhone line show it |
| The countdown of an auto-send | Not on the list. It lasts seconds and has its own notification with **Undo** |
| A sent auto-reply | Not on the list. Nothing is left to do. It is in History |
| Same person writes again | One row per person: the newest message and a new draft replace the old row |
| Kept | The incoming message and the draft stay on the phone, in app storage, until the row leaves, at most 24 hours. Not in backups, never in a log. See open question 1 |

Both apps add the kinds `reply`, `reply_needs_you` and `call_back` to the shared `actions.json`, with cases for the 24 hour end, the button after the notification is gone, and one row per person.

## Turning it on

One page, **Replies and calls** in Settings, which is today's **Reply help** with Calls folded in. Order: on or paused, apps, people, waiting suggestions, history.

### Per app

| Row | Shown when | Default |
|---|---|---|
| WhatsApp | Installed | Off |
| WhatsApp Business | Installed | Off |
| Messages (SMS) | `full` build, and an SMS app from the list is installed | Off |
| Signal, Telegram | Installed, and after a check on a phone that their notifications carry a reply action (open question 4) | Off |
| Phone, for missed calls | `full` build | Off |

- A switch per app, with its name and one line of what it does: "Drafts replies to people you add." The whole row turns it.
- An app that is off is not read at all, also for people who were added in it. The people stay, and their rows say "WhatsApp is off".
- Turning on the first app asks for notification access if it is missing, with the three steps of [Messages, section 3](messages.md#3-permission-onboarding).
- The `play` build shows no row and no page, because it declares no listener.

### Per person

The person's page holds what Caboose does for them, in this order:

| Row | What it does | Default |
|---|---|---|
| Apps | Chips for each app this person was added in, each with its state | As added |
| Draft replies | A suggestion for each message | On |
| How it should sound | The person's own words, such as "Short, warm, no emoji" | Empty |
| After a missed call | A call-back card (Android `full`) | On, when Phone is on |
| Send without asking | The rules of [Messages, section 8](messages.md#8-auto-send-settings-per-contact): an instruction first, a daily cap, an undo window, quiet at night, 24 hours of drafts first | Off. WhatsApp only. Not on iPhone |
| Remove | Takes the person off; their rows leave the list | |

**Send without asking** asks once, names the limits, and the line under it always says what is true now, as built. Auto mode for agent tools has no effect here: it is not an agent tool call, as [Calls, section 8](calls.md#8-consent) already says.

## iPhone

```
Message from Sam -> the person's automation -> Draft a reply (Caboose, in the background)
   -> privacy check and draft on the person's server -> notification + Your turn row
   -> Send -> message sheet with the draft -> the person presses Send
```

| Piece | What it is |
|---|---|
| **Draft a reply** | A new App Intent that runs in the background, like **Run from the timetable**. Input: the message and the sender. It runs the same privacy check and draft as Android, then posts "Reply to Sam" with **Send** and **Dismiss**, and adds the row to Your turn at the top of Chats |
| Setting it up | **Replies** in Settings shows four steps with pictures: open Shortcuts, Automation, Message, pick Sam, **Run Immediately**, add **Draft a reply**. **Open Shortcuts** is the one button. An app cannot make the automation itself |
| Who is "added" | The senders the person picked in their automations. Caboose lists the senders it has seen through the action, with the day of the last one, so the person can see who is set up |
| **Send** | Opens Caboose on the message sheet with Sam and the draft. The person presses Send. The sheet does not say whether it was sent, so the row leaves only on Send in the sheet's result or on **Dismiss** |
| WhatsApp and others | The share sheet: in the chat app, share the message to Caboose, pick **Draft a reply**. Caboose shows the draft with **Copy** and, when the sender's number is known, **Open WhatsApp** with the text filled in |
| Calls | Nothing. The page says so once, in **What iPhone cannot do**: "iPhone does not tell apps about missed calls." |
| Auto-send | Not offered. See open question 3 |
| Focus | Nothing new. iOS already decides per Focus whether Caboose's notifications come |

The automation shows its own notice each time it runs, which iOS requires [12]. Caboose's notification comes after it. The setup page says so, so the person is not surprised by two.

## Privacy

| Rule | How |
|---|---|
| Message text goes to the person's own server and nowhere else | The server or servers the person set up in Caboose for Chat and for decisions. Never to the makers of Caboose, never to another service, never to a web search. There is no switch to widen this |
| When those are two servers | The first-run screen names both: "Messages go to Home server to write a draft, and to Studio to check them." See open question 6 |
| Nothing from people who were not added | Dropped in memory, only a count, as built |
| Kept on the phone | The waiting row, at most 24 hours. History has no message text, as built. Neither is in a backup |
| Prompt prefix | Untouched. The message and the instruction are at the tail of the one user turn, as built |
| Lock screen | "Draft ready" or "Missed call follow-up", no name, no text. The Your turn widget shows the count only |
| iPhone | The automation passes the text to Caboose on the phone. Caboose sends it to the person's server, as above. Shortcuts itself sends nothing |

## Edge cases

| Case | What happens |
|---|---|
| Server cannot be reached | Android: a "Needs you" with "Your server did not answer, so there is no draft", and **Open chat**. The row waits under Today. iPhone: the same notification. Auto-send never happens |
| Offline, or the action ran out of time on iPhone | The row says "No draft yet" with **Draft now**, which tries again when the app is open |
| No model for drafting on the server | **Replies and calls** is not shown, and nothing is read. Missed calls still work, since they need no model; only "Write one for me" goes |
| Nothing set up | No rows, no count. The Your turn empty line stays as in [actions.md](actions.md#the-empty-list) |
| Notification access taken away | The page says **Needs access**. Rows that wait stay until their 24 hours end; **Send** becomes **Open WhatsApp** |
| The other app's notification is gone | **Send** turns into **Open WhatsApp** or **Open Messages** with the draft |
| Android hides the message (code, unknown number) | "Needs you", no draft, as [built](messages.md#what-android-hides) |
| The same message on two phones | Each phone keeps its own list. No sync |
| iPhone automation for a person who is also in a group | The Message trigger may fire for group texts; a group gets no draft and no row |
| Screen reader | A row is read as one: "Reply to Sam, 12:41, WhatsApp. Sam said: Are you free at 6? Draft: Yes, 6 works. Where?" Actions: Send, Edit, Open WhatsApp, Dismiss. A row that leaves says so once |
| Largest text | The button goes under the words, as wide as the words. The draft wraps; the incoming line is cut after three lines and is whole on the person's page. Switches keep their name in the same row, which wraps |
| Light and dark | Solid grounds from the theme. The draft sits on `surface-2`, never a tint. A "Needs you" uses red text with the word, never the colour alone |

## Options

| | A. Notification only (today) | B. Notification and Your turn (recommended) | C. A Replies inbox of its own |
|---|---|---|---|
| A draft after 30 minutes | Gone, the log says Expired | In the list until answered or 24 hours | In the inbox |
| New place | None | None, a kind in a list that exists | A screen and an entry point |
| Same on iPhone | Notification only | Top of Chats, which already holds Your turn | A new screen |
| Kept on the phone | Nothing | The waiting row, 24 hours | The same, longer |
| Count | None | Today's count | A second count |
| Cost | None | Three kinds, shared cases | A screen on each app |

**Why B.** It adds no place to look, and a reply is what Your turn is for: something only the person can move. C would make a second list beside the first.

## Open questions for the owner

1. **May the incoming message and the draft stay on the phone for up to 24 hours so a row can wait?** Superseded: see [WhatsApp help, reviewed](whatsapp-review.md#open-questions-for-the-owner), question 1. Recommended yes: app storage only, not in backups or logs. Without it a row could only say "Reply to Sam" and draft again on a tap, a second call to the server.
2. **Should a waiting reply count on the tab?** Recommended yes, as **Today**. Only people the person added can raise it.
3. **Auto-send on iPhone through Shortcuts?** Recommended no. Caboose cannot hold an undo window, a cap or a pause there, and a send by Shortcuts is out of its hands.
4. **Which apps beyond WhatsApp and SMS?** Recommended Signal and Telegram for drafts only, after a check on a phone that their notifications carry a reply action. Auto-send stays WhatsApp.
5. **WhatsApp replies in the `play` build?** Recommended not yet: ask Play support in writing first, as [play-policy](../reference/play-policy.md#checked-and-not-found) says. `full` keeps it all.
6. **When decisions run on a different server from Chat, may the message go to both?** Recommended yes, with both named on the first-run screen. Without the decision model nothing can be auto-sent.

## Sources

1. [`NotificationListenerService`](https://developer.android.com/reference/android/service/notification/NotificationListenerService)
2. [Create a notification: add a direct reply action](https://developer.android.com/develop/ui/views/notifications/build-notification#reply-action)
3. [Behavior changes in Android 15: OTP redaction](https://developer.android.com/about/versions/15/behavior-changes-all)
4. [`CallScreeningService`](https://developer.android.com/reference/android/telecom/CallScreeningService)
5. [Use of SMS or Call Log permission groups](https://support.google.com/googleplay/android-developer/answer/10208820)
6. [Permissions and APIs that access sensitive information](https://support.google.com/googleplay/android-developer/answer/9888170)
7. [User Data](https://support.google.com/googleplay/android-developer/answer/10144311)
8. [Restricted settings, Android Help](https://support.google.com/android/answer/12623953)
9. [`Notification`, category `missed_call`](https://developer.android.com/reference/android/app/Notification)
10. [Common intents](https://developer.android.com/guide/components/intents-common) and [WhatsApp click to chat](https://faq.whatsapp.com/5913398998672934)
11. [Add automations to Shortcuts](https://support.apple.com/guide/shortcuts/add-automations-apdfbdbd7123/ios)
12. [All automations now run immediately (notifications required)](https://matthewcassinelli.com/?p=26592)
13. [I made Siri automatically answer all my messages, Macworld](https://www.macworld.com/article/3205200/i-made-siri-ai-automatically-answer-all-my-messages-heres-what-happened.html)
14. [`MFMessageComposeViewController`](https://developer.apple.com/documentation/messageui/mfmessagecomposeviewcontroller)
15. [`ILMessageFilterQueryRequest`](https://developer.apple.com/documentation/identitylookup/ilmessagefilterqueryrequest)
16. [`CXCallObserver`](https://developer.apple.com/documentation/callkit/cxcallobserver)
17. [`CXCallDirectoryProvider`](https://developer.apple.com/documentation/callkit/cxcalldirectoryprovider)
18. [`SetFocusFilterIntent`](https://developer.apple.com/documentation/appintents/setfocusfilterintent)
19. [App Intents](https://developer.apple.com/documentation/appintents)
