---
type: Design
title: Research and sub-agents
description: Research mode as a background job with a cited report, and the delegate capability with read-only sub-agents.
status: draft
tags: [design, ux, research, agents]
---

# Research and sub-agents

Two features share one idea: work that would fill the chat with search results runs somewhere else, and only a short result comes back. The mock is at `design/mocks/research.html`. Look and tokens follow [Design foundations](foundations.md). What runs today is in [Research](../usage/rich-chat.md#research); each section below says what of it is not built. Context rules follow the context engine page. How a run goes deeper, checks its claims and writes a richer report is in [Deeper, grounded research](deep-research.md), which replaces the progress track of section 4 and the depth levels of section 3 once built.

## 1. Behaviour being designed

**Not built:** resuming a job, and saving the report to Library.

**Research mode.** The model for short jobs drafts 3 to 6 queries. Search and fetch run in parallel. The model for short jobs keeps notes per source. One writing pass on the chat model produces a cited report. It runs as a background job that survives leaving the app, posts a notification, can be resumed, and saves the report to Library.

**Delegate.** The main assistant can start up to 3 sub-agents. Each gets a fresh small context and a read-only tool set. The parent receives only their short final answers, so the main chat stays small and its cached prompt prefix is untouched.

**Rules that shape the design**
- Mutating tools (anything that touches the phone, sends, spends or writes) are never given to sub-agents. This is not a setting.
- The parent asks the user once per delegated task, before the sub-agents start.
- A cheap model may pick which search results are worth fetching. The user sees the count, not the model.
- The mode and the tool are hidden when the server has no tool-capable model. This is a `Caps` flag, not an ad-hoc check.

## 2. Entry points

**Not built:** the offer line under a reply, and `Research this` in the message menu. On Android there is no chip: the assistant opens the plan when research is asked for, and **Research a question** is in the **+** menu, see [No modes](no-modes.md).

1. **Research chip** in the composer, after Text and Image: `Text`, `Image`, `Research`. Selecting it changes the placeholder to "What should I look into?" and the send button label to `Plan`. Nothing runs on send. The plan comes first.
2. **Assistant offers it.** When a request needs many sources, the assistant adds one line under its reply with a chip: "This needs several sources. Run it as research?" with `Plan research` and `Not now`. It never starts research by itself, because research spends tokens.
3. **From a finished answer.** The message menu has `Research this` for any user question.

The chip is absent, not disabled, when `Caps.research` is false (section 12).

## 3. Clarify, then plan, then approve

**Not built:** the scope row with depth levels, the estimate per depth, the limit per job, editing or reordering a query, editing the question and `Edit plan`. Sub-questions can be removed and added, and the estimate is the most a job may use.

Order in the app: (1) a short check decides whether the question is vague; if so up to 3 tight questions show in the card and the plan waits for the answers, and a clear question skips this. (2) The plan card shows the questions to search, the most it may take and **Start research**, so Start is in view at once. **Change** opens what can be edited: questions to remove or add, the sources to try and what the report will contain. (3) Only **Start research** begins searching. A gateway decision model does the cheap first check when there is one, otherwise the model for short jobs. The sub-questions are the queries the engine searches, so removing one removes that search. See [cards, modes and research jobs](../usage/rich-chat.md).

The plan is a `card` with a stencil header `RESEARCH` and the state `PLAN READY`. It is the consent step for spending, so it is client-drawn like a gate and is not agent-skinnable.

| Part | Content |
|---|---|
| Question | The user's wording, editable inline |
| Queries | 3 to 6 rows, each editable, removable, with a drag handle. An `Add query` row appears below the sixth only as disabled text "6 is the limit". |
| Scope | Depth: `Quick` (3 queries, about 8 sources), `Standard` (4 to 5, about 15), `Deep` (6, about 25). Default Standard. |
| Estimate | "About 6 min. About 60k tokens in, 4k out. Writing uses {model}." When the gateway reports a price, add "About {amount}". Estimates are shown as ranges when unsure: "5 to 9 min". |
| Actions | `Start research` (red, primary), `Edit plan`, `Cancel` |

Changing depth or removing a query updates the estimate at once. `Start research` is the approval. There is no second dialog. If the estimate is above the user's per-job ceiling (Settings, default none), the button reads `Start anyway` and the estimate line turns amber with the ceiling named.

## 4. Live progress

**Not built:** the five stops, the rows per query and per source, the notes to open and the collapsed line. The card shows the stage in words, the elapsed time and Cancel.

The progress card reuses the track. One stop per stage, in order: **Plan, Search, Read, Notes, Write**. The active stop is amber and pulses, finished stops are green, a failed stop is red.

- Under **Search**: one line per query with a count, "4 queries, 31 results".
- Under **Read**: counter "9 of 15 sources read" and a thin 2px progress rule. Rows list sources as they finish: favicon-free domain in mono, title, a lamp. Skipped sources show `skipped` in grey with a one-word reason (paywall, timeout, duplicate).
- Under **Notes**: "Notes kept for 12 sources". Tapping a source row opens its note (3 to 5 lines) and a `Open page` action.
- **Write** stays pending until notes are complete, then shows "Writing report" with the model name in mono.

The header shows elapsed time and `Cancel`. The card is collapsible to a one-line status ("Reading, 9 of 15, 3 min"). The composer stays usable: the user can keep chatting while the job runs. The job posts one message in the thread when it finishes, not a stream of steps, so the thread stays small.

## 5. Sub-agents in the track

**Replaced** by [a job in parts](subtasks.md), which shows the parts as a list, can stop each of them and asks no question before they start. The rest of this section is the first idea and is not built.

When the assistant calls `delegate`, the parent track shows a `delegate` stop. Under it the track branches: each sub-agent is an indented stop one step in (16px), joined by a short rail.

- Each sub-agent has its **own lamp**: amber pulsing while working, green when done, red on failure. The lamp always comes with a text label (`WORKING`, `DONE`, `FAILED`), never colour alone.
- Row text: a task title of at most 6 words (written by the parent), then the tool count in mono, "4 calls".
- **Tap a done agent** to open a bottom sheet with its short final answer (the same text the parent received), the tools it called as a collapsed list, and `Copy`. The sheet never shows the sub-agent's full context.
- Up to 3 rows. A fourth request waits and the row reads `QUEUED`.
- The first time in a conversation a delegate stop appears, a single caption under it reads "Sub-agents can read. They cannot change anything."

**Consent.** Before any sub-agent starts, one gate per delegated task: "Delegate: {task}. Up to 3 helpers. Read only." Choices follow the foundations: `Allow once`, `Always for this tool`, `Not now`. This is a gate, not a plan card, because it does not spend by itself in the expected case. If the task includes a paid source or a tool with cost, the gate names it. One gate covers all sub-agents of that task, which is the "ask once per delegated task" rule. A sub-agent that needs a mutating tool does not ask. It returns "needs {tool}" and the parent decides, asking the user through its own normal gate.

## 6. Cancel and resume

**Not built:** a pause by hand, the confirm sheet and a report from kept notes on request. Cancel stops the job at once. A job that the system ends goes on from what it has kept, see [research](../architecture/research-and-subagents.md), and a stopped one has **Run again**. Leaving the app does not stop a job.

- **Cancel** is in the progress header. It asks nothing when fewer than 3 sources have been read. Otherwise a small confirm sheet says "Stop research? 9 sources and their notes are kept." with `Stop and keep notes` and `Keep going`. Stopping keeps notes and offers `Write report from notes` as an option on the stopped card.
- **Leaving the app** does not stop the job. A persistent low-priority notification shows the stage while it runs, with a `Cancel` action.
- **Resume.** If the process was killed or the network dropped, the job is `PAUSED`. The card shows "Paused after 9 of 15 sources" and `Resume`. Resume continues from the stored notes and does not repeat finished searches or fetches. The user can also resume from the notification.
- A job never restarts by itself after a user cancel.

## 7. Notifications

**Not built:** the paused and needs-you notifications, and kept notes. Running, done, done with gaps and stopped are built.

Channel "Research", default importance, no sound beyond the system default.

| Moment | Title | Text |
|---|---|---|
| Running | Researching | Reading, 9 of 15 sources. (action: Cancel) |
| Done | Report ready | {title}. 14 sources, 7 minutes. (tap opens the report) |
| Partial | Report ready, with gaps | {title}. 9 of 15 sources could be read. |
| Paused | Research paused | Waiting for a connection. Tap to resume. |
| Failed | Research stopped | {reason}. Your notes are saved. |
| Needs you | Research needs a decision | {one line}. |

The text never includes report content, so it is safe on a lock screen.

## 8. The finished report

**Not built:** citation chips and the source sheet, the `Not confirmed` section, skipped sources in the list, and the actions bar. The report is an ordinary answer with `[1]` marks in the text, a list of sources and the usual message actions. [Share or save](../usage/chat.md#share-or-save) under More shares it as text or saves it as a PDF or a Markdown file, in place of `Share` and `Copy as Markdown`.

Report layout, top to bottom:

1. **Title** in display type, then a stencil line `RESEARCH`, date, and "14 sources, 7 minutes" in mono.
2. **Summary first**: 3 to 5 lines or bullets, the answer to the question, each claim carrying its citation chips. This is the only part most readers need.
3. **Sections** with short heads. Body is calm 16px text.
4. **Citations** appear inline as numbered chips `[1]`. Chips are at least 48px tall in the touch area (the visible chip can be smaller with padding to reach it). Tap opens a source sheet: title, domain, the note that supports the claim, and `Open page` (system browser or the in-app reader). A claim with no source is not written. If the writer cannot cite it, it goes in `Not confirmed`.
5. **Sources** list at the end: numbered rows with title, domain, and a lamp: green read, grey skipped. Skipped sources are listed so the count is honest.
6. **Not confirmed** (only when needed): points the sources disagree on or could not support.
7. **Actions** bar, thumb zone: `Save to Library` (already done, shows `Saved`), `Ask a follow-up`, `Share`, `Copy as Markdown`.

Copy as Markdown gives numbered footnotes and a plain URL list, so it reads without the app.

## 9. Library and follow-up

**Not built:** this whole section. The report stays in its chat as an answer, so a follow-up is an ordinary question there.

**Saving.** Every finished report is saved to Library, Files, with a `Report` tag, and the originating chat shows a receipt line: "Report saved. 14 sources." There is nothing to confirm. The notes per source are saved with the report, collapsed, so the report can be audited and extended. Deleting the report asks once and says the notes go with it.

**Ask a follow-up about this report.** The follow-up must not put the report into the main chat.
- The thread gets a **report card** (title, summary lines, source count), not the report text. In context it is one short line with the report id.
- When the user asks a follow-up, a retrieval step reads only the parts needed from the stored report and notes, and passes those excerpts to the model for that turn. The report stays out of the stable prompt prefix, so cached tokens are kept.
- The answer cites with the same numbered chips as the report.
- If the question needs new sources, the assistant offers `Research more` which opens a plan preview that starts from the existing notes and shows only the new queries.
- Opening the report from Library and tapping `Ask a follow-up` starts a new chat with the report card as the first message, or continues the originating chat (the user picks, default originating).

## 10. Failure and partial results

**Not built:** the next steps other than **Run again**, and notes the user can see. A run that finds at least one source writes a report and says what is missing. A run with none writes no report.

| Situation | What the user sees | Next step |
|---|---|---|
| Some sources fail to load | The report is written from what was read. Header: "9 of 15 sources". Failed ones listed as skipped. | None needed |
| Too few sources (fewer than 3 usable) | No report. "Not enough to write a report. 2 sources were readable." Notes shown. | `Try other queries`, `Write from what we have` |
| Search tool fails | Stop `Search` red, one-line reason | `Retry`, `Cancel` |
| Writing model fails or times out | Stop `Write` red. Notes kept. | `Retry writing`, `Use a different model` |
| Gateway rate limit or budget stop | Paused, reason shown, time to retry if known | `Resume` |
| Sub-agent fails | Its row is red `FAILED` with a reason. The parent gets "failed: {reason}" and says so in its answer. | Parent may retry once |
| Sub-agent result is empty | Row green, sheet says "No result". Parent is told. | None |
| Conflicting sources | The report puts it under `Not confirmed` | None |

A partial report always says it is partial in its first line. It is never presented as complete.

## 11. Copy

**Not built:** the copy for the offer line, the confirm sheet, pause, the save receipt, the follow-up and the helper rows.

Plain, short, operational. No emoji, no em-dashes.

| Where | Copy |
|---|---|
| Composer chip | Research |
| Composer placeholder | What should I look into? |
| Offer line | This needs several sources. Run it as research? |
| Plan header | Research, plan ready |
| Estimate | About 6 min. About 60k tokens in, 4k out. |
| Start | Start research |
| Progress, search | Searching, 4 queries |
| Progress, read | Reading, 9 of 15 |
| Progress, write | Writing the report |
| Cancel confirm | Stop research? 9 sources and their notes are kept. |
| Paused | Paused after 9 of 15 sources. |
| Done | Report ready. 14 sources, 7 minutes. |
| Partial | Report ready, with gaps. 9 of 15 sources read. |
| Save receipt | Report saved. 14 sources. |
| Follow-up | Ask a follow-up |
| Delegate gate | Delegate: {task}. Up to 3 helpers. Read only. |
| Delegate caption | Sub-agents can read. They cannot change anything. |
| Sub-agent needs a tool | Needs {tool}. Asking you. |
| Offline | No connection. Research needs one. |
| No tool model | Research is not available on this server. |

## 12. Offline and capability states

**Not built:** `Plan when online`, pause and resume, and saved reports with their notes. While the gateway is away, Research says `Needs the server.` and a started job waits as QUEUED.

- **No tool-capable model on the server.** `Caps.research` is false. The Research chip, the offer line, `Research this` and the `delegate` tool are all absent. Nothing is greyed out and no explanation appears in the composer. Settings shows one line under Models: "Research needs a model that can use tools." An empty model list (not loaded yet) hides nothing, as for the other caps.
- **Offline before starting.** The chip stays visible if the capability is known. Selecting it works, but `Plan` reads `Plan when online`, and the plan step shows "No connection. Research needs one." The question is kept as a draft.
- **Offline while running.** The job pauses within one retry cycle (about 30 seconds), shows `PAUSED`, and resumes by itself when the connection returns, unless the user cancelled. The notification says "Waiting for a connection."
- **Reading a saved report offline** works fully. Source chips open the saved note offline and `Open page` shows a disabled state with "Offline".
- **Delegate offline.** The tool is not offered in that turn.

## 13. States table

**Not built:** over the limit, paused, the source rows, the helper rows and the saved report. The job states in the app are PLANNING, NEEDS YOU, READY, QUEUED, WORKING, WRITING, DONE (with GAPS when sources failed), STOPPED and FAULT.

| Surface | State | Lamp | Label | Primary action |
|---|---|---|---|---|
| Plan card | Draft | none | READY | Start research |
| Plan card | Over ceiling | amber | OVER LIMIT | Start anyway |
| Job | Queued | grey | QUEUED | Cancel |
| Job | Searching, reading, notes | amber | WORKING | Cancel |
| Job | Writing | amber | WRITING | Cancel |
| Job | Paused | amber, no pulse | PAUSED | Resume |
| Job | Done | green | DONE | Open report |
| Job | Done with gaps | green plus amber note | DONE, GAPS | Open report |
| Job | Stopped by user | grey | STOPPED | Write from notes |
| Job | Failed | red | FAULT | Retry |
| Source | Read / skipped / failed | green / grey / red | READ / SKIPPED / FAILED | Open note |
| Sub-agent | Queued / working / done / failed | grey / amber / green / red | QUEUED / WORKING / DONE / FAILED | Tap for result |
| Report | Saved | green | SAVED | Ask a follow-up |
| Chip | No tool model | not shown | none | none |

## 14. Context and cost rules

**Not built:** the report card and the tokens used on the finished card. The thread holds the plan card, which updates in place, and the report.

- The research job runs on its own conversation-less context. It does not read or write the main chat history.
- The thread holds three items per job: the plan card (collapsed after approval), a one-line status that updates in place, and the report card. No step is a thread message.
- The `delegate` tool result is the short final answers only, each capped (target 150 words) with a hard cap enforced by the client. Raw tool output from sub-agents is not stored in the parent.
- The `delegate` tool definition is part of the stable tool list, so adding it does not change the prefix between turns. It is present from the first turn or not at all for a chat.
- Depth is 1: a sub-agent cannot delegate. Parallelism is 3.
- Tokens used by a job are shown on the finished card in mono, so the cost of research is never hidden.

## 15. Accessibility

**Not built:** the rules for citation chips, helper sheets and counters, because those parts are not built.

- All touch targets 48px or more, including citation chips (padding extends the hit area) and sub-agent rows.
- Lamps always have a text label. Stage progress also exists as text: "Step 3 of 5, Read, 9 of 15".
- The progress card is a live region. It announces stage changes and completion, not each source. Counters update at most every 5 seconds for screen readers.
- Citation chips have the label "Source 3, {domain}, {title}". Reading order puts the claim before its chips.
- The plan card takes focus when it appears, like a gate. The report opens with focus on the title.
- Sub-agent sheets have a visible close button and respond to Back.
- Reduced motion: the amber pulse becomes a static lamp with the text label, and sheets appear without sliding.
- Font scaling to 200%: rows grow, chips wrap, the sources list becomes one column.
- Notification actions have text labels and are reachable by TalkBack.
- Colour contrast follows foundations. Chip text is body colour on `surface-2`, not the red accent.

## 16. Acceptance checklist

**Not built:** the points about depth, resume, chips, Library, follow-up and the helper sheet. They belong to the plans above.

- [ ] Research chip appears after Text and Image only when `Caps.research` is true.
- [ ] Nothing about research appears on a server with no tool-capable model.
- [ ] Sending in Research mode shows a plan and starts nothing until `Start research`.
- [ ] The plan shows 3 to 6 editable queries, a depth control, and a time and token estimate that updates.
- [ ] Progress shows Plan, Search, Read, Notes, Write on the track with correct lamps and text labels.
- [ ] The job continues after the app is closed and posts a notification with the copy in section 7.
- [ ] Cancel keeps notes. Resume does not repeat finished fetches.
- [ ] The finished report starts with the summary and shows "N sources, M minutes".
- [ ] Every claim in the report has at least one citation chip, and chips open the source sheet.
- [ ] The report is in Library, Files, with notes attached, and the thread shows a receipt.
- [ ] A follow-up question does not add the report text to the thread, and the cached prefix is unchanged between turns.
- [ ] `delegate` runs at most 3 sub-agents, depth 1, with read-only tools only.
- [ ] No mutating tool is ever in a sub-agent tool list, checked by a test over the tool registry.
- [ ] One gate per delegated task before sub-agents start.
- [ ] Tapping a done sub-agent shows only its short final answer.
- [ ] Partial, failed, paused and offline states match section 10 and 12, and a partial report says so in its first line.
- [ ] TalkBack reads the stage, counters and citations as in section 15.
- [ ] No em-dashes, no emoji in any string.

## 17. Open questions

- Whether the per-job cost ceiling (section 3) ships in the first version or only the estimate.
- Which tier writes the report when the chat model is not reachable: fall back with a visible note, or pause.
- Whether `Deep` should be allowed on mobile data without a warning.
- Whether the in-app browser replaces the system browser for `Open page`.
