---
type: Architecture
title: Acts are checked before they are written
description: How a day, a time or a thing that came twice is found in a call before the event or reminder is set, what goes back to the model, when the decision model is asked, and what the person sees of it.
status: stable
tags: [agent, calendar, reminders, tools, approvals]
---

# Acts are checked before they are written

Code: `agent/ActCheck.kt` on Android and `Agent/ActCheck.swift` on iPhone, called from the loop before a card is made. Both run the cases of `act-check.json`.

A model that has read the older events of a series takes their time for a new one, or adds the new one once with each time. So `calendar_add` and `reminder_add` are held against the words that they come from before anything is asked or written.

## What is compared

| Words | When |
|---|---|
| The message | Always, without what it quotes |
| Mails, pages and papers that this turn read | Always |
| The two messages before, and what was read for them | Only when the message names no day and no time, such as "put it in" |
| The person's own calendar, reminders and saved chats | Never. They are where a wrong time comes from |

| Found | By |
|---|---|
| One thing several times on one day, at times that meet | Code |
| A start or an end that is not in the words, when the words give the day one time | Code |
| An event with no end, when the words have one for its start, such as "3 to 5 pm". It would get an hour | Code |
| A day that is not in the words, when they name one | Code |
| A day or a time in words that code cannot read for sure, such as "well before it" | The decision model, once, for at most 2 s |

What code finds is certain enough to send the call back. In every other case it says nothing: two times for a day, a time zone, "an hour before", a day that moved. Without a decision model only the code looks.

## What happens then

| Case | Result |
|---|---|
| Everything fits | Nothing is seen, and no model is asked |
| The model is asked | The steps say "Checking the day and the time" |
| It does not fit | The call goes back with what is wrong. Nothing is written. The step says "corrected" with the reason |
| The model makes the same call again | It is done. The check can be wrong, and the model has now been told |
| It was a wrong start or end | The card of the event says what the source has, and **Make it 16:15** changes it with one tap |
| It was a wrong day | The card asks first, also in auto mode, see [where auto mode asks](../adr/0003-approvals-are-the-users-to-set.md#where-auto-mode-asks) |

A turn sends at most 3 calls back, and each only once. A call that went back counts as nothing done, so [an answer that claims it](realtime-voice.md#a-promise-without-a-call) is still found out.

These are never held up:

- A start near the minute of the clock that a source or the answer before names. Without one, and with no digit in the message, that minute counts as a guess, and the person is asked for the time
- A yes to a time that the answer before had, such as "Shall I put in 16:00?"
- A time that the person chose on a card
- A message with a photo, whose words only the model has read. Only one thing that came several times is found there
- A run of the timetable, which has nobody to ask, never asks about the day

## How good it is

On 53 calls that were written after the code was done and that nobody had tried before, 28 of them wrong:

| | Wrong ones found | Right ones sent back |
|---|---|---|
| Code alone | 16 of 28 | 0 of 25 |
| With a small decision model, asked only where code cannot tell | 19 of 28 | 0 of 25 |
| With a second one | 18 of 28 | 0 of 25 |

A right call that goes back costs a round, so what is not certain passes. The decision model took 0.4 s in the middle and 1.9 s at most.
