---
type: Design
title: Ideas from the Kagi Assistant review
description: UX design for four core additions (steering a running answer, typed questions cards, What this chat used sheet, and changing a research plan in words), three lighter follow-ups, and house-style borrows across Android and iPhone.
status: draft
tags: [design, ux, chat, research, context, tools, android, ios]
---

# Ideas from the Kagi Assistant review

**Verdict.** Caboose already covers most of what the Kagi Assistant Treats review (11 Dec 2026) highlights: research plans with depth, checked claims, parallel parts, the in-app browser, documents, context meter, and temporary chat. Build the **four great additions** in full, keep the **three next-in-line items** intentionally light, and fold in the borrow list where it fits the house style. Mark **Keep this chat** on temporary chats as needing owner sign-off because it touches the "nothing is saved" promise.

**Discovery only.** No app code changes exist. All people, sites, files, cities, amounts, and skills on this page and in `design/kagi-ideas/` are invented (`nordic-pump.example`, `fieldguide.example`, `aggregator-spam.example`, `repost-hub.example`, `old-mirror.example`, `house-floorplan.pdf`, `budget-2027.pdf`, `Lindenfeld`, `140 m2`, `18,000 EUR`, `Charts`). Reference date: 21 December 2026.

## Summary

| Feature | Tier | Effort | Invariant 1 (stable prefix) | Invariant 2 (server caps) | Owner sign-off |
|---|---|---|---|---|---|
| 1. Steer a running answer | Great (full) | M | Holds: note appends as a new user message at the tail | Holds: works on every chat model, with or without tools | No |
| 2. Questions card in any chat | Great (full) | M | Holds: `ask` sits fixed in the tool block or joins monotonically | Holds: hidden when `Caps.tools` is false | No |
| 3. What this chat used | Great (full) | M | Holds: client-only sheet, zero prompt changes | Holds: hides percentage when server reports no window | No |
| 4. Change the plan in words | Great (full) | S to M | Holds: isolated planner call, chat prefix untouched | Holds: hidden when `Caps.research` is false | No |
| 5. Don't use this site | Next (light) | S | Holds: host filter runs strictly in client code | Holds: applies across every search service | No |
| 6. Keep attached files whole | Next (light) | S to M | Holds: deterministic line under summary after compaction | Holds: scales with active window cap | No |
| 7. Keep this chat (temp + doc) | Next (light) | S | Holds: local DB state change only, no retroactive Mem sync | Holds: no server capability needed | **Yes** |

Skipped from the Kagi review: Assistant/Playground tabs, follow-up behaviour setting, per-reply usage numbers, and slide decks.

---

## 1. Steer a running answer

Today, when Caboose is mid-turn, the only option is Stop. With steering, the composer stays open while work runs so the person can nudge the task without throwing away what already ran.

### Flow

```mermaid
flowchart TD
    A[Answer, parts, or research running] --> B{Composer box}
    B -- empty --> S[Right button shows Stop]
    B -- has text --> N[Right button shows Send]
    N --> T{What is running right now?}
    T -- approval waiting --> W["Bubble below gate: Waiting on your OK above + Remove"]
    W -- Allow once or Not now --> Q
    T -- tool step or research lines --> Q["Bubble: Will read after this step + Remove"]
    Q -- next boundary --> R["Note appended as tail user message. Bubble flips to Read"]
    T -- research writing or pure text stream --> F["Bubble: Will answer after this reply / report + Remove"]
    F -- reply ends --> R2[Sent automatically as next turn]
```

- **Composer:** Stays open and editable during chat answers, [jobs in parts](subtasks.md), and [research runs](deep-research.md). The hint text stays `Message` at every text size.
- **Single right button node:** While the box is empty, the button is **Stop**. Typing switches the same accessibility node to **Send** (spoken label: `"Send note to read after this step"`), preventing screen reader focus jumps. **Stop** stays reachable inside the running step card, parts card, or research header while typing.
- **Note lifecycle:** A sent note appears immediately as the person's own user bubble with an amber lamp, `"Will read after this step"`, and a **Remove** action. Multiple notes deliver in FIFO order. Once consumed at the next step or round boundary, the lamp turns green, the label flips to `"Read"`, and **Remove** disappears.
- **Jobs in parts (`subtasks.md`):** Running parts finish their current step. The queued note is delivered to the coordinating chat at the next boundary, where it can adjust or stop waiting parts.
- **Research runs (`deep-research.md`):** Notes sent while lines run show `"Will read after this step"` and apply before the next line, avenue, or writing call. Once writing starts, new notes show `"Will answer after the report"` and run as a normal follow-up after the report card lands.
- **Pure final text streaming:** When no tool step is active and the model is streaming its final text, Caboose does not discard streamed tokens. The note shows `"Will answer after this reply"` and sends as the next turn as soon as streaming completes.
- **While an approval waits ([ADR 0003](../adr/0003-approvals-are-the-users-to-set.md)):** Sending a note **never** approves, edits, or dismisses an open amber gate. The gate stays on top; the note sits below it with an amber lamp, `"Waiting on your OK above"`, and **Remove**. When the person taps **Allow once** or **Not now**, the gate collapses to its receipt and the note moves immediately to `"Will read after this step"`, then `"Read"` on the next round. Example: typing `"Use Tuesday instead"` and tapping **Not now** lets the model re-propose Tuesday in one step.

### States

| State | What the person sees | Actions |
|---|---|---|
| Running, box empty | Composer open with `Message`; right button is **Stop** | Type a note, or tap **Stop** |
| Running, box has text | Right button is **Send**; **Stop** stays on the running card header | Tap **Send**, or tap **Stop** on the card |
| Queued (tool step or research lines) | User bubble with amber lamp: `"Will read after this step"` | **Remove** |
| Delivered | Same bubble, green lamp: `"Read"` | None |
| Waiting behind approval | Gate stays open above; bubble below with amber lamp: `"Waiting on your OK above"` | Answer the gate, or **Remove** note |
| Research writing | User bubble with amber lamp: `"Will answer after the report"` | **Remove** |
| Pure text streaming | User bubble with amber lamp: `"Will answer after this reply"` | **Remove** |
| Run ended before delivery | Note runs automatically as the next turn and flips to `"Read"` | Normal turn controls |
| Offline before delivery | Amber lamp: `"Waiting for connection"` | **Remove**, or wait for return |
| Stopped or error | Bubble stays with grey lamp: `"Not read, answer stopped"` | **Remove** (left) / **Send now** (right) |

### Android vs iPhone

| Surface | Android | iPhone |
|---|---|---|
| Composer & button | Open `Message` box, 48 dp single-node Stop/Send button | Open `Message` box, 44 pt single-node Stop/Send button |
| Queued note status | Amber lamp + status line + **Remove** inside bubble | Same words and lamp; **Remove** wraps under text at AX5 |
| Largest text (200% / AX5) | Status line wraps; **Remove** drops to its own full-width row | Same wrapping and stacked **Remove** button |
| Card Stop while typing | **Stop** pill inside active step/research/parts header | Same **Stop** pill inside active card header |

### How it is decided

Always on in client code at round and line boundaries. There is **no setting** (rejects Kagi's follow-up behaviour setting) and no keyword list.

### Invariants and effort

- **Invariant 1:** Consumed notes append strictly as a new `user` message at the tail of the turn history. System prompt, tool block, and prior messages stay byte-stable.
- **Invariant 2:** Works for every chat model. Models without tool calling simply queue notes as `"Will answer after this reply"`.
- **Invariant 4:** Steering never bypasses or satisfies an approval gate.
- **Effort:** `M`.

---

## 2. Questions card in any chat

Instead of writing a wall of clarifying questions in prose, the model can call a built-in `ask` tool to present a compact, typed card in any chat.

### Flow

- **When it appears:** The model calls `ask` when 2 to 5 concrete details would materially change its answer. It is never used for consent or approvals; those stay on non-skinnable amber gates per [ADR 0003](../adr/0003-approvals-are-the-users-to-set.md).
- **Hard client limits:** At most **5 fields** per card (follow-up fields count toward the 5) and **one card per turn**. If the model sends more than 5 fields, extra fields are trimmed and a note returns to the model. A second `ask` call in the same turn is refused with `"One questions card per turn"`.
- **Card anatomy:**
  1. Plain count label (for example `"4 questions"`, never internal limits like `"4 of 5 max"`).
  2. Optional one-line recap at top: `"What I understood"` (borrowed from Kagi plan cards).
  3. Card title (plain sentence case).
  4. Typed fields (1 to 5 total).
  5. **Skip** (left, dismissive) and **Send** (right, main). At largest text, stacked full width with **Send** on top and **Skip** below.
- **Four typed fields:**

| Type | Control | Rules |
|---|---|---|
| `choice` | Single-select wrapping chips | One selection at a time; tapping again clears it if optional. Active state uses high-contrast fill, thick border, and checkmark icon (never colour alone) |
| `multi` | Multi-select wrapping chips | Zero or more selections; explicit tick box or checkmark inside each selected chip |
| `text` | Label above single/multi-line input | Optional grey invented example inside using `--text-3` (contrast >= 4.5:1) |
| `number` | Numeric keypad input + optional unit | Unit (`EUR`, `m2`, `km`) sits beside the field, never only inside the hint. Grey invented example in `--text-3` |

- **Follow-up fields:** Attached to a specific `choice` or `multi` option. Hidden until that chip is selected, then revealed directly underneath its parent chip group with a left guide rule. Example: picking **Air-to-water** reveals **Outdoor unit spot** (`"Side yard, 4 m from bedroom"`).
- **Answers post as the person's own words:**
  - Tapping **Send** collapses the card to a one-line settled receipt (`"Answered 3 questions"`) and posts a normal user bubble written in plain phrasing (`"Air-to-water, side yard 4 m from bedroom. Low noise, subsidy eligible. Up to 18,000 EUR."`). The tool result returns both the structured values and that plain summary to the model.
  - Tapping **Skip** collapses the card to `"Skipped questions"` and returns `{"skipped": true}` so the model answers with sensible defaults and names its assumptions.

### States

| State | What the person sees | Actions |
|---|---|---|
| Active | Card with `"What I understood"`, typed fields, **Skip** / **Send** | Fill fields, **Skip**, or **Send** |
| Follow-up revealed | Child field slides/appears directly beneath parent chip group | Edit child field or deselect chip to hide |
| Validation error | Inline red message in `--accent-text` under invalid field (`"Enter a number"`). All-blank submit shows `"Pick at least one, or tap Skip"` | Fix field or tap **Skip** |
| Submitted | Card collapses to `"Answered N questions"`; user bubble shows the person's words | Normal thread |
| Skipped | Card collapses to `"Skipped questions"` | Normal thread |
| Offline | Card stays fillable; tapping **Send** queues the answer bubble (`"Waiting for connection"`) | Edit or wait |
| Malformed tool call | Client returns schema error once to the model for retry; second failure falls back to plain prose | None needed |

### Screen reader order (TalkBack and VoiceOver)

| Step | Element | Spoken announcement |
|---|---|---|
| 1 | Card container | Takes focus once on appearance: `"Questions from Caboose. Heat pump sizing."` |
| 2 | Recap line | `"What I understood: Sizing a heat pump for a 140 square meter home in Lindenfeld."` |
| 3 | Field label + control | Label read first, never only the grey example. Example: `"System type, choose one"` |
| 4 | Each chip | State + label + position: `"Selected, Air-to-water, 1 of 3"` (for `multi`, `"Ticked, Low noise, 1 of 3"`) |
| 5 | Revealed follow-up | Inserted immediately after parent chip group in reading order. Announces `"Added question: Outdoor unit spot"` without stealing focus |
| 6 | Text / number field | Explicit label + unit + example hint (`"Max budget, in euros, example 18,000"`) |
| 7 | Action buttons | Visual order: `"Skip"`, then `"Send"` side by side; `"Send"`, then `"Skip"` when stacked at largest text |
| 8 | After Send | Focus moves to the newly posted user bubble so the person hears their own words confirmed |

### Android vs iPhone

| Surface | Android | iPhone |
|---|---|---|
| Chips | Wrapping `FlowRow` chips, min 48 dp height | Wrapping chips, min 44 pt height |
| Number keyboard | `KeyboardType.Decimal` | `.decimalPad` with **Done** bar |
| Follow-up reveal | Direct inline child under parent chip group | Same inline reveal; animation disabled under Reduce Motion |
| Buttons | **Skip** left / **Send** right; stacked **Send** top at 200% | Same order; stacked **Send** top at AX5 |

### How it is decided

The chat model decides when to call `ask` from its fixed tool description. No keyword list and no client-side guess.

### Invariants and effort

- **Invariant 1:** `ask` sits in the fixed tool block (or joins monotonically via `Sensor` / `more_tools`). Card answers return as the tool result plus a visible user bubble.
- **Invariant 2:** Hidden when `Caps.tools` is false (no tool-capable model on the server).
- **Effort:** `M`.

---

## 3. What this chat used

One calm, read-only sheet opened from the chat `...` menu showing everything a chat actually touched and how much room is left. No tabs and no generated summary.

### Flow

- **Entry:** Chat `...` menu row titled **What this chat used** with a one-line hint underneath: `"Files, pages read, documents, room left"`.
- **Layout:** Single scrollable bottom sheet (`ModalBottomSheet` on Android, `.sheet` on iPhone) with **four sections in fixed order**. **Empty sections are hidden completely.**

| Section | Contents | Tap / row `...` actions |
|---|---|---|
| **1. Your files** | Attached PDFs, photos, pasted long-text cards. Shows file name, kind/page count, and compaction state (`"Kept whole"` or `"Read by page"`) | Tap opens viewer. `...`: **Show in chat**, **Share** |
| **2. Pages read** | Grouped by **site** (favicon-free host in mono + page count + chevron). Pages start folded under each site. Expanded rows show title and date | Site `...`: **Don't use this site**. Page tap opens page. Page `...`: **Copy link**, **Show in chat**, **Don't use this site** |
| **3. Made here** | Documents, research reports, generated images, audio clips created in this chat. Shows title, kind, and version (`"Document v2"`) | Tap opens item. `...`: **Show in chat**, **Share or save**, **Delete** (with Undo) |
| **4. Room left** | Solid bar meter with lamp colour **paired with explicit text**: green (<70%), amber (70 to 85%), red (>85%). Line reads `"42% used · 54k of 128k"` and `"Summarizes automatically around 70%"`. Shows compaction line if summarized (`"Earlier messages summarized · 1 file kept whole"`) | Read-only (no manual compact button) |

### States

| State | What the person sees |
|---|---|
| Full chat | All four sections visible; site rows folded except the one the person opened |
| Partial chat | Empty sections (e.g. no files attached) are omitted cleanly with no empty placeholders |
| Text-only / empty chat | Single line `"No files, pages, or documents in this chat yet."` above **Room left** |
| Window size unknown | **Room left** shows tokens read (`"18k tokens read last turn"`) without guessing a bar or percentage |
| Temporary chat | Reads in-memory items; top note reads `"Temporary chat: nothing here is saved after you close it."` **Save** is omitted on images; **Share** stays |
| Offline | Cached titles, metadata, and files stay visible; **Open page** shows disabled state with `"Offline"` |

### Android vs iPhone

| Surface | Android | iPhone |
|---|---|---|
| Sheet container | Solid-ground `ModalBottomSheet` with drag handle and **Close** | Solid-ground SwiftUI `.sheet` with drag handle and **Close** |
| Row actions | Trailing `...` button opening row menu (48 dp) | Trailing `...` button opening small Caboose sheet (44 pt) |
| Site group row | Full-width tappable row with chevron, count, and `...` | Same layout; chevron and count wrap under host at AX5 |
| Context bar | 8 px solid-track bar, high-contrast ground and lamp fill | Same 8 px bar; numbers stack cleanly at AX5 |

### How it is decided

Pure client aggregation over the chat's local database rows (`attachments`, `turn_log` / `steps`, `documents`, `media`, and `Telemetry`). Zero model calls.

### Invariants and effort

- **Invariant 1:** Strictly read-only UI. Never touches the prompt, system message, or tool block.
- **Invariant 2:** Never invents a percentage when the server does not report a context window size.
- **Effort:** `M`.

---

## 4. Change the plan in words

Replaces the unbuilt `Edit plan` button and per-query drag/edit controls from [Research and sub-agents](research.md#3-clarify-then-plan-then-approve). Instead of micromanaging individual queries, the person steers the plan in plain words.

### Flow

On the `RESEARCH · PLAN READY` card:

1. **Top recap:** `"What I understood"` (1 to 2 lines stating the question and scope).
2. **Lines to research:** The parallel lines from [Deeper, grounded research](deep-research.md).
3. **Out of scope:** A compact block labeled `OUT OF SCOPE`, hidden initially and shown whenever the person or planner excludes something (for example: `"AMD and Intel cards; cloud rental prices"`).
4. **Depth row:** `Quick` / `Normal` / `Deep` buttons with live estimate line below (`"About 8 min, up to 24 pages"`).
5. **One change field:** Label `"Change this plan"`, grey invented example (`"e.g. NVIDIA only, skip older cards"`), and an **Update** button beside it (full-width below at largest text).
6. **Main buttons:** **Cancel** (left) and **Start research** (right). At largest text, stacked full width with **Start research** on top.

When the person submits a change:
- Existing lines stay visible (never blanked) under an amber status line: `"Updating plan..."`.
- The planner returns `{understood, lines, out_of_scope}` and updates the card in place with a one-line receipt: `"Plan updated · Undo"`.
- **Undo** restores the previous plan locally in one tap with zero model calls.
- Tapping **Start research** posts `"Plan approved"` as the person's own user bubble and starts the parallel lines.

### States

| State | What the person sees | Actions |
|---|---|---|
| Initial plan ready | `"What I understood"`, lines, depth row, `"Change this plan"` field, **Cancel** / **Start research** (`OUT OF SCOPE` hidden) | Change in words, pick depth, **Start research**, or **Cancel** |
| Typing a change | **Update** enabled beside `"Change this plan"` field | Tap **Update** |
| Updating plan | Previous lines stay dimmed-never-faint with amber `"Updating plan..."`; **Start research** waits | **Cancel** |
| Updated plan | Revised lines, `OUT OF SCOPE` block visible, `"Plan updated · Undo"` receipt | **Undo**, revise again, **Start research**, or **Cancel** |
| Update error / offline | Previous plan preserved verbatim; red notice `"Could not update the plan. No connection."` | **Try again** or keep current plan |
| Over ceiling | Amber estimate line names ceiling; main button reads **Start anyway** | Same as normal |

### Android vs iPhone

| Surface | Android | iPhone |
|---|---|---|
| Depth row | Three pills; wrap to 2+1 or stacked at 200% | Three pills; wrap cleanly at AX5 |
| Change field + Update | Inline row at normal text; stacked **Update** below field at 200% | Same responsive layout |
| Main buttons | **Cancel** left / **Start research** right; stacked **Start research** top at 200% | Same order at normal and AX5 |

### How it is decided

An isolated planner call accepts the current plan plus the person's change text and returns `{understood, lines, out_of_scope}`. The model decides what changes; there are no keyword lists.

### Invariants and effort

- **Invariant 1:** Runs on the research job's isolated context; the main chat prefix is untouched.
- **Invariant 2:** Hidden when `Caps.research` is false (no tool-capable model).
- **Effort:** `S to M`.

---

## 5. Next in line (lighter design)

### 5.1 Don't use this site (`S`)

| Aspect | Design |
|---|---|
| **Entry points** | (1) Site or page `...` menu inside **What this chat used** (`Don't use this site`). (2) Source chip / source sheet under any answer (`Don't use this site`). |
| **Immediate feedback** | Snack bar: `"Won't use aggregator-spam.example · Undo"`. |
| **Manage list** | **Settings > Web search > Sites Caboose won't use**. Shows saved hosts with **Remove** (triggers `"Removed old-mirror.example · Undo"`), plus **Add a site** field with grey example `example.org` and **Add** button. |
| **Filtering rule** | Strict host + subdomain match **in client code** on web search results and automatic `web_fetch`. Included in backups. |
| **Edge cases** | Empty list shows `"No sites blocked yet."` If every result for a search is blocked, show `"No allowed results found"` with **Check blocked sites**. If the person explicitly pastes a URL on a blocked site, Caboose reads it because the person asked directly. |
| **Invariants** | **Invariant 1:** Never added to the system prompt or tool block; model receives filtered results. **Invariant 2:** Works identically across every search provider (free chain or user key). |

### 5.2 Keep the person's own files whole through compaction (`S to M`)

| Aspect | Design |
|---|---|
| **Approach** | **No manual pin button.** When automatic compaction runs (around 70% of the window), Caboose keeps the full extracted text of the person's attached files whole below the summary whenever they fit inside a fixed budget cap (recommended: **25% of the active window**, newest files first). |
| **Summary marker** | Transparently reflects what stayed whole: `"Earlier messages summarized · budget-2027.pdf kept whole"`, `"Earlier messages summarized · Your 2 files kept whole"`, or `"Earlier messages summarized · 1 of 2 files kept whole (other readable by page)"`. Stays `"Earlier messages summarized"` when no files are attached or none fit. |
| **Mirror** | **What this chat used > Your files** shows `"Kept whole"` or `"Read by page"` per file. |
| **Invariants** | **Invariant 1:** Rebuilt deterministically only at compaction under the `"Kept as it was:"` section, keeping the prefix byte-stable between compactions. **Invariant 2:** Scales strictly with the active window size. |

### 5.3 Keep this chat on a temporary chat that made a document (`S`, **NEEDS OWNER SIGN-OFF**)

> **Warning: touches the "nothing is saved" promise.** [Temporary chat](../usage/temporary-chat.md) promises that nothing is saved or synced and that leaving discards the chat. Converting a temporary chat into a saved chat weakens that bright line unless the owner agrees.

| Aspect | Design |
|---|---|
| **When triggered** | **Only** when leaving a temporary chat that created at least one document or research report (borrow: nudge only when something would be lost). Ordinary temporary chats leave silently as today. |
| **Sheet copy** | Title: `"Leave temporary chat?"` Body: `"This chat made 1 document. Leaving deletes it unless you save it."` Optional hint under **Keep this chat**: `"Moves this chat into your saved history. Does not sync to memory."` |
| **Buttons** | Normal: **Leave and delete** (left, destructive red outline and text) and **Keep this chat** (right, main), with secondary **Save document only** below. Largest text: stacked full width with **Keep this chat** top, **Save document only** middle, **Leave and delete** bottom. |
| **Effects** | **Keep this chat** writes the in-memory messages and document into the local DB as a normal saved chat (no retroactive Nowledge Mem sync). **Save document only** exports/saves the document and still discards the chat. **Leave and delete** discards everything as today. |
| **Invariants** | **Invariant 1:** Pure local persistence choice; prompt prefix untouched. **Invariant 2:** No server capability needed. |

---

## 6. Borrows woven into Caboose

Every item from the Kagi review's borrow list maps directly onto Caboose surfaces:

| Kagi borrow | Where it lands in Caboose |
|---|---|
| Say back what was understood at the top of plan and approval cards | Top line (`"What I understood"`) on `RESEARCH · PLAN READY`, `ask` questions cards, and amber approval gates |
| Grey invented examples in fields; follow-up fields only under a chosen chip | Questions card `text`/`number` fields, `"Change this plan"` field, and `"Add a site"` field (all using `--text-3`, >= 4.5:1 contrast) |
| Counts and time on finished steps | Folded step summary reads `"4 searches, 6 pages read, 40 claims checked, 1:27"` at readable body/small size (>= 14 px normal) |
| The person's action as their own bubble | `"Plan approved"` bubble on starting research; plain-language summary bubble on submitting a questions card |
| Sources grouped by site with pages folded under | **What this chat used > Pages read** |
| One-line hint inside a menu under the choice it explains | Chat `...` menu under **What this chat used**, **Auto mode**, and **Read answers aloud** |
| Nudge only when something would be lost | `"Leave temporary chat?"` appears only when a temporary chat actually made a document |
| `"Used your skill: Charts"`, folded | Folded single-line step row inside the thread when a skill ran |
| Keep structure, reject tiny faint grey step text | Step lines stay >= 14 px normal (scales cleanly to 200% / AX5) and use `--text-2` / `--text-3` with measured contrast >= 4.5:1 |

---

## 7. Mockups and shared test vectors

### Mockups (`design/kagi-ideas/`)

Every mockup covers Android and iPhone, dark and light themes, at normal (100%) and largest text (200% Android, AX5 iPhone).

| Feature | HTML mockup | Normal PNG | Largest PNG |
|---|---|---|---|
| 1. Steer a running answer | `design/kagi-ideas/steer-running.html` | `shots/steer-running-normal.png` | `shots/steer-running-largest.png` |
| 1. Steer while approval waits | `design/kagi-ideas/steer-approval.html` | `shots/steer-approval-normal.png` | `shots/steer-approval-largest.png` |
| 2. Questions card in any chat | `design/kagi-ideas/questions-card.html` | `shots/questions-card-normal.png` | `shots/questions-card-largest.png` |
| 3. What this chat used | `design/kagi-ideas/what-chat-used.html` | `shots/what-chat-used-normal.png` | `shots/what-chat-used-largest.png` |
| 4. Change the plan in words | `design/kagi-ideas/research-plan-words.html` | `shots/research-plan-words-normal.png` | `shots/research-plan-words-largest.png` |
| 5.1 Sites Caboose won't use | `design/kagi-ideas/blocked-sites-settings.html` | `shots/blocked-sites-settings-normal.png` | `shots/blocked-sites-settings-largest.png` |
| 5.3 Leave temporary chat (needs owner) | `design/kagi-ideas/temp-chat-keep.html` | `shots/temp-chat-keep-normal.png` | `shots/temp-chat-keep-largest.png` |
| 5.2 + Borrows: compaction and menu | `design/kagi-ideas/compaction-and-menu.html` | `shots/compaction-and-menu-normal.png` | `shots/compaction-and-menu-largest.png` |

### Shared test vectors (when building)

| File | Covers |
|---|---|
| `steer.json` | Note delivery order, approval gate blocking, research writing deferral, pure text streaming deferral, stopped/error fallback |
| `ask-card.json` | 4 field types, 5-field cap including follow-ups, 1-card-per-turn refusal, validation errors, plain-word user bubble formatting |
| `chat-used.json` | Grouping pages by site, hiding empty sections, unknown window size fallback, temporary chat exclusions |
| `research-plan-edit.json` | `{understood, lines, out_of_scope}` schema, 1-step local Undo, preserving previous plan on error |
| `blocked-sites.json` | Host + subdomain matching, case/scheme normalization, all-results-filtered state, direct user URL override |

---

## 8. Open questions for the owner

1. **Temporary chat that made a document: keep the chat, save the document only, or keep strict no-save?**
   - *Why it matters:* Today's promise is "nothing is saved or synced." Offering **Keep this chat** saves people from losing a drafted document, but weakens the privacy rule if misunderstood.
   - *Options:* (A) **Save document only** (exports or saves to Files, still deletes the chat); (B) **Keep this chat** plus **Save document only** (as mocked in `temp-chat-keep.html`); (C) Strict no-save with no prompt.
   - **Recommended:** **Option A** as the safest default that preserves the temporary-chat promise, or **Option B** only if you explicitly approve converting temporary chats into saved history.

2. **Steering during pure final text streaming (no tool running): wait until the reply ends or interrupt mid-sentence?**
   - *Why it matters:* Waiting keeps already-generated tokens and the KV cache intact; interrupting mid-sentence drops work the model already streamed.
   - *Options:* (A) Queue as `"Will answer after this reply"` and send immediately when done; (B) Abort the stream and resend with the note.
   - **Recommended:** **Option A**. **Stop** is always one tap away if the person truly wants to abort early.

3. **Questions card after tapping Send: collapse + post as user bubble, or keep a read-only filled card in place?**
   - *Why it matters:* Posting answers as a user bubble reads like a conversation and matches `"Plan approved"`, while keeping a filled card preserves form structure.
   - *Options:* (A) Collapse card to `"Answered N questions"` and post plain-language user bubble; (B) Leave the card expanded and read-only.
   - **Recommended:** **Option A** (matches the Kagi borrow and keeps long threads compact).

4. **Automatic whole-file compaction budget: how much of the active window may attached files keep?**
   - *Why it matters:* Too high leaves too little room for the conversation; too low pushes everyday PDFs back into read-by-page mode.
   - *Options:* (A) 20% of window; (B) **25% of window**, newest files first; (C) 33% of window.
   - **Recommended:** **Option B** (25%, newest first), with honest marker wording showing which files stayed whole.

5. **Blocking a site (`Don't use this site`): host + subdomains across search and automatic `web_fetch`, or search results only?**
   - *Why it matters:* A blocked domain can still be fetched if cited indirectly unless `web_fetch` respects the same list.
   - *Options:* (A) Host + subdomains across search results and automatic `web_fetch`, allowing URLs the person pastes directly; (B) Search results only.
   - **Recommended:** **Option A**.
