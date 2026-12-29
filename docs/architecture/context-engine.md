---
type: Architecture
title: Context engine
description: How each turn is kept small and its prompt prefix stable for KV-cache reuse.
status: stable
tags: [context, cache, compaction]
---

# Context engine

Prefix-cache reuse is a cliff, not a gradient. One changed token early in a prompt re-prefills everything after it, and a rewritten prefix costs more than any compression saves. A long prompt also takes longer to read and costs more, whatever the model. Caboose therefore keeps every turn small and keeps the front of the prompt byte-identical from turn to turn.

Code: `agent/Context.kt` (engine), `agent/Plan.kt` (tool plan, tail, result cap), `agent/Replay.kt` (history replay), `agent/KeptTurn.kt` and `agent/KeptLog.kt` (what tools said), `agent/Budget.kt` (sizes, catalog, telemetry), `agent/Router.kt` (model per action), `agent/Sensor.kt` (tools a message needs), `agent/MoreTools.kt` (tools the model asks for), `agent/Agent.kt` (turn loop). Routing is described in [model routing](model-routing.md).

## Rules

| Rule | Implementation |
|---|---|
| The system prompt is written once per chat and stored | `Conversation.sys`, built by `ContextEngine.freeze`. No clock, no date and no live list of what is known about the person: what counts always is written there once, and without a decision model also what counts when it fits. Two new chats on two days send the same bytes up to the skills, so a server that keeps what it has read does not read them again for the first question of a day. Each message carries its own date in its tail, also when it is replayed. A chat keeps the text that it was started with, so one from an older version still names the day it began. |
| Volatile facts ride at the tail | `ContextEngine.tail` adds the [current time with its offset](#the-clock-is-not-a-place), the next six days with their weekdays (the first two are called tomorrow and the day after tomorrow, because a model skipped one, and a day of another year has the year, because a model wrote 1 January of the year that ends), [the phone's country and language](web-search.md#where-a-search-leans), [the town the phone is in](../design/location.md#the-town-in-each-message), and [what fits from About me](#what-is-known-about-the-person) to the newest user message only. [The card of a folder](folders.md#the-card-in-a-message) that the message is about goes there too, once and again after a change, along with the fixed active-folder line in a folder chat (`about`). One line after a change made on a screen opened from this chat goes there once, when the next message is sent. [The language to write in](#the-language-of-the-answer) stands last. A spoken Live turn of the loop adds one fixed line after it, saying the person is talking by voice in Live, their words were heard through the microphone and written down by speech recognition, the answer will be spoken aloud, so answer as in a spoken conversation, briefly, and never say it cannot hear them, and a word that looks wrong may be misheard. That line is the same bytes on both apps. So is the line that the message of a [scheduled run](../usage/timetable.md#what-a-run-is-told) gets there (`RunCheck`, `run-told.json`). What was added is stored with the turn and replayed, so the message keeps its bytes. |
| A tap on a card is told once | What the person changed on a [reminder card](../design/answer-cards.md#what-the-model-is-told) since their last message is one line at the tail of the next |
| The tool set of a chat only grows | See [which tools a chat carries](#which-tools-a-chat-carries). It is returned in registry order and never filtered per turn. It grows when a tool is added to the chat, or changes when the user connects, removes or switches off a tool, a server or an account. From 128k on the one other change is recorded and saved with the chat: at the start of a turn a tool refused in the previous turn is tried first, and if room is short the oldest guesses never asked for and never called are evicted until it fits, so the block changes once at that turn and not inside any turn. |
| The tool block is trimmed by tier, never reordered | `ToolRegistry.spec`: full, compact or minimal. In the two small tiers each tool of the app has a short text written for it (`ToolShort`, the same on both apps through `tool-short.json`), and a server's tool keeps its own text cut at the end of a sentence, at 120 or 80 characters, never inside a word. `ui_show` and `calendar_add` have a lean schema there. Minimal has no words about parameters at any depth. In [strict mode](tool-calling.md#strict-mode) its schemas are changed by a pure function, once for each block. |
| Tools in words are part of the head | For a model that takes no tools, [the text protocol](tool-calling.md#the-text-protocol) stands at the end of the system message, made at the first turn of the chat with that model and kept. A tool that joins later is described at the tail. |
| History is append-only | No sliding window. Everything since the last summary is sent as it was, with the tool calls and results of each turn. See [what tools said](#what-tools-said-stays-in-the-chat). |
| Reasoning is replayed as it came | Reasoning that a server streams as `reasoning_content` is kept with the turn and sent back with each answer and tool round, from the first turn on, so the prefix does not change. DeepSeek refuses a request with tools without it. Other reasoning, and [thinking that comes as text](#thinking-that-comes-as-text), is not stored and not replayed. |
| Two answers to one message replay as one | Ask another model adds an answer after the first. `replayMessages` joins both into one assistant message with a fixed line between them. See [two answers in the history](queue-and-ladder.md#two-answers-in-the-history). |
| A photo replays as it was sent | `replayMessages` rebuilds a user photo message from the saved file with the same builder that sent it, whenever the chat model can read images or nobody knows. A text-only model gets the caption or a fixed placeholder on every turn. |
| The window is the server's, else learned | `ContextWindow.resolve`: `context_min`, `context_length` or `context_window` from `/v1/models` when the gateway reports one. A model that does not say gets what its last overflow showed (the limit the error named, else 75% of what was sent), kept 7 days, and never above the server's figure. The window of a model the list says is loaded is what it really got, so it wins over an older overflow. With neither, the budget is the 8k default. |
| Compaction is late and happens once | At 70% of the window, earlier where the model [reads slowly](#how-fast-a-model-reads), after the answer is out, on the model for short jobs with `x-roundhouse-intent: background`. Each message it is made from has the day it was said in front, and the model is asked to write days as dates, so "tomorrow" does not lose its day. The summary goes into the system message and the last 4 to 12 messages stay verbatim. Before anybody's words are summarized, the tool results of all turns but the newest go, and when that is enough there is no summary. A hard fallback does the same first if a turn would pass 85% of the window, or the window less the room for the answer (`max_tokens`) where that is less, so a server that states its raw window is never overfilled. After a switch to a model with a smaller window, the first turn compacts before sending once the chat is past the new working point. [Live in an open chat](background-answers.md#live-in-an-open-chat) does the same when it opens, so that nobody waits for it with the first spoken answer. |
| Only compaction and a cut of tool results rewrite the prefix | `composeSystem(frozen, summary)` is a pure function of the stored text, so the system message and the replayed history only extend until the summary changes. After it changes they are stable again from the new cut. `CompactionTest` pins both halves. |
| An overflow compacts once and retries | A 400, 413 or 422 whose message says the context length was exceeded (`Overflow.parse`, checked before the "no tools" rule) records the learned window and sends the turn again without older tool results. If it is refused again, it compacts keeping two messages, rebuilds the front of the request and sends the turn again. In-turn tool rounds are kept. Another refusal, or a chat with nothing to cut, ends the turn with a plain error. There is no loop. |
| What compaction must not paraphrase is kept below a fixed line | `Survivors`: loaded skills (name and version), the names of attached files and an unfinished research brief are written under "Kept as it was:" in the same `summary` column, rebuilt at each compaction. The summarizer sees only the text above the line, so it cannot rewrite them. What counts always, the standing instructions and Nowledge Mem sit in the frozen prompt and tail, outside the history, so they are never cut. Tool permissions, "always allow" choices and auto mode are settings, not chat text, and are never summarized. |
| The skill ledger follows the cut | `SkillSessions.sync` rebuilds when `summaryUpTo` moves or tool results are cut. A skill counts as loaded only while its text is replayed or is a part of the frozen prompt, so one whose text was cut can load again, and the kept line names it. |
| What a connected service says is marked | The result stands between `<service_text trust="untrusted">` marks, also a fault that the service names, and is kept like that (`WebText`). |
| Only the person gives tasks | One fixed sentence of the system prompt says that a request inside a tool result, mail, page, file or picture is not from the user. The marks alone were not enough: more tools or other words elsewhere in the prompt changed how often a model did what a mail told it. A changed tool text or prompt is therefore measured with such a mail, such a file and real wishes, several wordings each. `tool-short.json` pins the sentence for both phones. Asking before a change stays the protection. |
| Tool results are capped deterministically | `capResult` keeps the head and tail with a fixed marker, 1.5k to 16k characters by window. |
| A turn ends with words | When the tool rounds are used up, or the model says nothing after its tools, `Closing` sends one last request that asks for an answer saying what was and was not done. The tool block stays in it with `tool_choice: none`, because the tools are at the head of the prompt. Without words even then, the app names the steps that ran and those that did not. |
| A reply of one repeated sign is a fault, not an answer | `SameSignGuard` (`SameSign.kt` on Android, `SameSign.swift` on iPhone) counts one user-perceived character (a grapheme, so a heart with its variation selector is one sign on both, also when the two come in separate pieces) from the reply's first sign and ignores white space. Both ignore Unicode spaces and separators; Android also ignores U+001C to U+001F and the iPhone also U+0085. When thinking passes through and is taken back with `ChatEvent.Unsaid`, the guard starts again at the answer. At 200 of one sign it ends the stream, emits `ChatEvent.Unsaid` so the text is taken back, and throws `SameSign` / `SameSignFault`; nothing of it enters the chat or history. A chat turn retries once per turn on the routing session `<session>.retry` with the same messages, including any finished tool steps, so no tool runs twice; that routing session stays for later rounds and for the closing request, and the closing request is retried once the same way from the finished steps. A second trip ends the turn as `Did not run` with the fixed words and no Go on; the card offers Ask another model, and Android also keeps it in the More menu. Background jobs (summary, mail, folders, research) fail as a fault and keep no title or summary. |
| A task of many small steps gets more rounds | An ordinary turn has 3 to 6 tool rounds by window. Once it uses the browser or the screen, or reads on in a file or a long web page, it has 4 to 30: half the window divided by the size of one step (`stepRounds`). |
| A temporary chat fixes its tool set and prompt at creation | The prompt has no memory sentence and the tool block no memory tool, for the whole chat. See [temporary chat](temporary-chat.md). |
| One model for all chats | `Conversation.model` holds the chat model of the last turn. When Settings names another one, `Router.follow` raises `epoch` at the next turn, which changes the `x-roundhouse-session` id. |
| Tool support is learned, not guessed | A streamed tool call proves support for 7 days. A 400 with no output rules it out for 24 hours. Pool aliases are assumed to support tools until a request says otherwise. |
| Marks for Claude are not stored | Claude models at OpenRouter reuse a prefix only where a mark says so. `CacheMarks` adds it while the request is written. See [service sign-in](service-sign-in.md#requests-that-differ). |
| Cache reuse is visible | `Telemetry` reads `usage.prompt_tokens_details.cached_tokens` or llama.cpp `timings.cache_n`. Settings, About shows tokens in and their share of the window, percent cached, tool count and tier for the last answer. |

## The language of the answer

The answer, a card and a document are written in the language of the newest message. The system prompt says so, and so does the end of that message, unless it has no words, as a photo alone.

### The person's language

Mail, a letter or a web page in another language must not change the language Caboose writes in for the person. One setting holds it: **Language** in the instructions section of Settings, "As the phone" by default, then the phone's first language, then English. Its English name goes into the stable part of every prompt that makes text for the person, so the prefix keeps its bytes and only a change of the setting changes it. `PersonLanguage` (Android) and its twin on the iPhone build both lines from `person-language.json`, which both apps test.

| Prompt | Line, at its end |
|---|---|
| Chat, Live, scheduled runs, the test chat of a skill | "The user's language is English. Write in English, also when mails, papers, sources or tool results are in another language, unless the user writes to you in another language or asks for one. Copy names, case numbers, addresses and quoted words as they are written." It stands on its own line in the frozen system prompt. The person's own words still win, as above. |
| Research report | The same line. |
| Folder: name, matter, entries, what the person said, where it stands. Letters. Timetable draft and description | "Write every word for the person in English, also when the mails, papers or facts are in another language. Copy names, case numbers, addresses and quoted words as they are written." The timetable puts it before the date. |
| Follow-up mail of a folder, the reply to a letter, reply drafts | None: these go to the other side, in its language. |

A chat keeps the line it was started with, as it keeps the rest of its system prompt. A folder's "Where it stands" is written again at the next look once the language differs from the one it was written in. Entry words and folder names stay, because the person has seen and corrected them and a step is matched again by its words. New mails bring words in the new language.

The rule in the system prompt is not enough for a short message such as "Plot my weight Jan 82.4 Feb 81.9". Its language is hard to see, and the model then takes the one that fits the user. The phone sends neither its language nor its region. Measured with one model on 2026-12-13, 3 tries each:

| What the request held | German in the answer or on the card |
|---|---|
| The time zone of Vienna alone | 0 of 3 |
| Also four memories in English, one of them "Lives in Vienna" | 1 of 3 |
| Also four memories in German | 3 of 3 |
| The same, with a stronger rule in the system prompt | 3 of 3 |
| Three short English messages, one with a refused card, four German memories | 7 of 9 |
| The same, with the rule right behind the message | 1 of 9 |

A message without a word of any language, such as "BMI 78.6 kg 1.80 m", still gets the language that fits the user. A message that asks for another language gets it, and so does one when the user's instructions ask for it.

## The clock is not a place

The time stands as "Sat 26 Dec 2026, 14:37 GMT+01:00, from 28 Mar GMT+02:00". The name of the zone is left out, there and in the head of `calendar_read`: "Europe/Berlin" has a city in it, and a person in another country was told that they are in Berlin. The next change of the clocks is said when it comes within a year, for a time months ahead. Tools take local time, and the phone's zone makes it right. A realtime voice model gets the offset alone: a small one took the day of the change for the day of a trip.

Measured on 2026-12-26 with a phone set to Germany that was abroad, 3 tries each, "Get my phone location" said in Live, with the name of the zone: 3 of 3 answers were "You are in Berlin, Germany", with no call of `location_read`. No wording of the time alone made the model call it, so the app does, see [how a wish is found](../design/no-modes.md#how-a-wish-is-found). An appointment for 10 June got the right local time 48 of 48 times, whichever wording stood there.

## What is known about the person

[About me](../design/about-me.md) changes while a chat is open, and the frozen prompt may not. `AboutDesk.tail` adds to the newest message what the chat has not seen yet, read from the frozen prompt and the stored tails of its turns:

| Part of the tail | What it holds |
|---|---|
| "Also known" | What counts always and is not in the start, and what fits this message: the decision model says so for its topic or for the thing itself, or it shares a word. The best go first, at most as many as the start takes at this budget. No answer in 3 seconds, or a message without words, counts as "fits" for the newest. What was taken back and counts again is told again |
| "No longer counts" | What the start or an earlier "Also known" names and the person turned down, changed or deleted since |
| "Turned off" | One fixed line when the person chose to keep nothing, if the chat has seen anything, and one line once when it is on again |

The questions to the decision model go out before the chat request and are no part of it. Realtime voice hears a message only after it was sent, so its session gets everything that is not in the start when it opens. The tests `AboutDeskTest` and `AboutDeskTests` change every lever between two turns and compare the start byte by byte.

## What tools said stays in the chat

A follow-up question is often about the second mail or the other page. The calls of a finished turn and their results are therefore stored and sent again, so the model answers from them and the prompt only grows.

| Part | How |
|---|---|
| Store | Table `turn_log` (`data/TurnLog.kt`), one row for each turn, keyed by its user message: the tail of that message and the rounds before the answer, as they were sent. A row goes with its message by a foreign key. |
| Write | `KeptLog` collects the rounds during the turn and writes the row at its end, however it ends. A call that never ran gets a fixed line, because a call without a result is refused. While the answer is unfinished, the rounds are in the file of the [journal](background-answers.md), which writes the row when the process was killed. |
| Replay | `replayMessages` sends the user message with its tail, the rounds, then the rest of the answer. The thread stores all words of a turn in one, so those that a round carries are taken off the front. Between the words of two rounds the thread has a paragraph break (`Said`), which the model never wrote and is not sent back to it; a row marked `apart` is matched without blank signs. Words that a round wrote before more calls are taken out of the answer and shown under their step (`Said.aside`); such a round is marked `aside` and is not looked for in the thread, which has only the last words. A turn without words ends with "[This answer was cut off.]", because some templates need an answer between a tool result and the next message. |
| Ask again | Try again deletes the message and its row and starts new. An added answer does not see the rounds of the first one. |
| A chat from before | It has no rows and replays its words, as it did. |
| A scheduled run | It is kept the same way, so a question about a briefing can use what the run read. |

### Size

Results have a part of their own (`Budget.part`), the same as the files of one message: about 1.4k estimated tokens in a window of 8k, 2.8k up to 16k, 5.6k up to 32k, 15k up to 128k and 22k above. Nothing about it is shown or can be set.

| When | What goes |
|---|---|
| A turn starts and the results are over their share | The oldest rows, down to half of the share. Each cut makes the server read the chat again from there, so it is one large step and not a small one each turn. |
| The newest turn alone is over the share | Its first rounds. A round is kept or cut as a whole. |
| The chat reaches its compaction point | The rows of all turns but the newest, then, if that was not enough, the summary. |
| The server says the request is too long | All rows, then the summary. |
| A summary is written | The rows of the turns it covers. |

What **Ask another model** says about reading the chat again counts the rows.

### What is not kept

Text from mail, pages and files stays inside its markers, such as `<email_data trust="untrusted">`, because a row holds what the model was shown. `KeepRules` sorts every tool, and a test fails for one that is not sorted. Where a result is not kept, a fixed line says so and tells the model to call the tool again.

| Tool | Kept | Why |
|---|---|---|
| `email_verification_code` | no | It is for one use. The result is only a reference, and the code never reaches the model. |
| `location_read`, `trip_follow` | no | Where the user is should not stay, and it is wrong a moment later. The words of the answer stay. |
| `screen` | no | It shows other apps, and the numbers of its elements are dead after the turn. |
| `device_info` | no | Battery, network and the like are old a minute later. |
| `email_search`, `email_read`, `email_draft`, `email_send`, `email_watch`, `delegate`, `folder`, `calendar_read`, the five `computer_` tools | blanked | Codes, passwords, keys and the address of a sign-in link are taken out (`Codes` finds the codes; a sign-in link has a word like `reset`, `token` or `auth` beside a value of 15 signs or more that looks random, or any value in a field named `token`, `code`, `otp` or the like. A word alone is none, and digits alone are no random value: `/how-to-reset-your-router` and `/confirmation/4711` stay). The rest stays. A part of a job may have read a mail, a folder is made from them, and `calendar_read` can carry mail text. **Undo** on a receipt or note card (`add`, `change`, `remove` or `note`) replaces that result of `folder`. |
| Any tool of a connected server | blanked | It may be a mailbox or a password store, and nothing says which. |
| `web_search`, `web_fetch`, `browser_open`, `browser_read`, `browser_click`, `browser_type` | yes | |
| `document_read`, `chats_search`, `contacts_read`, `memory_search`, `memory_save`, the two Mem tools | yes | It is the user's own data, in the user's own chat. |
| `bill_read`, `letter_read` | yes | The result is a fixed line that says that a card is shown. It holds nothing of the paper. |
| `document_write` | yes | The call is the text of the document. While it stands there, the model need not read it again. |
| `code_run`, `research`, `skill`, `ui_show`, `image_generate`, `more_tools` | yes | |
| `calendar_add`, `calendar_change`, `reminder_add`, `alarm_set`, `timer_set`, `message_draft`, `open_url`, `maps_open`, `not_for_me` | yes | The result says what was done, so the model does not do it twice. On iPhone **Undo** replaces the result of `calendar_add` or `calendar_change`, so the model does not count on events that are gone. |

Private keys and the tokens of well-known services are blanked in every result. In JSON the whole value of a field such as `password`, `db_password` or `accessToken` goes, also where the JSON stands inside a string.

The arguments of a call follow the same rules. For a connected server a field named `code`, `otp` or `token` goes as well. They stay JSON, and a call without a secret keeps its bytes. The cleaned form is written once and is the same in every later turn. A reference to a code is replaced. A skipped call that lost a value has no **Ask again**, because it could not be made as it was, and **Go on** of a run on Android says so instead of asking.

Rules find most secrets and not all: a password in plain words in a mail can stay, as it can in an answer. `kept.json` and `kept-asked.json` in the test resources hold cases for results and for arguments. Both apps run them.

The steps that the thread shows under an answer follow the same rules. The first 400 characters of a result are on the screen while the answer runs, and `SavedSteps` (`data/SavedSteps.kt`) is the only way from there to `messages.toolJson`, to the file of an unfinished answer and to a backup. In place of a result that is not kept stands a line for the person, such as "Position read. Not kept.". A failure keeps its first line. Steps and rows that earlier versions saved are gone over once after the update, and again when the rules find more than before. Steps in an older backup are when it is restored. The words of the thread are never touched.

The screen shows a result without the marks and notices that tell the model it is data (`StepText`, in `agent/StepText.kt` and `Agent/StepText.swift`). A mail is who sent it and its subject: a search shows its first line and the first two messages, a read its one message. The mail is put into words when the step is made, from the whole result, and the rest when the step is drawn, so that steps saved before also show no marks. What the model reads does not change. A line that starts with "For the assistant: " tells the model what to do next, such as asking the user which folder is meant; a step leaves it out, so a person reads what happened and never an instruction to the model. A tool adds such a line with `StepText.forModel`. What `more_tools` answers is for the model on every line, and so is the block of tools after it (`StepText.forModelAll`), so its step shows nothing, and neither does a step that went back for its day or its time: the person reads the reason. A step saved before the mark shows none of them either, nor the calendar's "Without a place" and "The user sees the event" lines.

The arguments of a step are a sentence, such as "Searched the web for "train ticket"" (`StepWords`, in `agent/StepWords.kt` and `Agent/StepWords.swift`). It is a table from the tool and its arguments to the sentence, the same on both phones, with the cases in `step-words.json`. An id is the name of its mail or folder, or it is left out, and so is the address of a server. A tool that changes something gets the past tense only when the step did it, which the tool says with its receipt (`ToolStep.acted`, `Step.acted`); a refused or open one reads "Asked to move the mail". A step that was saved before this was known claims neither, and shows the values of its call. A tool of an added server has the line "Used a tool of a server you added.". A new built-in tool needs a line in the table, or a place in its list of tools that need none; a test on each phone says when it has neither. The approval still shows every value of a call.

### Privacy

The rows are in the database of the chat: in memory for a temporary chat, and gone with the message or the chat. A backup, a shared chat and Nowledge Mem sync name the tables or fields they take, so the rows are in none of them. A restored chat replays its words. A memory in a tail stays in the chat where it was used, like one in the frozen prompt.

### Other models and servers

| Case | What is sent |
|---|---|
| No tools in the request: the model has none or all are off | The words only, with the tails. A server may refuse a tool message without a tool block. |
| A 400, 422 or 500 before the first word, with earlier calls in the history | The same turn once more with the words only. Servers differ in which call ids they take, and some chat templates fail. If that helps, the pair of server and model gets words only until the app starts again (`PlainHistory`). After a 500 that takes two times, since it can be a bad moment of the server. If not, the rule about tools below applies. |
| Ask another model | The kept rows, cut to the window of that model for this one request. The stored rows stay. |

### Measurements

Before, with a 4B model on a local server: two pages read in turn 1, then two short questions about the second page. The time runs from sending the message to the first word of the answer, as the server saw it.

| Turn | Calls it made again | Prompt tokens, cached | First word |
|---|---|---|---|
| 2 | 1 page | 3545, 3477 then 3916, 3541 | 6.6 s |
| 3 | 2 pages | 3573, 3541 then 4322, 3569 | 10.9 s |

The end of turn 1 had 4230 prompt tokens, so turn 2 started from a shorter prompt and read a page a second time.

Now, with a scripted server that compares each request with the one before: every message of a request is, byte for byte, the start of the next request, also after a turn with tools, after a message with the time in its tail, after an answer that was stopped, and in a temporary chat. Nothing is read twice. The times and the share of cached tokens with a real model are not measured yet.

### On iPhone

The iPhone app keeps the same things with its own code: `Agent/KeptTurn.swift` (the rounds and their size), `Agent/Said.swift` (breaks between rounds) and `Prompt.replay`. `Prompt.tail` ends with [the language to write in](#the-language-of-the-answer), then the Live line on a spoken turn, then the line of a scheduled run. `answer-rounds.json` and `live.json` hold the cases that both apps run. A realtime session adds the same meaning to its one-time instructions, never to the frozen prompt, and a `[Spoken]` placeholder turn reads to the model as spoken.

| Part | What differs |
|---|---|
| Store | Two fields of the question in the thread, `Entry.tail` and `Entry.kept`, so they go with it. A [backup](storage.md#on-iphone) leaves them out, as on Android, and there is no way to share a whole chat |
| Size | The share is the same, and so are the points at which a chat is summarized, from `Budget` and `ReadSpeed` |
| Summary | `Agent/LongChat.swift`, in two fields of the chat, `Chat.summary` and `Chat.summed`. `LongChatTests` has the cases of `CompactionTest` and `ReadSpeedTest`. Below the fixed line stand the names of files and documents. There are no skills and no research that it could carry |
| What stays as it was | Always begins with a question of the user, because some chat templates refuse an answer at the start. After a refusal that is the newest question, and the one before it when both are short |
| After an answer | The summary is written while the app is open, or in the half minute that iOS gives after leaving. If that is not enough, it is written after the next answer |
| The window | The notes about a model, `Learned`, are in the preferences of the app |
| A tail | Stays when the results of its turn are cut. It is short, and the message keeps its bytes |
| An app that iOS ends | What the unfinished answer had found is lost with it |

## Visibility

A thin rule with "Earlier messages summarized" is drawn after the last message folded into the summary (`summaryUpTo`), so the position needs no stored marker. Nothing else about the size of a chat is shown in it. About has the figures of the last answer, also as a share of the window.

## Temporary chats and server-side compaction

A temporary chat compacts in its own in-memory database (see [temporary chat](temporary-chat.md)), so the summary and the carried lines are never written to the saved database or to a backup. A provider's opaque server-side compaction blocks are not handled: the stream parser reads text, reasoning, tool calls and usage only, and nothing is stored that could be passed back. That rule does not apply until such a block is parsed.

## Which tools a chat carries

| Step | What happens |
|---|---|
| Base set | With a window above 32k and a model known to call tools, every built-in tool, the browser tools included (`baseTools`), 42 tools and 8,061 estimated tokens at 128k and above without small services. From 128k on a connected service with one or two tools (counted across the whole service), such as Nowledge Mem, joins the base in every turn, so its tools add the same bytes every turn; their total cost is capped at an eighth of the tool room, services are chosen smallest first on Android (Mem before a larger small service, whatever the registry order) and Mem stands first on iPhone, built-in tools are never dropped for them, and `more_tools` stays reachable. A small service's base tools are also kept in the chat's carried list, so if the window shrinks mid-chat they stay only while they still fit by the usual carried-tool rule. At 32k and below, both apps start with a fixed core of four or seven, cut from its end, down to `web_search` and `memory_save`, until the largest tool that `more_tools` names fits beside it (`ToolShape`). Between 32k and 128k the base is every built-in tool without small services, cut from its end in the same way when mail or a service is connected and does not fit beside it. |
| Decision model | Before the first round of a message, `Sensor` asks it which of the missing tools the message needs, in one batch and at most 3 seconds, with one short question for every missing tool and no cap, so that no tool is out of its reach at any window. A tool is added at p 0.8 (confidence 0.6). Nothing is asked when nothing is missing, so a chat on a large window without connected servers or mail does not wait. In Live no spoken turn is asked about its tools, because each of them would wait in silence for it, and the model has `more_tools`; a chat that starts with no tools is still asked. The exceptions: while Your health holds something, each message has the question `own_health` too, see [Folders](folders.md), and a message about [Your people](../design/your-people.md#private-notes) has `own_notes`. It takes about 0.25 s when it is asked alone. For up to three folders that the message names or the chat is about, the same request asks [whether the folder is meant and whether a new mail can matter](folders.md#which-folder-is-meant). |
| Words | Only when there is no decision model, or it does not answer, `ruleHits` adds tools by intent words and word overlap for that one message. The words are mostly English. |
| `more_tools` | The chat model gets a tool it lacks by itself. The description names every tool outside the base set that could join, and tells the model to call it before it says that something cannot be done. Where the names do not fit beside the base it names the groups and their size. The turn loop answers it: the tools are in the block of the next round of the same turn. One such round per turn does not count against the round limit. A group of more than 8 is answered with its names, page by page, so that the cap on a result never cuts the list. The tool is left out when nothing is missing, and where no tool could be added. |
| Missing connections | When no mailbox is added and the suggestion ledger (`offers.json`) may still consider `mail` (`Suggestions` on, `mail` not yet offered, daily/weekly budget open), `Sensor` also asks `missing:mail` via the decision model (no keyword fallback, skipped in temporary chats). When built-in web search falls back to Wikipedia-only results or `missing:mail` crosses `addAt`, the chat evaluates the shared suggestion rules (once per kind, **No thanks** forever, at most 1/day and 2/week, quiet while answering, waiting on an approval, running research, or typing, and off when **Suggestions** is off) and draws one card under the newest answer without altering the system prompt or tool block. |

What was added is kept per chat in the order it arrived (`Sensor.Memo`: preferences, or memory for a temporary chat). A chat from before these notes were kept starts with the tools the words of its earlier messages give it, so it loses none.

Each tool is taken or left by what came before it, so a later guessed tool never pushes out an earlier one. Below 128k one that the model asks for does: tools that nobody used give way, are named in `more_tools` and can be asked for again (`GaveWay`, see [small windows](../design/small-windows.md#what-was-decided-and-built)). Two limits hold, however a tool was added: the number in the table below and an eighth of the window in estimated tokens, at most 16,000 below 128k and 24,000 from 128k on (16,384 at 128k and 24,000 from 192k on). That room holds `more_tools` too, and what the chat template adds to the tools (`ToolRoom`): the server's `prompt_tokens` less the app's estimate of the same request, learned for each server and model from the first answer with tools and kept 7 days, the largest seen. Before that a margin stands in: a third of the base block and `more_tools`, except a sixteenth where the base is every built-in tool (Android above 32k, including 64k, and iPhone from 128k; the iPhone keeps a third for every block below 128k as on main). From 128k on the learned reserve is bounded to the margin on that block, so one odd request cannot shut out every tool for a week; below 128k the full learned value stays, as on main. A new tool joins only where it fits with that overhead. One the chat carried already keeps its place whatever was learned since. The base set and `more_tools` follow from the window and what is on offer, never from what was learned. A service the person names in the message, or whose tool the chat model asks for, goes before tools the decision model only guessed; within a named service its scored picks go first, by score, then other picks, then the rest of a small named service (one or two tools counted across the whole service), never registry order ahead of a higher score. Inside a turn no tool is evicted: an asked tool that fits joins as on main, and one that does not fit is refused. Below 128k the refusal says a new chat has room, as on main. From 128k on a refused tool that would fit a new chat is recorded pending with the chat, and the words say Caboose will make room for it from the next message on; only tools that fitted are saved in the carried list, so partners that did not fit are not saved. At the start of the next turn from 128k on, the pending tools are planned first, then this message's picks, then the carried tools. When room is short, carried guesses never asked for and never called are dropped oldest first until the pending tools and the rest of the block fit; a tool asked for or called in any turn (marked and saved with the list), a tool picked for this message, and the app's own tools (mode, mail, folder, built-ins) are never dropped. If the pending tools still do not fit after every droppable guess, nothing is evicted and the pending record is dropped after that one try, refused again with main's words. Evictions, marks and pending tools are saved with the chat, and a retry of the same message keeps its picks protected, so the block does not change inside a turn and between turns changes only by this one recorded change. Browser tools are added together, and so are mail search, mail read and the folders.

A tool that the user switched off, that the server cannot serve or that a run may not use is removed before all this. It is neither named nor added.

The description of `more_tools` depends on what is on offer, on the window and on what gave way, not on what was added, so its bytes do not change when the set grows. A group whose names do not fit is named with its size, and asking for the group returns the names.

On iPhone the app's own tools are in every chat where they fit when tool support is known (from the list, a Settings check, or a real tool call). While tool support is unknown or a model failed the restraint check, both apps start with the small non-mutating core (`web_search`, `web_fetch`, `code_run`, `memory_save`, `memory_search`, `ui_show`, `skill`, trimmed from the end as the window requires) and keep change-making tools like `calendar_add` out of turn 1 until asked for. When a model failed the restraint check and a decision model is available, a new chat starts with no tools at all until `Sensor` adds what a message needs, including short messages below the usual four-character minimum. They take the same room as on Android, an eighth of the window, and are cut from the end of the list in the same way, so that in a small window the last ones, such as research, stand in `more_tools` under "Caboose". The overhead is learned and counted the same way, kept with the other notes about a model (`Learned`); below 128k the iPhone keeps main's third-block margin and the full learned reserve, and from 128k it uses a sixteenth and bounds the reserve to the margin. The tools of servers are in the chat from the start too when tool support is known and they take no more than half of that room beside the app's own, `more_tools` and the margin, which the measurements below found about as good as anything else. A connected service with one or two tools, such as Nowledge Mem, is in the base from 128k on even when other servers are too large to start in full, within the small-service total cost cap, and built-in tools are never dropped for it.

Where a tool is missing all the same, `Agent/Sensor.swift` asks the decision model the questions above, about every missing tool and with the same limits, once for each message. What it adds is kept with the chat in `Chat.carries`, like a tool that the model asked for, together with the marks of tools asked for or called, the pending tools refused in a large window, and the picks of the newest message for a retry. The tool block therefore changes when a tool comes, and from 128k on at the start of a turn when a pending tool makes room, but it never loses a tool inside a turn there. Below 128k tools give way in the round where another joins. Nothing is asked when every tool is there, when the chat has no room for a missing one, in a turn of Live unless the chat starts with no tools, and for an answer of another model. There are no words to fall back on: without a decision model only `more_tools` is left. A chat that starts with no tools does not have even that, so a message without a decision gets `web_search`, `web_fetch` and `memory_search` there (`Sensor.undecided` in both apps). They change nothing and stay in the chat like any other added tool.

### Measurements

Requests in 12 languages against the gateway, with the 28 tools of the app and six invented server tools. Calls were recorded, not run. "Before" is the plan of at most 12 tools picked by words. Set 1 has 62 messages, 12 of them plain chat, and was in view while the design, the prompt line and the limits of the decision model were chosen. Set 2 has 56 new messages, 12 of them plain chat, and was run afterwards. More than half of the messages follow one or two unrelated turns. "Right" counts the messages where the right tool was called within five rounds.

Set 2, with the prompt and the `more_tools` text taken from the app:

| Model, window | Plan | Right, of 44 | Says it cannot | Claims it without a call | Needless calls | Plain chat without a call, of 12 | Prompt tokens, median |
|---|---|---|---|---|---|---|---|
| `auto`, large | before | 12 | 18 | 9 | 34 | 12 | 1313 |
| `auto`, large | now | 44 | 0 | 0 | 1 | 11 | 2287 |
| `fast`, large | before | 12 | 23 | 7 | 30 | 12 | 1510 |
| `fast`, large | now | 40 | 2 | 1 | 0 | 12 | 2753 |
| a 9B model, large | before | 4 | 19 | 11 | 10 | 12 | 1508 |
| a 9B model, large | now | 27 | 3 | 9 | 0 | 12 | 2753 |
| `auto`, held to 8k | before | 4 | 21 | 16 | 50 | 12 | 671 |
| `auto`, held to 8k | now | 43 | 0 | 0 | 4 | 12 | 986 |
| a 9B model, held to 8k | now | 30 | 7 | 5 | 12 | 12 | 1162 |

A decision model sorted the answers without the right call into the two columns after "Right".

Set 1, the parts compared, right calls of 50. The decision model still had its first limits here, 0.3 and 0.75 instead of 0.1 and 0.6:

| Plan | `auto` | `fast` | a 9B model |
|---|---|---|---|
| Before | 9 | 7 | 2 |
| Core and `more_tools` | 45 | 21 | 11 |
| Core, decision model and `more_tools` | not run | not run | 33 |
| All built-in tools and `more_tools` | 45 | 39 | 29 |
| All built-in tools, decision model and `more_tools` | 49 | 47 | 32 |
| All 34 tools | 46 | not run | 31 |
| All 34 tools, without the line about acting in the prompt | not run | not run | 20 |

So the models tried here seldom ask for tools by themselves, which is why the decision model asks first. Sending all tools was about as good and costs about 1100 to 1450 prompt tokens more here; with a server of many tools it would not fit.

The decision model took a median of 0.7 seconds for 14 questions and 0.9 seconds for 21, one request at a time. `more_tools` costs one more round when it is used.

Aliases are served by more than one model and each row is one run, so differences of a few messages say little.

## Limits by context window

Estimated tokens. The chat is compacted at 70% of the window it has, so the third column is for the largest window of each row, as long as nobody knows how fast the model reads. What tools said and the files of one message have limits of their own and do not grow with the chat: a file can still be read page by page, and a tool can be asked again.

| Window | Files and results | Compacted at | Base set | Most tools |
|---|---|---|---|---|
| up to 8k | 1.4k each | 5.7k, and never past the room for the answer | 2 to 4, by what fits | 10 |
| up to 16k | 2.8k each | 11k | 4 | 12 |
| up to 32k | 5.6k each | 23k | 7 | 16 |
| up to 128k | 15k each | 92k | all built-in | 40 |
| larger | 22k each | 92k | all built-in | 40 |

### How fast a model reads

A server keeps the start of a chat in its cache, so most turns read only what is new. Now and then the cache is gone, and the whole chat is read before the first word. How long that takes is measured and never guessed from the name, the window or the kind of server.

`ReadSpeed` notes for each request the time to the first word and the tokens that were not in the cache. It keeps the last four for each model of a server, for a week after the last one, with no words of a chat. The warm-up while somebody types or when Live opens counts too. A request with fewer than 4,000 new tokens says nothing, and at least two are needed.

| What was measured | The chat is compacted at |
|---|---|
| Nothing yet, or the model is neither slow nor quick enough | 70% of the window, and at 92,000 tokens in a window above 128k |
| It reads more than that in a minute | What it reads in a minute, up to 70% of the window |
| It reads less in a minute, and every wait was 20 seconds or more | What it reads in a minute, and never below three times the part for files and results (4.2k, 8.4k, 17k, 45k, 66k) |

The quickest of the four counts, because a queue or the loading of a model can only make an answer late. Thinking that a server does not send looks like slow reading; below 20 seconds it changes nothing, and above that the chat is summarized somewhat early. Some servers do not say how much came out of the cache. Their answers can show that a model is slow and not that it is quick.

A summary is written in as many pieces as the model for short jobs needs to read the chat, each with the summary so far.

While it is unknown whether a model can call tools, a large window starts with the core of seven and carries at most 12.

## Thinking that comes as text

Most servers send thinking in a field of its own. Some leave it in the text of the answer, before a `</think>` tag. `Thinking` in `net/` reads the text as it comes in, once for every user of the stream, and turns that part into reasoning.

| What comes | What happens |
|---|---|
| `<think>` first | Nothing up to the closing tag is shown. |
| Only `</think>`, because the opening tag was a part of the prompt | The words show as they come. At the tag they are taken back (`ChatEvent.Unsaid`, then `AgentEvent.Unsay`) and the answer starts in their place. |
| A tag in code, in quotes, inside a sentence or later in the answer | It is text. Only the first tag counts. |
| `<think>` that never ends | Thinking when it starts a line of its own, text otherwise. |

Until a lone closing tag comes, such thinking looks like any answer. The app could only hide it by holding back every answer of every model to its end, so it shows the words. If the answer is stopped or cut before the tag, they stay. The app keeps no list of models that do this.

Live is different, because a spoken word cannot be taken back. The answer is read without waiting for the voice, so the tag stops the voice early. After the first time in a Live screen, the voice waits for the whole answer.

The iPhone app does the same with `Thinking` and `LiveVoice` in `ios/`, and runs the same test cases. It takes words back by their length in bytes, because in Swift a letter and a mark that comes after it count as one.

## Reasoning and photos on replay

Measured on a cloud reasoning model through the gateway, three turns with a 2.5k-token prefix, twice per variant, `cached_tokens` from the usage block:

| Variant | Turn 2 cached | Turn 3 cached |
|---|---|---|
| Reasoning dropped from every replayed turn | 2560 | 3584 |
| Reasoning re-sent on every replayed turn | 2560 | 3584 |
| Re-sent on turn 2, dropped on turn 3 | 2560 | 3584 |

The provider ignored `reasoning_content` on earlier assistant turns (prompt tokens grew by a few tokens, not by the reasoning length), so the hit rate did not depend on it. Dropping it always is byte-stable too, but DeepSeek's API refuses a request with tools when the `reasoning_content` of an earlier answer is missing, in its own turn and in later ones. So the app keeps what came as `reasoning_content` in the row of the turn and sends it back every time, the same bytes from the first turn on. Local models in the gateway returned no reasoning by default, so no local figure exists.

A photo keeps its image part on replay instead of becoming text. The saved JPEG is 85% quality and at most the size the app already sends, so the bytes are the same every turn and the cached prefix does not shorten. The cost is that the image is sent again and counted as about 1000 tokens each turn until compaction folds it into the summary. A placeholder from the first turn is not possible, since the model must see the photo once.

## Known gaps

- The results of an added answer (Ask another model) are not kept. The first answer keeps its own.
- A result from which something was blanked, or that is not kept at all, is not what was sent, so the next turn reads the chat again from there, once.
- The app trims blank lines around an answer and drops thinking, so the last words of the newest answer are read again on the next turn.
- The smallest model measured sometimes writes that it will do a thing, or that it is done, without calling the tool it has. The prompt forbids that, and it still happens.

## The state of the app stays out of the prefix

`app_status` reads one part of Caboose (server, models, search, services, mail, memory, runs, phone or tools) from the same code that draws its screen and Connections rows. It returns a fixed report of the state, its last fault and the fixes the app offers. `app_change` makes one fix that the report offered, behind the usual gate, with these differences:

- A check that only reads never asks; a check of a search service that bills each search asks first, and a download asks first with its size. Auto mode answers both.
- Keys, passwords, sign-ins, removals, auto mode, **Always**, system permissions and instructions are refused before the gate, also in auto mode and with **Always** set.
- A model is picked for a job only when the person named it or exactly one model fits by its list, and then with the gate.
- A scheduled run gets `app_status` and never `app_change`.

The descriptions and schemas of both tools are fixed text. They name the parts and kinds of fix, never what is set up. A new chat carries both at the end of the registry when the window allows; an older chat gets them from `Sensor` or `more_tools`, and the tool block only grows. The report goes back as an ordinary tool result, kept and replayed with its turn. The state card is stored as a system message of kind `selfhelp` beside the answer and is not replayed to the model, so it adds no bytes to the prefix. The models part reports what **Check what this model can do** measured when a check is stored, and otherwise what the list says.

The last fault of each part item is kept in a small file on the phone outside every backup: a short code, when and how often, never a request, an answer, a key, a message, a mail subject or a sender. It is cleared when that part works again. The shared cases in `self-help.json` hold the report lines, card, fixes, whether each asks, the receipt and whether Undo is offered, and the one tail line after a screen change; both apps run them.

A screen opened from a chat saves the state of its part before the change. The next message in that chat compares it and adds one line at its tail, for example "Changed in Settings since your last answer: web search is Kagi, it answers." It is cleared after that turn and stored with it, like the other tail text. An `app_change` receipt shows what changed and offers **Undo** for a setting change that can be taken back; taking it back replaces the result that later turns read with what became of the change.
