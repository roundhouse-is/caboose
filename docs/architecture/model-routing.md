---
type: Architecture
title: "Capability-aware model selection"
description: "How the app learns what each model can do and picks a model per action."
status: stable
tags: [routing, models]
---

# Capability-aware model selection

Rules only, no model call, except the sensor below. Code: `net/Rh.kt` (parse), `agent/Router.kt`, `agent/Budget.kt`, `agent/Caps.kt`.

## What the app knows about a model

`GET /v1/models` gives, per model: context length, supported parameters, input modalities, reasoning, and a gateway block with the kind (alias, local, cloud, pool), the usable context of a pool (`context_min`) and capability flags.

The open app loads the list. A worker, the notification listener and the mail service can run in a process that no screen has opened, so each calls `Catalog.load` first, which fetches the missing list of every server that has a job. When the gateway does not answer, the list stays unknown: nothing is ruled out, and work that needs a model for its answer is tried again later.

| Field | Source | Notes |
|---|---|---|
| `ctx` | `context_min` if present, else `context_length` | A pool alias advertises its largest member; what every member can take is `context_min`. |
| `tools` | `roundhouse.caps.tools`, else `supported_parameters` | Unknown (null) when a pool alias lists only `encoding_format`, and for a model in a cloud whose caps do not say: Roundhouse lists the same few parameters for each of those. |
| `vision` | input modalities | Pool aliases are yes when the list states image input (or for `vision` and `ocr`), else unknown. A server that lists a pool as seeing sends a picture only to a member that sees. A refused photo beats what the list states. |
| `pool` | gateway block | Tells the app that an alias can be served by several models. |
| `decision` | `roundhouse.caps.decision` | A decision model. Without a stated kind it is not offered for chat. Asked by the sensor. |
| `check` | Settings, **Check what this model can do** | What one tap measured for tools, JSON and photos. Stored with the list and used over the list's claim or a pool alias promise. |

Other servers say the same things in fields of their own; `ModelRow` in `net/ModelList.kt` (`ModelList.swift` on iPhone) is the one place that knows them, and both apps are held to the recorded lists under `src/test/resources/servers/`. A list in the shape of [models.dev](https://models.dev), as OpenCode sends it, is read so:

| Fact | Field | Unknown when |
|---|---|---|
| Tools | `capabilities.tools.supported`, or `tool_call` | Neither is there |
| Photos | `modalities.input`: `image`, or a type such as `image/png` | No `modalities` |
| Window | `limit.context` | No `limit` |
| Price | `cost.text.input.price` and `.output.price`, or `cost.input` and `cost.output`, in dollars for a million tokens. Free is a price | No price for what is read |
| Format | The keys of `api` (`chat-completions`, `responses`, `messages`, `generate-content`), or the package in `provider.npm` | Neither is there, or the package is not one of the four |

Nothing is guessed: a row that does not say stays unknown, and an unknown format is chat completions.

## Formats

Caboose speaks chat completions and, for a model whose list names only that, the Responses format. A chat model whose list names only other formats, such as Anthropic's messages or Google's, can do no job and is not offered (invariant 2). This goes by what the list states, not by the name of the model or of its maker.

| The list says | Sent to | Body |
|---|---|---|
| Nothing, or `chat-completions` among others | The chat path of the server | Chat completions |
| `responses` only | The Responses path: the service's own, else the chat path with `chat/completions` replaced by `responses` | `ResponsesBody` with the tools one by one, `store` false, the system prompt as `instructions`. The same bytes per turn as chat completions |
| Only formats Caboose does not speak | Not offered | |

OpenCode's documentation says its chat completions path translates for every text model. Measurements of the service showed GPT and Grok answering only in Responses and Claude only in messages, so the formats each row names count, not the promise. LiteLLM's `mode: responses` on a list row also means the model is served only in the Responses format, so its wires become `responses`.

## Tool support

| Evidence | Result |
|---|---|
| A check from Settings: the model called the probe tool | Yes, until checked again |
| A check from Settings: it wrote the probe call as text | Yes, and its tools go [in words](tool-calling.md#the-text-protocol) |
| A check from Settings: it refused the tool request or did not call the tool | No; tools and the features that ride on them are hidden until checked again |
| A streamed tool call from this model | Yes for 7 days |
| A 400 with no output when tools were sent | No for 24 hours; the turn is retried without tools |
| `roundhouse.caps.tools` | What it says |
| `supported_parameters` lists `tools` | Yes |
| An alias of a Roundhouse made for chat and agents (`auto`, `chat`, `fast`, `sonnet`, ...), where its entry says nothing | Yes until a request says otherwise |
| Pool alias `embed`, `extract`, `vision`, `ocr`, `savant` | No |
| Anything else | Unknown, treated as yes with a smaller tool cap |

When the answer for the chat model is no, it gets its tools in words, see [tool calling for any model](tool-calling.md#the-text-protocol). Only when that failed twice does a line above the text box say: "This model can't use tools here, so mail, folders and the phone are off. Pick another model in Settings." It is never shown on a guess. Where the list states that the server holds answers to a schema, the tools go in [strict mode](tool-calling.md#strict-mode).

A check from Settings wins over what the list says and over a pool alias promise. A later real turn that shows otherwise still wins, and a check that found no tool call hides tools and the features that need them (invariant 2). When a model calls tools, the check also sends a plain greeting (`Hi`) with the probe tool offered to measure restraint: if it calls the tool anyway, Settings reports that it calls tools when not asked. A model that fails restraint starts a new chat with no tools until the sensor adds what a message needs when a decision model is available; without one, it stays on the small non-mutating core and enables `AskCheck`'s one-word fallback. For photos, a photo probe that was refused hides photos for that model, and a check that found it reads them offers photos; when the list says it does not read photos, the check sends no photo and reports the server's answer.

A model that writes a call as text instead of through the tool interface, as `name(key="value")`, as JSON with a name and arguments, in `<tool_call>` or `<function=...>` tags or in DeepSeek's DSML markup, is not shown or read that text as an answer (`TextCalls`). When the text holds nothing else and names a tool of the turn, the call runs as if it had come through the interface, with the same approvals. A name that is close but not the same, such as `search_emails`, is read by the decision model, never by a list of words. Otherwise the model is told once that nothing ran, and a second such answer is replaced by a line that says so.

## No guesses about models

Caboose never takes a name, a size, a price or a window as a sign of how clever, quick or good a model is. It goes by three things:

| Allowed | Such as |
|---|---|
| What the person chose | The chat model, the model of a job in Settings |
| What the server states as a fact | Tools, photos, the window, the price, that it runs there, and the job of an alias that a Roundhouse declares |
| What a real request showed | A refused photo, a tool call that came, the seconds until the first words |
| What a manual check measured | Tools, JSON answers and photos from **Check what this model can do** in Settings |

When a person chose nothing, `Jobs.fallback` takes the name the server states (its router or default), else the model used last on that server, else the first one in the order the server lists. That last step is no ranking: it only makes the same model come every time.

Otherwise the chat model does it. A model called `fast`, `mini`, `pro` or `opus` is a model like any other, unless a Roundhouse lists that name as its alias. `Catalog.role` is the one place that looks for such an alias.

The window decides how much goes into a request: the number of tools, the length of the instructions and of results. That is about room, not about the model.

## Model per action

| Action | Model | Intent header |
|---|---|---|
| Main chat turn | The chat model in Settings, for every chat. After a change the next turn of each chat starts a new session id. | `interactive` |
| Ask another model | The model of the job **Second opinion**, else the one the person picks, on any of their servers, for one answer. See [the same page](queue-and-ladder.md#ask-another-model). | `interactive` |
| Photo in the message | The chat model if it can read images or is unknown; otherwise the alias `vision` of a Roundhouse, when there is one. See [what is remembered](model-servers.md#features) | `interactive` |
| Live voice | The chat model. When its first words took 8 seconds or more, Live says how long, once, and changes nothing | `interactive` |
| Compaction, research plan and notes, helpers, mail and message checks, skill improvements | The alias `fast`, or else `background`, of a Roundhouse. Without one, the chat model | `background` |
| Scheduled automation | The alias `background` of a Roundhouse, else the chat model | `batch` |

Nothing in the app moves the main turn to another model by itself: a different model is a cold prefill. Only the person does, in Settings. See [context engine](context-engine.md).

## Budgets by context window

`Budget.forCtx` turns the usable window into a compaction point (70%), the room for files and tool results, the number of tools, how many messages stay verbatim, the tool-result limit and the maximum output. When tool support is unknown the tool cap is at most 12.

## Features follow the server

`Caps.of` reads the list of the server of each job. See [model servers](model-servers.md) and [features follow the server](../usage/capabilities-follow-the-server.md).

## Decisions

One client, `net/Decide.kt`, asks every yes-or-no question the app needs: is a research question vague, does a mail fit a rule, is a message a change to the last image, and the sensor below. It takes the server's address, its key and a model name. `Decide.of` fills them from the Decisions job, which may be on another server than chats. With no choice and no list yet there is no model, so nothing is asked.

The requests to one model wait for each other, also when they come from two chats. A server may hand a second request at the same time to another model. Its chances are of another size, so a limit that was measured on the first one lets too much through. The wait counts as part of the time that the feature gives. One answer takes about 0.3 s.

| What came back | Meaning | Next |
|---|---|---|
| A chance from 0 to 1 | The decision API (`/v1/systemone`) answered | The feature applies its own limit |
| No decision model in the list, or a 404, 405 or 501 | The server does not have the API. The second case is remembered per server and model, then tried once more: on Android after 24 hours, on iPhone after 10 minutes or with the next list of models | The small chat model gets the same question and must answer `yes`, `no` or `unsure`. The sensor skips this step and uses its last fallback, and research lets it decide while it writes its questions |
| An answer that cannot be read | Nothing is known about the API, and it is asked again for the next question. On Android the page of the server says "Decisions: listed, but did not work." after three in a row, until one can be read | As without a decision model, for this one question |
| A timeout, 429, 5xx or no connection | Nothing is known about the API, and nothing is remembered | The feature's own last fallback, for this one question |

| Feature | Last fallback |
|---|---|
| Research question | Straight to the plan |
| Mail rule | No match now, tried again for 24 hours. With no model at all the rule does not run |
| Folder step owner | The reading's `who` stands |
| Sensor | On Android intent words and word overlap pick the tools for this message. On iPhone it goes out with the tools the chat has. On both, a chat that starts with no tools gets `web_search`, `web_fetch` and `memory_search`, which change nothing, added like any other tool |
| A run that only asks (`RunCheck`), an answer that says something is done (`DoneCheck`) | The answer stands. After a no on a card the chat model is asked in one word |
| Approval check (`AskCheck`) | Shows the approval card (fails open). Only a model measured as calling tools unasked falls back to a one-word chat check |

Before showing an approval card for a change-making tool (default permission `ask`) in an interactive chat with a non-blank user message, `AskCheck` quietly asks the decision model whether the user asked for or agreed to the action, quoting the newest user message, the previous assistant reply when present, the tool label and the approval summary. It drops the call only on a clear no (`p < 0.1`, or `no` from the one-word fallback when a model failed the restraint check and no decision model is listed), removes the step from the trail, and tells the model to reply in words without calling tools. Any missing, silent or unsure answer keeps the approval card (invariant 4).

These checks give the model one more round, each at most once in a turn:

- `ClockWords` is plain code. When the message has a half hour in words, such as "halb acht" (7:30) or the English "half seven" (also 7:30), or English minutes beside an hour, such as "twenty to seven" or "quarter to nine", and the call says another time, the call goes back before the person is asked. When the model stays with its time, the card comes with that time. A message with another time as well, in digits, in words ("at nine", "noon") or as a span ("an hour before"), is left alone: models with the right time took the wrong one when they were asked again. The cases are in `clock-words.json`.
- `DayWords` is plain code. It works out the day that the person's words name for a reminder ("tomorrow", "übermorgen", "next Monday", "in three days"), in English and German, and holds it against the date in the call. When they differ, the model is told both dates and calls again. When it stays with its day, the person is asked, also in auto mode, and the card has the line "You wrote "tomorrow", which is Mon 28 Dec 2026." Nothing is changed in silence. Words that can mean two days, such as "next Monday", allow both. Only a sentence in which the person asks for the reminder counts: a quote or a pasted mail below it does not. Before five in the morning "tomorrow" may be the day that has begun or the one after. A message with a date in digits, with two days, with a day before or after the one named, or where the day belongs to the thing ("before Friday", "that the bins go out on Monday") is left to the model, as is any other language. Up to five in the morning "tonight" may be the next date. The first look at the calendar of an answer (`calendar_read`) is held to the day in the same way, since a model read the Thursday a week later. A question about the past ("what was on Monday") may look a week back. It goes back once, and then the look runs as the model asks for it: a look changes nothing, so nobody is asked. The cases are in `day-words.json`.
  The same goes for the one event of a `calendar_add` or a `calendar_change`. When the text holds a weekday in another language, its names come from the phone, and that weekday alone is held against the call. An event that comes from a page, a mail, a photo or a file is left alone: its day is not from the person's words. "On the fifth" is held against the call too, in English words or in digits. A change that is said to a card is held to the day in it as well, for an event and for a reminder (`CardChange.dated`).
- `EventDay` is plain code and works before `DayWords`. Around the turn of the year a model writes the old year, and beside the date it writes a weekday that nobody said, so the card asks which day is right. So a date that is nearer to today a year later moves there, unless the person named the year, and a weekday that they did not say is dropped. Both only for words of the person. When a photo or a file came with this message or one of the two before it, the call stays as it is, since the weekday can be from there. A page or a mail that was read in this turn or the two before it counts, also when the message names a day or a time ("put the choir in, but at 19:00"), only for an event that it has dates of its own for and that holds a word of the title or the day of the event, or that it names the weekday of the call for beside a word of the title ("Rehearsal on Thursday, 20:00"): a search for the weather or a page on another thing does not, so an invented weekday is dropped there. Where such a source counts, the weekday stays, and a date in the old year is still moved to the new one unless the source or the person names that year; the weekday that stood with the old date goes then, since it no longer fits. A date that does not fit the weekday of a letter is asked about on the card. When they said one, the date in the new year is that weekday, at most three days off. An event without a time in the words got the minute of the clock, such as 13:07, or midnight. Such a call goes back once, so that the person is asked for the time. `AskCheck` looks at it before that, so that a mere greeting is not answered with "At what time?". The cases are in `event-day.json`.
- `DoneCheck` holds a written answer against what the tools really did. After a turn in which no tool changed, sent or made anything, the decision model says whether the answer claims that something was saved, noted, set or sent, or will be remembered. Once an earlier answer of the chat did something, or the person kept a note with a tap, the model gets the list of that and says whether the answer claims more than it. A turn that did something is not judged: a second wish that was left out is not found surely enough, and true answers were doubted, also when each kind of act was asked about by itself. In the same request it says who does the thing that the answer tells of: what a bank, a keeper in a story or a draft "noted" is not the assistant's own word. Words in a text or a translation that the person wanted are no claim, nor is a promise to answer in fewer words, nor what a mail says that somebody did. The whole answer is judged at once, since a claim can stand in the middle.
  In the same way an answer about the person's own things (calendar, mail, messages, contacts, folders, earlier chats) is held against a look. In a long chat a model answers from what was said before, and that may be old. The question goes to the decision model with the message alone: with the answer beside it, a small model takes the answer for what was looked up. It is asked while the answer still comes, so the end of the turn waits for one question only. Any tool call that may have looked there counts as a look, also a failed one. Nothing is asked when a folder, a file or a photo came with the message, or the answer just before it had looked.
  An answer of up to 600 characters that says too much is taken back once, and the model is told what is so, with what was done and must not be done again. A longer one stays, since the person has read it while it came. That one, and an answer that says it again, get a last line: "That was not done: nothing was saved, set, sent or changed." or, for a look, "This was not looked up, so it may be old or wrong. Say "look it up" to check." The first line would be the lie itself under a right answer, so it needs more than a second try does: at 0.6 or more it is a claim and the assistant's own, and the message is a wish or general. An answer that says itself that nobody looked gets no line. A no to running code does not count as a no here, since a sum can be right without it. Each question takes at most 2 seconds, and without a decision model nothing is judged. The words and cases are in `done-check.json`. A spoken answer is checked for an act only, as before.
  An answer that was stopped or cut is not judged. When the person taps Go on, the parts are judged once as a whole, against the question they began with. The first part has been read, so such an answer never goes back and at most gets the last line. A part that did something, or may have, is not doubted.
  In a chat that has read words of others it also asks whether the answer says that something of a paper was now remembered or noted, when nothing was: a paper can make a model say so. The model then answers once more without it. "Noted" about what the person said, or a word about what was saved before, stays. It does not look once the chat has kept something in About me, nor at a spoken answer.
  A no on a card is known for certain, so then `DoneCheck` always looks, whatever else the turn did, and asks only whether the answer says that the refused call was done. The model hears that it was not and answers once more. When it says it again, the line "That was not done, because you said no." stands there. A card that nobody answered is not a no.
- In Live a wrong "it is set" is heard before it can be taken back. So the first question goes out with the turn, and the voice waits only while a false claim is possible (`AgentEvent.Hold`). In a realtime session the last message is the voice model's, and it often makes a question back of a request that came in two halves: "What time would you like the haircut?". Judged by that, nothing was to be done, and "I've added a haircut" was spoken with nothing added. So the check gets what the person said themselves, with their words before it that nobody answered (`DoneCheck.wish`). An answer that is only words is spoken as it comes. After a tool did it, the voice starts with the first sentence that names a day, once that day is checked. When something is to be done and no tool did it, the voice waits for the whole answer. An answer that says it again is replaced by "That did not work. Nothing was set, sent or changed." When the decision model has no answer after 1 second, or there is none, the chat model is asked too, and the first answer counts. The most is 4 seconds: a longer silence ends a talk. Without a decision model the chat model is asked at the start whether something is to be done.
- In a talk that has already set something, "it is already set" can be true and "that is set too" can be false. So in Live the decision model also gets what the tools said before.
- A tool that waits for a tap, such as a timer while the phone is locked, has done nothing yet. When the answer says that it is done, Live says "Not done yet. Tap the notification to start a timer" in its place (`PhoneStart.aloud`).
- `DueDay` is plain code. An answer after a reminder was set, and that names another day than the one in the call, gets the day of the reminder. A call with more than one day, or one that changes an event, is left alone: a moved event has two true days. The names of the days come from the phone, in the language of the answer. The cases are in `due-day.json`. The day is the one that was saved, after what the person changed on the card.
- `MovedTimes` is plain code. The model knows its own call best and said "3:00 PM" when the card had been changed to 11:30, though the result beside it was right. So the times that were changed on a card are put right in the answer, unless it names a new one too. In a realtime session the voice model can also have heard another time or listed other days than what was written down. Then its result gets a last line that names the time or the day it must not say. The cases are in `moved-times.json`.

`RunCheck` and `DoneCheck` offer the answers as a choice and take the likeliest one. A fixed limit fits one decision model only: another one said 0.6 for a clear yes where the limit was 0.8.

Short questions beside a chat, such as the one word above, the reading of a bill or a note for a folder, carry a limit for their words. A model that thinks first spends the same limit on that, and no list says so for sure. So every such request gets up to 4,096 tokens on top, or an eighth of a small window, and both together at most half of it (`roomy`). An answer that ended at the limit before its first word is a fault of that request, never a "no" and never "nothing found". Asking for less thinking [does not help](../design/quick-answers.md#what-does-not-help).

## Sensor

`Sensor.plan` asks the decision model (`decision` if listed, else the first by id) which tools a new message needs that its chat does not carry. It sends one batched question set to `/v1/systemone`: one noul question for "does this message need a tool at all" and one per missing tool. Code applies the thresholds: below 0.1 on the first question nothing is added, otherwise a tool at 0.8 or more is added. What happens before and after it is described in [which tools a chat carries](context-engine.md#which-tools-a-chat-carries).

| Property | How it holds |
|---|---|
| Never in the prompt | The call happens before the tool plan, with the message text only; nothing from it is sent to the chat model. |
| Prefix stays stable | Added tools are remembered per chat and the tool set only grows. One ask per message, and a retry reuses the answer. |
| Visible | Settings, About shows what picked the newest tools in the figures of the last answer: `window size`, `decision model`, `words` or `the chat model`. |
