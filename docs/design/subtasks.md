---
type: Design
title: A job in parts
description: How a bigger job is split into two or three parts that a person can see and stop, and what a part may read.
status: stable
tags: [design, agents, tools]
---

# A job in parts

**Built on Android.** The iPhone app has no parts yet. A bigger job shows as a short list in the chat that ticks itself off. One part can be stopped and the others go on. A part may read what the chat may read without a question. It changes nothing, except in the browser, where the app asks the person for each part. Mock: `design/mocks/subtasks.html`. How it is built is in [research and sub-agents](../architecture/research-and-subagents.md#sub-agents-and-the-fusion-rule).

On the screen the word is **part**. Nobody meets a helper, an agent, a role or a new setting.

## Decisions

| Question | Decision | Why |
|---|---|---|
| Who splits a job? | The chat model, by calling `delegate`. The app adds no question, no score and no word list | It has read the whole message, in any language. If it does not call the tool, it does the searches itself, often several in one go |
| When? | When the person asks for it in words, such as "do these side by side", or wants things from two or more web sites. Using pages takes much longer than a search, so there the parts are worth it. One task alone is an ordinary step without a list | A split was slower and lost more than the chat with its own searches, see [what was measured](#with-parts-and-without) |
| What if one part needs the result of another? | The chat does the first one itself, then splits | Parts cannot see each other |
| One thing or two? | For a person one: the same list wherever work runs side by side. `delegate` becomes this list. `research` keeps its own tool, plan and report, and a message that asks for a report is never split | Research asks first and writes a report with sources. The chat model still [calls it](#what-was-measured) |
| What may a part read? | What the chat may read without a question | See [what a part may do](#what-a-part-may-do) |
| Does a part ask? | Only in the browser, with the [questions of the browser](browser-and-automation.md#221-several-tasks), on a card that names the part | Buying at one shop must not hold up the other two. Everything else that needs a question is done by the chat |
| Which server and model? | The server that chats run on. A model that this server declares for short jobs, else the chat model | No new setting. The app does not guess a model from its name, see [model routing](../architecture/model-routing.md) |
| At once or in turn? | In turn on a known program at home, at once elsewhere | See [time and room](#time-and-room) |

## What a person sees

| Moment | List | Line of the part |
|---|---|---|
| Waits for its turn | Empty ring | Waiting |
| Works | Amber lamp | What it does now: Searching the web, Reading coastrail.example, Reading your calendar |
| Done | Green tick | Done. Read 3 pages |
| Failed | Red cross | Failed, and why in a few words. The app has tried twice by then |
| Stopped | Grey dash | Stopped by you |

- **Place.** In the answer, where the steps are today. From the first page a part opens in the browser, the list stands above the messages with the questions, the site, *Open* and *Stop* of each part. It is a card and not a track, because the parts have no order.
- **Words.** The names come from the model, in the language of the chat, 40 characters at most. When parts begin with the same word, such as "City:", the names show how they go on. The line below is always made by the app, so text from a page cannot pose as the app.
- **Stop.** A waiting or working part has a small stop button. It asks nothing. The chat is told that the user stopped the part, so that it does not do it in another way. The red button stops the whole answer, as today.
- **When the answer is finished** the list folds into one line above it: "3 parts done, 48 s", or "3 parts, 1 failed". The answer itself says what is missing. There is no button to try again: a person says so, and the chat can.
- **Later** the line opens the list, and a part opens what it told the chat. Its pages and its working text are not kept.
- **After leaving the app** the notice "Writing your answer" adds "1 of 3 parts done". "Answer ready" stays as it is. A notice never has the name of a part, which can be private.
- **When Android ends the app**, the card "Answer cut off" comes as today. Parts are not resumed.
- **TalkBack** hears "Working on 3 parts" once, then each part that ends. A row reads as one: "Find trains, working, reading coastrail.example". Its button is "Stop Find trains".
- **Large text** puts the count under the title, and the stop button on a line of its own with words.

## What a part may do

| | |
|---|---|
| It reads | The web, memory, the calendar, past chats, mail, skills, and the tools of connected services that are marked as reading only. It can also run code, which has no network |
| It never | Sends, spends, draws, saves or changes anything. It uses the browser only as the chat does, with the same questions. Outside of it, it never asks, also not a question of Android: without the permission for the calendar it says so |
| It has no tool for | Position, the screen, battery and network, and codes for signing in |
| A tool is there only if | It is on and allowed without a question, and the chat or the scheduled run has it. Those are the person's own settings |

- The tools that are open to a part are a fixed list. A test fails when a new tool is not sorted into it or out of it.
- A connected service marks a tool as reading only by its own word [1]. The mark opens nothing that the person has not allowed. It keeps out the ones that the person allowed and that change something.
- What a part reads from others, and what it tells the chat, is marked as text from others.

**The risk that remains.** A page or a mail can hold orders for a model, and a model that follows them could put private words into a web address, a search or a connected service. That is true of the chat today, and a part reads the same things. The mark and the instructions make it less likely and do not rule it out. What can do harm by itself, sending, buying, changing, is not there for a part and asks in the chat.

## What is kept

| What | Where | Rule |
|---|---|---|
| The answers of the parts, for the next question | With the turn, as today | `delegate` moves to the tools whose results are blanked: codes, passwords and keys go out, because a part may have read a mail |
| Names, states, the reports under the list | In the step of the answer, so also in a backup | The same blanking, and 400 characters for each part |
| What a part read on the way | Nowhere | |

Position and screen text cannot be in there, because a part has no tool for them. See [what is not kept](../architecture/context-engine.md#what-is-not-kept).

## Time and room

| | What happens |
|---|---|
| A known program at home (Lemonade, Ollama, LM Studio) | One part after another. While one waits for the person, the next goes on. The rest say **Waiting** and can be stopped before they start. It takes as long as doing it in one go, but what the parts read does not fill the chat |
| Any other server | Up to three at once. If it takes one request at a time, it lets them wait by itself, and silence is no fault for Caboose |
| The window of a part | Each part starts empty. When what it has read fills its window, it answers with what it has |
| The answers in the chat | Together they fit into one tool result, in equal shares, so none of them is cut out |
| A part that does not come to an end | It answers after 12 rounds or 500,000 tokens. Normal work never gets there. It is a stop for a loop and not a budget |

No clock ends a part. Its rounds and the person do. The numbers under the answer count the parts as they do today.

## Where else

| Place | What happens |
|---|---|
| Temporary chat | The same list. A part has no memory, past chats or mail, as the chat has none. Nothing is kept and the notice has no name |
| Scheduled run | A part may use only what the run may use. No list is seen while it works. The chat of the run has the folded line |
| Live | One quiet line, "1 of 3 parts done". Stop ends all of them. The list is in the chat afterwards |
| iPhone | It has no helpers yet. It should get the list with shared test cases. iOS lets an answer go on after leaving but names no time, so parts have to keep what they found |
| Ask another model | The answer comes from the other model. Its parts stay on the usual chat server, as helpers do today |
| No model that can use tools | No parts, and no word about it |

## The tool

The name, the one field and its place in the tool block stay. Only the words change, once, so each open chat is read again once after the update.

```
delegate: Work on 2 or 3 web sites, or on parts, at the same time. The right first call, before
web_search and browser_open, whenever the message names two or more web sites or shops, whether to
look up a price or opening hours there, to compare, or to order, book or fill a basket: one part for
each site. Also when the user asks for parts or for work side by side. The user can watch and stop
each part. Each part can search and read the web, the user's calendar, mail and past chats, and can
use web pages in the browser, where the app asks the user before it buys, sends, posts or deletes.
Not for one site, one question or a topic without named sites: search yourself there, that is
faster. A report with sources is for research.
```

A small window gets only the first sentence. A list of plain texts is easier for a small model than a list of objects. Without a colon the first words are the name. When there are more than three tasks, the result names the ones that were not done.

A part has the same tool block from its first request to its last. Services add only those tools that the chat already carries.

## How others show it

From public pages, read on 12 December 2026.

| Who | What it does | For Caboose |
|---|---|---|
| ChatGPT agent, now retired | Told on the screen what it was doing, could be stopped with a partial result, sent a notice at the end [2] | The same three, for each part |
| Gemini Deep Research | Shows a plan to edit. One may leave, and a notice comes. Mail and Drive are sources to pick, beside the web [3] | A plan for a small job is one tap too many. Research has one |
| Claude Research | Looks through the web and connected mail and calendar [4] | The same |

## Steps to build

Steps 1 to 3 and Live are built. The iPhone app is open.

1. A scheduled run holds its helpers to its own list of tools, text from others is marked, the answers share one result, and more than three tasks are named.
2. The list: state and stop for each part, the folded line, the notice, TalkBack, large text. In turn at home.
3. The wider reading, with the blanking of what is kept and the test that sorts every tool.
4. Live, then iPhone.

## What was measured

On 12 December 2026 with a real server and the words above, in English, German and Spanish. These are few samples of one server, so they show a direction and no rate.

| Question | Result |
|---|---|
| Does it split jobs that have parts? | 3 of 6. The others were looked up with several searches in the chat, as before. The first words of the tool split none of 5 |
| Does it leave simple questions alone? | Yes, all 10 |
| Does the answer say what is missing after a stop? | Yes, 2 of 2 in the app. One of the two was vague about why |
| And after a failure? | Yes, 3 of 3 with the result of a failed part sent straight to the server. The chat first tries the missing part itself |
| Is `research` still called by the chat model when parts exist? | Yes, 2 of 2 when the message asked for research. The tool stays |

The search engine turned the phone away during most of this. The words of the tool were changed after the next measurement.

### With parts and without

On 13 December 2026: the same 6 jobs twice with the tool and twice without it, in turned order, each with "do the parts side by side" at the end. The model was real. Search and pages came from a local stub with 29 invented pages, 1 s for a search and 1.5 s for a page, so each answer could be marked. What counts as right, and the rule for the decision, were written down before the first run.

| | With parts | Without |
|---|---|---|
| Right, of the things asked for, in the 9 pairs where the job was split | 44 of 52 | 51 of 52 |
| Time to the finished answer in those pairs | median 38 s | median 24 s |
| Faster | 0 of 9 | 9 of 9 |

- Without parts the model sends several searches and then several page requests in one go. That is already side by side.
- What was lost came from the handover. The chat wrote the wrong year into a task, and the part then threw away the right train. It named another district, recipe or wine than the page. A part that only searched and read no page gave an answer from memory.
- The 3 pairs left out had an answer that opened a plan for [research](research.md) and not a split: twice on the side with parts, once on the side without.
- This is one server and one set of short pages. With long pages the small windows of the parts could count for more. That is not measured.

So a job that can be searched is split only when the person asks for it. With the words of the tool as they were then, once each:

| Question | Result |
|---|---|
| The 6 jobs with "do the parts side by side" | 5 split. One was looked up with several searches in one go |
| The same 6 without it | 1 split, 5 did not |
| 3 that ask for a report, also in parts | None split. All 3 opened the plan for research |

The words about web sites came on 14 December 2026, with the browser for parts. On that day one server got ten invented messages, with made-up tools beside this one. With the first words it split 1 of the 4 messages that name several sites. With the words above it split 8 of 12 in three rounds, and none of 18 others. What it did not split it began with searches or pages of its own. An order at one place together with opening hours at two others was never split.

## Sources

1. Model Context Protocol, [tool annotations](https://modelcontextprotocol.io/specification/2025-06-18/schema)
2. OpenAI, [introducing ChatGPT agent](https://openai.com/index/introducing-chatgpt-agent/)
3. Google, [Deep Research in Gemini](https://support.google.com/gemini/answer/15719111)
4. Anthropic, [Research on Claude](https://support.claude.com/en/articles/11088861-using-research-on-claude)
