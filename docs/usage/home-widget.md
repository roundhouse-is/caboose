---
type: Guide
title: Home-screen widget
description: The 4x2 widget with the next scheduled run, a text entry and a voice entry, and the states it shows. On iPhone a widget and buttons for Control Center and the Lock Screen.
status: stable
tags: [android, ios, widget, surfaces]
---

# Home-screen widget

Add "Caboose" from the launcher's widget list. The default size is 4x2. It follows the system light or dark setting and uses the fixed Caboose colours.

| Part | Tap result |
|---|---|
| Top count line (when **Your turn** count > 0): `Your turn: N` or `Your turn: N, M overdue` | Timetable (**Your turn**); hidden when count is 0 and never shows item words |
| Top area: the next booking of today with its kind and its time, from 18:00 also a flight, a return or a check-out of tomorrow, else the next run, its day and time, and how long until it | Timetable |
| `Ask Caboose` field | A new chat with the keyboard up. A message you had not sent yet is still there |
| Red arch button (`Talk to Caboose`) | Live opens and listens. Nothing is recorded before the Live screen is up and ON AIR shows |

## States

| State | Top area | Bottom area |
|---|---|---|
| Something booked is next today | `TODAY`, time and kind such as `11:30 Pick-up` | entry and voice |
| In the evening, a flight, a return or a check-out is tomorrow | `TOMORROW`, time and kind such as `06:00 Flight` | entry and voice |
| Next run | `NEXT RUN`, name, day and time, relative time | entry and voice |
| Last run failed | red lamp, `FAILED`, name, `Open to retry` | entry and voice |
| No runs | `No runs scheduled`, `Add one` (opens Timetable) | entry and voice |
| All runs paused | `The timetable is paused` | entry and voice |
| Not set up | `Set up Caboose` | one `Open Caboose` button |
| Nobody can hear, or nobody can speak | as above | entry only, full width |

The voice button follows the same rule as the Live tab: it is drawn only when the server has what Live needs. Nothing is hidden until the model list has loaded.

## Size and privacy

- A widget one row high shows only the entry row, in the middle. The run shows as soon as there is room for its name, and the relative-time line when there is room for that too. Larger text needs more room. When the text size of the phone changes, the widget follows within seconds, also when Caboose is not open.
- On the lock screen the run name reads `Scheduled run`. Chat text never appears in the widget.
- A booking shows its kind and its time only: never its name, place or number. An appointment of Your health reads `Appointment`, and what is to do there is only in the count.
- The widget makes no network call. It reads the automation list and the [list by day](timetable.md#the-list-by-day) on the phone and refreshes when one of them, the setup state or the text size changes, when the next booking changes, and about once an hour. Nothing of Caboose keeps running for that: Android watches the text size and starts the app when it changed.

## On iPhone

Hold an empty place of the home screen, tap **Edit**, **Add Widget** and look for Caboose. It comes in two sizes with the three action buttons, plus a count-only **Your turn** button (`Your turn: N` or `Your turn: N, M overdue`) on top whenever items wait for your OK, are overdue or are due today. Tapping that line opens **Timetable**; it stays hidden at zero and never carries item text. The next booking stands above it with its time and kind, such as `11:30 Pick-up` or, the evening before, `Tomorrow 06:00 Flight`, and changes by itself when it is over.

| Button | Opens |
|---|---|
| **New chat**, or **Ask Caboose** in the wide one | A new chat with the keyboard up. A message you had not sent yet is still there |
| **Live** | [Live](voice.md) in a new chat. When your server has no models for it, a new chat opens and says so |
| **Last chat** | The chat you used last, or a new one when there is none |

The same three are buttons of their own for Control Center, for the Lock Screen and for the Action button: choose **Caboose** where iOS lets you add one. On a locked iPhone you unlock it first.

The widget shows no name of a chat and no word from one, and it does not contact your server. Of a booking it knows the time and the kind, nothing else.
