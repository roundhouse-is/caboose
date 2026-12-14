---
type: Architecture
title: Research and sub-agents
description: How web_fetch, delegate and research work, what they may touch, and what they may spend.
status: stable
tags: [research, agents, tools, budgets]
---

# Research and sub-agents

Three tools let the model read the web and split a job without growing the chat's context. Code: `agent/Web.kt` and `agent/WebPages.kt` (fetch), `agent/Sub.kt` and `agent/Parts.kt` (parts), `agent/Research.kt` (research), budgets in `agent/Budget.kt`.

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
| A forecast from Open-Meteo | One line for each day or hour, with its weekday, the sky in words and each value with its name and unit (`Forecast`), in place of lists of numbers and codes |
| A page that cannot be read | No text at all, or an answer of 401, 403, 429 or 503: the result says that `browser_open` can read it, if the model has that tool. `browser_open` and `open_url` [read a page the same way first](browser-lane.md#reading-comes-first) |
| No second download | The last pages stay in memory for 30 minutes, up to 4 million characters, and are never written down. `search` and `parts` use them; after that the page is fetched again. A call with the address alone always fetches |

HTML becomes text with a small tag pass: scripts, styles, comments and similar are dropped; `main` or `article` is preferred, otherwise navigation, header, footer, aside and form blocks are dropped unless that would leave almost nothing; headings and list items keep a marker.

## Sub-agents and the Fusion rule

`delegate` does [a job in parts](../design/subtasks.md): one to three sub-agents, which the screen calls parts. The text of the tool tells the model to use it when the person asks for parts or names two or more web sites. They read and change nothing; only the chat, behind the consent gates, may act. The exception is the [browser](browser-lane.md#one-message-several-tasks), which has gates of its own for each part. Code: `agent/Sub.kt` (the work), `agent/Parts.kt` (the list, its words, stop, and which tools), `ui/PartsUi.kt`.

| Item | Value |
|---|---|
| Tools | `PartTools.open`: `web_search`, `web_fetch`, `memory_search`, the Mem search, `calendar_read`, `chats_search`, `email_search`, `email_read`, the `skill` variant that cannot draft, `code_run`. And the tools of connected services that the service marks as reading only, if the chat carries them already. `PartTools.browse`: the four of the browser, all or none |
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
question -> plan (model for short jobs, JSON) -> search (parallel) -> fetch + notes (parallel, model for short jobs)
         -> write (chat model, numbered notes) -> report
```

| Stage | Rule |
|---|---|
| Plan | 3 to 6 queries as strict JSON. Anything invalid falls back to the question; fewer than 3 valid queries are padded with the question; duplicates and over-long queries are dropped |
| Sources | Top 2 per query, deduplicated by host and path (tracking parameters and fragments ignored), at most 8 |
| Concurrency | 3 at a time |
| Notes | Page text cut to 6,000 characters, notes of about 120 words, `none` when irrelevant. Page and notes are marked as text from others, and so is the report that the `research` tool returns |
| Write | One pass on the chat model with the numbered notes; markers that point at no source are removed |
| Time | 5 minutes in all, 90 seconds of it kept for writing. At the limit the sources read so far are used |
| Tokens | 120,000 across every call it makes; past that, remaining sources are skipped |
| Failure | A failed search or source becomes a line under Notes; the run still ends with a report. When the writing call fails, the report is the numbered notes, and says so. Without a single source there is no report |
| Cancel | Cancelling the caller cancels every child call |

The report has a fixed shape: `# question`, the body with `[n]` citations, `## Sources` as a numbered list of linked titles, each with its host, and `## Notes` when something was skipped or cut short. Sources are numbered from 1 in the order they were read, one number per distinct page.

`Research.run(ctx, convId, question, model, progress)` runs the engine and stores the report as a [document](written-documents.md#reports) with its first paragraph in the chat. The `research` tool runs the same engine and returns the report to the model, and stores it as a document of the chat as well. In a saved chat with a person in front of it, and with the tool on Asks first, the tool only opens the plan card below, and that is its approval (`Research.plans`).

## When the tools join a chat

On a window above 32k a chat has them from the start. On a smaller one they join like every other tool, see [which tools a chat carries](context-engine.md#which-tools-a-chat-carries). These words bring them in only when no decision model answers:

| Tool | Trigger |
|---|---|
| `web_fetch` | `http://`, `https://`, `www.`, or "this/that/the page, link, article, site, url" (also in the core set on larger windows) |
| `delegate` | delegate, in parallel, sub-agent, helper, at the same time, independently |
| `research` | research, investigate, deep dive, look into, literature, citation, cite, sources, write-up, report on, compare |

## The plan card

**Research a question** in the **+** menu and the `research` tool open a plan that runs the same engine as a background job. Code: `agent/ResearchPrep.kt` (check and plan), `agent/ResearchJob.kt` (job state), `work/ResearchWorker.kt` (WorkManager).

```
question -> clarify? (decision model score, else model for short jobs) -> up to 3 questions -> answers
         -> plan draft (sub-questions, sources, expected output) -> user edits and taps Start
         -> worker: engine with the approved sub-questions as its queries -> report message
```

| Rule | Detail |
|---|---|
| Date | Every call is told today's date, after the question. Without it a model searches for the year it was trained in. |
| Nothing before approval | The check and the plan are two short calls on the model for short jobs (4,000 tokens each at most). No search or fetch happens until Start. |
| Decision model | When the gateway lists one (`RhModel.decision`), a single scored question, "is this too vague", is asked first. A score under 0.6 skips the questions. Without one, the model for short jobs decides in the same call that writes the questions. When the decision model is late or busy, the run goes straight to the plan. See [decisions](model-routing.md#decisions). |
| State | One message of kind `research` with role `system`, rewritten in place: `prep`, `clarify`, `plan`, `queued`, `working`, `writing`, `done`, `stopped`, `failed`. No schema change. |
| Engine input | `Research.execute(planned = ...)` skips its own planning call and uses the approved queries, at most 6. |
| No connection | The job waits for the gateway and is tried again, as a [scheduled run](scheduling.md#waiting-for-the-gateway) is. The card reads `queued` with "Waiting for the gateway". |
| Stopped by Android | A lost network or a system stop puts the card back to `queued`, because Android starts the job again. Only Cancel reads `stopped`. |
| No source | The card reads `failed` with the reason, and no report is stored. |
| Background | One unique WorkManager job per card, network required, no foreground service. Cancel stops the coroutine, and every child call with it. |
| Notifications | Channel "Research". A quiet ongoing notification with Cancel while it runs. Done, gaps and failure notifications carry the question and counts, never report text. |
| Report | Stored as an assistant message in the chat by `Research.run`, so a follow-up sees it in context. |

## On iPhone

The engine, its prompts, its limits and the shape of a report are the same, and both apps run the cases of `research.json`. There is no `delegate`. Code: `ios/Caboose/Agent/Research.swift` (engine), `ResearchPlan.swift` (check, plan, numbers, report), `ios/Caboose/App/ResearchRun.swift` (the state and `ResearchDesk`, which runs it) and `ios/Caboose/UI/ResearchCard.swift`.

| Concern | Handling |
|---|---|
| State | One `Entry` of the kind `research` with the role `system`, which is never sent. Its text is the JSON of Android with two more numbers, sources read and in all |
| Notes | `ResearchNotes` in the same entry, saved after each search and each source. They go with the report, with **Cancel** and with the chat, and a [backup](../usage/backup-and-restore.md) has none |
| Going on | `ResearchDesk.wake` runs when Caboose comes to the screen and when the server answers again. It asks only for what the notes do not have. The time starts from the seconds that were worked |
| A lost server | A step that fails while the server does not answer is not counted as a failed source. The run waits |
| Longer work | Asked for at the tap on **Start research**, see [answers without a screen](background-answers.md#on-iphone). A run that goes on by itself has no tap, so it does not ask and has half a minute when Caboose is left |
| Progress | Each search, each of 8 sources and the report are one unit. The unit of the report fills with its words |
| The tool | `research` only opens the card, also when it needs no approval: then the plan starts by itself. It stands last in `Tools.all`. While a chat has unfinished research, another call gets the same note. It is not in temporary chats, in scheduled runs or for a second model |
| Report | Put in at the end of the chat as an answer and a document, after the answer that is being written, so nothing that was sent before changes |
| Backup | Research that was being planned or done is written as `stopped` |
