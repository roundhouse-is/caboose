---
type: Design
title: Questions fold into Work
description: One Message box on the folder page. Each question opens a sheet whose model context is only the folder card and that exchange, and when it ends it folds into one row of Work on the page. What decided is a folder note with Undo. Work shows what needs the person, what runs, two recent lines and one summary line, with Show all and a search. Jobs tied to a folder, their labels, and Live from the box follow in later slices.
status: draft
tags: [design, folder, chat, context, work, android, ios]
---

# Questions fold into Work

A project in Claude's desktop app opens on one ongoing coordinator conversation that splits work into threads and posts results back. This page is what that becomes for a Caboose folder on a phone.

**Verdict.** Take the idea, not the layout. A folder page already does the coordinator's summary (**Where it stands**) and its flags (**Your turn**, **You decide**, notices), and **Papers** and **Mails** are its context. What a folder lacks is a home for the work: the questions asked about the matter, the jobs that read for it, and what came of them. Today these are scattered over Chats and the Timetable.

- One **Message** box sits at the foot of the folder page. A question opens a sheet over the page, and follow-ups stay in that sheet.
- The model sees the folder card and this exchange, nothing more.
- When the exchange ends, it folds into one row of **Work** on the page. Anything it decided is already a folder note, kept with Undo while the person was there.
- Work shows only what needs the person or is running, two recent lines and one summary line. Everything else is behind **Show all** and its search.

To the person it reads as one conversation with the folder. To the model it is always a few hundred tokens of folder plus the current exchange.

Every name, town, shop and amount on this page and in the mockups is invented. The mockups are in `design/folder-work/`, with `index.html` as the proposal page.

## Decided

The owner, 21 Dec 2026, on the proposal page:

| Point | Decision |
|---|---|
| Context | A fresh short context per question: the folder card and this exchange. This replaces one running chat per folder |
| A job's chat | No row of its own in Chats. It carries its folder label on its notice, its Timetable board row, its search results and its header |
| Jobs and consent | A one-off job that only reads starts without an OK. A repeating job still needs **Add** on the Timetable's draft card |
| Old **Ask about this** chats | They stay in Chats as they are. New questions go through the box |
| Thirty minutes of quiet | A sheet left open for 30 minutes with nothing new from the person starts a new exchange with the next message, so a question asked the next morning does not carry yesterday's exchange |

## What hurts today

| Pain | What happens |
|---|---|
| A new chat for each question | **Ask about this** opens a fresh chat every time, so a trip gathers five or six chats in Chats, not on the folder |
| Running work is out of sight | A research, a job in parts or a run about the trip shows only in its chat, on the Timetable or in a notice |
| Results don't come back | "The 10:42 is quickest" stays in a chat until the person says "note that" |
| Repeating checks have no home | A weekly road check is a loose run that does not end when the trip does |
| Wishes are lost | "Trains, not planes" has to be said again in every chat |
| Context grows | One long chat per folder would send ever more history to small and on-device models |

## The folder page

Top to bottom, mostly as before:

1. **Where it stands**, then **Your turn**. Unchanged, and still first.
2. **Work**, a new part. It is left out when there is nothing in it, so a new folder looks as before.
3. **Papers**, **Mails** and the rest, as before.
4. The **Message** box at the foot, with **+** and the mic. It replaces **Ask about this** on the page: one way in, not two.

| Group | Shows | At the largest text |
|---|---|---|
| **Needs you · N** | An exchange that waits for an OK, or one that failed, with the reason and **Try again** | Shown |
| **Working · N** | An answer still being written after the sheet was closed, with an amber lamp and what it does | Shown |
| **Recent** | At most 2 finished exchanges from the last 3 days. Each has a title, one line and a time, with a red dot until it is opened | Behind **Show all** |
| Summary line | "9 earlier questions", with **Show all** | "2 recent, 9 earlier", with **Show all** |

Work never grows with use: it is at most about five rows, whatever the folder's age. **Show all** opens **Work · <folder>**, which starts with a search field and lists every exchange newest first under **This week** and **Earlier**.

| State | What the person sees |
|---|---|
| Empty (new folder, nothing asked) | No Work part. The **Message** box at the foot |
| Working | The sheet with the answer coming in, or the row under **Working** with its lamp |
| Done | The row in **Recent** with a dot, later counted in the summary line |
| Failed | Under **Needs you**: "Your server did not answer. Your question is kept." with **Try again** |
| No server set up | The box is hidden, and Work shows only what exists. Nothing is hidden while the model list has not loaded |

## What the model is sent for each question

| Part | What it is | Size |
|---|---|---|
| System prompt and tools | Fixed text, the same bytes for every exchange of every folder, so a server that keeps the prefix reads it once | Unchanged |
| The exchange | The question, the answers, the tool results and the follow-ups of this exchange only. Earlier exchanges are never sent | Usually a few hundred to two thousand tokens |
| The folder card | At the tail of the newest user message, as before (`FolderTail`), sent again only when it changed | At most 1,200 characters, about 330 tokens by the app's own estimate (characters × 10 / 36); 600 characters on a server whose window is 8,192 tokens or less |
| The tail line | "The user is asking from the page of this folder. This trip, this folder and here mean it." No id: the `folder` tool takes this folder when a call names none | About 30 tokens |

The card carries two more parts, both inside the same character limit:

- The person's **standing notes**, newest first, one whole line each: "You said: travel by train".
- One **work line** for what still runs in the folder: "Working: Cheaper room for the second night, started 09:41".

Both sit at the tail of the newest message, so nothing in front changes and invariant 1 holds. What earlier exchanges decided reaches the model through the notes in the card.

The fixed text of the `folder` tool says once that a file or a fact the person calls background ("No, that's just for the trip") is kept in the folder, a file as a paper and a fact as a note, and that nothing is proposed for it. It is fixed text, so the prefix stays the same.

## When an exchange ends

An exchange ends when:

- the person taps **Close** on the sheet;
- the person leaves the folder page (back, another tab, another folder). Opening a mail or a paper from the sheet or the page is not leaving;
- the sheet stays open for 30 minutes with nothing new from the person. The next message then starts a new exchange.

An answer still being written keeps going after the sheet closes. Its row stands under **Working** until it is done, then moves to **Recent** with a dot. Its notice opens the exchange in its folder's sheet; once the folder is deleted, it opens as a chat.

A finished exchange folds into:

- **One Work row.** The title is the chat title the app already makes. The line is the first sentence of the last answer, cut like the line of a notice (`NoticeText`). When the exchange noted something, the line ends with "Noted in the folder".
- **Notes, only those made during the exchange.** The model calls `note` or `change` with the person's own words while the person is there, and the receipt with **Undo** stands in the sheet. Nothing is noted at fold time and nothing is guessed afterwards.

| Age | Where it is |
|---|---|
| Needs you, Working | Always on the page until done or answered |
| Finished in the last 3 days | **Recent**, the newest 2 |
| Older, or more than 2 | Counted in the summary line, listed in **Show all** and found by its search |

Nothing is deleted by ageing. There is no archive button and no setting.

When a folder is deleted, its exchanges show in **Chats**, since deleting a folder keeps the chats about it.

## Inside the sheet

- **What was kept, exactly.** The receipt says what went into the folder in the folder's own words. A new note is one line: "Noted: Train back Mon 11 Jan, 10:42 via Ostrelde". A change shows before and after: "− Arrive Fri 8 Jan, 18:00" struck through in red, and "+ Arrive Fri 8 Jan, 21:30" in green. The − and + marks mean colour is never the only signal. Three or more in one answer fold into "Noted 3 things in the folder", which opens the lines. Each has **Undo**.
- **New since you looked.** Reopening an exchange that got an answer while the person was away shows a **New** line above it, the same idea as **Since you last looked** on the page.
- **A closed exchange.** Reopened, it ends with one quiet line: "Closed today, 09:51. A message goes on with it." The box still says "Message". Typing goes on with it, so there is no **Reopen** button.
- **While it answers.** One quiet line under the bar says "Keeps going if you close this." It is there only while the answer is written and nothing waits for an OK, since closing then stops nothing: the row stands under **Working**.
- **The answer and the steps.** The answer is what the model writes last. What it writes before a call ("I will now search your mail") is the model at work: it goes into the step list as a quiet line under the step it led to, and the answer does not show it. The model still sees those words in its own turn. Chats show it the same way, since they share the answer and the step list.
- **Steps in plain words.** A step shows only the values the call gave, as "search: ticket". An empty value, an empty list and a switch left off are left out.
- **Names, not ids.** Folder and mail ids are for the model. On the screen a folder is its name and a mail is its subject, also when the model wrote the id; an id in brackets after a name is dropped.
- **The folder is known.** A question asked from a folder is bound to it in code: the `folder` tool takes that folder when a call names none, or a name that fits no folder. The tool's fixed text says so once, and the tail line gives no id.
- **Reopening.** A tap on a row opens its sheet with the whole exchange. A new message continues that exchange: the same messages, replayed byte for byte, plus the current folder card at the tail. Exchanges are short by design, so no summary seed is needed; if one ever outgrows its room, the usual compaction applies to that exchange alone. To start something new, the person closes the sheet and types in the box on the page.

## Jobs, labels and Live

These come in later slices and are decided here.

- Inside an exchange the model can start a **job**, a run tied to the folder, for reading several sites, comparing or a research. A line under the answer gives the job's name and an amber lamp. If the sheet is still open when the job ends, the line becomes its result under a **New** line: a check, two or three sentences drawn by the app from the result, and **Open**. Nothing asks "what next". If the sheet is closed, the result goes to the Work row with a dot and to the run notice.
- A job's chat opens with the folder label (a tap goes to the folder), **You asked** with the request, the steps it did as the existing step track with ticks, then the result. At the largest text the steps fold to "3 steps done".
- A repeating job is a row in Recent when it brought a result in the last 3 days, otherwise only in Show all and on the Timetable board. It ends by itself when the folder closes or the trip's last day has passed.
- A job names its folder on its notice (on a locked phone a notice shows neither the folder nor the words, as before), its Timetable board row, a search result and its chat header.
- The mic in the box starts Live as an exchange of the folder. Its transcript folds into a Work row like a typed exchange.
- Exchanges and job chats are not rows in Chats. Chats search finds exchanges with the folder label.

## Why this design

| Rule | How it holds |
|---|---|
| Hierarchy (H1 to H5) | Where it stands and Your turn stay first. Work is one quiet part under them. A decision is a note in the folder, and its Work row only says "Noted in the folder". At the largest text the summary stays first and Work shrinks to what needs the person |
| Few levers (L1 to L7) | One box and one part are added; **Ask about this** and the separate chat per question go. No archive button, no instructions screen, no "Add a job" button, no setting. The app picks when an exchange ends, what is recent and what ages out |
| Plain words (W1) | Work, Needs you, Working, Recent, Show all, Close, Noted. Thread, context and token never appear on the screen |
| Small and on-device models | Each question costs the card plus the exchange, whatever the folder's age. The fixed prefix is reused across exchanges |
| Consent | Notes are made only while the person is there, with Undo. Jobs only read unless they go through a gate, and repeats need **Add** |
| Both phones | Built on runs, `FolderTail`, `note` and `add`, which both phones have. The sheet is a sheet over the page on Android and a standard sheet on iPhone |

The alternative was one running chat per folder, where the box continues one chat that holds every question since the folder began. It is simpler and reads like Claude's coordinator, but the whole history goes to the model with every question, which is slow and costly on small and on-device models, and the page and the chat drift into two truths.

## Slices

Each slice goes on both phones, with the full set of shots and the UX review.

| Slice | What it builds |
|---|---|
| 1 | The box, the sheet and the end of an exchange, with Work showing exchanges, **Show all** with its search, the notes and the work line in the card, the receipt with before and after, the **New** line and the closed line |
| 2 | `folder` on runs, with repeating jobs in Work and the folder label on notices, board rows, search results and job chat headers |
| 3 | One-off reading jobs started by the model from an exchange, with the job line in the sheet |
| 4 | Live from the box |
