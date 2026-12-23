---
type: Design
title: Tap to copy
description: Exact strings in an answer, such as codes, booking numbers and addresses, shown as chips that copy with one tap and open a small sheet of actions when held, on both phones.
status: stable
tags: [design, chat, answers, copy, accessibility, android, ios]
---

# Tap to copy

A tester asked for the numbers and codes in an answer to stand out, copy with one tap, and open a menu of actions when held. This page says where those bits come from, how they look and behave on both phones, and what was decided. The mockups are in `design/tap-to-copy/`.

The examples are invented: train `IC 2417` from Velmora Central to Kessling Harbour, booking `KX7-QM4P`, coming in as `RE 3310`, the harbour exit at `Pier Street 12, Kessling`.

## Decided

| Question | Decision |
|---|---|
| How a bit to copy looks | A chip: mono on `surface2`, a 1 px `edge` outline and a 6 px corner. Chosen over a dotted underline and mono with dots, because a box reads as a thing to press and shows where the copy starts and ends |
| Where the marks come from | The model, with inline code as Markdown already has it. One fixed sentence in the prompt template on both phones |
| What a tap does | Copies at once, with no sheet first |
| What a hold does | Opens a small sheet: the exact text, Copy, Search the web, Ask about this, Select text, and rows from the phone's own detector |
| Search the web or the phone's own action | Search the web on both phones. Android's own action only where it is clearly richer for that item |
| Where chips appear | Everywhere an answer is drawn: chats, folder chats, research reports and documents. Live stays plain words |

## Where the marks come from

The model is the only one that knows a train number from a platform number, and it already writes Markdown. This sentence joins the prompt template of both phones, at every tier:

> Put exact strings a person may copy or type in backticks: codes, booking and ticket numbers, train or flight numbers, addresses, phone numbers, commands. Never for emphasis or names; bold the few words to look for.

It is the same bytes every turn, so the prefix stays stable (invariant 1 in `AGENTS.md`). A chat keeps the prompt it started with, so the sentence reaches new chats only. The shared vectors in `android/app/src/test/resources/tap-to-copy.json` hold the sentence, and both phones test that their template carries it.

Hierarchy: chips for what to copy or type, bold for what to look for on the signs (the time, the platform), plain words for the rest. A list of seven lines gets four chips and three bold bits, not twelve marks.

## What is a chip

| Written | Shown |
|---|---|
| `` `IC 2417` `` | A chip, `IC 2417` |
| `` **`KX7-QM4P`** `` | A chip; bold has no effect on it |
| `` [`docs`](https://example.org) `` | A link; a link is never a chip |
| `` ` ` `` or a lone backtick | Plain text |
| A fenced block of code | The code box as today, no chip |

The copied text is the exact text between the backticks, without the spaces at its ends. The same vectors decide this on both phones.

## The chip

- Mono at 0.9 of the body, on `surface2`, with a 1 px `edge` outline and a 6 px corner. It wraps like words, each line piece boxed, and never runs past the line.
- A link stays a link, red and underlined. Bold is never tappable.
- Copied: the chip turns to `greenBg` with a `green` outline for 1.5 seconds. With Reduce Motion the change is instant.
- Held: while its sheet is open the chip has the `redBg` tint and an `accent` outline.
- In a bullet list a chip sits in the line like a word; the bullet and the indent do not change.

| Pair | Needs |
|---|---|
| Chip text on `surface2` | 4.5 |
| Outline `edge` on `surface2`, `surface` and `bg` | 3 |
| Copied: text on `greenBg`, `green` outline on `greenBg` | 4.5, 3 |
| Held: text on `redBg`, `accent` outline on `redBg` | 4.5, 3 |

`ContrastTest` on Android and `InkTests` on iPhone hold these pairs.

## A tap

Copies the exact text of the chip, with a light haptic tick, and the chip turns green for 1.5 seconds.

| Phone | Words |
|---|---|
| Android 13 and later | The system shows its own clipboard note, so the app adds nothing |
| Android 12 and earlier | The app says "Copied IC 2417" in a short note of the system |
| iPhone | A small note above the text box, "Copied IC 2417", one line, cut at its end when long, for 1.5 seconds |

Screen readers hear "Copied IC 2417".

The target is the chip plus the height of its line. A chip sits inside a sentence, which the inline exception of WCAG 2.5.8 allows; the sheet's Copy row is a full 48 dp or 44 pt target.

## A hold

Holding a chip opens a small sheet. Holding anywhere else does what it does today: on Android a selection with Copy, Ask about this and Select all; on iPhone Pick the words.

The sheet has the exact text on top in mono, a line naming the kind when the phone knows it, then the rows in this order:

| Row | Shown when | What it does |
|---|---|---|
| Copy | Always | As a tap |
| Call | The detector finds a phone number and an app can dial | The dialer opens with the number; the person taps Call there |
| Open in Maps | The detector finds an address and a maps app is there | Opens the maps app at the address |
| Write an email | The detector finds an email address and a mail app is there | Opens a new mail to it |
| Add to calendar | The detector finds a date or a time and a calendar app can take it | The calendar's own new event screen, filled in; the person saves there |
| Search the web | This chat has a working web search | Sends "Search the web for this" with the chip as the quoted part |
| Ask about this | The answer is in a chat or a document that takes a question | The chip goes above the text box as the part, as Ask about this does today |
| Select text | Always | On Android the chip's text in the sheet is selected, with its handles; on iPhone Pick the words opens with the chip picked |

The detector is the phone's own: `TextClassifier` on Android, `NSDataDetector` on iPhone. It runs on the few words of the held chip only, never over the whole answer, and only chooses the extra rows. When it finds nothing, or names no kind, or no app can do it, the sheet has the common rows. Nothing is shown on a guess.

A row is offered only when an app takes it, but the phone can change between the sheet opening and the tap. When no app takes the tap, the sheet stays open and reads "No app on this phone can do that." under the rows, where the person tapped. Every other button of the app that hands something to another app says the same line when nothing takes it, a note on the screen where the place has no line of its own.

On iPhone the Ask row takes the words of the screen it is on, so in a document it reads Change this. Where an answer stands outside a chat or a document, such as on a card, a tap still copies, turns the chip green and is announced, but there is no note and no sheet; a hold there gives the text selection of the system.

A flight number gets no row of its own: both detectors know flight numbers, but only Android offers a way to track one. Search the web finds its status on both phones.

### Android's own actions, compared

For each kind the row the app builds was set against the actions `TextClassifier` offers for the same words, measured on an Android 15 emulator. Android's own action is used only where it is clearly richer.

| Kind | Android's own actions | The app's row | Used |
|---|---|---|---|
| Phone number | Call, Add to contacts, Message | Dial with the number, the same intent as Call | The app's Call |
| Email address | Email, Add to contacts | A new mail to it, the same intent as Email | The app's Write an email |
| Address | None: the invented addresses, and a well known one, were not named an address | Open the map at the address | The app's Open in Maps, where the phone names an address |
| Date | View in the calendar, Schedule an event with the time it read | No public call hands over the time it read | Android's Schedule, under the words Add to calendar |
| Flight number | Track flight | None | Search the web, the same on both phones |

Android hands the intents of its actions over in the extras of the result. Where they are missing, a date gets no calendar row.

## Screen readers

- Each chip is a link inside its paragraph: TalkBack's links list and VoiceOver's Links rotor reach it. It reads as plain words, never "code".
- The paragraph gains two actions per chip, "Copy IC 2417" and "More for IC 2417", next to the Ask about this that is there today.
- A tap is announced, "Copied IC 2417".
- The sheet takes the focus and reads its head first.

## Largest text and Live

At the largest text the chip grows with the words and wraps; the copied note stays one line; the sheet's head wraps and every row stays on screen.

Live is spoken. Its caption already drops the marks, and the voice reads "IC 2417" as a person says it. Nothing in Live is tappable; the chips are in the chat once Live is over.

## Alternatives not taken

| Alternative | Why not |
|---|---|
| The phone finds the bits itself, over the whole answer | Detectors find dates, addresses and phone numbers, never a train number or a booking code, and the two phones find different things |
| Every id and important bit is a chip | Twelve chips in seven lines: weight no longer follows importance, and a scroll copies by mistake |
| A decision model marks the answer afterwards | One more call per answer and a delay, to guess at what the answering model already knew |
| Both the model and the detectors mark | The overload of the second and the phone difference of the first |
