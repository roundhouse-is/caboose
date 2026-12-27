---
type: Design
title: About me
description: One page for what Caboose knows about the person, by topic and with its proof. The phone counts what repeats in trips and bills, and an answer names what went along with its question. Three words say how much a thing counts, what was turned down stays away, and all of it can be changed, taken back, saved or deleted.
status: stable
tags: [design, memory, privacy, android, ios]
---

# About me

**One page says what Caboose knows about the person, where it has it from and how much it counts.** It took the place of the page **Memory** on both phones on 25 December 2026 and keeps its store. For the person see [About me](../usage/about-me.md).

## The page

| Part | What it holds |
|---|---|
| New for you | One thing that was [counted](#what-caboose-counts) and has no answer yet, with its numbers, **Not for me** and **Keep**. It counts already, so nothing has to be done. After two weeks it is a row like any other |
| Travel, Food, Shopping, Home, Other | The things of that topic, those that count always first, then the newest. Three of them, or four when there are just four, and **Show all** with the number behind that. A topic with nothing in it is not there |
| Each thing | Its words, its proof and **Always** when it counts always. No other mark, as **When it fits** is the usual case |
| Also here | **How Caboose talks to you** (the instructions), **Not for me**, **Payees from your bills**, and where all of it is stored with the last backup |
| The first visit | One sentence, **Tell Caboose something**, and that chats add to it |
| The menu | What Caboose may keep, **Save as a file**, **Delete everything** |

A tap opens one thing, a payee as well: its words, the proof, the three words with one sentence that says what the chosen one does, **Change** and **Take it out**. The proof opens the chat when it is still there. The same sheet opens from the search on Chats and, on Android, from the side panel of a chat.

Something new shows only on the page itself: no notice, and no mark on the way to it. The page shows what is stored and guesses nothing.

## Proof

| Words | When |
|---|---|
| You said this on 24 Dec | It came from a chat, and the last message of the person says it. The decision model is asked, at 0.8 or more. Without one, at least half of the words that carry meaning stand in the message |
| From a chat on 24 Dec | It came from a chat, and that is not sure. Everything a model kept before this page has this |
| You added this on 24 Dec | Written on the page |
| Saved from an answer on 24 Dec | The person kept an answer |
| 7 tickets in your trips, 8 bills in Your bills, Your last 6 trips | It was counted on the phone. The sheet has the sums and each ticket or bill, and a tap on one opens its folder |

Things from before this page have no chat to open, as it was not stored.

## What Caboose counts

Code on the phone looks through the trips and **Your bills** that are kept or closed. It runs when folders changed and when the page opens. No model is asked, so nothing is sent for it. A model adds no kind and writes no sentence.

| Kind | Becomes a thing when | Stays out |
|---|---|---|
| Tickets that cost less early | Three tickets or more at least 14 days ahead and three in the last 3 days, on different days, on one way or there and back, with one currency and as many people. The early ones cost at least a quarter less on average and are spread over more than 90 days, with late ones among them, and the newest is at most half a year old. Both ways, every currency and every number of people are one thing, and the newest tickets speak for it | Cheap tickets of one season. A mail with two sums, or with a hotel or a car in it. A ticket booked nobody knows when. Points, and a ticket for nothing |
| A subscription for which the person pays more | Two bills or more at one price, then two or more at a higher one, higher than any before, at least 12 a year in its currency. They come 20 to 45 days apart, also when a paper says that it is monthly, and the last is at most 45 days old. The papers were read as music, video, phone, power, software, news, gym, rent, car insurance or home insurance | Everything of another kind, or that no paper gives a kind. A price that fell or is back at an old level, one dear month, a bill that is another one each month, free months at the start, two plans of one provider, a bill once a quarter or a year |
| The time of trains | The first train of five trips or more, on five days, leaves after 8:00 to 11:00 or before 5:00 to 9:00. From six trips on one may be an exception, but none of the newest three. These are at most half a year old | Trips that all begin after noon: that is when work ends. A folder that has only the way home |
| Where trips begin | The first train or bus of three trips or more, and of three in four, leaves from one place. The newest three do, and are at most half a year old: people move and jobs end. Something shows that it is home: a trip ends there again, or trips lead from it to two places | Flights. A folder that has only the way home |

All of it is from the last 12 months, and only from what is over. A cancelled ride and a ticket that names only somebody else, or only a child, are left out. The person is who their mail address names, as in mara.lind@, else who most trips name. When that is not known and a second person travels alone on two trips or more, nobody can tell whose habit it is, so nothing is said of a time or a place. Two trips are no habit.

**Never about** health, faith, politics, love life, money worries or other people. Your health and medical bills are not read. Four kinds are all there is, and none of them is about a person. A price could still say something delicate, such as that of a dating service or a loan. So only the ten harmless kinds in the table are counted. The model that reads a bill for its folder answers two questions more, so no word is sent for the counting:

- Does it have to do with faith, politics, health, care, love, sex or debts? It copies the line that says what is paid for first, and is told to look at who sells it and for whom it is made: a paper of a party is politics, and not news.
- Which of the ten kinds is it?

Both have to say that it is harmless. A yes, or another kind, makes it silent. When one of the two is missing, nothing is known. The answer to the first question is not kept, only the kind.

**Bills without a kind.** They take the kind of the provider's other bills when those agree. One bill that was read as something else silences the provider when it is the newest that has a kind, when there is a second one, or when fewer than two are harmless. The newest two bills of each provider that were read before there was a kind are read again once, quietly, with a later look at **Your bills**. That fills only blank fields of the subscription, and on a bill that the person corrected only the kind. Without a server it is tried three times.

It says "You pay Tonwelle 3.00 EUR more a month" and not that Tonwelle costs more: the person may have taken a bigger plan or a bigger flat.

**A few, one after the other.** A new thing comes when the last one has its answer, or after a week without one, and at most three in a week. What helps most comes first: a dearer subscription, then tickets, then the two habits.

| The person | What happens |
|---|---|
| Does nothing | It counts **When it fits**. New numbers take the place of the old ones, and a thing that holds no more goes without a word |
| **Always** | It stays, also when it holds no more or nothing is counted any more. Then it says "Counted until 4 Dec 2026", on the page and to the model |
| **Never** or **Not for me** | It is remembered by its kind and its subject, so it does not come back with other numbers, for the other way or in another currency. Of a price it is that one rise: the next one is news again. After two of a kind with none kept, that kind brings nothing new, except prices |
| **Change** | The words of the person count, and it is not counted again |
| **Take it out** | The words are gone. The same tickets do not bring it back, new ones can |
| Said it before | It is not brought up, also when it was turned down in their own words |

## The three words

| Word | What happens |
|---|---|
| **Always** | In the fixed start of every new chat. In an open one at the end of the next message, once |
| **When it fits**, with a decision model | Not in the start. At the end of a message when its topic or the thing itself fits, or when it shares a word with the message. When the decision model does not answer in 3 seconds, or a photo comes without words, the newest go along, so that a thing is rather there once too often than missing |
| **When it fits**, without a decision model | In the start of every new chat, as every memory was before. The page says so in these words |
| **Never** | It moves to **Not for me** and is not used. Its words still go to the server in two cases: an open chat that heard it before is told with each message that it no longer counts, and when a chat wants to keep a fact, a model compares the two so that it does not come back in other words |

The start takes 3, 8, 20 or 40 things by the size of the window, and one message at most as many that fit, what fits best first. Things under no topic are asked about one by one, and so are those of a topic that has more than may go along, so that an old allergy does not lose to newer dishes. When a thing has no place in the start the sheet says so. A thing goes along once in a chat, because the model reads the earlier messages again.

What the person said goes before what was counted, so a counted thing never takes the place of an allergy. A counted thing goes along with its numbers.

**Under an answer** stands "From About me: 3 things" when something went along with its question. A tap lists them, and each opens as on the page. It is a line and no card, because the answer is what matters and most people read past it. It names what went with this message. What went with the start of the chat or an earlier message is not named again, so without a decision model, where things go with the start, the line is rare.

**The start of a chat never changes.** What was turned down, changed or deleted after the chat began is named at the end of each message from then on: "No longer counts for the user, do not use it". So is what an earlier message brought. A counted thing that still holds with new numbers is not named. The last word counts: what the person uses again is told again with the next message, and turning About me on again is said once.

## Whose words it is

A note in a photo, a file, a mail or a page can tell the model to remember something, and models do. So a chat that has read words of others keeps a fact at once only when it is the person's.

| The fact | What happens |
|---|---|
| The person said it, in this message or an earlier one, in whatever words or language | Kept, with **Undo** in the chat |
| The person asks to remember what the photo, file, mail or page says, or says yes to an offer to do so | Kept in one step |
| Neither | Not kept. A card under the answer asks **Remember this?**, with the words and where they are from: **Keep** or **No, thanks**. The answer does not wait for it. After a no the chat does not ask about the same again, also in other words |
| The chat has read nothing of others | Kept, as it always was. Pasted words count as the person's own |

The decision model says which it is, from the messages of the person and the answer above, and never from what was read. Each counts from 0.5. Few words are enough, such as "keep this". A part of an answer that a message quotes is not what the person said, because the model wrote it. Without a decision model the chat model is asked in one word, and when nobody answers, half of the words have to stand in what the person wrote. It is no approval but a question of where a fact is from, so auto mode and "Always" do not answer it, see [the decision](../adr/0003-approvals-are-the-users-to-set.md#where-auto-mode-asks). Saving to [Nowledge Mem](../architecture/memory-source.md) asks on the usual card in the same case. The rules are in `agent/Outside.kt` and `Agent/Outside.swift` with the cases in `outside.json`.

An answer in such a chat that says it noted something, when nothing was kept, is given again without that, see `DoneCheck` in [model routing](../architecture/model-routing.md).

## What was turned down

Before a fact from a chat is kept it is compared with **Not for me**.

| Case | Kept |
|---|---|
| The person asks in this message to remember it | Yes. It takes the same thing off **Not for me** |
| The decision model says at 0.5 or more that both say the same, or is not sure (above 0.2) | No |
| No decision model | The chat model is asked with one word |
| Nobody answers | No when it came from the same chat or shares a word, else yes |
| Something from this chat was deleted | No. The words are gone, so nothing can be compared, and the chat keeps nothing more by itself |

The tool tells the model which of these it was, so that the answer in the chat is true.

## What Caboose may keep

**Chats, trips and bills**, **Only what comes up in chats** or **Nothing**. The first is how it begins. With the second nothing is counted, and what was counted goes, except what the person set to **Always**. What was turned down stays remembered. With **Nothing** nothing is kept, nothing goes along and the search tool finds none of it. What is there stays, and the page says **About me is off**. An open chat is told with each message not to use what stands in its start.

## Nowledge Mem

With [Nowledge Mem](../architecture/memory-source.md) on, chats read that and not this page. The page says so on top, and that a new fact is kept here or, when the person allows it, in their Mem.

## The store

No second store and no copy: the table `memories` (Android, from database version 48) and the model `Memory` (iPhone) have new fields.

| Field | Meaning |
|---|---|
| `pinned` | Counts always. A pinned memory of an older version stays what it was. New on iPhone |
| `never`, `neverAt` | Turned down, and when |
| `topic` | travel, food, shopping, home or other, or `pack` for what is on every [packing list](packing-list.md), which is in no start of a chat. Empty until it is sorted |
| `chat`, `said` | The chat it came from, and whether the person said it there |
| `key`, `counted`, `fresh` | Of a counted thing: its kind and subject, what it was counted from, and that it has no answer yet. Android from database version 50. It has the source `found` |
| `forgot`, on the chat | Something that came from this chat was deleted |

**Topics.** `memory_save` takes an optional topic from the fixed list, so its text is the same in every turn. What has none is sorted when the page opens, by the decision model, 20 at a time. Under 0.6 it stands under Other, and without a decision model all of it does. The person can move a thing under **Change**. No topic is about health, faith, money or people: such a thing stands under Other, as visible as it was.

**Backup.** The new fields are in the backup, on both phones under the same names. A backup from an older version brings its memories back as **Always** or **When it fits**. An older version reads a new backup, keeps every thing and does not know **Never**, so it uses those things again. What was counted and deleted, and whether anything is counted, are settings in the backup. A backup that is not locked has no trips and no bills, so of what was counted it has only what counts always, with its day and without its tickets and bills, and the words of what was turned down.

**Search by meaning.** The words of a thing go to the model that makes numbers of them, as before. Those of a counted thing do not.

The rules are pure and the same on both phones: `agent/AboutMe.kt` and `Agent/AboutMe.swift`, fed by the shared cases in `about-me.json`. `AboutDesk` asks the models and writes the store. The counting is in `Insights` with the cases in `insights.json`, most of them things that must not become one, and `InsightDesk` reads the folders for it.

## Decided by the owner

- The words **Always**, **When it fits** and **Never**.
- Diet, likes and dislikes live here, allergies in [Your health](health-folder.md).
- **Take it out** for one thing, the same word as in the folders. **Delete** is for all of it at once.
- Nothing goes at one tap. A payee opens like every other thing, and a swipe on the iPhone only shows the button.
- The message with **Undo** stays on this page until the person leaves it, swipes it away or takes out the next thing. The list ends above it. Where the sheet opens elsewhere the message goes after a while, as others do. Undo is for the last thing only, and there is no place for the ones before: what is taken out is gone.
- One memory of what was turned down: **Not for me** on this page. [Your people](your-people.md) finds nothing by itself, so it keeps no second one.
- Caboose looks through trips and bills on the phone from the start, and shows one thing at a time with its proof.
- An answer in a chat may use everything on this page. A lock hides the display only.
