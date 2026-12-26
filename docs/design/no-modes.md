---
type: Design
title: No modes
description: How Caboose decides between an answer, a search, an action, a picture, a report and a clip by itself, without a row of modes. What each mode did, what replaced it, and what was measured.
status: stable
tags: [design, ux, chat, decisions]
---

# No modes

A row of modes above the text box asked a person to choose how a message is handled before it is sent. Caboose reads that from the message, so the row is gone in the Android app. What can be told by hand is in the menu of the **+** button. The iPhone has the menu too, and finds a search and a picture by the same rules, see [on iPhone](#on-iphone).

## What a mode does that a plain message does not

| Mode | Only the mode did this | How Caboose decides instead | How to insist |
|---|---|---|---|
| Search | Shows no answer before a search ran. When the model leaves the search out, the app makes it. Says so when no search worked. Adds the tool that reads a page. Adds a hint | The model has the search tool and mostly uses it. The decision model is asked one question about the message, at the same time as the first round. On a clear yes the same rule holds as in the mode | Say it, or **+**, **Search the web** |
| Phone | Adds the phone tools to a chat with little room. Adds a hint | With much room a chat has these tools from the start. With little room the decision model picks them, and the model can ask for more, see [which tools a chat carries](../architecture/context-engine.md#which-tools-a-chat-carries) | Say it, or **+**, **Do something on this phone** |
| Image | Uses the words as they are, with no chat model. Draws 1 to 4 at once. Says which picture is changed. Works without a model that uses tools | The model has the draw tool. It takes a number of pictures, and is told to keep the words when the person gives them exactly. On a clear yes of the decision model the app draws when the model does not, with the words of the message | **+**, **Make a picture**, which is the old mode |
| Research | Starts with a plan card that names the cost. Runs on after leaving the chat | The model has the research tool. On a clear yes the app calls it when the model does not. It opens the same plan card, and nothing starts before **Start research** | **+**, **Research a question** |
| Audio | Turns the words into a clip with no chat model | A tool that makes a clip of a text. The app looks for no wish here | **+**, **Make a clip of my words** |

## Rules for all steps

- The app decides with the decision model and with the tools that the chat model picks. A list of words is used only when no decision model answers, and only for a wish said in so many words, never for a question. A doubt is left to the chat model: a picture that nobody wanted is worse than one more message.
- The tool block and the start of the prompt stay the same between turns. A pick by hand adds its hint at the end of the newest message, as before. A wish that the app found adds nothing to the prompt.
- A pick for the web or the phone is kept on the message as `mode:search` or `mode:phone`, and one for a picture as `mode:image:<n>`. Old chats hold the same marks, so they show, answer again and edit as before. A search that the app found is kept as `mode:web`: its answer is checked in the same way, but it adds no hint and no tool. Widgets, shortcuts, shared content and timetable runs never named a mode.
- What the app finds follows the level of its tool: Asks first still asks, and Off still means off.
- What can be insisted on stands in the menu of the **+** button, with one line above the text box that can be taken back. There is no setting.

## How a wish is found

The decision model gets the message and one question for each wish the chat has a tool for, in one request, see `Wish`. The first yes in this order counts, since a report also needs the web:

| Wish | What it covers | Yes from |
|---|---|---|
| Picture | A picture to be made, or the one in the chat to be changed. Not a chart, and not a question about a picture | 0.6 |
| Report | A study of one subject from many sources. Not a comparison, a plan or several facts, and not a text about the person's own work | 0.5 |
| Weather | The weather, where the person is or in a place | 0.5 |
| Place | What needs to know where the person is now: "where am I", "get my phone location", "a pharmacy that is open now". Not a message that names its place. At 0.6 "Wo stehe ich gerade mit meiner Steuererklärung?" (0.73) read the position too. Of 78 messages those that ask for here got 0.78 or more, but for "Ich brauche eine Apotheke" (0.61) and "Remember where I parked" (0.10), where the model calls it itself or goes by the town | 0.75 |
| Search | A wish to look on the web, and facts that change, such as news, prices and the weather | 0.5 |

The same request also asks whether a document is wanted. That answer decides nothing: it only says what the person waits for, see [written documents](../architecture/written-documents.md#while-nothing-has-arrived).

Only what the chat has a tool for is asked. With no decision model the chat model is not asked this: it has the tools and has already decided.

| When | What happens |
|---|---|
| The model uses a tool in its first round | Nothing waits and nothing is forced |
| The model starts to write | Its first word waits for the decision, at most 1.5 seconds from the start of the turn. The question is sent together with the first round, so it costs time only when the model is faster |
| Yes | The text is held back. The app makes the call that the model left out, and the model answers again with the result |
| No | The answer is shown as it comes |
| No decision model, or no answer in time | The words decide: "search the web for", "zeichne", "fais une recherche approfondie" and the like, in about 20 languages. Without such words the answer is shown as it comes |
| Place, and the model began with the web or the weather | The position is read first, once in a turn. No page knows where the person is |
| A photo in the message | Only whether a picture is wanted |
| A pick, a tap on a card, a scheduled run | Not asked |

### What was measured

163 sentences in 19 languages, in `android/app/src/test/resources/mode-sentences.json`, asked of a real decision model. 131 of them want no picture and 145 want no report, with near misses such as "describe this picture", "how do I research a topic" and "draw a conclusion from these numbers". The questions and limits were set with this list, so 46 other sentences were asked afterwards. One of them moved the limit for pictures up to 0.6.

| Wish | Wanted: lowest answers | Not wanted: highest answer | Right at the limit, of those wanted | Wrong yes |
|---|---|---|---|---|
| Picture | 0.11, 0.2, 0.55, 0.58, just under 0.6, then 0.61 and up | 0.21 | 27 of 32 | 0 of 131 |
| Report | 0.63 | 0.35 | 29 of 29 | 0 of 156 |
| Search | 0.64 | 0.5 | 42 of 42 | 0 of 121 |

The first question for a report also said yes to a comparison of three things (0.71 to 0.76), and a plan for research opened that nobody had asked for. The row above is for the question as it is now, with 22 more messages: 11 orders for a report and 11 comparisons and plans, also with parts side by side.

Ask the model one message at a time when you measure, and look at the `model` in the answer. With two requests at once the server gave some messages to another decision model, with higher chances. In the app [decisions wait for each other](../architecture/model-routing.md#decisions).

The answer took 0.3 seconds in the middle and 0.4 at most. Of the 46 other sentences, 11 of 14 pictures and 8 of 8 reports were found. The three missed are short changes such as "give him glasses". The highest answers that were not wanted were "can you make pictures?" with 0.52 for a picture and an essay with 0.55 for a report, both under the limit.

The 0.5 for a search came from two orders for a report, which count as a report first.

**Questions about a photo.** The decision model sees only the words, so "what is the weather like in this photo?" got 0.6 and more for a search, and "what time does it open, according to the sign?" 0.8. Two things were needed together. The request says that the message has a photo, that the chat has one, or that it has a drawn picture. The question for a search says that what a picture shows is not on the web. With only the first, 12 of 39 such sentences were still wrong, and with only the second 6 of 15 others. With both, none of the 39 was wrong, and neither was any of the 15 in the place where the app asks it. "Is it raining there?" about a photo in the same message got 0.7 once and 0.3 another time; the app does not ask about a search there.

With no decision model, the first 126 sentences of the list, counted by `WishTest` with no real model:

| Case | Sentences | Text, before | The right mode, before | Now |
|---|---|---|---|---|
| Asks to search the web | 20 | 0 | 20 | 18 |
| A fact that changes | 14 | 0 | 14 | 0 |
| Asks for a picture | 23 | 0 | 23 | 20 |
| A change to the picture in the chat | 5 | 0 | 5 | 0 |
| Asks for a report | 18 | 0 | 18 | 17 |
| An order for the phone, much room: the tool is there | 10 | 10 | 10 | 10 |
| An order for the phone, 8k of room: the tool is there at the first round | 10 | 3 | 10 | 3 |

The numbers say where the app sees to it. Elsewhere the chat model still has the tool and decides by itself, as it did in Text.

### What gets worse

| Case | Why | What is left |
|---|---|---|
| No decision model, and a language the words do not know. In the list: Greek and Vietnamese | Nobody tells the app | The chat model decides. **+**, **Search the web** is certain |
| No decision model, and a question about news or prices by somebody who always picked Search | A question is not a wish, and guessing from words would search for too much | The same |
| No decision model, little room, and an order for the phone that is not in English | The words for phone tools are mostly English. 7 of the 8 such orders in the list start without the tool, as they do in Text today | The chat model can ask for the tool. **+**, **Do something on this phone** brings it |
| No decision model, and a picture or a change that is not asked for with such a word: "wallpaper with blue waves", "make the sky darker" | The same | **+**, **Make a picture** is certain |
| A short change such as "give him glasses" or "same thing but with a red hat", also with a decision model | The message alone does not say that it is about the picture | The chat model sees the chat and mostly draws. **Change** under the picture is certain |
| Words for a picture that must stay exactly as they are | The chat model writes the description. It is told to keep exact words, but it may not | **+**, **Make a picture** uses them as they are |
| A chat model that cannot use tools | It can make no call, so the app finds nothing for it | **+**, **Make a picture** and **Make a clip of my words** work as before |
| Picking by hand | Two taps where it was one | Seldom needed |
| The decision model is wrong | A search, a picture or a plan that nobody needed, and a wait for it | The answer still comes. A plan searches nothing until it is started |

## On iPhone

The iPhone asks the same questions with the same limits, and has the same words for when no decision model answers. Both apps are tested with `mode-sentences.json`.

- Research is asked about in a saved chat only, where the plan has a place. The plan card comes after the answer.
- A document is asked about together with a picture and the web, and not alone. The line "Thinking about the document" stands until the first words or the first step.
- A message with a photo is asked about a picture only, because what the photo shows is not on the web.
- The decision model is the one that the server lists. There is no setting for it.

## Pictures

The draw tool takes a number from 1 to 4. Several come as one message with a grid, as from **Make a picture**, and each can fail and be tried again alone.

Drawing does not ask first, at any server. A level that the person set for the tool counts.

## Research

In a saved chat the tool opens the plan card after the answer, in place of its own approval. The card has the questions, the time, the number of sources and the search service when that one bills. Nothing is searched before **Start research**. Where no approval is needed, because the tool is always allowed or auto mode is on, the tool runs inside the answer. So it does in Live, a temporary chat and a scheduled run, after the usual approval.

## Clips

The model can make a clip of a text when the server has a speech model. It stands in the chat as a message by Caboose with the player and the first lines of the text. The words of a clip are not sent to the model again.

## The composer

- The **+** menu has what can be attached first, then what can be done with the next message, and last, set apart, Connections. It is as high as its rows and can be scrolled to the last one, also with large text on a small phone. What has no server behind it is absent, and what cannot be reached now is dim and says why.
- A pick is one line above the text box with a way to take it back.
- **The two switches.** Auto mode and Read answers aloud hold until they are turned off. On Android they are in the chat menu; on iPhone they are in the **+** menu. Both apps follow the same rule, at every text size:

| State | Above the text box | In the menu |
|---|---|---|
| Both off | Nothing, so the answer has the room | Each with one line of explanation and "Off" |
| One on | Its button, filled and with a lamp: "Auto on" in amber, "Aloud on" in green. One tap turns it off | The same row with "On" |

**Auto on** is always seen while it is on, because then nothing asks first. **Aloud on** makes way for the options of a picture, for an approval in a short window and, with large text, for the keyboard. The two have a row of their own, so they cover no words. A screen reader hears "Auto mode", a switch, "On. Nothing asks first".

- The Live button rises a little over the bar, with clear air to the text box.
