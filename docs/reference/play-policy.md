---
type: Reference
title: Google Play policy by feature
description: What Google Play says about each sensitive permission and API Caboose uses or could use, with a verdict and the flavor it belongs in.
status: draft
tags: [play, policy, permissions, flavors]
---

# Google Play policy by feature

Read on 12 December 2026 from Google's own pages, linked at the end. This is a reading of the policy, not a ruling: only a Play review decides. Flavors are described in [Build flavors](../architecture/build-flavors.md).

| Verdict | Meaning |
|---|---|
| Fine | No form found. The ordinary rules on user data still apply |
| Declaration | Allowed in `play` after a Play Console form, and a review that can refuse it |
| `full` only | Play forbids it for an app like Caboose, or the risk of removal is not worth it |

## Verdicts

| Item | In the app today | Verdict | Why |
|---|---|---|---|
| Call log (`READ_CALL_LOG`, `WRITE_CALL_LOG`, `PROCESS_OUTGOING_CALLS`) | No | `full` only | Only an app registered as the default Phone or Assistant handler may declare them, even as placeholder text in the manifest [1] |
| SMS (`SEND_SMS`, `READ_SMS`, `RECEIVE_SMS`) | No | `full` only | Same rule, with the default SMS, Phone or Assistant handler [1][2] |
| Opening a text draft or the dial pad (`ACTION_SENDTO`, `ACTION_DIAL`) | Text draft yes (`message_draft`), dial pad in `full` | Fine | No permission. The user presses Send or Call in their own app [3] |
| Notification listener on the phone app (missed and incoming calls) | `full` only, missed calls, off by default | `full` only | Policy: "You may not use alternative methods (including other permissions, APIs, or third-party sources) to derive data attributed to Call Log or SMS related permissions" [1]. A listener that reads missed calls fits that sentence |
| Notification listener on SMS apps | `full` only | `full` only | The same sentence. "SMS or phone notification enhancement and alerts" is also on the list of uses that do not qualify for the permissions [2] |
| Notification listener on WhatsApp and mail apps | `full` only, since a declared listener blocks downloads to the phone | Fine, with disclosure. Unconfirmed | No rule that names notification access was found on the pages read. The User Data policy applies: a disclosure inside the app, right before the request, with a clear yes [4] |
| Call screening role (`ROLE_CALL_SCREENING`) | No | `full` only, by choice | No rule that names the role was found. It hands the app caller numbers, so the sentence above may apply. Spam blocking is an exception case for the call log permission, which the role does not need [2] |
| Default phone app (`ROLE_DIALER`) | No | Declaration, not proposed | Allowed only when calling is core to the app and its listing [2][5]. Caboose is not a phone app |
| Default assistant app (`ROLE_ASSISTANT`) | No | Declaration | The one handler that fits what Caboose is. It makes SMS and `READ_CALL_LOG` eligible, "subject to Google Play review and approval" [2] |
| Accessibility service | Scaffold in `full`, absent from `play` | `full` only | Not allowed for "an app that autonomously initiates, plans, and executes actions or decisions", nor for recording remote call audio [1][6] |
| Foreground service, microphone (Live) | Yes | Declaration | Each type needs a description, the effect of an interruption, and a video [7] |
| Foreground service, special use (`mail_idle`) | Yes, off by default | Declaration, weak case | Same form, with a free-text use case that is reviewed [7][8]. The work must be one the system cannot defer without harm [9], and mail already has a polling path |
| Foreground service, data sync (finishing an answer, and a research) | Yes. An answer: only while the app is off the screen and it is being written. A research: from the tap on **Start** to its report, with **Cancel** on its notice, and not while it waits for the server | Declaration | Fits the listed use "Network transfer: upload or download", which names "server side processing" that the user starts [7]. It must be started by the user, be noticeable, be possible to stop, and run only as long as needed [9] |
| Foreground service, short (`shortService`) | Yes, while a sign-in page is open in the browser | Fine | The type needs no permission of its own, ends after about three minutes and cannot restart itself [8]. No form found for it |
| Sign-in page of a service that also sells credit | Yes, OpenRouter | Ask before release | Sign-up flows that lead to another way to pay are named as not allowed [19]. `play` links to no page that takes money and says the place in words, which is allowed [20] |
| Exact alarms (`SCHEDULE_EXACT_ALARM`) | Yes | Fine | Policy names it as the alternative to the restricted one. The user grants it [1] |
| Exact alarms (`USE_EXACT_ALARM`) | No | Do not add | Only for alarm, timer and calendar apps [1] |
| Full-screen intent | No | Do not add | Granted by default only to alarm and calling apps [1] |
| Contacts (`READ_CONTACTS`) | Yes, asked when first needed (in both `play` and `full`) | Declaration | From 27 January 2027, an app targeting Android 17 or later must use the Contact Picker or declare why it cannot [1][10]. The picker needs no permission [3], but cannot answer a spoken or typed lookup by name, nickname or relation (for example "check my contacts for mom's birthday") without forcing a manual pick. `targetSdk` is currently 36; add the Play Console declaration before targeting API 37 |
| Calendar (`READ_CALENDAR`) | Yes, asked when first needed | Fine | Named only as an example of a permission to request at runtime "with a runtime request and a clear explanation" [1]. No form found |
| Calendar (`WRITE_CALENDAR`) | Yes, asked when the first event is to be added | Fine | In the same permission group as reading and under the same rule: a runtime request with a clear reason [1]. No form found. Android asks no second time when reading is allowed, so the question of the app itself is what tells the person |
| Location, while in use (`ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`) | Yes, asked when first needed | Declaration | Every app with the precise permission must say in the Play Console why the approximate one or the location button is not enough, with compliance due on 27 January 2027 [10][18]. The case for Caboose: distances on foot, "where did I park" and following a trip need the exact position |
| Location button (`onlyForLocationButton`) | No | Needed when the app targets Android 17 | From API 37 the button is the required way for one-time precise requests [18]. A question in a chat is one, following a trip is not. The app targets API 36 |
| Foreground service, location (`trip_follow`, and the way to a booking after **Directions**) | Yes, started by the user. After **Directions** it looks every few minutes, with a notice, for at most 2 hours, and compares the position on the phone only | Declaration | Allowed when the access "continues a direct, user-initiated action in the app" and the service stops right after it [10]. Reviewed apart from the permission [18], with the description and video of every type [7] |
| Background location (`ACCESS_BACKGROUND_LOCATION`) | No | Do not add | Only for a benefit tied to the core of the app, after a declaration and review [10]. See [Location](../design/location.md) |
| AI-generated content | Yes | Ask before release | A generative app must let the user report or flag offensive output without leaving the app [11]. "Report this answer" shows the report in the app and opens a mail draft to the makers, or a share. The mail app sends it, so the last tap is outside Caboose |
| Python and JavaScript sandbox | Yes | Fine | The ban on downloaded executable code exempts code in a virtual machine or interpreter with only indirect access to Android APIs [9] |
| Google ML Kit Document Scanner | Yes, on by default, off in Settings | Fine | Runs on-device inside Google Play services and needs no extra app permission. Images stay on the phone; non-image usage data goes to Google and must be disclosed in Data safety [17], see [Privacy answers for the stores](store-privacy-answers.md#google-play-data-safety) |
| Google ML Kit Translation | Yes, on by default, off in Settings | Fine | Runs on-device through Google Play services after a one-time per-language model download (around 30 MB), with no extra app permission. No form text leaves the phone after download; non-image diagnostics and usage data go to Google and must be disclosed in Data safety [17], see [Privacy answers for the stores](store-privacy-answers.md#google-play-data-safety) |

## The data sync declaration

What the form in the Play Console asks for [7], and what is true for Caboose.

| Field | Answer |
|---|---|
| What uses it | The user sends a message and leaves the app. The service lets the answer arrive, then ends |
| If Android starts it later | Android has closed the network of the app by then, so the answer is cut off after a few seconds |
| If Android interrupts it | The answer is cut off. The part that came is kept, and the user can go on from there |
| Use case | Network transfer: upload or download |
| Video | Send a message with a long answer, go to the home screen, show the notice with Stop, show "Answer ready", tap it |

For transfers over a network that the user starts, Google recommends a user-initiated data transfer job over this type [7]. A reviewer may ask why Caboose does not use one: it needs Android 14, and the app supports Android 10.

Android ends the service after six hours in 24 for an app that targets Android 15 [21].

## Notes

**Location in the Data safety form.** The position leaves the phone for the gateway, so the form lists both "Approximate location" and "Precise location" as collected, for app functionality, optional, and not for advertising or analytics [17]. The address lookup of Android also gets the coordinates. On most phones that is a service of Google. For the time to leave, Transitous gets the start and the place of the booking, rounded to about 100 m, the time and the way of going. The start is the position, a stay or the booking before. The app asks by itself, so the safe answer for the approximate location is also "shared". With **Reminders** of a folder off it asks only after a tap. The store listing and the privacy policy must name the use.

| | `play` | `full` |
|---|---|---|
| Permissions in the manifest | Precise and approximate, foreground service of the type location | The same |
| Play Console | Declaration for precise location, declaration for the foreground service, Data safety | None, since it is not on Play |
| In the app | The reason is shown before Android asks, as the User Data policy wants [4] | The same |

**Data sent to the gateway.** Google states that the User Data rules cover third-party AI integrations [12]. Calendar events that leave the phone for a gateway count as collected "Calendar events" in the Data safety form [17]. Message text that leaves the phone for a gateway needs the in-app disclosure and an entry in the Data safety form, even when the user owns the gateway.

**Exceptions.** Play lists a temporary exception for device automation, "apps that enable the user to automate repetitive actions across multiple areas of the OS", which covers SMS and call log permissions [2]. Caboose has a timetable and rules, so a request is possible. It must be core to the app, with no other way to do it.

**Sideloaded builds.** Play policy does not bind `full`, but two Android mechanisms do.

| Mechanism | Effect on `full` |
|---|---|
| Restricted settings | Android can refuse notification access, accessibility, overlay, SMS permissions and the phone and SMS roles to a sideloaded app until the user opens App info and allows restricted settings. In Android 15 source the list does not hold the call log permission or the call screening role [13][14] |
| Developer verification | Began on 30 September 2026 in four countries and for participating stores, worldwide in 2027. An unregistered app then needs a one-time advanced flow on the phone [15][16] |

## Checked and not found

- A Play Console form or a named policy for notification access.
- A named policy for the call screening role.
- Any statement that the owner of a gateway is or is not a third party.

Ask Play support in writing before a store build relies on any of these.

## Sources

1. [Permissions and APIs that access sensitive information](https://support.google.com/googleplay/android-developer/answer/9888170)
2. [Use of SMS or Call Log permission groups](https://support.google.com/googleplay/android-developer/answer/10208820)
3. [Common intents](https://developer.android.com/guide/components/intents-common)
4. [User Data](https://support.google.com/googleplay/android-developer/answer/10144311)
5. [Permissions used only in default handlers](https://developer.android.com/guide/topics/permissions/default-handlers)
6. [Use of the AccessibilityService API](https://support.google.com/googleplay/android-developer/answer/10964491)
7. [Foreground service and full-screen intent requirements](https://support.google.com/googleplay/android-developer/answer/13392821)
8. [Foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types)
9. [Device and Network Abuse](https://support.google.com/googleplay/android-developer/answer/16559646)
10. [Preview of the sensitive permissions policy](https://support.google.com/googleplay/android-developer/answer/16909972)
11. [AI-Generated Content](https://support.google.com/googleplay/android-developer/answer/13985936)
12. [Policy announcement, 15 July 2026](https://support.google.com/googleplay/android-developer/answer/17134731)
13. [Restricted settings, Android Help](https://support.google.com/android/answer/12623953)
14. [`EnhancedConfirmationService`, Android 15 source](https://android.googlesource.com/platform/packages/modules/Permission/+/refs/heads/android15-release/service/java/com/android/ecm/EnhancedConfirmationService.java)
15. [Android developer verification](https://developer.android.com/developer-verification)
16. [Developer verification FAQ](https://developer.android.com/developer-verification/guides/faq)
17. [Data safety section](https://support.google.com/googleplay/android-developer/answer/10787469)
18. [Location permissions and minimum scope](https://support.google.com/googleplay/android-developer/answer/17033915)
19. [Payments](https://support.google.com/googleplay/android-developer/answer/9858738)
20. [Understanding the payments policy](https://support.google.com/googleplay/android-developer/answer/10281818)
21. [Foreground service timeouts](https://developer.android.com/develop/background-work/services/fgs/timeout)
