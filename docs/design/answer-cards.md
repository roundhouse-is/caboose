---
type: Design
title: Answers you can use
description: Which results in a chat are drawn as a card, who draws it, what the model is told, and how a card behaves in old chats, copies, speech and backups.
status: stable
tags: [design, chat, cards, tools, reminders, calendar, contacts, android, ios]
---

# Answers you can use

A lookup leaves facts. The app draws a card from those facts under a short answer, and the person acts on the card. The model writes only the sentence. [Weather](weather.md) goes the same way.

Code: `cards/`, `remind/ReminderChange.kt` and `ui/AnswerCards.kt` on Android, `Cards/` and `UI/AnswerCards.swift` on iPhone. Both run the cases of `android/app/src/test/resources/answer-cards.json`: rows, folding, free time and names in several languages.

## Which results get a card

| Result | Tool | On the card | A tap |
|---|---|---|---|
| Reminder | `reminder_add` | Day, time, words | Undo or Take it out, Change the time, Set it again |
| A day or a week | `calendar_read` | Entries in order, free time between two entries | Opens the event or folder. Free time goes into the text box |
| One booking | `calendar_read`, asked with words | The card of the trip page itself | Tickets, Directions, the trip |
| Mails found | `email_search` | Subject, sender, day, at most 10. Those that the answer names come first | Opens the mail, with **Ask about it** and **Add to a folder** |
| A price watch | `shop` | What is watched, and the cheapest price now | **Undo** on the day it began, **Open the watch** |
| Contact | `contacts_read` | Numbers and addresses. Rows to pick when several match | Call, Write, Directions |
| A place | `location_read` | Name and address, never the distance | Directions |

These stay as they are: charts, tables, departures, approvals with Undo, bills, letters, doctors, shopping, message drafts, media, progress cards and receipts of memory and settings. A form for missing facts is designed and not built.

These stay text: explanations, web answers, past chats, code, health values, phone state. The Android alarm and timer belong to the clock app, so the app offers no Undo for them.

## Who draws it

| | The app | The model, by `ui_show` |
|---|---|---|
| When | A tool has the facts | No tool has them |
| Facts | From the tool result | Checked for form only |
| Fails to | The answer in words | One more try, then words |

The card is a typed field on the step, saved with the step, like `weather`. An older version ignores the field and shows its text. A scheduled run, a helper and a side question draw no card.

## What the model is told

The list of tools and their texts are as before. Only when a card is drawn from a lookup, its result ends with one sentence of about 50 tokens: "The person sees these on a card under your answer and can open each one. Answer in one or two sentences with what was asked. Do not list them again and do not call ui_show for them." A live talk does not get it, because nothing is on the screen there.

Measured on 12 questions about a day, a week, a booking, contacts and a place, three times each, without and with the sentence:

| Model | Answer holds what was asked | Answer lists the rows |
|---|---|---|
| Qwen 3.5, 9B | 34 of 36, then 36 of 36 | 13 of 24, then 12 of 24 |
| Gemma 4, 26B | 36 of 36, then 36 of 36 | 12 of 24, then 11 of 24 |

So no answer is lost, and models that list a day go on listing it. The folding in code is what keeps the rows from standing there twice.

What the person changed on a card since their last message goes at the end of the next one: "[On the card in this chat the user changed: The reminder "Take the cake out" is set for Sat 26 Dec 2026, 17:00.]" The start of the request stays the same.

## A correction changes the reminder

"No, at 5" after a reminder was set means that reminder. Models answer it with a second call of `reminder_add`, so the app finds out before the question whether the new call takes the place of one that the last three answers have set. The [decision model](../architecture/model-routing.md) gets two questions for each: is it a correction, and is one more wanted. The first must be at least 0.5 and above the second. With no decision model on the server, the chat model for short jobs answers with one word. In doubt it is one more, because a reminder too many is seen and one too few is missed. The question to the person and the receipt then say "Change the reminder".

| Model, 22 messages in English, German and French | One question | Two questions |
|---|---|---|
| `decision-small` | 12 right | 22 right |
| `decision` | 18 right | 21 right |

Without a decision model the small chat model gets both questions, and only a yes to the first with a no to the second moves the reminder. It has room to think: one that thinks first says nothing in a few tokens. Measured on 16 messages, asked as the app asks:

| Small chat model | Right | Moved wrongly |
|---|---|---|
| Qwen 3.5, 9B | 12 | 0 |
| Gemma 4, 26B | 15 | 0 |
| Qwen 4, 35B, thinks first | 15, and no answer at all with 8 tokens | 0 |

What is wrong is then one reminder too many, which the person sees. In one turn each reminder is replaced once at most: "No, cake at 5 and bread at 7" moves one and adds one.

**Undo** stands on the button only where a tap gives back how it was, also when that was no time. Where the earlier time is over, or a change was undone already, the button says **Take it out**.

On iPhone the card is the entry in Reminders: another time or words that the person gave it there are shown, and a ticked one says so.

## Free time

Code works it out, never a model: the time between the end of what came before and the next start on the same day, from 30 minutes. There is none when a part was not read, such as a calendar that did not answer, when the days were asked for with words, in a temporary chat, and when an entry has the clock of another place. All-day entries, events marked as free, and reminders take no time.

Many entries have no end: an appointment from a mail or a letter never has one, and a ticket may not say when it arrives. No free time is offered right after such an entry. The day goes on after the next entry that starts later and has an end, since the person is there by then. A journey goes on until the next journey: a call at ten can be on the ferry that left at nine.

## Rules

| Case | Rule |
|---|---|
| A list of a day, mails or contacts, and the answer changed something | Not under the answer. It is in the steps, behind **Show them** |
| The same kind of list was looked up twice | Only the last one is shown. The others are in the steps |
| One kind of lookup in the answer | Its card is open |
| Several kinds | Each is one line that opens. Weather and reminders stay open |
| The answer names every row with its own time | Code compares the words and times and folds the card to one line. With a time that is missing, wrong or not understood it stays open, and so does a card of several days where a date is missing |
| More than three | Three are drawn: reminders and weather first, then the last lookups |
| Long lists | Five rows, then "Show 9 more". Of more than 60 the card says how many it does not have, and **Open the calendar** goes to the last day it shows |
| The year | In the heading when it is not the current one, and in the heading and at every day when the range has days of two years |
| Taken out since | An event that the chat took out of the calendar after the list was read keeps its row, which says "Taken out". After Undo the mark is gone |
| Nothing found, or no permission | No card. The answer says so |
| Copy, share, PDF | The rows go along as plain lines, for weather too |
| Reading aloud | The answer, then up to five rows, then how many more |
| Screen reader | One sentence for the card, then each row as a button. A new card does not take the focus |
| Search in chats | Covers the rows, except private ones |
| Old chats | Day, place and contacts keep their content and say "As of" with the day. Reminder and booking show how they stand now. A booking with an end shows its start until that is over, then the end. A row that was the end shows that, also when it is joined to its rental by now. A cancelled booking is the red card with its time struck through. While the trip page asks whether it is the return of a car, the card asks the same and opens the trip |
| The thing is gone | The tap says so |
| Another phone after a backup | A row whose target is not there is a plain row |
| Locked folder | "An appointment". The words are not saved with the chat, also when the folder is open. The tap asks for the lock |
| Codes | Blanked before saving, as for the tool result |
| Links | The cards carry no web links |
| Consent | Undo, a new time and a call are the person's own tap. What the model wants to change asks as before |
| Largest text | Buttons below each other with the main one on top, times above their entry, no sideways scrolling |

## Left out

| Idea | Why |
|---|---|
| The model draws what a tool already knows | It costs tokens, and a small model can change a time |
| A map | It loads pictures from outside |
| Cards inside cards | Nothing here needs them |
