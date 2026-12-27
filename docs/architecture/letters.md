---
type: Architecture
title: Letters
description: How the apps find out what a letter wants and by when, how days are counted for Germany and the UK, and what is kept.
status: stable
tags: [letters, deadlines, ocr, share, mail]
---

# Letters

[What a letter wants](../usage/what-a-letter-wants.md) says what the person sees, [the shared piece](../design/life-admin.md#the-shared-piece) why it is so. On Android the code is in the package `letters`, with the card in `ui/LetterCard.kt`. Reading pages is shared with [bills](bills.md), in the package `scan`. The iPhone has its part [below](#on-iphone).

```mermaid
flowchart LR
  P[Photo, PDF, attachment of a mail] --> W[Words, read on the phone]
  W --> S[Server: who, what, days, amounts, each with its sentence]
  W --> C{Rules on the phone}
  S --> C
  C -->|stands on the paper| K[Card]
  C -->|does not| D[Card, in amber with the sentence]
  K --> N[Calendar, reminders, answer, bill, folder]
```

## Bill or letter

There is one way in, **Scan a bill or letter**. A notice of a fine is both, and who holds it cannot be asked to sort it first.

| Found on the phone | What opens |
|---|---|
| A payment code, or everything a transfer needs | The card of a bill. Nothing is sent |
| Anything else | The server reads it as a letter |
| A letter that wants money and nothing else, has a sure asked sum, no pay step sentence was missing, and names an account, biller or payment code | The card of a bill |
| Payment details, and the server does not answer | The card of a bill |

A letter with an open step to pay counts as owing and as only paying, with or without a money item. The bill takes over only when the letter only asks for money, has at least one sure asked sum and none in doubt, no pay step sentence is missing, and an account, a biller or a payment code was found; otherwise the letter card stays. The card of the bill asks for any field that is still missing. Each card leads to the other: **Pay it** and **What else does it say?**

## Reading and checking

The server gets the words in one request with no tools and nothing of a chat. They are [fenced as data](documents.md), like any file. It answers with a list of steps, rights, appointments, amounts and contacts, each with the sentence it stands in. It is asked again once when its answer cannot be read or has no list. `LetterCheck` then holds each one against the words that the phone read.

| What | Rule |
|---|---|
| Sentence | It stands on the paper word for word. If not, the card says that it was not found |
| Day | It is printed in that sentence, its weekday fits, and it is not before the date of the letter. With slashes, as in 04/12/2026, the day comes first only when the paper says which country it is from |
| Period | It is printed in that sentence. A day that the server counted itself is thrown away |
| A day in the sentence that the server did not name | It counts when the server says that the step has an end and the sentence prints no period. Else it is in doubt |
| Amount, phone number, address, link | It is printed in that sentence or in another line, which the card then shows. An amount for a step to pay is every currency-bearing amount of the pay sentence and its next line, and of the lines of the total, as printed, plus the one amount the older reader (`Amounts`) already showed as sure on that phone. That older amount stays sure when it is still the only one; it is added to the choices when the newer reader missed it, and comes back as sure when the newer reader read none. Every other amount is shown with its line as a sum to confirm, one tap accepting it. A total line with another amount stays a question with both as choices. A number that is only part of a blank thousands group is no amount. A line marked already paid, with bezahlt or gezahlt, is no total. An unreadable gap in a number is no part of a number: the line stays and the person types the sum. A value that another money item already has under another label (refund, fee, already paid) is not asked for again. A part of a longer link is no link |
| Time | It is printed in that sentence |
| Sentence about the letter | It has no number that is not on the paper |
| Account | Found by rule, never taken from the server |
| A sentence that speaks to assistants | Left out with the accounts and days in it, and the card says so. The server names it, in any language, and a short list of phrases finds some too. A sentence that the server also lists as a step stays |
| A day on the paper that the server did not name | Shown as **Also on the letter** |

What does not fit stays on the card in amber. Where its sentence offers another day, time or amount, that can be tapped. Nothing in doubt goes into a calendar, a reminder or a folder before the person says that it is right.

## Counting days

A printed day always wins. Code counts only when the sentence has a period and no day. A sentence with both, such as "within two weeks from 4 January", is in doubt, since the day may be the first or the last one.

The country is the one that the paper shows, with the words that show it. Without one it is the region of the phone, and the card says so and lets the person change it. Without a rule for that region the card asks. A paper from a country without a rule gets no day.

Every period runs from the date on the letter, also when it runs from the day the letter came. That day is not known, and the date on the letter gives the earlier end. For the same reason a last day on a weekend or a holiday is not moved. Working days are not counted, because holidays differ by place.

| Country | Rule | Source |
|---|---|---|
| Germany | The day of the letter does not count. Weeks and months end on the day with the same name or number, and a month without that day ends on its last one | [§ 187](https://www.gesetze-im-internet.de/bgb/__187.html) and [§ 188 BGB](https://www.gesetze-im-internet.de/bgb/__188.html). Offices count the same way, [§ 31 VwVfG](https://www.gesetze-im-internet.de/vwvfg/__31.html) and [§ 108 AO](https://www.gesetze-im-internet.de/ao_1977/__108.html) |
| Germany, later ends that are not used | A decision that an office sends by post within Germany counts as received on the fourth day after it was posted. A last day on a Saturday, Sunday or holiday moves to the next working day | [§ 41 VwVfG](https://www.gesetze-im-internet.de/vwvfg/__41.html), [§ 122 AO](https://www.gesetze-im-internet.de/ao_1977/__122.html), [§ 193 BGB](https://www.gesetze-im-internet.de/bgb/__193.html) |
| UK | The day of the letter counts as the first one. Laws there say both "beginning with" a day and "after" it, and the first ends one day earlier | "Beginning with": [Employment Rights Act 1996, section 111](https://www.legislation.gov.uk/ukpga/1996/18/section/111). "After": [Taxes Management Act 1970, section 31A](https://www.legislation.gov.uk/ukpga/1970/9/section/31A) |
| UK, a later end that is not used | What a law lets an office serve by post counts as received when the post would usually bring it, unless the contrary is proved | [Interpretation Act 1978, section 7](https://www.legislation.gov.uk/ukpga/1978/30/section/7) |

Each rule was compared with the text behind its link on 14 December 2026. Do that again before a rule is changed or a country is added.

## The order of the card

Steps, rights and appointments stand in the order of their days, so a right to object by 18 December is above a fine that is due on 8 January. What has no sure day follows, and what is over comes last. The title of the chat follows the top, unless somebody gave the chat another one. A letter with nothing but rights says that it wants nothing, and the rights follow.

## In a chat

`letter_read` and `bill_read` look for a paper among the user's papers and this chat's letter and bill card pages in one list, newest first, at most twelve together, or in an attachment that `email_read` opened. A paper of another chat never counts. A locked Health folder gives nothing, also for a letter kept there from a chat that is not locked. Its answer is always the same: a card is shown, name no day and count none. The model does not see the card. A source from a card says that its words are not in the chat, so **Write an answer** sends the letter along as a file marked as data. A short line in the tail of the newest user message says which card of a letter or a bill stands above it, with no sender, amount or account, and only when `bill_read` or `letter_read` is offered in that turn. The tool is in the tool block wherever tools are, so the [prompt prefix](context-engine.md) stays the same.

The card is a message of the kind `letter` with the role `system`, so it is never part of what a model gets, but its pages are found again by the read tools of this chat.

The quote of a step to pay is its own sentence, also in calendar notes and in the folder. **Pay it** shows for an open step to pay whose sentence was found on the paper, and also for a sure asked sum with no pay step when the bill rules say pay and an account, a biller or a payment code was found; never for a credit or a direct debit that is collected by itself. With an unconfirmed sum **Pay it** first leaves the sum to confirm and never fills in an unconfirmed amount; after confirmation it opens the bill. The confirmed sum is the bill's amount; when the paper reads another sum the bill marks the amount to compare, and it never replaces the confirmed sum in silence, also on another read of the card and after a backup. A pay step whose sentence is missing keeps the letter card and hides **Pay it**. An amount to compare keeps the letter card, and an empty money value has no **It is right**. The options of a compare amount come from the amounts kept with the item, not from reading the sentence again. A single amount shows **Confirm €84.30** and says "Confirm this amount" only when there is exactly one amount to confirm; several amounts stay buttons with their amounts. **Change amount** takes a wrong confirmation back to the choices. The header says CHECK when there is only one thing to look at. The sentence about the letter is hidden only when an asked sum that was in doubt has been confirmed; a sure asked sum keeps it. After confirmation the card says the amount once, not also the generic "It asks for payment."

## Next steps

| Button | How |
|---|---|
| Calendar | One call of [`calendar_add`](calendar-events.md) with all days, without a model. It asks first |
| Remind me | [Plain reminders](scheduling.md#plain-reminders) for every dated step, see [below](#reminders) |
| Write an answer | A message in the chat (`LetterSay.answer`). Its words are fixed but for the day of the phone, and the letter goes along as a file that is marked as data. It asks for the full name or the office, for no guess of Mr or Ms, and for a gap only for what the letter asks and the person did not say, such as a meter reading: without that gap the model made a number up. A line that holds nothing but a gap, such as "[Your Name]", is left out by the app, in the chat and in a document (`LetterSay.whole`). A name in About me is filled in |
| Pay it | Makes the card of a bill from the kept file, with the confirmed sum as its amount |
| Show the letter | The files of the card, in the viewer for papers (`PagesViewer`). A letter that is kept in a Health folder waits for the [lock](../design/health-folder.md) and closes when it shuts, also when the app comes back after the five minutes |
| Keep in a folder | Only when exactly one open [folder](folders.md) has a number that stands on the letter. Its entries have the source `letter` |

## Reminders

| Step | When |
|---|---|
| To do, or free to do | At 09:00: a week before when there are ten days or more, else two days or one day before, and on the last day |
| Appointment | At 18:00 the evening before |

There is one a day. What falls on the same day is one reminder, at the earlier time. They name nobody. When a day on the card changes they follow it, and one that was deleted in the Timetable does not come back.

**Done** on a step ends that step, and **All done** ends the letter. **Done** on a reminder ends the step that it is about. When it is about several, it ends only those that get no later one, so no day is lost.

A letter that was kept in a [folder](folders.md#reminders) is announced once. The folder is silent about a day for which the card has a reminder, and about a step that was done on the card. It speaks up when the card has none. A step that is [done on the card](folders.md#entries-are-the-truth) is done in the folder as well, and open again when that is taken back. When the chat is deleted the folder takes over. Without a folder the reminders still come.

## Tried with a server

On 14 December 2026, 12 invented letters in German and English were each read twice by a server that picks the model itself. With the first question 10 of 24 cards were right in every part. With the question and the rules as they are now it was 18 of 24, and 7 of 8 for 4 letters that were not looked at before. No card named a wrong day. Missing was mostly the amount of a refund. Answers that went wrong are in the test cases.

## What is kept

| What | Where |
|---|---|
| The letter as it came and its words | `files/media/letter_*`, deleted with the chat. A photo loses its place and device |
| What the card says | The message of the card, deleted with the chat |
| Phone numbers, addresses, links and accounts of a sender | Nowhere else. A new letter is compared with the cards that are still there |
| An attachment of a mail as it came | The cache of mail files, until the app starts again or four others were opened |
| What was put into a folder | The folder, also when the chat is deleted |

A [temporary chat](temporary-chat.md) keeps its files in its own folder, compares with nothing, and offers no reminder and no folder.

## On iPhone

Code: `ios/Caboose/Letters/`, `App/LetterDesk.swift` and `UI/LetterCard.swift`. The question to the server, the checks, the counting, the sentences and the text of `letter_read` are the same as on Android.

| Part | What differs |
|---|---|
| Reading | `BillEye` reads words and codes of a page with Vision, for [bills](bills-on-iphone.md) and letters |
| The paper | All pages are kept as one PDF, beside a file with its words. Both are files of the card's `Entry` and go with it |
| A photo in a chat | It goes to the server with the message, as any photo. `letter_read` reads its words on the iPhone and sends only those |
| An attachment of a mail | The newest four that were opened stay in memory until the app ends, and never as a file |
| Calendar | `calendar_add` runs without a model and asks, unless auto mode is on. What it did stands in the chat with **Undo** |
| Reminders | Local notifications with an id made of the card and a number. `LetterBook.change` is the only way to change a card, and sets and drops them with it |
| What a notification cannot do | Be listed in the Timetable and deleted there, or wait for later. iOS keeps 64 for each app |
| When the chat is deleted | Its reminders go, because no page could stop them |
| Folders | A folder leaves out a day that the card has a notice for, as on Android. **Done** on the card is written into the folder. The entry names the card, and opens the chat at it |
| Payment codes | A payment code fills its fields and makes it a bill to pay, as main did, also on a direct debit offer |
| Card heading | At the largest text the heading wraps onto two whole-word lines, never inside a word; the bill card does the same |

A [backup](storage.md#on-iphone) holds a card in the form of Android. A reminder is a row of its own there, and one without a row was deleted in the Timetable. The iPhone keeps that mark when it reads the file, so the reminder stays away. Reminders are set again after a restore. A locked one has the number of the folder too, since the folders are in it.

## Test cases

Both apps share `letters.json` in `android/app/src/test/resources/`, including the payment letters under `payment` and the **Pay it** cases under `payit`. `letter-backups.json` beside them holds a card as each app writes it into a backup, and each app opens both.
