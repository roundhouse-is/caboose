---
type: Design
title: Calls
description: Missed-call follow-up, a note while someone rings, screening of unknown numbers and a busy text, with what Android allows, states, copy, consent, flavors and test vectors.
status: draft
tags: [design, calls, privacy, consent]
---

# Calls

Caboose helps around a phone call, never inside it. It can notice a missed call from a person the user picked and offer a text, show the user's own note while that person rings, and decide whether an unknown number rings. It cannot answer, listen, speak, record or transcribe. Mock: `design/mocks/calls.html`. Siblings: [Messages](messages.md) and [Message replies](../architecture/messages.md). Policy: [Google Play policy by feature](../reference/play-policy.md). Visual rules: [Design foundations](foundations.md).

## 1. What cannot be done

| Wish | Answer | Why |
|---|---|---|
| Caboose answers and talks to the caller | No | Injecting sound into a cellular call needs `CALL_AUDIO_INTERCEPTION`, a permission for system apps [1][2] |
| Caboose hears, records or transcribes the call | No | Call audio sources need `CAPTURE_AUDIO_OUTPUT`, "not available to third-party applications" [3]. During a call the microphone belongs to the call, and an ordinary app gets silence [4] |
| Use screen control (accessibility) to hear the call | Not offered | Android lets an accessibility service use the microphone during a call [4]. It is a workaround for recording people, Play bans it [5], and whether it would carry the caller's voice was not tested |
| Become the phone app to get the audio | No | The phone app role asks for a full dial pad, incoming and ongoing call screens [6]. Its documentation offers no call audio |
| Hear a WhatsApp or other internet call | No | The same microphone rule covers internet calls [4], and playback capture only takes media, game and unknown sounds [7] |
| Read or transcribe voicemail | No | Reading voicemail is for system apps or a role holder [8]. Visual voicemail reports only to the default phone app [9] |
| Screen a hidden number | No | Android does not pass hidden, unknown or payphone callers to a screening app [10] |

The Pixel-style spoken screen is therefore out of reach for a sideloaded app, not merely hard. The one honest way to a spoken reply is a second phone number on an internet calling service, with unanswered calls forwarded to it: an app controls the audio of its own internet calls. That means a paid provider, call forwarding at the carrier and an app that is always reachable. It is not part of this design.

## 2. What Android allows

Verified against documentation or Android 15 source. Nothing here was run on a phone.

| Need | Route | Cost to the user |
|---|---|---|
| Notice a missed call | The phone app's own notification, read by the notification listener Caboose already has. Android defines a `missed_call` category [11] | None new |
| Notice an incoming call, cellular or WhatsApp | The same listener. Call notifications can carry a `call` category, a call type and a caller [11] | None new |
| Know about calls with certainty | `READ_CALL_LOG`, a runtime permission [8] | A prompt. Reads the whole history |
| Prepare a text | `smsto:` opens the SMS app with the draft [12]. `https://wa.me/<number>?text=` opens WhatsApp with the draft [13] | None. The user presses Send there |
| Call back | `ACTION_DIAL` opens the dial pad. The user presses Call [12] | None |
| Get a number for a person | The system contact picker, with temporary access to one entry [12] | None |
| Let an unknown number ring, stay silent or be declined | The call screening role. The app must answer within 5 seconds, and the phone does not ring until it does [10] | One system prompt. One app holds the role at a time |
| Screen saved contacts too | The role plus `READ_CONTACTS`. Without it, calls from contacts never reach the app [10] | A prompt |
| Send a text with no tap | `SEND_SMS` [8] | A prompt, possible carrier cost, and the restricted settings step on a sideloaded build [14] |

### Assumptions to check on a phone first

| Assumption | If it is wrong |
|---|---|
| The phone app's missed-call notification has the `missed_call` category, or a channel id that contains "missed". Android's own fallback uses the channel `TelecomMissedCalls` and sets no category [15] | Slice 1 cannot tell a missed call from other phone notices. Fall back to `READ_CALL_LOG` (owner decision 2) |
| The person's name is in the title, the text or the people list | Same fallback |
| WhatsApp marks missed and incoming calls in a way that can be told apart | WhatsApp calls are left out, and the screen says so |
| A Caboose notification is visible while the incoming call screen is up | Slice 2 is dropped |
| The role prompt works for a sideloaded build without the restricted settings step, as the Android 15 source suggests [14] | Add the hint row from [Messages](messages.md), section 3 |

## 3. Slices

Smallest first. Each is its own switch, off by default, and works without the later ones.

| Slice | What the user gets | New permission | Model call | Size |
|---|---|---|---|---|
| 1. Missed-call follow-up | "You missed Sam." One tap opens a text, the dial pad or a reminder | None | None, unless the user asks for wording | Small |
| 2. Note while ringing | The user's own line about Sam, while Sam rings | None | Never | Small, after 1 |
| 3. Unknown numbers | Ring, stay silent or decline. A follow-up afterwards | Call screening role | Never | Medium |
| 4. Busy text | A text the user wrote goes out when a picked person is missed | `SEND_SMS` | Never | Medium. Needs owner decision 3 |

A missed call carries a name and a time and nothing else, so there is little for a model to add. Templates come first. The gateway is used only when the user taps "Write one for me".

## 4. Slice 1: missed-call follow-up

### Flow

```
phone app posts "Missed call" -> picked person? -> hold 2 min -> still missed? -> card -> user taps
```

| Step | Rule |
|---|---|
| Source | The package of the current default phone app, Android's own `com.android.server.telecom`, which posts the fallback notice in [15], or WhatsApp. Any other package is not looked at |
| Is it a missed call | Category `missed_call`, or channel id containing "missed". Never by title words, which change with the language. Ongoing notifications and group summaries are skipped |
| Who | The name equals a picked person's name, ignoring case, outer spaces and invisible direction marks. If the notification carries a `tel:` number, it must also match that person's number, when one is stored |
| Hold | 2 minutes, with the exact alarm the undo window uses. If exact alarms are off, no hold: the card comes at once |
| Dropped in the hold | The phone app's notification is gone (the user called back or cleared it), or the person wrote on WhatsApp or SMS. Then the message draft is the card, and there is no second one |
| Repeat | A second missed call updates the same card: "You missed Sam, 2 calls". The same notice posted again, or one more than 10 minutes old, is not a second call |
| Restart | A restart during the hold ends with no card. The phone app's own notification is still there |
| End | After 4 hours, on a tap, or on Dismiss |

### Card

Channel "Missed calls", default importance, silent between 22:00 and 07:00. Lock screen: "Missed call follow-up", with no name.

| Part | Content |
|---|---|
| Title | "You missed Sam" |
| Text | `12:41, phone. Draft: Sorry, I missed your call. Can I ring you back later?` |
| Actions | **Text**, **Call back**, **Remind me** |
| Body tap | Opens the follow-up sheet. Never sends, never calls |

- **Text** opens the user's SMS app or WhatsApp with the draft in the field. Caboose cannot see whether it was sent and never says "Sent".
- **Call back** opens the dial pad with the number.
- **Remind me** opens the sheet at its reminder row: 30 min, 1 hour, Tonight 19:00. When due: "Call Sam back", with **Call back**, **1 hour** and **Done**. After 19:00 the last choice is "Tomorrow 09:00".
- A person with no number has no Text and no Call back. The card shows **Open phone**, which fires the original notification, and **Add number**.

Android blocks starting a screen from a receiver after a notification tap [16]. Each action opens an activity directly, which writes the log line and hands over.

### Follow-up sheet

A full screen with a Back button. **Remind me** opens it with the reminder row first.

| Row | Content |
|---|---|
| Draft | An editable field. Three chips replace it: "Can I ring you back later?", "What did you need?", "I will call you tonight." |
| Write one for me | One gateway call. Shown only when `Caps.drafting` is true |
| Send with | SMS or WhatsApp. WhatsApp shows only when installed and the number has a country code |
| Remind me | The three times above |
| Buttons | "Open in Messages" or "Open in WhatsApp", and "Call back" |

"Write one for me" follows the message rules: constant system text, and the name and the local time of the call at the tail of the one user turn. The phone number is never sent to the gateway. On any error the template stays, with the line "No draft from your gateway. The short version is ready."

## 5. Slice 2: note while ringing

The user writes one line for a picked person, up to 140 characters: "Ask about the keys. He prefers short calls." When that person rings, Caboose posts it.

| Part | Rule |
|---|---|
| Trigger | A notification from the phone app or WhatsApp with category `call` and Android's incoming call type, matched as in slice 1. The call type exists from Android 12, so older phones have no slice 2 |
| Card | Title "Sam is calling". Text: the note. If one is due: "You asked to be reminded to call him back." No actions |
| Channel | "Call notes", high importance, no sound, so it does not talk over the ring |
| Lock screen | "Note for this call" |
| End | When the call notification goes |
| Empty note | No card |
| Source | Only what the user typed, and the user's own reminder. No memory search, no model and no message content, since there is no time to check it |

## 6. Slice 3: unknown numbers

Caboose asks for Android's call screening role. It then sees numbers that are not in the contacts, before the phone rings. It sees the number, the direction, the time and whether the network verified the number [10].

| Choice | What happens | Default |
|---|---|---|
| Ring | Nothing changes | Yes, also after the role is given |
| Stay silent | No ringtone. The call still shows in the phone app | Suggested |
| Decline | The call is blocked. Android lists it in the call log as blocked [10] | Off, with its own confirm |

The decision is code on the phone, in this order. The first match wins.

| # | Check | Result |
|---|---|---|
| 1 | Outgoing call | Remember a hash of the number for 24 hours |
| 2 | Screening off, paused, or any error | Ring |
| 3 | Number on the "Always ring" list | Ring |
| 4 | The user called this number in the last 24 hours | Ring |
| 5 | Same number, second call within 3 minutes | Ring |
| 6 | Network says the number failed verification, and "Decline faked numbers" is on | Decline |
| 7 | Anything else | The user's choice |

Rules:

- Caboose answers Android first and does everything else afterwards. Target 200 ms. No gateway call, web lookup or disk scan before the answer.
- Every failure ends in Ring. A missed spam call is cheap, a missed hospital is not.
- A declined call gets a card at once. A silenced one gets it when the phone app posts a missed call within 2 minutes, so a call the user picked up after all leaves no card. Without notification access there is no card for silenced calls. The card: "Unknown number, kept silent", with **Text**, **Call back** and **Always ring**. The draft is "I missed your call. Who is this, and what is it about?" This is the only "texted reply" in the slice, and the user sends it.
- Caboose never texts an unknown number by itself. A reply tells a spammer that the number is live.
- The number lives in the card and in memory. The log says "Unknown number, kept silent", with no digits. "Always ring" stores the number because the user asked.

The setup screen says what is lost: "One app can screen calls. If another app does it now, Caboose replaces it." and "Hidden numbers always ring. Android does not show them to Caboose." and "Do not choose Decline if you may be waiting for a call from a doctor or the emergency services."

## 7. Slice 4: busy text

For a picked person, a text the user wrote, sent by Caboose when their call was missed and the user switched Busy on. It is auto-send, so it copies the rules of [Messages](messages.md), sections 8 and 9.

| Control | Spec |
|---|---|
| Busy | A switch with an end: 1 hour, 2 hours, until tomorrow. Never open-ended |
| Text | Required, the user's own words, up to 160 characters. No model writes or changes it |
| Undo | 30 seconds, the same card as messages |
| Caps | One per person in 4 hours, 5 a day in total |
| Sent by | `SEND_SMS`. The card says "Sent as SMS. Your carrier may charge for it." |
| Fails | No signal or no permission: a normal slice 1 card. No retry |

## 8. Consent

| Action | Rule |
|---|---|
| Notification access | The existing grant. Calls has its own switch and its own consent screen, because reading messages was not a yes to calls |
| Reading a person's calls | Per person, off until switched on |
| Text, Call back | The tap is the consent, and the user confirms again in the other app |
| Screening | Android's role prompt, then the choice. Decline has a second confirm |
| Busy text | Off. A confirm that shows the exact text, the person and the end time |
| Auto mode and "Always" | Have no effect here. These cards are not agent tool calls, like the message assistant in [Approvals are the user's to set](../adr/0003-approvals-are-the-users-to-set.md) |
| The agent | Gets no calls tool and no call data. "Text Sam that I am late" keeps using `message_draft` |

Reply help tells the user that Caboose cannot see calls ([Messages](messages.md), section 3). When Calls is in the build that line reads "Calls, unless you turn on Calls".

### Consent screen

Title: "Calls". Lines:

1. "When someone you pick calls and you miss it, Caboose offers a text."
2. "Caboose reads the notice your phone app shows: the name and the time. It cannot hear, answer or record a call."
3. "For 2 minutes after a missed call it also checks whether that person wrote to you, by the sender's name only."
4. "Nothing about a call leaves this phone unless you tap Write one for me."

Buttons: Continue, Not now.

## 9. What each flavor gets

| Slice | `full` | `play` |
|---|---|---|
| 1, 2 | Yes | No. Reading call data through another API appears to break the call log policy |
| 3 | Yes | No |
| 4 | Yes | No. `SEND_SMS` needs a default handler role |
| "Text Sam" in chat | Yes | Yes |

`play` shows no Calls row and holds no call code, screening service or `SEND_SMS` in its manifest. Reasons and sources are in [Google Play policy by feature](../reference/play-policy.md).

## 10. States

Settings has a Calls row of its own. It does not depend on a model, so it stays when the gateway lists none, and only "Write one for me" is hidden.

| State | Lamp | Label | Copy | Action |
|---|---|---|---|---|
| Off | none | Off | "Off. Caboose is not looking at calls." | Turn on |
| Needs access | none | Needs access | "Caboose has no access to notifications, so it does not notice calls." | Turn on access |
| No one added | none | No one added | "On, but no one is added yet. Caboose ignores every call." | Add a person |
| Nothing seen yet | none | Not tried yet | "On for 3 people. No missed call has been seen on this phone yet, so it is not certain that this works here." | Miss a call to check |
| Seen | none | On | "On for 3 people. Everyone else is ignored." | Pause |
| Paused | none | Paused | "Paused until 18:00. No cards." | Resume now |
| Phone app not readable | none | Cannot read calls | "Caboose cannot read the notices of your phone app, so it does not notice calls." | Show details |
| Role held | Green | SCREENING | "Unknown numbers stay silent." | Change |
| Role lost | Amber | ROLE LOST | "Another app screens calls now. Unknown numbers ring." | Ask again |
| Busy on | Amber | BUSY | "Busy until 16:00. Sam gets your text." | Turn off |

"Phone app not readable" shows after three notifications from the default phone app that are neither ongoing nor recognised, with none recognised so far. Details list the phone app's package, the category and the channel id. They hold no name or text.

The page has the order of [Reply help](messages.md#the-page): on or paused, people, "When the card comes" while Android does not allow exact alarms, "Does it work here?", and history behind a row. "Pick from contacts" is the main way to add someone. A number typed as a name gets the warning about [what Android hides](messages.md#what-android-hides), and hidden missed calls are counted for the day and shown under "Does it work here?".

## 11. Copy

| Where | Copy |
|---|---|
| Missed card | "You missed Sam" / "You missed Sam, 2 calls" |
| Actions | "Text", "Call back", "Remind me", "Open phone", "Add number" |
| After Text | "Draft opened in Messages. You press Send." |
| Templates | "Sorry, I missed your call. Can I ring you back later?" / "Sorry, I missed your call. What did you need?" / "Sorry, I missed your call. I will call you tonight." |
| Reminder | "Call Sam back" |
| No country code | "Add the country code to use WhatsApp." |
| Unknown card | "Unknown number, kept silent" / "Unknown number, declined" |
| Decline confirm | "Declined calls do not ring and go to voicemail if you have it. Decline unknown numbers?" |
| Busy confirm | "If you miss Sam before 16:00, Caboose texts: In a meeting, I will call after four." |
| Spoken reply, if asked in chat | "Android does not let an app like this speak in a phone call. I can prepare a text." |

## 12. Data

| Data | Where | Kept |
|---|---|---|
| Switches, per-person settings, number, note, "Always ring" list, reminders | `messages.xml` preferences, next to the allowlist. No database change | Until removed. Not in backups |
| Log: time, person, event | A calls log in the same file, shown on the Calls screen, with the limit and retention of the message log. Separate, so `play` holds no call events | 7, 30 or 90 days |
| Hashes of recent numbers for checks 4 and 5, keyed with a random value made on the phone | Same preferences, since Android may start the app fresh for each call | 24 hours |
| Draft text, unknown caller's number | Memory and the posted card | Until the card ends |

Log events: `Missed call`, `Text opened in Messages`, `Text opened in WhatsApp`, `Dial pad opened`, `Reminder set`, `No card, they wrote to you`, `Kept silent`, `Declined`, `Sent by Caboose`. Debug logs carry hashes and lengths, never names or numbers.

## 13. Contract for a builder

Pure Kotlin, unit tested without a phone. New package `calls/` in `src/full`, with an empty object in `src/play` as `ScreenLane` does.

```
CallNotice   = { pkg, category?, channelId?, callType?, ongoing, groupSummary, names[], tel?, key, at }
CallPerson   = { contactId, name, number?, followUp, ringNote, busyText }
classify(notice, dialerPkg)            -> Missed | Ringing | Ignore | Unrecognised
match(notice, people)                  -> CallPerson?
followUp(person, missedAt, now, originalGone, wroteSince, exactAlarms) -> Wait(until) | Card(count) | Drop(reason)
screen(call, rules, recentOut, recentIn, now) -> Ring | Silent | Decline
smsUri(number, text), waUrl(number, text)?
```

| Note | Detail |
|---|---|
| Listener | `MessageListener` returns early when Reply help is off. The calls hook goes before that check, behind its own switch |
| Number | The text and the dial pad use the number stored for the person, never one from the notification. A caller who fakes Sam's name still gets nothing: the text goes to the real Sam |
| Response | Silent is `setSilenceCall(true)`. Decline is `setDisallowCall(true)` and `setRejectCall(true)`, and keeps the call log entry and the notification |
| Prompt prefix | Not touched. No tool, no system prompt change |

### Test vectors

Dialer is `com.example.dialer`. Sam is picked, number `+15550100`.

| # | Case | Input | Expect |
|---|---|---|---|
| 1 | Category | Dialer, `missed_call`, title "Missed call", text "Sam" | Missed, Sam |
| 2 | Channel only | Dialer, no category, channel `TelecomMissedCalls`, text "Sam" | Missed, Sam |
| 3 | Other language | Title "Verpasster Anruf", category `missed_call`, text "sam " | Missed, Sam |
| 4 | Title words only | No category, channel `general`, title "Missed call" | Unrecognised |
| 5 | Other app | `com.example.game`, `missed_call`, "Sam" | Ignore, nothing logged |
| 6 | Not picked | `missed_call`, "Alex" | Missed, no match, no name logged |
| 7 | Part of a name | Text "Sam Smith" | No match |
| 8 | Number differs | "Sam", `tel:+15550199` | No match |
| 9 | Ongoing | `call`, call type ongoing | Ignore |
| 10 | Ringing | `call`, call type incoming, "Sam" | Ringing, Sam |
| 11 | Hold | Missed at 0 s, now 60 s | Wait until 120 s |
| 12 | Cleared in the hold | Original gone at 60 s | Drop, no card |
| 13 | Wrote in the hold | WhatsApp from Sam at 90 s | Drop, "No card, they wrote to you" |
| 14 | No exact alarms | Missed at 0 s | Card at once |
| 15 | Twice | Missed at 0 s and 200 s | One card, count 2 |
| 16 | SMS link | Text "Yes & no?" | `smsto:` holds the number only, the text is an extra, unchanged |
| 17 | WhatsApp link | `+1 555-0100`, "Yes & no?" | `https://wa.me/15550100?text=Yes%20%26%20no%3F` |
| 18 | No country code | `0555 0100` | No WhatsApp link |
| 19 | Reminder choices | 19:30 | 30 min, 1 hour, Tomorrow 09:00 |
| 20 | Unknown, silent | Number not listed, choice Silent | Silent |
| 21 | Repeat | Same number at 0 s and 170 s | Silent, then Ring |
| 22 | Repeat, late | Same number at 0 s and 181 s | Silent twice |
| 23 | Called earlier | Outgoing 23 hours ago | Ring |
| 24 | Called long ago | Outgoing 25 hours ago | The user's choice |
| 25 | Error | The rules throw | Ring |
| 26 | Faked number | Failed verification, switch on, choice Ring | Decline |
| 27 | Faked, always ring | Failed verification, on the Always ring list | Ring |
| 28 | Busy cap | Two missed calls from Sam, 1 hour apart | One text, then a normal card |
| 29 | Busy over | Missed at 16:01, Busy until 16:00 | Normal card |

## 14. Accessibility

The rules in [Messages](messages.md), section 14, apply. In addition:

- The missed card reads "You missed Sam at 12:41. Draft: Sorry, I missed your call. Can I ring you back later? Actions: Text, Call back, Remind me".
- The call note makes no sound and takes no focus, so it does not cut off TalkBack reading the caller's name.
- The screening choices are a radio group with the consequence in each label.

## 15. Acceptance checklist

Slice 1

- [ ] With Calls off, no notification from the phone app is parsed.
- [ ] A missed call from a person who is not picked gives no card, no log line and no stored name.
- [ ] A missed call from Sam gives one card after 2 minutes, and none if the user called back first.
- [ ] No tap in Caboose sends a text or places a call. Both end in the other app, waiting for the user.
- [ ] No Caboose text says "Sent" for a handed-over draft.
- [ ] The card works with the gateway down. No request leaves the phone unless "Write one for me" is tapped, and that request holds no phone number.
- [ ] A person without a number gets no Text and no Call back.
- [ ] The lock screen shows no name.
- [ ] The `play` manifest and code hold nothing from `calls/`.

Slice 2

- [ ] The note shows within 1 second of the ring and goes when the ring ends.
- [ ] No note means no card.

Slice 3

- [ ] With the role held and the choice on Ring, the phone rings as before.
- [ ] The answer to Android is given before any other work. An exception ends in Ring.
- [ ] Losing the role shows ROLE LOST and stops all claims of screening.
- [ ] Decline cannot be chosen without its confirm.

Slice 4

- [ ] Busy always has an end and stops by itself.
- [ ] The text sent is byte for byte what the user wrote.
- [ ] Undo, pause and restart all end in no send.

## 16. Open questions for the owner

1. **Is slice 1 worth building first?** Recommended yes, after a short check on a phone of what the phone app's and WhatsApp's notifications carry. It needs no new permission and no model.
2. **If the phone app's notices cannot be read, may `full` ask for `READ_CALL_LOG`?** Recommended yes, as a fallback only. It is certain, but it opens the whole history.
3. **May Caboose send an SMS by itself (slice 4)?** [Messages](messages.md) says it never starts a conversation and has no SMS auto-send. Busy text breaks both, within limits. Recommended: decide after slice 1 has been used for a while.
4. **Screening default once the role is given.** This design says Ring until the user chooses, and suggests Stay silent.
5. **Does Caboose want to be the phone's assistant app?** It is the only role that fits it and could open SMS and call log access on Play, after a review.

## Sources

1. [`AudioManager`, Android 15 source](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android15-release/media/java/android/media/AudioManager.java), `getCallUplinkInjectionAudioTrack`
2. [Platform permissions, Android 15 source](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android15-release/core/res/AndroidManifest.xml)
3. [`MediaRecorder.AudioSource`](https://developer.android.com/reference/android/media/MediaRecorder.AudioSource)
4. [Sharing audio input](https://developer.android.com/media/platform/sharing-audio-input)
5. [Permissions and APIs that access sensitive information](https://support.google.com/googleplay/android-developer/answer/9888170)
6. [`InCallService`](https://developer.android.com/reference/android/telecom/InCallService)
7. [Capture video and audio playback](https://developer.android.com/media/platform/av-capture)
8. [`Manifest.permission`](https://developer.android.com/reference/android/Manifest.permission)
9. [`VisualVoicemailService`](https://developer.android.com/reference/android/telephony/VisualVoicemailService)
10. [`CallScreeningService`](https://developer.android.com/reference/android/telecom/CallScreeningService) and [Screen calls](https://developer.android.com/develop/connectivity/telecom/dialer-app/screen-calls)
11. [`Notification`](https://developer.android.com/reference/android/app/Notification)
12. [Common intents](https://developer.android.com/guide/components/intents-common)
13. [WhatsApp click to chat](https://faq.whatsapp.com/5913398998672934)
14. [`EnhancedConfirmationService`, Android 15 source](https://android.googlesource.com/platform/packages/modules/Permission/+/refs/heads/android15-release/service/java/com/android/ecm/EnhancedConfirmationService.java)
15. [`MissedCallNotifierImpl`, Android 15 source](https://android.googlesource.com/platform/packages/services/Telecomm/+/refs/heads/android15-release/src/com/android/server/telecom/ui/MissedCallNotifierImpl.java)
16. [Behavior changes in Android 12](https://developer.android.com/about/versions/12/behavior-changes-12)
