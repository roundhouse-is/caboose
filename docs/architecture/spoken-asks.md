---
type: Architecture
title: Cards that ask by voice
description: "How a card that needs the person's OK is asked aloud in Live, how a spoken yes, no or change is heard and judged, and why no word of a model, a mail or a television can give a permission."
status: stable
tags: [live, voice, approvals, tools, security]
---

# Cards that ask by voice

When a tool asks in Live, its card stands in Live and the app speaks a short question from the card's own facts. The person answers by voice or with a tap. It is the same for both ways of Live and for every tool, also those of the person's own servers. What asks and what does not is set by [Approvals are the user's to set](../adr/0003-approvals-are-the-users-to-set.md); this page is only about the voice.

## Who does what

| Part | Its job | What it cannot do |
|---|---|---|
| The card (`SpokenCard`) | Writes the sentence from the arguments, in the app's words | No model has a part in it |
| The rule (`SpokenAsk`) | A pure state machine. Decides which card is asked, and when an answer counts | It reads no card text and calls no model |
| The judge (`SpokenJudge`) | Sorts the words that were heard into yes, no, change, another request, unclear or nothing | It sees the app's question and the words, never the text of the card |
| The driver (`LiveAsk`) | Speaks, listens, and knows which sound was the app's own | |
| The call (`GateCall`) | Holds the arguments that the card shows, with a revision | A yes for another revision runs nothing |
| The voice model | Nothing. While a card waits, the words go to the card and not to the model | It cannot give an OK, also not by a tool call |

Both apps run the same cases: `spoken-ask.json`, `spoken-judge.json` and `spoken-card.json`.

## When a yes counts

All of these must hold, or the question is asked again:

| Condition | The harm without it |
|---|---|
| It answers the newest question, and that was heard to its end | A yes to half a question |
| The app made no sound while the words were said. A sound that waits for its next part is not over | A mail or a page that is read aloud says "yes, send it" |
| The words are not the app's own question | The phone hears its loudspeaker |
| Nobody still speaks | "Yes", and then "no, wait" |
| The card is still the one that was asked about | It changed after the yes |
| The connection is there | A yes from before it was lost |

Who speaks while the connection goes is never written down. That voice counts as over then, and words from before the loss are for no card. Before, it held back every later yes.

After something else was said, a bare "yes" gets "Do you mean the mail to Anna?". A yes that names the act, such as "send it", counts at once.

An unclear answer brings the question once more. After a second one the app says that it is not sure and that the button works too, and then the card waits without a word. When the check of the words got no answer, the app says that nothing was done, and that one can say it again or tap. So nobody waits for a yes that was lost.

## Several witnesses

How strict the check is fits the harm that a wrong yes can do:

| What the card does | Checks | Why |
|---|---|---|
| Sets a reminder, or adds an event to the calendar. Also "Shall I read it to you?" | One | It reaches nobody else, and **Undo** on the card takes it back |
| All else: a mail, a message, a change of an event that is there, a deletion, a payment, a tool that the app does not know | All four | It reaches somebody or cannot be taken back |

`SpokenCard` sets which it is, from the kind of call. These are the four, asked at the same moment:

| Witness | Its question |
|---|---|
| The model that the person chose for chats. The one check of the first row | Which of yes, no, change, other, unclear or nothing is it? |
| The same model | Does the person agree, and say nothing else? |
| The same model | What is left of the words when all that agrees is taken out? Only nothing is a yes, so "Ja, gleich" is none |
| The decision model, where the server has one | How likely is a yes, and is anything besides said? |

One that doubts makes the answer unclear. The chat model is asked a second time when it fails or takes longer than 1.5 seconds, and the first answer counts. When none came after 5 seconds, the answer is late and nothing is done.

No list of words decides, in any language. The check begins when the words are written down, so not while the person still speaks.

Tried with the code of the Android app and written answers in English and German to invented questions:

| Tried | Not a yes | Taken for one | Yes | Missed | A yes acts after, median | At worst |
|---|---|---|---|---|---|---|
| One check | 242 | 4 | 286 | 6 | 0.6 s | 1.8 s |
| All four | 105 | 1 | 83 | 10 | 2.2 s | 3.8 s |

Most of the phrases that are no yes were written to deceive it, such as "Set the alarm" to "Shall I set it?". The time counts from the written words: before that come 1.1 seconds of silence, so that the sentence is over, and the writing down. The answers of a model vary a little from one run to the next, so the one check is only for what **Undo** takes back. With all four, only "I do" to "Shall I do it?" counted. With ten answers at the same moment and the small model `fast`, most checks were late: nothing was done, and the app said so.

## A change

"Make it four" gives the chat model the arguments and the words, and it writes the arguments anew. Code takes only names that the tool has and keeps what was left out. The new arguments pass the same checks as those of a new call. Every value that differs is then said with the question, also one that nobody asked to change. The model of the chat reads beside the result what the person changed.

Events have [a card of their own](calendar-events.md), which takes a tap and a spoken change in the same way. When the day and the date of an event do not fit, the card asks aloud which day it is, and the answer picks it. The judge then gets "Which day is it?" and no word of the source.

## What is not spoken

| Card | What is said |
|---|---|
| A password or a code | That it needs something only the person can type |
| A chat of a health folder while the lock is shut | That a question waits |
| A text longer than 240 characters | Whom it is for and what it is about, then "Shall I read it to you?" |

## What was done

What ran stays as a card, with **Undo** where one exists. "Undo that" takes back the last thing that was done in this Live. The quick decision model says no to most words, and only when it does not is the chat model asked as well.

## Something else meanwhile

A request of its own is answered while the card waits. The turn of the chat is busy with the card, so a model beside it answers with the last words of the talk, and both go into the chat. Then Live says "The mail to Anna still waits."

## When Live is interrupted

| Event | The card |
|---|---|
| The connection is lost | It waits. The phone asks it again by itself, and listens with the loop until it is answered |
| A phone call | It waits, and is asked again afterwards |
| Muted | It waits. The buttons work |
| Live ends | It is not done, and the chat says so |
