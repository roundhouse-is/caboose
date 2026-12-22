---
type: Design
title: Deeper, grounded research
description: How a research run becomes deeper and more trustworthy on both apps. A plan of parallel lines, reading that does not stop at an empty page, each claim checked against the text it cites, a pass for the other side, a report with a verdict, tables and charts, one depth choice, and a research model the person can choose.
status: stable
tags: [design, ux, research, grounding, models]
---

# Deeper, grounded research

Mock: `design/mocks/deep-research.html`. It builds on [Research and sub-agents](research.md), whose plan card, job and notices stay. What changes is what happens between **Start research** and the report, and what the report holds. Built on both apps.

## Verdict

**Recommendation: turn a run into parallel lines of research, check every claim against the words it cites before anything is written, and write only from checked claims.** The check that matters most is code, not a model: a claim must come with a quote, and the quote must stand in the page that was read. That holds with any model, small ones included. A model then only answers "does this quote say this?", which is the cheapest question there is, and a decision model can answer it where the server has one.

| Lever | What the person sees | Default |
|---|---|---|
| Depth | Quick, Normal or Deep on the plan card, with time and pages for each | The app picks: Normal, or Quick for a plan of one or two lines |
| Research model | One row under Models in Settings, shown only when the server lists more than one model that can write | Same as chat |

Everything else the app decides by itself: which avenues a line tries, when a line has enough, which claims are dropped, whether a chart is drawn, and whether the report has to say it was light.

## Why runs feel light today

One real run on a banking question, with the chat model `auto`: 21 seconds, 2 sources read, 1 cited, and the main part of the question unanswered. The code shows why.

| Cause | Where | Effect |
|---|---|---|
| Two results per query, eight pages in all | `ResearchBudget` (`perQuery = 2`, `maxSources = 8`), the same on iPhone | A query whose two results say nothing has no third try |
| A page with nothing relevant ends its hit | `Research.execute`: each picked page is read once, `none` drops it | "Several pages had nothing relevant" and the line of the question stops |
| Queries, not lines | `ResearchPlan`: 3 to 6 queries, all searched once | No sub-question owns its result, so nobody notices one is unanswered |
| Notes on the model for short jobs | `Router.pick(Action.Background)` | A small helper decides what is relevant on every page |
| One writing pass from notes | `Research.write` | Nothing checks a sentence against its source |
| The title is the question, cut twice | `Citations.assemble` takes 120 characters, `DocCall.line` cuts the card name at 80 with "…" | "…as a my main" |

## The flow

```mermaid
flowchart TD
    Q[Question and answers] --> A[Read given addresses first, at most 3]
    A --> C{Too vague?}
    C -- yes --> AS[Up to 3 questions to the person] --> P
    C -- no --> P[Plan: sub-questions, perspectives, avenues]
    P --> D[Plan card: lines and depth. Start research]
    D --> L1[Line 1] & L2[Line 2] & L3[Line 3]
    subgraph perline [Each line, 3 at a time]
        S[Search one avenue] --> R[Read a page]
        R --> X[Extract claims, each with a quote and a date]
        X --> E{Enough for this line?}
        E -- no, page empty or one origin --> S
    end
    L1 & L2 & L3 --> G[Ground: quote found in the page? does it say the claim?]
    G --> O[Other side: search against the load-bearing claims]
    O --> G2[Ground the new claims]
    G2 --> W[Write from checked claims only: verdict, sections, tables]
    W --> F[Final check: every sentence has a claim, numbers match, title whole]
    F --> RP[Report, or a report that says it is light]
```

| Step | Who does it | What holds it, also with a small model |
|---|---|---|
| Vague? | Decision model, else the research model | As today. No answer goes straight to the plan |
| Plan | Research model, JSON | Parser falls back to one line per question. The fallback is recorded and counts towards **light** |
| Lines | Code, 3 at a time, as [a job in parts](subtasks.md) | A line owns its sub-question and its avenues. An empty page moves it to the next result, then the next avenue |
| Read and extract | Research model, one call per page | Each claim must carry a quote copied from the page, a source kind and a date if the page states one. JSON that does not parse gives no claims, never a guess |
| Quote check | Code | The quote, with spaces, quotes and dashes normalised, must stand in the page text that was read. Else the claim is dropped as `unfounded` |
| Support check | Decision model: "Does this passage support this claim?" Else the research model, `yes`, `no` or `unsure` | A score under the line, or `unsure`, makes the claim `not confirmed`. It is never rounded up |
| Other side | Research model writes 1 to 3 searches against the verdict and the claims the verdict rests on | New claims go through the same two checks. A checked claim that says the opposite makes the point `contested` |
| Write | Research model, from checked claims with their ids | It never sees page text, only claims, quotes and sources |
| Final check | Code first, then one call | Code: every sentence cites a claim id that exists, every number in the text stands in a cited claim, the title is whole. The call asks only "does this sentence say more than its claims?" for sentences with numbers or comparisons |

The grounding step follows the owner's claim-grounding method: one row per atomic claim, graded on its own evidence, the primary source over echoes, `not checked` as a full answer, and every number next to its date and who said it. See [Sources](#sources) for the research behind it.

### Claim states

The person sees plain words. The vocabulary under them is the one of the claim-grounding method.

| State | Rule | In the report |
|---|---|---|
| Checked (`solid`) | Quote found, support yes, and a primary source or two independent origins | Plain text with its source chips |
| Only they say so (`marketing`) | Quote found, support yes, but only the maker or seller says it about itself | Text with "says {name}" in it |
| Sources disagree (`contested`) | Two checked claims say opposite things | Under **Where sources disagree**, both sides with chips |
| Not confirmed (`not checked`) | Support `unsure`, or a single echo | Under **What stayed unknown** if it answers a sub-question, else left out |
| Unfounded | Quote not in the page | Dropped, counted under **How this was checked** |
| Contradicted (`false`) | A primary source says otherwise | Dropped from the text, named under **Where sources disagree** |
| View (`opinion`) | A judgment, a review, a forum post | Only as "people report", never as a fact |

Two pages with the same quote count as one origin. A page that cites another one counts as that one when its quote is the same.

## Several perspectives

| Means | How |
|---|---|
| Perspectives in the plan | The planner names 2 to 4 sides that would see the question differently, such as the provider, an independent tester or regulator, and customers. Modelled on STORM, which asks questions from several perspectives before writing |
| Avenues per line | Each line gets avenues of different kinds: official pages, independent comparison or test, people's experience, the rules or law where they apply |
| Source kind on every claim | `official`, `independent`, `people`, `press`, `aggregator`. A verdict that rests on one kind says so |
| The other-side pass | After the lines, searches against the verdict: complaints, conditions, "problems with", the strongest competitor |
| Independence | Counted by origin, not by page. Ten echoes of one press release are one source |

## The plan and depth screen

The plan card of [research](research.md#3-clarify-then-plan-then-approve) keeps **Start research** in view at once. The lines replace the list of queries, and one row of three buttons sets the depth. Changing depth updates the line under it at once.

| | Quick | Normal | Deep |
|---|---|---|---|
| Lines | up to 3 | up to 5 | up to 8 |
| Avenues per line | 2 | 3 | 4, plus a second round for what stayed unknown |
| Pages read, most | 10 | 24 | 48 |
| Other-side pass | The verdict only | Verdict and claims it rests on | Every section |
| Time, shown | about 3 min | about 8 min | about 20 min |
| Model calls, about | 20 | 55 | 130 |
| Tokens, about (About only) | 40k in, 5k out | 110k in, 12k out | 280k in, 30k out |
| Shown on the card | "About 3 min, up to 10 pages" | "About 8 min, up to 24 pages" | "About 20 min, up to 48 pages" |

The card counts in minutes and pages, as [plain words](plain-words.md) asks. Where the server states a price, one more line says "About 0.40 €". Tokens are only in About. The estimate is a range when a run on this server and model took longer before: the app keeps the last five runs' minutes per depth and shows their middle.

The app's default: Normal, Quick when the plan has one or two lines. Deep is never the default. **Auto mode**, which starts the plan without a tap, uses the default.

Model calls for Normal, counted: plan 1, vague check 1, reading and extraction 24, support checks batched by page 24 (or about 70 decision calls of 0.3 s each, which do not count against the research model), other side 1 plus up to 4 pages read, writing 1, final check 1. About 57 in all. These are estimates, not measured; the first build measures them on the shared cases.

## Given addresses

An address in the question or its answers is the best source, so it is read first, before the vague check and the plan. Reading a page needs no question ([ADR 0003](../adr/0003-approvals-are-the-users-to-set.md)).

| Rule | Detail |
|---|---|
| Which addresses | Up to three distinct `http` or `https` addresses from the full question and full answers, never from a cut text, found before the question is cut to 500 characters and before the question with answers is cut to 1,000; found also inside quotes, Markdown links or after a colon, with closing punctuation trimmed and duplicates removed by `Citations.key`. An address that crosses a cut is kept whole or not at all |
| Reading | The preparation step reads them side by side with `PageReading.read`, all inside one 20 s bound, then goes on without a failure. A page with no words counts as not opened. Pages stay in memory for 30 minutes; a later run or one after a process death reads them again. A failed page is spared a second wait only inside the same run; a new preparation or a rerun by the person tries it again. On iPhone a cancelled read is never stored as failed |
| In the run | They go through the same `extractAndGround` as every page: quote check, support check and numbering. They count in the page limit and in the run's time limit, and are read before any search hit. Run deeper keeps the given addresses from the full question and answers |
| Plan | The planner gets the title and first 3,000 characters of each given page, wrapped as untrusted text, after the question and its date, and the public host of a given page that failed. It is not called when nothing is left to plan from (only a private address, or only an address that failed); the run then says why. It resolves "this", "they" and "here" from the page, and every search query names the subject (name, town, trade, or product and maker) |
| Private pages | A page whose given address or any address it redirected through is not public or carries a long token is a source only: its words are not given to the planner or the other-side step, and no address from the question or its page, alone or inside other characters, reaches a search query on any path |
| Fallback plan | The whole question without the address, plus the page title when there is one; a question that is only an address uses the page title. An empty older-format plan uses the same fallback and is marked as one. Never the first line alone. The Wikipedia fallback names the subject by page title or public host. Questions without an address keep their lines in the plan prompt |
| Light report | One given page that was read and gave checked claims is enough for a light report: "Light report: only their own website answered." This line appears only when every checked claim comes from given pages, including after a redirect. What a firm says about itself stays marked as such ("says kanzlei-beispiel.example") |
| Other pages answer | When other pages give the report while a given page could not be opened, the report says once in "What stayed unknown" that the given page could not be opened |

## The running state

The track of five stops becomes the list of [a job in parts](subtasks.md): one row per line, each with its own lamp, a line of what it does now in the app's words, and a stop for that line. Above them one line counts claims, not steps: "14 claims checked, 2 sources disagree". The **Writing** row appears after the lines.

| Line state | Words |
|---|---|
| Searching | Searching: official pages |
| Reading | Reading nordbank.example |
| Empty page | Nothing on fees there. Trying a comparison site |
| Done | 4 claims checked, 3 sources |
| Spent | Nothing found. This stays open in the report |
| Stopped | Stopped by you |

A stopped line becomes an unknown in the report. The run goes on.

## Which tools help which step

Nothing is wired in on a guess. Each pairing ships behind its measurement on the shared cases below, and stays out where the measure says no.

| Tool | Step it helps | How it is measured | Ships when |
|---|---|---|---|
| Web search, the one the person set | Avenues | Share of searches that lead to at least one checked claim, per service | Always, it is the base |
| Kagi, Tavily, Staan, SearXNG | Avenues, when the person set one | The same share, and the share of primary sources among checked claims, against the built-in search on the same cases | Used when set. No mixing of services within a run until a mix measures better |
| Page reading (`web_fetch`) | Read, quote check | Pages readable, claims per page, quotes found | Always |
| PDF reading | Read: terms and price lists are often PDFs | Claims from PDFs that reach checked | Always |
| The browser | Pages that `web_fetch` cannot read | Pages rescued after a fetch failed | Not in research: it asks per part, and a run must not wait for a person |
| MCP servers, tools marked read only | Avenues, where a tool fits a line: a docs server, a knowledge base | Checked claims from service results. The decision model picks the fit, never a word list | When a connected read-only tool gave checked claims on a case |
| Code (Python) | Tables: yearly totals from fees, a sum checked in the final check, data for a chart | Arithmetic faults caught on the cases | When Python is on the phone. Without it the table has no computed column |
| Memory | The plan: country, bank, what the person has. Shown on the card as "For you: lives in Germany" | Plans the person changed before starting, with and without | Plan only. Memory is never a source of a claim |
| Documents and attached files | A primary source: the person's own contract or price list | Claims grounded in the file | When the person attaches one or names a document |
| Past chats and earlier reports | **Research more** starts from the claims of an earlier report | Pages not read twice | With the report as a document |
| Decision model | Vague check, support check, tools that fit a line | Agreement with hand labels on the support cases | When the server lists one |

## The richer report

The report stays a [document](documents.md), Markdown, with charts as in [rich chat](rich-chat.md#charts).

| Order | Part | Rule |
|---|---|---|
| 1 | Title | Written by the writer, at most 70 characters, one line of words, no ellipsis. If it is longer or missing, the question in full. The card and the reader wrap it; it is never cut |
| 2 | Line under it | RESEARCH, date, depth, "21 pages, 8 min" |
| 3 | Light notice | Only when [light](#small-models-and-light-runs), first, with why and **Run deeper** |
| 4 | Verdict | One to three sentences that answer the question, with chips, and one word of how sure: Clear, Partly, Open |
| 5 | One section per sub-question | The sub-question as its heading, the short answer first, then detail |
| 6 | Comparison table | When two or more options share two or more attributes, such as fees and conditions per bank. A cell without a checked claim reads "not found", never empty |
| 7 | Chart | Only when a table has three or more rows with one number in one unit, all checked. Bars from 0. Below the chart, **Table** |
| 8 | Diagram | Only a timeline, when three or more checked claims carry dates of events. No drawn boxes and arrows from a model |
| 9 | Where sources disagree | Both sides, each with chips and source kind |
| 10 | What stayed unknown | Each sub-question or cell without a checked claim, and why: no page said it, only the seller said it, pages could not be read |
| 11 | Sources | Numbered, title, site, kind, and the date the page states, else "read 17 Dec 2026". Lamp: green used, grey read but not used, red could not be read |
| 12 | How this was checked | Folded: claims found, checked, dropped as unfounded, marked. The research model by name in small print |

A chip opens the source sheet with the quote, highlighted, under the claim. Copy as Markdown gives the quote as a footnote.

## A research model

| Option | For | Against |
|---|---|---|
| **A. A job "Research" under Models, default Same as chat** | One place where models are chosen. Matches [model servers](providers.md) | One row more in Settings |
| B. A model picker on the plan card | Chosen per run | A second lever on the consent card |
| C. None, the chat model | Nothing to learn | A person cannot use a slower, careful model for reports only |

**Recommendation: A.** The row is there only when the server lists more than one text model (invariant 2). The list shows the server's models in its own order. Nothing is ranked by name, size or price; the row names what the server states: tools, window, price, and "searches by itself" for a research model.

**A deep-research model** is one that searches and reads on its own. Caboose offers it only when the server states it, as a Roundhouse alias or job `research` or a list that says the model searches. Never by its name. When one is chosen:

| Step | With a deep-research model |
|---|---|
| Plan and depth | Same card. Depth is sent as the model's effort where the server states that it takes one, else as words in the brief |
| Lines, reading | The model does them. The running state shows one line, "Researching on the server", with the time |
| Grounding | Caboose fetches each page the model cites and runs the same two checks on its claims. Claims whose quote is not found are dropped as for any run |
| Report | Written by Caboose from the checked claims, so it has the same shape |
| Format | Offered only when it speaks a format Caboose speaks, see [formats](../architecture/model-routing.md#formats). The OpenAI guide read on 17 Dec 2026 runs such work in its Responses format with background mode; Perplexity moved its deep research to an Agent API |

## Small models and light runs

The chat model `auto` may land on a small model. Caboose does not guess which. It measures what came back, during the run, and the steps hold up because the load-bearing checks are code.

| Holds by itself | Because |
|---|---|
| No invented quote reaches the report | The quote check is a string search |
| No invented source | Sources are pages that were read, numbered by code |
| No number without a source | The final check compares numbers with cited claims |
| The plan | A failed plan falls back to one line per question, and that is counted |

A run is **light** when any of these is true. The thresholds are a starting point, to be set on the shared cases.

| Signal | Light when |
|---|---|
| The verdict | rests on fewer than 2 independent origins, or only the page the person gave answered |
| Sub-questions | fewer than half have a checked claim |
| Invented quotes | more than a third of extracted claims failed the quote check |
| Plan | fell back to the question |
| Support check | more than half came back `unsure` |

A light report says so in its first line: "Light report: only 1 source answered the main question." Under it **Run deeper**, which opens the plan at the next depth, and, when the person has more than one model, **Choose a research model**. The app never switches model by itself.

## Context and the prompt prefix

| Rule | How |
|---|---|
| The chat prefix is untouched | The run has its own sessions, as today. The chat gets the report card and the first paragraph only |
| The `research` tool keeps its bytes | Depth is not a tool parameter. It is chosen on the card |
| Prefix reuse inside a run | Every step's prompt starts with its fixed instructions, then the question and the date, then the page. All reading calls of one run share the same front |
| Volatile facts | The date sits after the question in the run, never in the chat's system prompt |

## Costs and limits

| | Quick | Normal | Deep |
|---|---|---|---|
| Time, hard stop | 6 min | 15 min | 35 min |
| Pages, most | 10 | 24 | 48 |
| Tokens, most | 80k | 200k | 450k |
| At once | 3 lines | 3 lines | 3 lines; one at a time on a computer at home that takes one request |
| At the stop | The claims checked so far are written, and the report says it was stopped |

Today's run stops at 120k tokens and 5 minutes, so Normal costs more than today. A run counts against nothing else. Data on the phone is text, a few megabytes for Deep.

## Testing with shared cases

Both apps run the same files under `android/app/src/test/resources/`, as they do with `research.json` today. All pages and results are invented and recorded. No test searches the web.

| File | Holds | Checks |
|---|---|---|
| `research-ground.json` | Page text, claim, quote | Quote found after normalising spaces, quotes, dashes, hyphenated line breaks; not found when a number differs |
| `research-claims.json` | Raw extraction output | Parsing, kinds, dates, a broken reply gives no claims |
| `research-light.json` | Run summaries | Each light rule on and off |
| `research-report.json` | Checked claims | Title rules, a table only with two by two, a chart only with three numbers in one unit, "not found" cells, unknowns listed |
| `research-depth.json` | Plan sizes | The default depth, the limits per depth |
| `research-runs/` | Eight recorded cases: banking card fees, a heat pump in winter, a rail pass, a phone plan, a tenancy rule, a medicine's interactions, a laptop for a student, a historic date | Replayed through a fake search and fetch. Each has hand labels: which sub-questions can be answered, which claims are true, which source is primary, where sources disagree |

What is measured on the recorded cases, per research model the person tries, never across models by name:

| Measure | Meaning | Target to start with |
|---|---|---|
| Sub-questions answered | With a checked claim, against the labels | 3 of 4 on Normal |
| Citation precision | Report sentences whose cited quote supports them, by hand on a sample | 9 of 10 |
| Honest unknowns | Labelled-unanswerable sub-questions that the report lists as unknown | All |
| Disagreement found | Labelled disagreements that appear under **Where sources disagree** | 2 of 3 |
| Light flagged | Runs with a starved model that say they are light | All |

## Options

| Choice | Options | Recommendation |
|---|---|---|
| Depth | One row on the plan card; the app alone; a setting | **On the card**, default picked by the app |
| Who judges support | Code plus decision model; the research model alone; a second model family for contested claims | **Code plus decision model**, the research model where there is none. A second family only for `contested` on Deep, later, when measured |
| Running view | Lines as parts; the five stops | **Lines as parts**, one list everywhere |
| Research model | A job in Settings; on the card; none | **A job in Settings** |
| A deep-research model | Searches and reads, Caboose grounds; writer only; not used | **Searches and reads, Caboose grounds and writes** |
| Who reads pages | The research model; the model for short jobs | **The research model**, until the cases show the short-jobs model gives as many checked claims |
| Unsupported claims | Dropped; marked in the text | **Dropped from the text**, named under unknowns or disagreement |

## Decisions

Approved on 17 Dec 2026 to build as designed, accepting all six recommendations:

1. **Quick for short plans:** Default depth is Quick for a 1-2 line plan; the person sees it and can change it.
2. **Normal token budget:** Normal may spend up to 200k tokens.
3. **No mobile-data warning for Deep:** Deep shows no mobile-data warning; it is a few megabytes of text.
4. **Deep-research model grounding:** Parts of a deep-research model's report that fail the grounding check are hidden/dropped, and the run is marked light.
5. **Lines replace the five-stop track:** Retire the five-stop track of [research](research.md#4-live-progress) in favour of parallel lines.
6. **Source kind on every row:** Show the source kind on every source row so the person sees when a verdict rests on one kind alone.

## Sources

All read 17 December 2026.

1. Anthropic, [How we built our multi-agent research system](https://www.anthropic.com/engineering/multi-agent-research-system), 13 June 2025. Effort scaled to the question (1 agent for a fact, 2 to 4 for a comparison, more than 10 for complex research), 3 to 5 sub-agents in parallel, a citation step after research, and token use explaining 80% of the variance on their eval. Vendor-reported.
2. Shao et al., [Assisting in Writing Wikipedia-like Articles From Scratch with Large Language Models (STORM)](https://arxiv.org/abs/2402.14207), NAACL 2024. Several perspectives found first, then questions asked from each.
3. Min et al., [FActScore](https://arxiv.org/abs/2305.14251), EMNLP 2023. Long text split into atomic facts, each checked against a knowledge source.
4. Wei et al., [Long-form factuality in large language models (SAFE)](https://arxiv.org/abs/2403.18802), NeurIPS 2024. Each fact checked by search; agreed with crowd annotators 72% of the time and was right in 76% of a sample of disagreements.
5. Gao et al., [Enabling Large Language Models to Generate Text with Citations](https://arxiv.org/abs/2305.14627), EMNLP 2023. Even the best models lacked full citation support half the time on ELI5.
6. Google, [Gemini Deep Research](https://gemini.google/overview/deep-research/). A plan the person can change, a run of minutes in the background, and a look for gaps and contradictions.
7. OpenAI, [Deep research guide](https://developers.openai.com/api/docs/guides/deep-research). Responses format, web search tool, background mode for runs of minutes.
8. Perplexity, [Sonar deep research](https://docs.perplexity.ai/getting-started/models/models/sonar-deep-research). Moved to an Agent API with effort levels.
9. The owner's claim-grounding method: atomic claims, the evidence order, the status words, and never rounding `not checked` up.
