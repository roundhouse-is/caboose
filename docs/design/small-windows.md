---
type: Design
title: Tools and prompt in small windows
description: What the system prompt, the tool block and more_tools take at each window size from 4k to 256k, with and without a connected server, where the prefix is rewritten, how other agents expose tools to small models, four options, and what was decided and built (options 1 and 2) with the numbers before and after.
status: draft
tags: [design, context, tools, cache, small-models]
---

# Tools and prompt in small windows

A server at home often runs with a window of 4k to 32k tokens. Ollama, for example, gives a model 4k by default on a card with less than 24 GiB ([Ollama, context length](https://docs.ollama.com/context-length)). This page measures what Caboose sends at each window, finds what goes wrong, and weighs options. The owner chose options 1 and 2, on both apps; [what was built](#what-was-decided-and-built) comes first, and the measurements after it describe the code before the change.

How the engine works today is in [context engine](../architecture/context-engine.md). The words used here: the **head** is the system message and the tool block, the **tail** is what rides at the end of the newest user message.

## What was decided and built

| Part | What the apps do now |
|---|---|
| The room for tools counts what is sent | An eighth of the window, at most 16,000 below 128k and 24,000 from 128k on, on both apps; the iPhone's floor of 2,048 is gone. That is 16,384 at 128k and 24,000 from 192k on. It holds the base set, `more_tools` and what the chat template adds. |
| The template's overhead is learned | The server's `prompt_tokens` for the first request with tools, less the app's estimate of the same request, kept with the model for 7 days, the largest seen (`ToolRoom`, `Learned` on iPhone). A request with a photo teaches nothing. Before the first answer a margin stands in: a third of the base block and `more_tools` (Android below 32k and iPhone below 128k, as on main), a sixteenth where the base is every built-in tool (Android above 32k, so also at 64k, and iPhone from 128k). No table, no model names. From 128k on the learned reserve is bounded to the margin on the block, so one odd request cannot shut out every tool for a week; below 128k the full learned value stays, as on main. |
| The base set fits the window | Pure in the window and what is on offer, never in what was learned (`ToolShape`). The base is cut from the end of its list, down to `web_search` and `memory_save`, until the largest of the app's tools that `more_tools` names fits beside it with the margin. From 128k on, a connected service with one or two tools (counted across the whole service), such as Nowledge Mem, joins the base in every turn for the same token cost each time, so the prompt prefix stays byte-stable. The total cost of small services in the base is capped at an eighth of the tool room (2,048 tokens at 128k); services are chosen smallest first on Android, so Mem keeps its place whatever the registry order, and Mem stands first on iPhone. A service over the cap stays out, built-in tools are never dropped for it, and `more_tools` stays reachable. The small service's base tools are also saved in the chat's carried list, so when the window shrinks mid-chat they stay only while they still fit by the usual carried-tool rule. |
| The folders and services come before the tools of the phone | From 32k up to 128k all tools of the app do not fit beside a service. On Android the tools of the phone leave the base first, until the `folder` tool, `more_tools` and any one more tool have room, and they can be asked for then. On iPhone the `folder` tool is the last that leaves |
| Below 128k tools give way to one that is asked for | At 64k the folders and two mail tools filled all the room beside the base, so "No room in this chat" was the answer to a request that needed a reminder too. Now a tool that is asked for and finds no room takes that of tools nobody used, as few as it takes: first guesses, then the app's own tools of the base, the longest first and those of the phone last, then what every chat is given, then what earlier turns used, last what was picked for this message. Never one that was called or asked for in this turn, one that the last answer used, since a card of it may be open, or one of the small fixed core. What every chat is given (reading mail, the folders, reading the calendar) gets its room at the start in the same way, above 32k. The four browser tools go together. What gave way is named in `more_tools` and in the answer, and can be asked for again. It is kept in the chat's saved list as its name behind a minus (`GaveWay`), so the next turn starts with the same bytes. The block changes only in the round where a tool joins, which changes it in any case. A chat whose tools are described in words is left alone, since those words stay in the prompt |
| `more_tools` names what fits | The names where they fit in its text, else the groups and their size. A server's tool that could never fit is not named. |
| The block stays the same inside a turn and across turns except one recorded change | A new tool joins only where it fits with the overhead. A tool the chat carried keeps its place whatever was learned since. A service the person names in the message, or whose tool the chat model asks for, goes before tools the decision model only guessed; within a named service the decision model's picks go first, by score, then other picks, then the rest of a small named service (one or two tools), never registry order ahead of a higher score. From 128k on no tool is evicted inside a turn: an asked tool that fits goes in as on main, one that does not fit is refused. Below 128k others give way, see the row above, and only where all the rest is in use the refusal says a new chat has room. From 128k on, a refused tool that would fit a new chat is recorded as pending with the chat, and the words say Caboose will make room for it from the next message on; a tool too big for the window keeps the too-big words at every window. At the start of the next turn from 128k on, pending tools are planned first, then this message's picks, then the carried tools. If room is short, carried guesses that were never asked for and never called are dropped oldest first until the pending tools and the rest of the block fit; a tool asked for or called in any turn (marked and saved with the list), a tool picked for this message, and the app's own tools (mode, mail, folder, built-ins) are never dropped. If the pending tools still do not fit after every droppable guess, nothing is evicted and the pending record is dropped after that one try, refused again with main's words. The eviction, the marks and the pending list are saved with the chat, and only tools that got into the block are saved; a retry of the same message keeps its picks protected. So from 128k on a block never loses a tool inside a turn, and between turns only by this one recorded change. |
| The answer has room | A request may take 85% of the window or the window less `max_tokens`, whichever is less; compaction comes at or before that point. A raw 4k window cannot overflow with a 1,024-token answer. |
| A big server is listed page by page | Asking `more_tools` for a group of more than 8 answers with its names and a short text, in pages that fit the result cap, each saying how to ask for the next ("Tracker page 2"). |
| Short descriptions | Each tool of the app has a short text written for the small tiers, the same on both apps (`tool-short.json`). A server's tool keeps its own text, cut at a sentence end at 120 or 80 characters, never inside a word. Minimal has no parameter words at any depth. `ui_show` and `calendar_add` have a lean schema there. |

Shared vectors: `small-windows.json` (hard limit, learning, margin, pages) and `tool-short.json` (short texts and cuts), run by `SmallWindowsTest` and `SmallWindowsTests`.

### Room measured before the mem-room fix

A temporary unit test (numbers only, not committed) printed the tool room at 1M and at 128k with the full offered set then (41 built-in tools, 6 mail tools and the 2 Nowledge Mem tools):

| Window | Tier | Base tools | Base cost | `more_tools` | Room for more | Tool room limit | Tool count cap | `nowledge_mem__save` cost | Reserve that refuses the save | Offered missing tools that fit | 30-token picked tools that fit |
|---|---|---|---|---|---|---|---|---|---|---|---|
| 1M | Full | 41 | 7,699 | 136 | 8,167 | 16,000 | 40 beyond the base | 83 | 8,085 | all 8 (1,642 tokens) | 40 (the cap, room allowed 272) |
| 128k | Full | 41 | 7,699 | 136 | 8,167 | 16,000 | 40 beyond the base | 83 | 8,085 | all 8 (1,642 tokens) | 40 (the cap, room allowed 272) |

One odd request that learned 8,085 tokens of overhead, or an estimate low on long text, shut out the 83-token save tool at both windows on main. The 24k ceiling from 128k on was chosen from the numbers: the base plus `more_tools` before small services is 7,833 there (today 7,976 with the two Mem tools), the 30-tool server in the tables below is 9,790 and 40 save-sized picked tools are 3,320. Their sum is 20,943 without the margin (21,086 with today's base), and both fit in 24,000 with the margin; a block of a further 125k at 1M would be read far more slowly and would buy nothing used here. The cap is 16,384 at 128k and 24,000 from 192k on (an eighth of 192k), so the 20,943 example does not fit at 128k and does from 192k on; 24,000 is 2.4% of a 1M window.

The measuring tests are kept: `ToolRoomMeasureTest` on Android and `RoomMeasureTests` on iPhone. With today's offered set (41 built-in tools, 6 mail tools and 2 Nowledge Mem tools) the Android numbers are: at 128k the base is 43 tools (every built-in and the two Mem tools) costing 7,866 tokens, `more_tools` 121, tool room 16,384, margin 499 (a sixteenth of the block); at 192k and up the room is 24,000. At 4k the base is 2 tools costing 149, `more_tools` 107, tool room 512, margin 85 (a third of the 256 block); `nowledge_mem__save` costs 66 and a learned reserve of 250 refuses it, while the old bound of 83 let it through. On iPhone the same test gives at 128k and up 43 base tools costing 9,453 (the app's own tools include mail there), no `more_tools` needed and a margin of 590; at 4k 2 base tools costing 149, `more_tools` 97, margin 82 and save 66; a one-tool service costs 88 and joins the base, a two-tool service 176 joins it, and a three-tool service 264 does not.

### Ten requests at 61k

Android, 26 December 2026, gemma-4-26b-a4b-it at a window of 61,440, the app's own tools with mail, folders and one more tool of 335 tokens, made answers in place of the phone, once each. The requests need several tools, five of them with a folder and four with a trip (`give-way.json`).

| | Before | Now |
|---|---|---|
| Requests that met "No room in this chat" | 8 of 10 | 0 of 10 |
| Largest tool block, of 7,680 tokens | 7,592 | 7,414 |
| What gave way | nothing | the shop in all, the browser in 7, writing a document in 1 |

### Before and after

Estimated tokens of the app's own tools, typical chat as [below](#how-it-was-measured), Android. The "before" figures were measured with 37 built-in tools; today's full base has 41 built-in tools and costs 7,699 tokens (see the table above).

| Window | Base set before | Base set now | Fixed before | Fixed now | `more_tools` now | Room left for an added tool, with the margin | Big server reachable by name |
|---|---|---|---|---|---|---|---|
| 2,925 | 4 tools, 453 | 3 tools, 196 | 1,160 | 689 | not offered | 104, for the decision model only | no `more_tools` |
| 4,096 | 4 tools, 453 | 2 tools, 121 | 1,160 | 713 | 99, groups | 219 (before: none) | 30 of 30 in 3 pages (before: none, "too big in any chat") |
| 6,826 | 4 tools, 453 | 4 tools, 349 | 1,160 | 941 | 99, groups | 256 | 30 of 30 in 3 pages (before: the list was cut in the middle) |
| 8,192 | 4 tools, 453 | 4 tools, 349 | 1,160 | 1,046 | 204, names | 287 | 30 of 30 in 3 pages (before: the list was cut in the middle) |
| 16,384 | 4 tools, 453 | 4 tools, 349 | 1,283 | 1,169 | 204, names | 1,311 | 30 of 30 in 2 pages |
| 32,768 | 7 tools, 884 | 7 tools, 702 | 2,186 | 2,004 | 204, names | 2,888 | 30 of 30 |
| 65,536 and up | 37 tools, 6,395 | the same | 7,553 | 7,553 | none without servers | 1,398 at 64k | 30 of 30 |

`ui_show` in minimal went from 268 to about 150 tokens and `calendar_add` from 237 to about 115.

## How it was measured

- A throwaway unit test called `Budget.forCtx`, `baseTools`, `planTools`, `MoreTools.spec`, `ToolKit.answer`, `ToolRegistry.render`, `ContextEngine.head` and `buildTail` with the real built-in tools of Android. It was not committed.
- "Typical" means: user instructions of 120 characters, 8 memories of 85 characters (or fewer where the tier allows fewer), 10 saved skills, and the message "What is on my calendar tomorrow, and will it rain in Graz?" with its tail. No mail and no Nowledge Mem.
- Two invented servers: a small one with 3 tools (423 estimated tokens in full) and a big one with 30 tools (9,790 in full, 2,723 in the minimal tier).
- Figures are the app's estimate (`estTokens`, 3.6 characters a token) unless marked real. Real counts came from 12 requests with `max_tokens: 1` to two local models with different chat templates, called model A and model B here.
- The gateway reports a usable `context_length` below the raw window, such as 2,925 for a 4,096 window and 6,826 for 8,192. The app takes that figure, so both rows are shown.

## What a turn takes, by window

Estimated tokens. "Fixed" is the typical system prompt, the base tool block, `more_tools` and the newest message with its tail.

| Window the app sees | Tier | System prompt | Base tools | Base block | `more_tools` | Tail and message | Fixed | Left before compaction | Tool room (`toolTokens`) |
|---|---|---|---|---|---|---|---|---|---|
| 2,925 (a 4k server) | Minimal | 382 | 4 | 453 | 214 | 111 | 1,160 | 887 | 365 |
| 4,096 | Minimal | 382 | 4 | 453 | 214 | 111 | 1,160 | 1,707 | 512 |
| 6,826 (an 8k server) | Minimal | 382 | 4 | 453 | 214 | 111 | 1,160 | 3,618 | 853 |
| 8,192 | Minimal | 382 | 4 | 453 | 214 | 111 | 1,160 | 4,574 | 1,024 |
| 16,384 | Minimal | 505 | 4 | 453 | 214 | 111 | 1,283 | 10,185 | 2,048 |
| 32,768 | Compact | 987 | 7 | 884 | 204 | 111 | 2,186 | 20,751 | 4,096 |
| 65,536 | Full | 1,047 | 37 | 6,395 | none | 111 | 7,553 | 38,322 | 8,192 |
| 131,072 | Full | 1,047 | 37 | 6,395 | none | 111 | 7,553 | 84,197 | 16,000 |
| 262,144 | Full | 1,047 | 37 | 6,395 | none | 111 | 7,553 | 84,447 | 16,000 |

Those rows were measured with the 37 built-in tools of the original change. Today's full base has 41 built-in tools and costs 7,699 tokens without small services, or 7,857 with the two Nowledge Mem tools; and the tool room is 16,384 at 128k and 24,000 from 192k on.

The system prompt without instructions, memories and skills is 247 tokens in the minimal tier and 408 above. With the most memories a tier allows it grows to 1,287 at 32k and 1,847 from 64k on. The skill index is only there where `skill` is in the base set, so from 32k on.

Which tools each tier starts with:

| Window | Base set |
|---|---|
| up to 16k | `web_search`, `code_run`, `memory_save`, `ui_show` |
| up to 32k | the four above, `web_fetch`, `memory_search`, `skill` |
| above 32k, tool calling known | all 41 built-in tools, `document_read` included, plus from 128k small connected services with one or two tools such as Nowledge Mem, within the cap |
| above 32k, tool calling not known | the seven of 32k, at most 12 in all |

### Real tokens

The app's estimate against what two local servers counted, for the head of an 8k chat.

| Part | Estimate | Model A, real | Model B, real |
|---|---|---|---|
| System prompt and newest message, no tools | 493 | 469 | 466 |
| Base block of 4 tools and `more_tools` | 667 | 661 | 919 |
| All 37 built-in tools, full | 6,395 | 5,803 | 6,512 |
| All 36 built-in tools, minimal | 2,997 | 2,735 | not run |
| Big server, full | 9,790 | 9,381 | not run |

The estimate is close for long blocks. For a short block it can be 28% low, because the chat template of model B wraps tools in about 250 tokens of its own instructions. That overhead is paid once per request, and it weighs most where the window is smallest. At 2,925 the real fixed part is 1,130 to 1,385 tokens: 39% to 47% of the window, before any history.

### How much shortening saves

| Rendering of all built-in tools | Estimated tokens | Saving |
|---|---|---|
| Full | 6,228 (36 tools) | none |
| Compact: description cut at 120 characters | 4,865 | 22% |
| Minimal: first sentence, at most 80 characters, no parameter words | 2,997 | 52% |

The cut is mechanical and has gaps:

| Tool | Full | Minimal | What the minimal tier says |
|---|---|---|---|
| `ui_show` | 331 | 268 | Its schema is the cost, not its words |
| `calendar_add` | 310 | 237 | "Only for the user's calendar". Nested parameter words stay |
| `document_write` | 435 | 137 | "Write or change a document to keep, send or print" |
| `shop` | 256 | 76 | "Shopping help" |
| `skill` | 174 | 101 | "Reusable procedures" |
| `image_generate` | 160 | 78 | Cut in the middle of a word: "... or cha" |

`ui_show` alone is 268 of the 453 tokens of the small base block, and `calendar_add` is the largest tool a small chat adds. A server's tool is cut the same way: its own description is first capped at 500 characters, then the tier rule applies.

## With one connected server

| Window | `more_tools` with small server | Small server, all asked for | `more_tools` with big server | Big server, all asked for | Asking for one server tool |
|---|---|---|---|---|---|
| 2,925 | 228 | 0 of 3 | 225 | 0 of 30 | "too big for this model's window, in any chat" |
| 4,096 | 228 | 0 of 3 | 225 | 0 of 30 | the same |
| 6,826 and 8,192 | 228 | 3 of 3 | 225 | 6 of 30 | Ready |
| 16,384 | 228 | 3 of 3 | 225 | 8 of 30 | Ready |
| 32,768 | 219 | 3 of 3 | 354 | 9 of 30 | Ready |
| 65,536 | 109 | 3 of 3 | 244 | 5 of 30 | Ready |
| 131,072 and more | 109 | 3 of 3 | 244 | 29 of 30 | Ready |

What `more_tools` lists:

- Up to 32k: the names of every built-in tool outside the base, by group, then the server. Its text may take 900 characters in the minimal tier, and the built-in names take most of that, so a server with more than a few tools is listed as "Tracker: 30 tools, ask for \"Tracker\"".
- From 64k: the server tools only, by name, up to 2,000 characters.
- Asking for a server of more than 8 tools returns each name with 80 characters of its description: 862 tokens for the big server. Up to 8k a tool result is capped at 1,500 characters, head and tail, so the names of about tools 9 to 26 are cut out of that answer and can never be asked for by name.

## Problems, ranked by effect

| # | Problem | Where | Effect |
|---|---|---|---|
| 1 | The head takes 39% to 47% of a 4k window, and no tool can ever be added there | 2,925 and 4,096 | The base block (453) is larger than the room for tools (365 or 512), so `planTools` has nothing left. Every ask of `more_tools` is refused, and the answer tells the model the tool is "too big for this model's window, in any chat", even for a 70-token tool such as `alarm_set`. `more_tools` costs 214 tokens for nothing. One capped tool result (about 420 tokens) then reaches the compaction point. |
| 2 | Every added tool rewrites the head | up to 32k always; above with servers | Chat templates put the tools before the history, so a tool added to the block makes the server read the whole chat again. Model A, same request: 1,193 of 1,207 tokens from the cache when only the message changed, 617 of 1,202 when one tool was appended to the block. A chat of 12 everyday messages, tools picked by words: the block changed 4 times at 8k, 6 times at 16k, 8 times at 32k, never from 64k without a server. `more_tools` adds within a turn, so the second round of that turn reads everything again. |
| 3 | The budget does not count what the template adds | all small windows | The room for tools and the compaction point use the estimate. The template's own tool instructions (about 250 tokens for model B) and `more_tools` are not counted against `toolTokens`. |
| 4 | A big server is out of reach in small windows | up to 32k | It is listed by count only; asking for it returns a list that the result cap cuts in the middle. At 64k only 5 of 30 fit, because `toolTokens` is an eighth of the window. |
| 5 | Short descriptions lose their meaning | minimal tier | First sentence and 80 characters, cut mid-word; see the table above. Parameter words inside arrays stay, so the largest schemas save least. |
| 6 | The answer reserve can pass a raw 4k window | a server that reports its raw window | The hard limit is 85% of the window and `max_tokens` is 1,024: 3,481 + 1,024 is more than 4,096. With the gateway's 2,925 it fits. |
| 7 | The base set flips when tool support is learned | above 32k, a server whose list does not say | The first turn has 7 tools; once a call proves support the next has 37, a full rewrite. When the learned value lapses after 7 days the base drops back to 7 with a cap of 12, so the block shrinks. Read from the code, not measured. |
| 8 | On iPhone the tool room has a floor of 2,048 | iPhone, up to 16k | `Budget.of` takes `max(2_048, window / 8)`. At 2,925 the own tools may take 70% of the window. Read from the code, not measured. |
| 9 | A file changes `more_tools` in a small window | up to 32k | `document_read` joins the offer when the first file arrives, which changes the list in `more_tools` once in that chat. Read from the code. |

What holds already: the system prompt is frozen per chat; the tail carries the time, memories and the language; history is append-only; the server tools of a chat are kept even when the server goes away; and the text protocol for models without tool calling lists the starting tools in the head and adds later ones at the tail, so its head never changes.

## How others do it

| Practice | Who | What it says for Caboose |
|---|---|---|
| Deferred tools and a search tool | Anthropic's tool search: deferred tools are left out of the system-prompt prefix, and a found tool is appended inline in the conversation, so the cache holds. Keep the 3 to 5 most used tools loaded. Worth it from 10 tools or 10k tokens of definitions; selection gets worse past 30 to 50 tools ([tool search tool](https://platform.claude.com/docs/en/agents-and-tools/tool-use/tool-search-tool)). Claude Code lists deferred tools by name and loads a schema on request the same way. | The pattern Caboose has, except where the found tool goes: Caboose puts it into the head. |
| Retrieval over the tool pool | Small open-weight models struggle with large distracting pools; choosing the retriever by measured recall held up, tuning description variants did not ([Selective tool-context calibration](https://www.alphaxiv.org/abs/2612.17474)). | Supports the decision model as the picker, and measuring before rewriting descriptions. |
| Native tool templates | llama.cpp calls tools only with `--jinja`, has a handler per template family, and falls back to a generic format that "may use more tokens" ([function calling](https://github.com/ggml-org/llama.cpp/blob/master/docs/function-calling.md)). | The template overhead in problem 3 depends on the model's template and has to be measured, not assumed. |
| Prefix cache | llama.cpp caches the prompt by default (`cache_prompt`); models with sliding-window or hybrid memory can force a full re-read, and checkpoints limit where it can resume ([KV cache reuse](https://github.com/ggml-org/llama.cpp/discussions/13606)). vLLM hashes each full block together with the block before it, so one changed token invalidates every block after it ([prefix caching](https://docs.vllm.ai/en/stable/design/prefix_caching/)). | A change in the tool block costs the whole chat on all three server kinds. Model A resumed at 617 and not at the end of the block, which may be such a checkpoint. |
| Small default windows | Ollama: 4k below 24 GiB of video memory, 32k up to 48 GiB, 256k above ([context length](https://docs.ollama.com/context-length)). | The 4k row is the common case for a home server, not an edge case. |

## Options

None of them adds a setting. Each is decided by the window the server states and by what is measured.

### 1. Count what is really sent

Fix the arithmetic of small windows.

- Count `more_tools` and a learned template overhead against `toolTokens`. The overhead is learned once per model like the window: the first answer's `prompt_tokens` minus the estimate, kept 7 days.
- Size the base set to fit: where the base and `more_tools` pass the room, drop base tools from the end of a short fixed list, keeping `web_search`, `memory_save` and `more_tools`.
- Say "too big in any chat" only for a tool that would not fit next to that smaller base, and otherwise "a new chat has room".
- Page the list of a big server in `ToolKit.answer` so it fits the result cap: the names first, descriptions as far as room allows.
- Keep `max_tokens` at or below the window minus the hard limit.
- Give the iPhone the same tool room as Android.

| Gains | Risks | Invariant 1 |
|---|---|---|
| Problems 1, 3, 4 (part), 6 and 8. A 4k chat can add a tool; real room is known. | Low. A smaller base in small windows means more asks of `more_tools`. | No effect within a chat. Chats from before the update get the new base once. |

### 2. A short description written for each tool

Each built-in tool gets a short text written for small windows, kept like the long one, in place of the mechanical cut. `ui_show` and `calendar_add` get a lean schema for the minimal tier: fewer card types and no nested parameter words. A server's tool keeps the first sentence, cut at a word.

| Gains | Risks | Invariant 1 |
|---|---|---|
| Problem 5. A target of about 250 tokens for the small base, against 453 now, and about 2,000 for all built-ins in minimal, against 2,997. | Two texts per tool on two apps, with shared cases to keep them equal. Words must be measured with the existing message sets, not judged. | None: the text is fixed per tier. |

### 3. A frozen head with tools by reference

The tool block is written at the first turn of a chat (the base and what the decision model picks for the first message) and never changes after. A tool that comes later is not added to the block. `more_tools` returns its name and minimal schema as its result, which stays in the history, and the model calls it through one fixed tool in the block, `use_tool` with `name` and `arguments`. The phone checks the arguments against the schema it has (`ToolArgs`) and answers a wrong call with the fault, as now. This is the Anthropic pattern in OpenAI-compatible form. The text protocol already works this way.

| Gains | Risks | Invariant 1 |
|---|---|---|
| Problem 2 and 9 go: no rewrite of the head in a chat, also within a turn. The block can stay small, since adding is cheap. | Calls through `use_tool` are not constrained by a grammar or by strict mode, and some models may call the tool by its own name instead (the kit already answers such a call). Approval and the steps on screen must show the real tool, not `use_tool`. Needs the two message sets run at 8k and 32k before a decision. | Holds fully: the head of a chat is fixed from its first turn. |

### 4. Everything at once where it fits

Above 32k, a chat starts with every tool on offer, the servers included, whenever the whole block fits in the tool room. That is what the iPhone does for servers when they take no more than half of it. Otherwise it falls back to option 3 for what does not fit. The learned tool support (problem 7) stops changing the base once it is known for a model, and a lapse does not shrink an open chat.

| Gains | Risks | Invariant 1 |
|---|---|---|
| Problem 7. No growth in large windows. Measured before: sending all tools was about as good as the core with `more_tools` ([context engine](../architecture/context-engine.md#measurements-1)). | Up to 16k tokens of tools in each first prompt; slower first answer on a slow server. Selection may suffer past 30 to 50 tools. | Holds: the block is fixed at the start of the chat. |

### Recommendation

Built as described [above](#what-was-decided-and-built). The recommendation was: option 1 and option 2 first: they are fixes, they keep the head as it is, and the 4k chat is broken without them. Then option 3 for windows up to 32k, built only if the two message sets show that calls through `use_tool` are right about as often as native calls. Option 4 for large windows follows from option 3 at little cost.

## Option 3 and the decision model, measured

Five ways to get a tool into a chat, run against the gateway at 8k and 32k with the texts of the app from before options 1 and 2 (base of 4 and 7 tools, 28 built-in tools and 6 invented server tools). `more_tools` is in every arm.

| Arm | What it does |
|---|---|
| 1 Sensor on | Today: the decision model is asked before the first round (`Sensor`, 24 candidates, 0.6 and 0.1), what it picks joins the block |
| 2 Sensor off | Base and `more_tools` only; an asked tool joins the block |
| 3 Frozen | Option 3: the block never changes; `more_tools` answers with the minimal schema, the model calls it through `use_tool` |
| 4 Task search | As 2, and `more_tools` also takes a `task`; the decision model answers which tools fit |
| 5 Task search, rerank | As 4, with one `/v1/rerank` call over the tool lines |

How it was run:

- Chat model `auto`, decision model `decision`. One request at a time, 6,340 in all. Tool calls were recorded, not run, and answered with a fixed short result, up to 5 rounds.
- The original Set 1 and Set 2 were not found in the tree or its history. Set B is new and follows Set 2: 56 messages in 12 languages, 44 that need a tool (38 built-in outside the base, 6 of invented servers) and 12 plain chat; 31 follow one or two unrelated turns, which were sent first. Set A is 64 lines of `mode-sentences.json`: the 52 that want a phone tool or the web (42 of them `web_search`, which is in the base) and 12 plain.
- Each chat had its own id in the system prompt, so no chat could reuse another's cache.
- Set B was run twice to show the spread. "Unused" counts tools added to the block and never called.

Right tool within 5 rounds, Set B, run 1 and run 2:

| Arm | 8k right of 44 | 8k plain without a call | 8k unused added | 8k cached, follow-ups | 32k right of 44 | 32k plain without a call | 32k unused added | 32k cached, follow-ups | Prompt tokens, all requests, 8k and 32k |
|---|---|---|---|---|---|---|---|---|---|
| 1 Sensor on | 43, 41 | 11 | 13 of 59 | 85%, 87% | 40, 41 | 12 | 15 of 56 | 87%, 90% | 250k, 391k |
| 2 Sensor off | 42, 37 | 11 | 1 of 45 | 68%, 66% | 42, 42 | 12 | 3 of 44 | 52%, 52% | 302k, 471k |
| 3 Frozen | 34, 36 | 11 | 0 of 30 | 96%, 95% | 38, 40 | 11 | 0 of 36 | 98%, 98% | 288k, 474k |
| 4 Task search | 39, 38 | 11 | 0 of 42 | 59%, 52% | 41, 42 | 11 | 3 of 43 | 52%, 53% | 300k, 475k |
| 5 Task search, rerank | 38, 36 | 11 | 0 of 42 | 74%, 74% | 42, 42 | 12 | 3 of 45 | 53%, 52% | 305k, 487k |

Set A:

| Arm | 8k right of 52 | 8k plain of 12 | 8k unused added | 8k cached, follow-ups | 32k right of 52 | 32k plain of 12 | 32k unused added | 32k cached, follow-ups |
|---|---|---|---|---|---|---|---|---|
| 1 Sensor on | 40 | 10 | 49 of 67 | 96% | 46 | 12 | 100 of 114 | 97% |
| 2 Sensor off | 43 | 10 | 0 of 21 | 84% | 45 | 12 | 0 of 11 | 88% |
| 3 Frozen | 41 | 12 | 0 of 12 | 97% | 43 | 12 | 0 of 9 | 98% |
| 4 Task search | 41 | 10 | 1 of 19 | 79% | 45 | 12 | 0 of 11 | 88% |
| 5 Task search, rerank | 40 | 10 | 0 of 18 | 89% | 46 | 12 | 0 of 11 | 88% |

The decision model, Set B and A:

| Measure | 8k | 32k |
|---|---|---|
| Added time per turn, batched (one request, 25 questions), median and p90 | 1.12 s, 1.15 s | 1.13 s, 1.16 s |
| The same questions one request each, 8 turns | 4.6 s median | not run |
| Turns over the 3 s limit | 0 | 0 |
| Set B: turns where it picked the needed tool, run 1 | 36 of 44 | 33 of 44 |
| Set B: `more_tools` still asked in the turn, run 1 | 8 | 7 |
| Cached share of the first request after a Sensor add, chats with earlier turns | 20% and 10% (n 25) | 0% (n 25) |
| The same when it added nothing | 90% (n 6) | 94% (n 6) |
| Cached share of the next chat request, with a pre-pass before it and without, 4 pairs | 89% to 91% both | not run |
| Asked `more_tools` by itself, Set B run 1, arms 1 to 5 | 8, 43, 28, 40, 40 | 7, 41, 35, 40, 41 |

At 8k, `maps_open`, `reminder_add` and `research` are not among the 24 candidates, so the decision model can never pick them there.

Calibration, with `what-if eval` on the Sensor questions of 120 messages (3,000 answers per window, replayed from recorded answers):

| | 8k | 32k |
|---|---|---|
| Brier, all questions | 0.027 | 0.026 |
| ECE, all questions | 0.027 | 0.021 |
| Brier and ECE of `needs_tools` alone | 0.062, 0.175 | 0.064, 0.177 |
| Least confidence for 99% right | 0.75 (a yes at 0.875) | 0.60 (a yes at 0.80) |
| Needed tool picked, of those among the candidates, at 0.6, 0.8, 0.875 | 46, 46, 43 of 46 | 43, 43, 40 of 43 |
| Other tools picked at 0.6, 0.8, 0.875 | 67, 34, 23 | 70, 21, 9 |

Re-scored from the recorded answers, so it changes the picks and not the chat that followed. For task search the same holds: at 0.8 the `task` answer found the needed tool 65 times of 100 with 11 others, against 67 with 25 at 0.6.

`what-if lint` on the questions the app sends: the `needs_tools` question and the template pass. It flags the tool texts the template quotes: Q005, negative wording, for `web_fetch` ("without asking"), `browser_read` and `browser_type`, with the advice to rephrase as a positive statement; and, as a model check at 8k, S001 for `device_info` ("Battery level, charging state and network"), with the advice to split a compound check into single questions.

### What the numbers say

- No arm was right clearly more often than the others, apart from one. The same arm moved by up to 5 messages between two runs of Set B, which is as large as most differences between arms.
- The frozen block was right less often at 8k: 34 and 36 of 44, against 41 to 43 with the Sensor. The model more often answered without a call, and 3 times per window it put `more_tools` inside `use_tool`. At 32k the gap closed to 38 and 40 against 40 to 42.
- The frozen block kept the cache: 95% to 98% of each follow-up came from it, against 52% to 68% where the block grows within a turn. The Sensor costs the cache in the other place: the first request after it adds a tool read 0% to 20% from the cache, against 90% to 94% when it added nothing.
- The Sensor saves a round in most tool turns and about a sixth of the prompt tokens on Set B. Where the base already has the tool, as for the web questions of Set A, it mostly adds tools that are never called: 49 of 67 at 8k and 100 of 114 at 32k.
- The pre-pass takes about 1.1 s per turn and is already one batched request; one request per question would take 4.6 s. It did not slow the next chat request or take its cache.
- Task search changed nothing that could be measured: the model almost always sent tool names along with the task, and used a task alone 2 times in all.
- The decision model is well calibrated overall. A yes at 0.8 instead of 0.6 kept every needed pick and halved or better the needless ones.
- The counts per arm and window are 44 to 52 messages, so a difference of a few messages says little.

## Open questions for the owner

Answered: questions 3 and 4 yes (built). Question 2: below the window where the smallest base and one tool fit, a chat carries its base and no `more_tools`, about 2,925 here. Question 1: see [option 3, measured](#option-3-and-the-decision-model-measured).


1. Is a generic `use_tool` acceptable as the way to call a tool that joined later, if the message sets show no loss? It trades the per-tool grammar for a head that never changes.
2. Below what window should a chat carry no tools at all, by invariant 2? At 2,925 even a fixed base of two tools leaves about 1,000 tokens for the chat.
3. May the app learn a model's template overhead from its first answer, as it learns the window, and count it from then on?
4. Should the iPhone's floor of 2,048 tokens for tools go, so both apps size the tool block alike?
