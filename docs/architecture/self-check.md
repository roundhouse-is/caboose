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

The check must never make a right event wrong: a fault that it misses costs one Undo, a correction of something right costs trust. So code says that something is wrong only where that is certain. Everything else that looks odd is a doubt.

| Certain, found by code | When |
|---|---|
| One thing several times on one day | The same title at the same start, or the same title at times of which the words have only one |
| Another start or end | The words give this very event one time, and the call has a time that they do not have at all |
| Another day | The words name one single day, and it stands with this event |
| An event with no end, when the words give a span for this very event, such as "the party is from 3 to 5 pm". It would get an hour | The start of the span stands with this event, as a time does |

A day or a time belongs to an event only when nothing but small words stands between it and a word of the title: "the cello lesson is on Thursday 7 January, 16:15". In "Add gym tomorrow, school ends at 13:00" the time belongs to the school.

A span that stands elsewhere gives this event no end: "pick up the parcel at 9, the shop is open 9 to 1" has none. Words that count from a time, such as "in two weeks", "20 minutes for the way" or "2 hours ahead", make no day and no time certain either: the person counts from the time that the words have. Both are doubts.

The person's own words may also give one event two times in one part of a sentence, which are no span: "Tennis at 16:00 on Friday, sorry, 17:00". Code cannot tell which one they mean, and both calls are a doubt. No list of words decides it: only the two times and where they stand. It is no doubt when something else of the answer has the other time: the end of this call, another call of the same answer, or an event that this turn added on the same day ("Ben at 14:00 and Lena at 14:30" are two calls, and each has one of the times). "Tennis at 16:00, it ends at 17:00" with a call that has no end stays a doubt, since code knows an end only in a span such as "16:00 to 17:00".

A doubt goes to the decision model as one question, for at most 2 s: is there a clear mistake, none, or can it not be told. Only a clear mistake goes back. Without a decision model a doubt passes.

These are never doubted:

- A reminder. To pay, pack, learn or answer comes before the event, on a day of its own
- An act whose title says that it is for, before or after something
- Words with a time zone. No model that was tried works one out well. A zone moves an event by one day at most, so a day further away than that is doubted

## What happens then

| Case | Result |
|---|---|
| Everything fits | Nothing is seen, and no model is asked |
| The model is asked | The steps say "Checking the day and the time" |
| It does not fit | The call goes back with what is wrong. Nothing is written. The step says "corrected" with the reason |
| The model makes the same call again | It is done. The check can be wrong, and the model has now been told |
| The model stays with a start or an end that is certainly wrong | It is written as called. The card says what the source has, and **Make it 16:15** changes it with one tap. The note goes when the person sets the time themselves. Where approvals ask, the card that asks says it as well, as it does for a day, and it asks nothing more than it did |
| The model stays with a day that is certainly wrong | The card asks first, also in auto mode, see [where auto mode asks](../adr/0003-approvals-are-the-users-to-set.md#where-auto-mode-asks) |
| The model stays after a doubt only | It is written as called, and nothing is said or asked |

A turn sends at most 3 calls back, and each only once. An event that the model names a little otherwise, when one name has all the words of the other, such as "Extra cello lesson" after "Cello lesson", is the same one once a round has gone by. The calls of one round all go back together. A call that went back counts as nothing done, so [an answer that claims it](realtime-voice.md#a-promise-without-a-call) is still found out. It is also no earlier look at the day: the look for an event of the same name on the day that a call asks for comes once in a turn, and a call that went back does not use it up.

These are never held up:

- A start near the minute of the clock that a source or the answer before names. Without one, and with no digit in the message, that minute counts as a guess, and the person is asked for the time
- A yes to a time that the answer before had, such as "Shall I put in 16:00?"
- A time that the person chose on a card
- A message with a photo, whose words only the model has read, or one that names no day and no time within two messages after such a photo. Only one thing that came several times is found there
- A run of the timetable, which has nobody to ask, never asks about the day

## How good it is

`act-check.json` holds 188 invented calls that were made for this, in German and English, 124 of them right. One half was used to write the rules. The other half was written by somebody who had not seen the rules, and was tried only when they were done:

| The half kept aside | Right ones sent back | Wrong ones found by code | Wrong ones found by the decision model |
|---|---|---|---|
| Without a decision model | 0 of 64 | 5 of 34 | |
| With a small one, `clef-flash` | 0 of 64 | 5 of 34 | 9 of 34 |
| With a second one, `d1-omni-2b` | 0 of 64 | 5 of 34 | 1 of 34 |

In the half that the rules were written with, no right one of 60 went back, and code found 13 of 30 wrong ones. Rules that find more were taken out again, since they also stopped right calls: code alone stopped 34 of the 124 before.

These numbers were measured on the first 188 calls. The file holds more now, and the rules changed with them: the later calls were checked by code alone, and not one was run with a decision model. The doubt for two times of one event is not measured at all. It costs one question to the decision model for each right call that has two times in one part of a sentence of the person's words, and how the models answer to them is not known yet. A new run is to follow.

A right call that goes back costs a round, so what is not certain passes. The decision model took 0.7 s in the middle and under 1 s at most.
