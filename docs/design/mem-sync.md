---
type: Design
title: More than chats in your Mem
description: What Caboose holds and what of it reaches Nowledge Mem today, what Mem can take, and a design for folders kept in step with Mem both ways, off by default, one default space with a move to another, one line that says what leaves the phone, suggestions from Mem that wait for the person's tick, removing as its own action, an explicit choice for a shared Mem, documents, the phone's memories and papers, duplicates, what never goes, the owner's decisions, the order to build and open questions.
status: draft
tags: [design, memory, mem, folders, health, privacy, sync]
---

# More than chats in your Mem

A discovery, not a build spec. Today Caboose sends chats to [Nowledge Mem](../architecture/memory-source.md) and saves a decision when asked. What the person knows best about their own life sits elsewhere in the app: in [folders](dossiers.md), in [documents](documents.md) and in the phone's own memory list. The owner, on 18 December 2026, asked whether more of it should reach Mem, for example a diagnosis or the medicines in a [health folder](health-folder.md), turned on for chosen folders, each going to a Mem space the person picks. Every person, folder, medicine and value here is invented. Mem's docs were read on 18 December 2026; the sources are at the end.

## Recommendation

**A folder can be kept in your Mem, one folder at a time, off for every folder until the person turns it on. What goes is the folder's facts, one memory each, and its two-line summary: not the letters and mails themselves. Every folder goes to the same default space, and **Move to another space** moves a folder and all it sent. One line says what leaves the phone and where it goes. It works both ways: what the person decides in Caboose goes to Mem, and what Mem finds that bears on a folder comes back as a suggestion with its source, which changes the folder only after the person's tick. The person's word wins. Off stops syncing and nothing more; **Remove from your Mem** is its own action.**

| Rank | Idea | Verdict |
|---|---|---|
| 1 | Folder facts as memories, per folder, in the default space, with a move | Build first. The owner's case, and the facts are already checked one by one against their sentence |
| 2 | Suggestions from your Mem on the folder page, with a tick | Build right after 1, in the same release. Mem links and finds; the person decides. See [Both ways](#both-ways) |
| 3 | Chats of a folder follow the folder | Build with 1. Today a chat opened with **Ask about this** on a folder goes to Mem like any other chat when chat sync is on, so a health chat can reach Mem while its folder never does |
| 4 | A document kept in Mem as a Library source | Next. One action on a document, whole text, updated with each version |
| 5 | The phone's own memories kept in Mem | Next. One switch, on or off; while on, every new, changed or deleted memory follows. Today they are left behind when Mem is turned on |
| 6 | A paper (letter, PDF) kept in Mem's Library | Later, a switch per paper that stays in step. Never with the folder switch |
| Not planned | A change from Mem made without the person's tick, Timetable runs, files and pictures, contacts, a model of Caboose's choosing what is sensitive or what to send | See [What never goes](#what-never-goes) |

## What Caboose holds, and what reaches Mem today

Checked in the code on 18 December 2026.

| Holds | Where | Reaches Mem today |
|---|---|---|
| Chats | Room `caboose.db`; iPhone store | Yes, by thread sync after a chat is quiet, when the person turns it on. Per chat **Do not sync this chat**. Temporary chats and Timetable runs never |
| Decisions | A message's **Save as decision** | Yes, one memory, `unit_type` decision, by a tap |
| Memories the model saves | `nowledge_mem__save` while Mem is on (asks first by default); local `memories` table while off | Only while Mem is on. The local list is not used and not sent while Mem is on |
| Pinned and learned memories on the phone | `memories` table, `source` learned or you | No. They stay behind when Mem is turned on |
| Folders: entries (dates, steps, numbers, people, money, legs of a trip), summary | `folders`, `folder_entries` | No. [Dossiers](dossiers.md#in-a-chat): "Folder facts are not copied into memory, so there are not two truths" |
| Papers and mails of a folder | `folder_mails`, `files/` | No |
| Documents an assistant wrote | `documents`, `document_versions` | No, see [Documents](documents.md#storage) |
| Timetable, reminders, Your turn | `automations`, schedule runs, reminders | No |
| Files and pictures of chats | `files/media/` | Only as part of a chat's text, never the file |
| Skills | `skill*` tables | Read from Mem, never written there |

## What Mem offers

| Part | What it is | Use for Caboose |
|---|---|---|
| Memory | One durable item that "should stand on its own", with a title, one `unit_type` of `fact`, `preference`, `decision`, `plan`, `procedure`, `learning`, `context` or `event`, importance 0.1 to 1.0 (default 0.5), and labels [1] | One per folder fact |
| Update | `PATCH /memories/{id}` for title, content, importance and labels [2] | A fact the person corrected |
| Supersede | `POST /memories/{id}/supersede` marks a memory as replaced by a newer one [2] | A fact a later letter changed, so Mem keeps the history |
| Delete | `DELETE /memories/{id}`, already used for undo | A fact taken out, a folder deleted |
| Provenance | `source_thread_id` and `source_message_id`, only ids the caller owns; Mem infers none [2] | Not used for folders: a fact's source is a mail or paper, not a thread |
| Thread | The whole conversation; import is idempotent by message `external_id` | Built, for chats |
| Library source | A whole document, kept and indexed for search. Memories are made from it only when the person asks Mem to study or extract it [3] | Documents and, later, papers |
| Space | Memories, threads, Library and Working Memory follow the active space. Recall in a space can stay in it, add shared spaces, or search all. The entity graph is global [4] | A health folder in a space of its own stays out of other spaces' recall |
| Labels | Lowercase and hyphenated; Mem adds 2 to 4 of its own [1] | `caboose` and the folder's name |
| Move | `POST /memories/bulk/move`, with `POST /memories/bulk/move/preview` first, moves "a bounded selection of memories into another space". Threads have the same pair [5] | **Move to another space** |
| A source in another space | No move call is documented for a Library source [5] | Copy, then delete, with a receipt |
| Knowledge evolution | With Background Intelligence on, Mem links memories as `replaces`, `enriches`, `confirms` or `challenges` [1]. `GET /agent/evolves` lists these links for one `memory_id`, with `content_relation` and `unreviewed_only` filters [6] | What comes back to a folder |
| Entities | One graph for all spaces; `GET /entities/{id}/relationships` gives the memories that name an entity [5] | New memories about a person or a practice in the folder |
| Deprecate | `POST /memories/{id}/deprecate` [5] | Not used: Caboose supersedes or deletes |

Mem's create call documents no external id and no idempotency key for a memory [2]. Caboose keeps its own map from entry to memory, see [Lost answers](#lost-answers-and-duplicates). Mem's MCP tools use the same calls [5]; Caboose uses them directly, as for chats.

## Who owns the data

Caboose has no server of its own. Every request goes from the phone to the Mem address the person typed, as for chats today, with redirects not followed. So the owner's rule holds: "we don't process the data over our servers". What Mem does next, such as its own model reading memories for its graph, is set in Mem by the person. The line in the app says so, see [The line](#the-line-that-says-what-leaves).

## Design

### Where it lives

On the folder's page, in its menu, one row: **Keep in your Mem**. It is there only while Mem is on and answers its check (Invariant 2: only offer what is there). The Mem page in [Connections](connections.md) gets one line under chat sync: "Folders kept in your Mem: Your health, Car repair", each a link to its folder.

| State | Row reads |
|---|---|
| Off (every folder at first) | **Keep in your Mem** |
| On | "In your Mem, space Personal. Last in step 10:42" |
| On, with suggestions | "In your Mem, space Personal. 2 suggestions from your Mem" |
| Off, with memories still in Mem | "Not kept in step. 14 memories are still in your Mem" |
| Waiting for Mem | "In your Mem, space Personal. Mem did not answer, it tries again later" |
| Space gone from Mem | "Space Personal is gone from your Mem. **Choose a space**". Nothing is sent meanwhile |

The menu holds **Keep in your Mem** or **Stop keeping in your Mem**, and, once anything is in Mem, **Move to another space** and **Remove from your Mem**.

### Turning it on

A tap opens one sheet. Turning it on is the consent ([ADR 0003](../adr/0003-approvals-are-the-users-to-set.md)); after that, changes go without asking, as chat sync does. Auto mode never turns it on, and no tool can.

```
Keep "Your health" in your Mem

Sends to your Mem at mem.example.com, space Personal:
14 facts (3 medicines, 2 diagnoses, 5 dates,
4 people) and the folder's summary.
Not the letters, photos or mails.
Changes go too, and what your Mem finds about
them comes back as suggestions for you to tick.

          [Not now]      [Send to my Mem]
```

| Part | Rule |
|---|---|
| Space | One rule for every folder: the default space for folders, which is the space chats use until the person sets another on the Mem page. The sheet names it and has no picker. Another space for one folder is **Move to another space**, see [Moving](#moving-a-folder-to-another-space) |
| A shared Mem | The sheet asks first, see [A Mem other people can see](#a-mem-other-people-can-see) |
| Counts | Counted from the folder's own entries by kind, not by a model. They change on the sheet if the folder changes while it is open |
| Locked folder | The sheet opens only after the folder is unlocked |

### The line that says what leaves

One sentence pattern, on the sheet and under the row on the page: what (counted), where (the Mem address and space), what not (letters, photos, mails), and that changes go both ways. For a health folder it adds: "Health facts." No folder gets a warning colour.

### A Mem other people can see

A warning line is not enough (owner, 18 December 2026); it is an explicit choice.

| Mem says | Sheet |
|---|---|
| Spaces only for the person (a single-person Mem) | As above, no question |
| A team workspace: the spaces call lists a personal space such as "Only me" beside shared ones [4] | Before the line, one question: **Who may see this folder in your Mem?** with **Only me** and **Everyone in "Family"** (the shared space by its name). Nothing is preselected and **Send to my Mem** waits for a choice. The choice sets the folder's space |
| Nothing either way (an older Mem) | Taken as a single-person Mem. The Mem page says once: "If other people use this Mem, tell Caboose" with **They do**, which turns the question on for every folder |

The choice is kept per folder and shown on its row: "In your Mem, only you". A move to a shared space asks the same question again.

### Moving a folder to another space

The default space is the same for every folder. **Move to another space** takes one folder, and everything it already sent, to another space.

```
Move "Your health" to another space

  ( ) Personal        where it is now
  (o) Health
  ( ) Work
  ( ) New space: Your health

Moves 14 memories, 3 chats and 1 document.
1 document is copied, then removed from Personal.

          [Cancel]      [Move]
```

| Step | Call |
|---|---|
| 1. Count | `POST /memories/bulk/move/preview` and `POST /threads/bulk/move/preview` with the folder's ids, for the counts on the sheet [5] |
| 2. Memories | `POST /memories/bulk/move`, in parts when Mem's bound is lower than the folder's count |
| 3. Chats of the folder | `POST /threads/bulk/move` |
| 4. Documents and papers | No move call: ingested again in the new space, then the old source deleted only after the new one answered |
| 5. Receipt | "Moved to Health: 14 memories, 3 chats. 1 document copied and the old one removed." With **Undo**, which moves back by the same calls |
| A Mem without the move calls | Every memory is sent again in the new space, then the old one deleted once the new answered. The receipt says "copied, then removed", and that links Mem made between them may not follow |
| Half done (Mem stopped answering) | The folder shows "Moving to Health, 9 of 14", goes on at the next pass, and never sends new facts to two spaces at once |

The new space becomes the folder's space; its chats and later facts go there. A suggestion is read from the folder's space only, see [Both ways](#both-ways).

### What goes, and how

The folder's entries are the source. Only an entry the page itself rests on goes: not taken out, and without doubt or confirmed by the person (`FolderEntry.sure`). A doubtful one waits until the person looks at it.

| Folder holds | Goes as | `unit_type` | Example memory (invented) |
|---|---|---|---|
| Summary (the folder card's two sentences, next step, last change) | One memory, updated in place | `context` | "Your health: repeat order of Ramipril due 6 Jan; MRI report of 2 Dec explained in a chat." |
| Medicine | One each | `fact` | "Takes Ramipril 5 mg, one in the morning. From the letter of 3 Nov 2026, Praxis Lindenhof." |
| Diagnosis, as the letter states it | One each, certainty in words | `fact` | "Diagnosis, confirmed (G): arterial hypertension, I10.90. Letter of 3 Nov 2026, Praxis Lindenhof." |
| Appointment, event, deadline | One each | `event` | "Cardiology check-up on 14 Jan 2027 at 09:30, Praxis Lindenhof." |
| Step for the person | One each | `plan` | "Order the repeat of Ramipril by 6 Jan 2027." |
| Person | Name and role only | `fact` | "Dr. Mira Vollmer is the GP at Praxis Lindenhof." |
| Money | One each | `fact` | "Insurer refund of 84.20 EUR for the invoice of 2 Dec, expected by 20 Jan." |
| A case or order number | One each | `fact` | "Claim number at the insurer: SV-2026-44817." |
| A trip leg | One each | `event` | "Train Munich to Vienna, 11 Jan 2027, 08:12, seat 41." |

| Rule | Why |
|---|---|
| Each memory stands alone: the kind, the value, the source and its date, the folder's name | Mem asks for it [1], and another agent reading Mem has no folder page |
| A title: the kind and the value, "Medicine: Ramipril 5 mg" | Mem shows titles in lists |
| Labels: `caboose` and the folder's name, lowercase and hyphenated | The person can filter them in Mem. Mem adds its own |
| Importance: not set, so Mem's default | Caboose does not guess what matters most |
| The words as the folder shows them, in the person's language, with the original word where the folder keeps one ("Bandscheibenprotrusion") | The same truth on both sides |
| An explanation by the assistant never goes as a fact | It is not a fact; it stays in its chat, and the chat goes by chat sync |

### Chats of a folder follow the folder

| Chat | Goes to Mem |
|---|---|
| Opened with **Ask about this** (or **Explain this report**, once built) on a folder kept in Mem | Yes, when chat sync is on, to the folder's space |
| The same on a folder not kept in Mem | No, as if **Do not sync this chat** were set. The chat's sync row says "Not synced, like its folder" |
| A chat elsewhere that brought in a folder's card | As set for chats. The card is in the tail of a message, so it is in the thread's text |
| A chat already in Mem when its folder is turned off | Stays there; nothing new goes |

The third row is a known gap: a card in any chat travels with that chat. Leaving it out would change a message's words in Mem; see [Open questions](#open-questions).

### Changes

What changes in Caboose goes to Mem. What changes in Mem comes back as a suggestion, see [Both ways](#both-ways).

| In the folder | In Mem |
|---|---|
| A new sure entry | A new memory |
| A later mail or paper says something else (`replacedBy`) | A new memory, and the old one superseded by it, so Mem keeps "was 4 Feb, now 11 Feb" |
| The person corrects an entry (`fix` mine) | The memory is changed in place: the old one was wrong, not older |
| The person takes it out (`fix` gone) | The memory is deleted |
| A doubtful entry the person confirms | A new memory |
| The summary changes | The summary memory is changed in place |
| The folder is renamed | Each memory's folder name and label are changed |
| The folder is closed | Nothing. A closed folder's facts are still true |
| The folder is deleted | Syncing stops. The delete question has a second button, **Delete and remove from your Mem**, for the person who wants both; plain **Delete** leaves Mem alone, as off does |
| Keeping in Mem turned off | Syncing stops, both ways. Nothing in Mem is touched (owner, 18 December 2026) |
| **Remove from your Mem** | Its own action in the menu, never part of the switch. A sheet names the count: "Removes 14 memories of Your health from your Mem. Its 3 chats stay, as set for chats." **Remove**, then a receipt. It also turns keeping off |
| Moved to another space | See [Moving](#moving-a-folder-to-another-space) |
| Another Mem address | Every folder is turned off. A new Mem gets nothing without a new yes |
| The folder's space deleted in Mem | The folder pauses and its row asks for a space. It never falls back to the default space, unlike chats, because a folder must not land where the person did not choose |
| Mem cannot be reached | The change waits in order and is sent later, deletions too. Mem unreachable never blocks the page |

Changes go after the folder is quiet for a few minutes, in one pass with chat sync, so a letter read in five steps is one visit to Mem.

### Both ways

Mem is not a passive copy: it links, finds and evolves (owner, 18 December 2026). What it finds about a folder comes back. Two rules from the folder engine hold: every entry rests on a source the person can open, and the person's word wins.

#### What counts as found

Read in the same pass as sending, and when the folder page opens, from the folder's space only (or as far as that space's own recall setting in Mem reaches [4]).

| Mem has | Found by | Becomes |
|---|---|---|
| A link from another memory to one of the folder's: `replaces` or `challenges` | `GET /agent/evolves?memory_id=` for each memory Caboose sent [6] | A suggested change to that entry |
| A link `enriches` | The same | A suggested addition beside that entry |
| A link `confirms` | The same | No change. The entry shows "Your Mem agrees (2)", with the memories behind it |
| One of Caboose's memories edited in Mem (its text no longer matches the hash Caboose kept) | Read back by id | A suggested change, "Edited in your Mem" |
| One of Caboose's memories deleted in Mem | Read back by id | A suggestion to take the entry out |
| A new memory naming a person, practice or number of the folder | `GET /entities/{id}/relationships` for the folder's people and places, newer than the last pass [5] | A suggested addition, under the entity it names |

Caboose does not decide that two memories mean the same; Mem's links do, and the person decides whether the folder follows.

#### Why every change waits for a tick

A rule that never needs a model would be: take a change when its source is as good as the folder's. The folder's entries rest on a sentence in a mail or a paper that Caboose read and checked. A memory from Mem rests on Mem's own model, or on another agent, or on a chat elsewhere; Caboose cannot check it against a sentence, and Mem's link types are its model's reading. No property of the call tells a sure one from a guess, so no rule without a model can sort them. So a change waits for the person. Only `confirms` lands by itself, because it changes no fact.

#### Suggested by your Mem

A part of the folder page, above the entries, shown only when there is something:

```
Suggested by your Mem                        2

Check-up  14 Jan 09:30  ->  21 Jan 09:30
  From "Praxis Lindenhof moved the check-up",
  saved by another app on 17 Dec.  [Open]
                        [Dismiss]   [Use this]

New: Dr. Mira Vollmer, practice now at
  Hauptstrasse 5, Linden.
  From a chat on your laptop, 16 Dec. [Open]
                        [Dismiss]   [Use this]
```

| Rule | How |
|---|---|
| Where it came from | Always shown: what made the memory (a chat, another app, a document, you in Mem) and its date, with **Open**, which shows the memory in a sheet as Mem's other memories are shown |
| **Use this** | The entry changes, with the Mem memory as its source, marked "from your Mem". The old value stays in the entry's history, as for a later mail |
| **Dismiss** | Kept as dismissed by the memory's id and text. The same text is never offered again; a changed one is |
| Against the person's own word | An entry the person wrote or corrected shows the suggestion with "You set this on 3 Dec". It is never more prominent than others and never changes alone |
| Health | A diagnosis or a medicine link from Mem becomes "Marked by you, from your Mem" after the tick, in keeping with [Diagnoses, as the letters state them](health-folder.md#diagnoses-as-the-letters-state-them) |
| Your turn | Only a suggestion that moves a date or a step that is already in Your turn shows there, once, as "Your Mem has another date for the check-up". Others stay on the page |
| Notifications | None |
| Several at once | **Use all** only when every one is an addition; a change is ticked one by one |

#### What goes back to Mem

When the person decides or edits in Caboose, Mem is told, and Mem keeps its own history.

| In Caboose | To Mem |
|---|---|
| **Use this** on a change | Caboose's old memory is superseded by the one Mem suggested. No new memory is written: Mem's own is now the fact |
| **Use this** on an addition | Nothing new; Caboose maps the entry to that memory and keeps it in step from then on |
| **Dismiss** on `replaces` or `challenges` | Caboose's memory gets the line "Confirmed by you on 18 Dec 2026". If Mem offers a call to mark a link reviewed, it is used; none is documented yet |
| **Dismiss** on an edit made in Mem | Caboose's text is written back over the edit, because the person chose it |
| **Dismiss** on a deletion made in Mem | The memory is sent again |
| A correction on the page or in a chat | As in [Changes](#changes): changed in place |
| A later mail or paper | A new memory that supersedes the old; Mem's links follow from there |

### Lost answers and duplicates

| Case | Rule |
|---|---|
| A create whose answer was lost | Each memory ends with a fixed line "Caboose folder entry 4812". Before it is sent again, a keyword search in the space for that line finds the first one |
| The same fact from a chat Mem distilled | Not merged by Caboose. Mem's own knowledge links mark one as confirming the other, when the person has that on in Mem [1]. Caboose does not judge two wordings to be one |
| The same fact in two folders | Two memories, each with its folder. As on the phone |
| A Mem match in a chat that is in step with a folder on this phone | Dropped from the tail of the message; the folder's own card stands there instead. Known by the line above, or by Caboose's map |
| Working Memory names a folder fact | Kept: it is Mem's briefing, taken once per chat, and the prefix stays byte-stable ([Invariant 1](../architecture/context-engine.md)) |

An external id on a memory, as Mem has for thread messages, would make the search before a retry unnecessary. That is a request to Nowledge, not something Caboose can do.

### What never goes

| Never | Why |
|---|---|
| A letter's, mail's or photo's words with the folder switch | The person turned on facts. A paper is its own tap, later |
| Codes and passwords, bank account and card numbers (found by their check digits), E-Rezept codes | Codes and passwords are taken out of folder results today. The same filter, with the two numbers added, runs before a memory is sent |
| An entry with doubt the person has not confirmed | Not a fact yet |
| A temporary chat, a Timetable run | Not the person's records |
| Contacts, calendar, Health Connect or Apple Health values | Not the folder's own; read for the person, not kept for others |
| What a model thinks is sensitive | No model decides what to send or hold back. Every folder is off; the person decides per folder |

And nothing comes back without the person: no change from Mem lands in a folder without a tick, except `confirms`, which changes no fact.

### Documents to the Library (rank 3)

A document's menu gets **Keep in your Mem**, shown while Mem is on. The text goes whole as a Markdown source to the space of the chat it was written in. Each new version replaces the source. Deleting the document, or its chat, stops it; its delete question has **Delete and remove from your Mem** for both, as for a folder. Mem makes memories from it only if the person asks Mem to study or extract it [3]. The same line pattern: "Sends the text of this document to your Mem at mem.example.com, space Work. Not its pictures."

### The phone's memories (rank 4)

The Mem page gets one switch, **Keep your memories in your Mem**, off until the person turns it on, with the same kind of line: "Sends the 12 memories on this phone to your Mem at mem.example.com, space Personal, and keeps them in step." It is a sync, not a copy: while it is on, a memory added, changed or deleted on the phone is added, changed or deleted in Mem, the same rules as folder facts. Turning it off stops syncing and touches nothing in Mem; **Remove from your Mem** is its own action, as for a folder. Suggestions from Mem come back to a memory the same way as to a folder. Each goes as a memory with no type, so Mem gives it one [1]; Caboose does not guess. The phone's list stays, so turning Mem off later finds it as it was.

### Papers (rank 5)

Later, a paper's menu gets **Keep in your Mem**, a switch per paper: the file goes to Mem's Library in the folder's space and stays in step while it is on; a newer scan replaces it. Deleting the paper or the folder stops it, and removes the source only by the same second button. Not with the folder switch, because a whole letter carries far more than the facts the person saw on the page.

### What is hidden when something is missing

| Missing | What shows |
|---|---|
| Mem not set up or off | No row on any folder, no line on documents. The Connections row offers **Use Nowledge Mem** as today |
| Mem set up, not checked yet | The row shows; the sheet's button waits for the check |
| Mem has one space, or no spaces call | No **Move to another space**; the default space |
| Mem refuses to make a space | The move sheet says "Your Mem did not make the space. Choose one it has." |
| Mem without knowledge evolution, or with Background Intelligence off | No suggestions from links. Edits, deletions and entities still come back |
| A temporary chat | Nothing of this |

### Storage

The state is one more value in the preferences file `mem_sync`: folder ids, their space and who may see it, entry ids, memory ids and hashes, dismissed suggestions as memory ids and hashes, and no text. A suggestion's words are read again from Mem when the page opens and kept only in memory. It is not in Android backup or the app's own backup, like the chat cursors. A restored phone starts with every folder off.

### Screen reader, largest text, light and dark

| Case | Rule |
|---|---|
| Row | Read as one: "Keep in your Mem. Off. Button", or "In your Mem, space Personal, 2 suggestions. Button" |
| A suggestion | Read as one: what changes, from what to what, where it came from; **Use this**, **Dismiss** and **Open** as its actions |
| Sheet | The line is read in full before the buttons. Counts are words, not icons |
| Largest text | The two buttons stack, each 48 dp or 44 pt. The line wraps, never cut |
| Light and dark | Theme colours only; no colour carries meaning |

## Decisions this would change

| Today | With this design |
|---|---|
| [Dossiers](dossiers.md#in-a-chat): folder facts are not copied into memory, so there are not two truths | Not into the phone's memory, still. In Mem only by the person's yes per folder, kept in step both ways; still one truth, because a change from Mem lands only by the person's tick |
| [Health folder](health-folder.md#what-stays-on-the-phone): "Folder facts are not copied into memory" | The same row gains: "To your Mem only when the person keeps the folder there" |
| [Documents](documents.md#storage): Nowledge Mem, not sent | By a tap per document |

## Order to build

| Slice | What | Both apps |
|---|---|---|
| 1 | Chats of a folder follow the folder; folder facts and summary to Mem with the switch, the default space and the line; the shared Mem question; changes, Remove from your Mem, retry search | Yes, together, with a stand-in Mem for tests that holds invented memories |
| 1b | Suggested by your Mem: links, edits, deletions and entities back, with the tick; Move to another space | Yes, in the same release as 1 |
| 2 | Documents to the Library | Yes |
| 3 | The phone's memories kept in step, on or off | Yes |
| 4 | A paper kept in the Library, a switch per paper | After the health folder's phase 1 |

## Decisions

The owner decided these on 18 December 2026, on the first draft of this page.

| Decision | What it means |
|---|---|
| One default space for every folder, then a move | No per-folder preselection and no picker on the first sheet. **Move to another space** moves a folder and all it sent, by Mem's move calls, or by copy then delete with a receipt where Mem has none |
| Off means stop syncing, nothing more | Turning keeping off touches nothing in Mem. **Remove from your Mem** is a separate, explicit action |
| Both ways | Mem's links, edits and finds come back to the folder as suggestions with their source, waiting for the person's tick, and may supersede an entry. What the person decides or edits in Caboose goes to Mem, which keeps its own history. The person's word wins |
| A Mem other people can see needs an explicit choice | Not a warning line: the sheet asks who may see the folder and waits for an answer |
| The phone's memories and papers are switches kept in step | Not one-time copies (decided before, in this page's second version) |

## Open questions

1. **Every folder off until the person turns it on, health or not?** Recommended: yes. It needs no judgement of what is sensitive, and one rule is easy to say.
2. **Deleting a folder: what of its memories in Mem?** Recommended: plain **Delete** leaves Mem alone, as off does; a second button, **Delete and remove from your Mem**, does both. This follows the decision that removing is always explicit.
3. **Do chats of a folder not kept in Mem stay off Mem, also when chat sync is on?** Recommended: yes. It closes the way a health chat reaches Mem today.
4. **A folder's card inside an ordinary chat travels with that chat. Leave it?** Recommended: leave it for now, and say so in the chat sync line. Cutting it would change the chat's words in Mem.
5. **Suspected and ruled-out diagnoses: send them?** Recommended: yes, as the letter states them, with the certainty in words. That is what the folder shows.
6. **Should `confirms` land without a tick?** Recommended: yes, as a count beside the entry, because it changes no fact.
7. **Which suggestions reach Your turn?** Recommended: only one that moves a date or step already there. Everything else stays on the folder page, with no notification.
8. **Read suggestions from other spaces?** Recommended: no further than the folder's space's own recall setting in Mem reaches. The entity graph is global, so without this a Work memory could turn up in a health folder.
9. **Ask Nowledge for a call that marks a link reviewed, and an external id on memories?** Recommended: yes, the owner asks. Until then a dismissal writes a line on Caboose's memory, and a retry searches first.
10. **A Mem that does not say whether it is shared: ask once anyway?** Recommended: no. Take it as personal and offer **They do** on the Mem page once.
11. **Documents and the phone's memories next, papers later, one switch each?** Recommended: yes, in that order.

## Sources

| # | Source | Read |
|---|---|---|
| 1 | [Nowledge Mem, Memories](https://mem.nowledge.co/docs/memories) | 18 December 2026 |
| 2 | [Nowledge Mem API: create, update and supersede a memory](https://mem.nowledge.co/docs/api/memories/post) | 18 December 2026 |
| 3 | [Nowledge Mem, Library](https://mem.nowledge.co/docs/library) | 18 December 2026 |
| 4 | [Nowledge Mem, Spaces](https://mem.nowledge.co/docs/spaces) | 18 December 2026 |
| 5 | [Nowledge Mem API reference: bulk move of memories and threads, sources, entities, deprecate](https://mem.nowledge.co/docs/api) | 18 December 2026 |
| 6 | [Nowledge Mem API: memory evolution chains](https://mem.nowledge.co/docs/api/agent/evolves/get) | 18 December 2026 |
