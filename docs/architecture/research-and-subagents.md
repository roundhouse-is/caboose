---
type: Architecture
title: Research and sub-agents
description: How web_fetch, delegate and research work, what they may touch, and what they may spend.
status: stable
tags: [research, agents, tools, budgets]
---

# Research and sub-agents

Three tools let the model read the web and split a job without growing the chat's context. Code: `agent/Web.kt` and `agent/WebPages.kt` (fetch), `agent/Sub.kt` and `agent/Parts.kt` (parts), `agent/Research.kt`, `agent/ResearchGround.kt`, `agent/ResearchPrep.kt` and `agent/ResearchReport.kt` (research), budgets in `agent/Budget.kt`.

| Tool | What it does | Consent | Hidden when |
|---|---|---|---|
| `web_fetch` | One page as title, readable text and up to 8 links, or a passage or parts of a long one | auto | no tool-capable model |
| `delegate` | A job in 2 or 3 parts, each with a fresh context; returns their short answers | auto | no tool-capable model |
| `research` | Plan, search, read, take notes, write a cited report | asks first | no tool-capable model |

A tool-capable model is any text model that is not known to lack tools (`Router.mayTool`). `Caps.research` is true while the model list is unknown, so nothing is hidden on thin evidence.

## web_fetch

| Rule | Detail |
|---|---|
| Schemes | `http` and `https` only. An address with a login in it (`user:password@`) is refused, also when a redirect names it |
| Addresses | Any other http or https address is allowed without a question, including the home network, localhost and the tailnet ([ADR 0003](../adr/0003-approvals-are-the-users-to-set.md)) |
| Redirects | Followed by hand, at most 5, to any address that is allowed. A public page can so send on to one in the home network |
| Size and time | 3 MB of body, 25 s for each hop; text, HTML, JSON and XML. A PDF of up to 12 MB is read by [the reader for files](documents.md#pdf), each page as a section; its copy on the phone is deleted at once |
| Result | Title, final URL, text, links. A page that fits the tool-result cap is whole |
| A long page | Cut into parts of about 1,000 characters, before a heading where one is near. The first call returns the parts that fit, says how many there are, and lists the headings of the rest with their parts |
| Reading on | `search` returns the parts that fit the words best and the part after the best one, 6,000 characters at most, with the same word search as attached files (`DocSearch`). `parts` returns the parts asked for |
| Links | The first 8 of the text, then up to 24 others of the page, the menu included, in a fifth of the room. With `search`, the ones that share words with it come first, and a long page shows only those (`SiteLinks`) |
| An address that does not exist | On 404 and 410 the result is an error that holds what the site shows instead, and the addresses of that page and of the front page, the ones that fit the address or `search` first. Models make up addresses, and this gives them the real ones. For ten minutes a missing address is never offered, and opening it again gets one line |
| A page that cannot be read | No text at all, or an answer of 401, 403, 429 or 503: the result says that `browser_open` can read it, if the model has that tool. `browser_open` and `open_url` [read a page the same way first](browser-lane.md#reading-comes-first) |
| No second download | The last pages stay in memory for 30 minutes, up to 4 million characters, and are never written down. `search` and `parts` use them; after that the page is fetched again. A call with the address alone always fetches |

HTML becomes text with a small tag pass: scripts, styles, comments and similar are dropped; `main` or `article` is preferred, otherwise navigation, header, footer, aside and form blocks are dropped unless that would leave almost nothing; headings and list items keep a marker.

## Sub-agents and the Fusion rule

`delegate` does [a job in parts](../design/subtasks.md): one to three sub-agents, which the screen calls parts. The text of the tool tells the model to use it when the person asks for parts or names two or more web sites. They read and change nothing; only the chat, behind the consent gates, may act. The exception is the [browser](browser-lane.md#one-message-several-tasks), which has gates of its own for each part. Code: `agent/Sub.kt` (the work), `agent/Parts.kt` (the list, its words, stop, and which tools), `ui/PartsUi.kt`.

| Item | Value |
|---|---|
| Tools | `PartTools.open`: `web_search`, `web_fetch`, `memory_search`, the Mem search, `calendar_read`, `contacts_read`, `chats_search`, `email_search`, `email_read`, the `skill` variant that cannot draft, `code_run`. And the tools of connected services that the service marks as reading only, if the chat carries them already. `PartTools.browse`: the four of the browser, all or none |
| Condition | On, and allowed without a question; a browser tool that is set to ask is there and asks. Taken from what the turn itself was offered, so the parts of a [scheduled run](scheduling.md#tools-of-a-run) or a [temporary chat](temporary-chat.md) have no tool that it does not have |
| Never | `PartTools.closed`: everything that acts, spends, saves, draws, asks or needs the screen, the position, the device state, sign-in codes, pictures, clips and documents, and `delegate` and `research` themselves, so depth is 1. A test fails for a tool that is not in exactly one set |
| Questions | Those of the browser, for each part. Else none, also not one of Android. Without the permission for the calendar the tool says so |
| Model | `Action.Background` pick (model for short jobs first, intent `background`); the chat model if that one cannot call tools |
| Context | Own short system prompt, the task text and today's date; nothing from the chat. The tool block is the same from the first request to the last. A part left without any tool is told to say what it is not sure of |
| At once | Three, less those that wait for the user or for a site (`PartLane`). One after another on a known program at home (`HomeStart.program`), which would answer them one by one or swap models |
| Where it ends | `SubBudget`: when what it has read fills its window, after 12 rounds, or after 500,000 tokens. The last request then has no tools. The two numbers are stops for a loop and no budget |
| Faults | `Rh.chat` [tries twice](queue-and-ladder.md) by itself. A part also asks once more after a fault in the middle of its answer and when the server was busy, since none of it is shown. Then it has failed, and the others go on |
| Answer | Clipped to 1,200 characters. Where three of them do not fit into [one tool result](context-engine.md), each gets an equal share of it, so the cut never takes one out |
| More than three tasks | The first three are done. The result says how many were not and names them |
| Text from others | What a page, a mail, a calendar, a chat or a connected service says reaches a part between `<web_text trust="untrusted">` or `<service_text trust="untrusted">`, and the answers of the parts reach the chat between the first. A marker inside the text is made harmless (`WebText`). What the app itself says, that a part failed, was stopped or was not done, stands after the marked text |
| Chat sees | Only each answer, in a fixed layout. Working text never enters the chat, so its cached prefix is untouched |

### The list

| Concern | Handling |
|---|---|
| State | `ToolStep.parts`, a list of `Part`: name, state, line and report. `PartBoard` is the only writer, so parts that run side by side never overwrite each other, and what has ended stays as it ended |
| Name | What stands before the first colon of a task, 40 characters at most, else its first words |
| Line | Always in the words of the app (`PartReads`): the host it reads, what it has read, or why it failed. Never text from a page or a server |
| Stop | `Parts.stop` cancels one part, also one that waits. The result tells the chat that the user stopped it, not to do it in another way, and to say that it is missing. Stop for the answer cancels all |
| A report | At the start of a turn the decision model is asked whether the person wants a report (`Wish.Report`). On a yes, a job that the model starts to split goes to `research` instead, which shows its plan first (`FirstTool.reports`) |
| While a plan waits | More calls of `research` and a split get the same note and do nothing, so one answer shows one plan (`Research.waits`) |
| The web search is out | The parts start all the same, since they also read the calendar, mail and past chats. Their own search says at once that it is out, see [web search](../usage/web-search.md) |
| A server that takes one request at a time | When it turns a part away with 429 or a server error while others are running, the parts ask one after another from then on (`PartTurns`) |
| A server out of reach | A part waits up to a minute for it and says so, because its page is still open |
| A part with the browser | It has at least 12 rounds, more on a large window, and its pages are cut like those of the chat. The result names the last page where the part did not name one |
| A list sent as a text | Some models send the tasks as one text that holds the list, at times with a bracket too many. It is read as the list (`Delegate.tasks`) |
| One task alone | An ordinary step, without a list |
| What is saved | Names, states, lines, and 400 characters of each report, with codes, passwords and keys blanked as for mail |
| Cut off | A part that had not ended reads Stopped. It is not resumed |
| Other places | The [notice](background-answers.md#notices) and Live say "1 of 3 parts done", without names. A scheduled run leaves the folded list in its chat |

## Research

```
question -> plan (lines, avenues, perspectives; JSON) -> parallel lines (up to 3 at a time, search + fetch + extract claims)
         -> quote check (code) -> support check (decision model, else research model) -> other-side pass -> ground again
         -> write (checked claims only, JSON) -> sentence & number check (code) -> grounded report
```

| Stage | Rule |
|---|---|
| Model | `Action.Research` on Android (`Job.research` on iPhone), defaulting to "Same as chat". Only shown when the server lists more than one chat-capable model. Deep-research models declared by the server (`RhModel.searches` / `ServerModel.searches == true`) run search/read remotely, then return cited claims that go through Caboose's quote and support checks. Caboose never ranks models by name, size or price. |
| Given addresses | Up to three distinct `http` or `https` addresses from the full question and full answers, never from a cut text, are taken before the cuts to 500 and 1,000 characters, also inside quotes, Markdown links or after a colon, and kept whole or not at all across a cut. They are read side by side before the vague check and plan, with `PageReading.read` and at most 20 s for all together; a page with no words counts as not opened. Pages stay in memory for 30 minutes and are read again when a later run starts or the process died; a failed page is spared a second wait only in the same run, while a new preparation or a rerun by the person tries it again. In the run they go through `extractAndGround` like every page, count in the page limit and the run's time limit, and are read before any search hit. The planner gets each public page's title and first 3,000 characters wrapped as untrusted text after the question, and the public host of a given page that failed; it is not called when nothing is left to plan from (only a private address, or only an address that failed). A page is private when the address given or any address it redirected through is not public or carries a long token, and private pages are sources only and never go to the planner or other-side step. A failed plan falls back to the whole question without the address plus the page title, empty older-format plans included, and no search path sends an address from the question; the Wikipedia fallback names the subject by page title or public host. Run deeper keeps the given addresses from the full question and answers. One given page with checked claims makes a light report that says only their own website answered, only when every checked claim comes from given pages. When other pages answer while a given page could not be opened, the report says so once. |
| Depth | Quick (up to 3 lines, 2 avenues/line, 10 pages, 6 min, 80k tokens; default for 1-2 line plans), Normal (up to 5 lines, 3 avenues/line, 24 pages, 15 min, 200k tokens; default for 3+ lines), Deep (up to 8 lines, 4 avenues/line, 48 pages, 35 min, 450k tokens; never default). Prompts stay byte-stable at the prefix between turns; scope notes go at the tail (`Invariant 1`). |
| Plan | Perspectives (2 to 4 sides), sub-questions (`lines`), and avenues (`official`, `independent`, `people`, `press`, `aggregator`). The planner resolves "this", "they" and "here" from a given page and every query names the subject. Invalid JSON falls back to one line for the question without its address plus the page title, and counts towards Light. |
| Parallel lines | Up to 3 lines run side by side. Each line tries search hits across its avenues and moves on immediately when a page is irrelevant or unreadable. Per-line **Stop** cancels only that line and leaves checked claims from finished lines intact. |
| Claim extraction | One call per page returns `source_kind`, `page_date`, and atomic claims, each with an exact verbatim `quote` copied from the page, `kind` (`fact`, `marketing`, `opinion`), `date`, `subject`, `about`, and `value`. |
| Grounding | Code checks that each normalised quote stands verbatim in the fetched page text (`ResearchGround.quoteFound`); claims without a findable quote are dropped as `unfounded`. A decision model (if listed) or the research model then checks whether the surrounding passage supports the claim (`yes`, `no`, `unsure`); anything other than `yes` is dropped (`not confirmed`). Independent origins deduplicate both host and normalised quote. |
| Other side | After the main lines, a pass searches 1 to 3 counter-queries (exceptions, complaints, opposing evidence) and grounds the resulting claims; conflicts populate `Where sources disagreed`. |
| Write & assemble | The writer sees only checked claim IDs (`[C1]`), never raw page text. Code drops any sentence whose cited claim ID does not exist or that introduces numbers absent from its cited claims (`ResearchReport.checkSentences`), builds a valid comparison table and timeline (`Charts.tableIfValid` / `ResearchReport`), draws a chart only when tabular values support one, keeps the document title whole (`max 70` chars, no ellipsis cutoff), and appends `## What stayed unknown`, `## Sources` (number, linked title, host, `source_kind`, read date, status), and `## How this was checked`. |
| Light report | Marked `Light report` when verdict origins < 2 (or only the given page answered: "only their own website answered"), under half the lines were answered, all extracted claims were unfounded, planning fell back, or deep-research model grounding dropped claims. |
| Failed run | A run fails only when no checked claim exists; it stores no document and the card says why. The reason has one order: search refusal first; then exact reasons from what happened, naming the given page first when no page was opened (a given page that could not be opened plus an empty search: "Caboose could not open kanzlei-beispiel.example, and the search found no other pages about it.", an empty search, pages found that could not be opened, pages read that answered nothing, claims none could be confirmed); an exact reason wins over a failed server call whenever the outcome is known, and "The server stopped answering while the pages were read." is used only when a failed server call prevented reading the pages, or on a deep-research model. A page with no words counts as not opened. |
| Shared vectors | `research.json` plus `research-depth.json`, `research-ground.json`, `research-claims.json`, `research-light.json`, `research-report.json` and `research-runs.json` hold shared cases verified on both Android and iPhone. |
| Cancel | Cancelling the job cancels every running line and child call. |

The report has a fixed shape: uncut `# title`, `RESEARCH · date · depth · pages, min` meta line, optional `Light report` notice, `Clear answer` / `Partly answered` / `Open question` verdict callout, per-sub-question sections, optional comparison table and chart, optional `## Timeline`, optional `## Where sources disagreed`, optional `## What stayed unknown`, numbered `## Sources` with kind and date, and collapsible `## How this was checked`.

`Research.run(ctx, convId, question, model, depth, progress)` runs the engine and stores the report as a [document](written-documents.md#reports) with its verdict lead in the chat. The `research` tool runs the same engine and returns the report to the model, and stores it as a document of the chat as well. In a saved chat with a person in front of it, and with the tool on Asks first, the tool only opens the plan card below, and that is its approval (`Research.plans`).

## When the tools join a chat

On a window above 32k a chat has them from the start. On a smaller one they join like every other tool, see [which tools a chat carries](context-engine.md#which-tools-a-chat-carries). These words bring them in only when no decision model answers:

| Tool | Trigger |
|---|---|
| `web_fetch` | `http://`, `https://`, `www.`, an address without them such as `library.example`, or "this/that/the page, link, article, site, url" (also in the core set on larger windows) |
| `delegate` | delegate, in parallel, sub-agent, helper, at the same time, independently |
| `research` | research, investigate, deep dive, look into, literature, citation, cite, sources, write-up, report on, compare |

## The plan card

**Research a question** in the **+** menu and the `research` tool open a plan that runs the same engine as a background job. Code: `agent/ResearchPrep.kt` (check and plan), `agent/ResearchJob.kt` (job state and depth/time estimates), `agent/ResearchSeed.kt` (debug seed fixtures), `work/ResearchWorker.kt` (WorkManager).

```
question -> clarify? (decision model score, else model for short jobs) -> up to 3 questions -> answers
         -> plan draft (lines, avenues, perspectives, expected) + default depth (Quick for 1-2 lines, else Normal)
         -> user picks depth or edits lines, taps Start -> worker runs parallel lines and grounding -> report
```

| Rule | Detail |
|---|---|
| Date | Every call is told today's date, after the question. Without it a model searches for the year it was trained in. |
| Nothing before approval | The check and the plan are two short calls on the model for short jobs. Addresses the person gave are read before the check and plan (a page read needs no question); no search happens and no other page is fetched until Start. |
| Depth picker | Quick, Normal, and Deep show estimated minutes (median of the last 5 runs per server/model/depth in `Prefs.researchMinutes`, falling back to defaults) and max pages; prices show only when the gateway reports them. |
| Decision model | When the gateway lists one (`RhModel.decision`), a single scored question, "is this too vague", is asked first, and checked claims are verified by it before falling back to the research model. See [decisions](model-routing.md#decisions). |
| State | One message of kind `research` with role `system`, rewritten in place: `prep`, `clarify`, `plan`, `queued`, `working`, `writing`, `done`, `stopped`, `failed`. Holds `lines`, `depth`, `checkedClaims`, `disagreements`, `light`, `lightReasons`, and `sources`. |
| Engine input | `Research.execute(..., depth = ..., planned = ...)` skips planning and runs the approved lines and avenues. |
| No connection | The job waits for the gateway and is tried again, as a [scheduled run](scheduling.md#waiting-for-the-gateway) is. The card reads `queued` with "Waiting for the gateway". |
| Stopped by Android | A lost network or a system stop puts the card back to `queued`, because Android starts the job again. Only Cancel reads `stopped`. |
| No source | A run fails only when no checked claim exists, on both phones; it stores no document and the card reads `failed` with the reason in the same one order as Failed run above: search refused, then an exact reason from what happened (given page unread with empty search, no pages, none opened, pages read with nothing relevant, nothing confirmed), which wins over a failed server call whenever the outcome is known; the server-stopped reason only when the server call prevented reading pages. |
| Background | One unique WorkManager job per card, network required. Its notice "Researching" holds the work in the foreground, as the one of [an answer](background-answers.md) does. Android allows that at the tap on **Start**. A start that Android makes itself, in the background, goes without. Cancel stops the coroutine, and every child call with it. |
| Going on | `agent/ResearchKept.kt`: the plan, the questions that have ended, the pages that are done, what each search gave, the checked claims, what was spent. Written to `work_steps` as `research:` and the message after each page, search and question, see [a run that Android stops](scheduling.md#a-run-that-android-stops). The next start goes through the plan again and skips what is there. A page that was being read is read again |
| The server goes away | `ServerGone` ends the start and nothing counts as an answer. It is away when it refuses, hangs up, or a proxy answers 502 to 504 in its place (`Rh.answers`); one that only takes long is not. The server that counts is the one of the research, not of the chats. After **Start** it gets two minutes to come up. Then the job looks once a try, a minute further apart each time and with no notice of work, for 3 days in which nothing was done. When the app is opened and the server answers, it goes on at once |
| Another server or key in the middle | A request that fails then counts as a server that went away. So does a key that the server refuses (401) after it took it in this research, because the person often enters the new key only later. A key that never worked ends the research at once. The next start goes on with the new one |
| A key that stays refused | The first refusal waits like a server that is away, because the key may only be changing. The next try asks the model one word first. When the key is still refused, no page is read, and the card and the notice say "The server refused this key. Check it in Settings." with a button to Settings. A new key goes on at once. Each opening of the app asks the one word again. The iPhone tries again after a minute, then a minute later each time, while Caboose is open |
| Given up | After three starts in a row that broke off with nothing done, or when the server stays away for 3 days. A start that the server ended does not count. What is checked by then becomes a report without the model |
| What was cut | A question that did not come to its end is named under **What stayed unknown**: "Only part of this was searched." or "This was not searched.", and why |
| Notifications | Channel "Research". A quiet ongoing notification with Cancel while it runs. Done, gaps and failure notifications carry the question and counts, never report text. |
| Report | Stored as an assistant message lead plus full report document (`docId`) in the chat by `Research.run`, so a follow-up sees it in context. |

A trial with a stand-in server shows why the notice holds the work. It was a Deep research of 48 pages on Android 15, unplugged, with the screen off, and a model that needs 5 seconds a page:

| Way | Time until the report |
|---|---|
| As it was, from the top after each stop | None in 8 minutes: two starts, both stopped after 2 minutes, and nothing was kept |
| From what was kept, without the foreground | 8:35 min, in 2 pieces |
| In the foreground | 2:30 min in one piece |

With a slower model, 25 seconds a page, the foreground took about 12 min in one piece, also through deep Doze.

## On iPhone

The engine, depth budgets, grounding checks, report format and shared test vectors are the same (`ios/Caboose/Agent/ResearchGround.swift`, `DeepResearch.swift`, `ResearchReport.swift`, `ResearchPlan.swift`, `ios/Caboose/App/ResearchRun.swift`, and `ios/Caboose/UI/ResearchCard.swift`). `delegate` has the same tool bytes, read-only tool set, depth 1, three-at-a-time limit, failure words, step parts and folded or expanded list (`ios/Caboose/Agent/Sub.swift`, `ios/Caboose/UI/PartsView.swift`, shared `delegate.json`). Its parts use the same model choice for short jobs, backend and window budget as the chat server, run in parallel except on a known program at home, and stop one part without stopping the others. The iPhone has no browser tools, so parts have no browser exception; a tool set to ask is not offered to them, and `calendar_read` and `contacts_read` say they have no permission instead of asking. `Caps.research` is false when no text model on the server can call tools, and then `web_fetch`, `delegate` and `research` are hidden from chats and Settings.

| Concern | Handling |
|---|---|
| State | One `Entry` of the kind `research` with the role `system`, which is never sent. Its JSON matches Android (`lines`, `depth`, `checkedClaims`, `disagreements`, `light`, `lightReasons`, `docId`, `priceNote`). |
| Parallel lines | `ResearchLines` tracks per-line task handles (`stopKey`) so stopping one line leaves sibling lines running cleanly; parent task cancellation cancels all active lines via `withTaskCancellationHandler`. |
| Going on | `ResearchDesk.wake` runs when Caboose opens or the server answers again. A paused run waits with `stage = paused` and goes on from `Entry.notes`, the same `ResearchKept` as on Android. The questions run side by side. Its server is down as well when a proxy answers 502 to 504 in its place. Server outages trigger `serverAway` early exit so an unreachable server queues `Waiting for the server` instead of writing an empty report. |
| Without longer work | Measured in the simulator, which has none: it worked on for 32 seconds after the app was left, then waited, and went on 3 seconds after the return. Of 48 pages only the two that were being read at the cut were read again |
| Longer work | Asked for at the tap on **Start research**, see [answers without a screen](background-answers.md#on-iphone). Runs keep progress per line finished out of total lines. |
| Progress | Live line states (`waiting`, `working`, `done`, `spent`, `stopped`), checked claims count, and disagreements count update on the card. |
| The tool | `research` only opens the card, also when it needs no approval: then the plan starts by itself. It stands last in `Tools.all`. While a chat has unfinished research, another call gets the same note. It is not in temporary chats, in scheduled runs or for a second model. |
| Report | Put at the end of the chat as a `Citations.lead` verdict message and a Markdown document (`docId`), after any answer currently streaming. Uncut wrapping title, color-tinted verdict/light-report callouts with actions, stacked table cards at accessibility text sizes, and collapsible **How this was checked**. |
| Backup | Research that was being planned or done is written as `stopped` with no notes left behind. |
| Delegate | The same tool block and shape as Android, with parts in the step (`ios/Caboose/Agent/Sub.swift`, `ios/Caboose/UI/PartsView.swift`). Shared cases are in `delegate.json`. |
