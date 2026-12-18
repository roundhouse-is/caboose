---
type: Design
title: More than chats in your Mem
description: What Caboose holds and what of it reaches Nowledge Mem today, what Mem can take, and a design for folder facts kept in a Mem space the person picks per folder, off by default, with one line that says what leaves the phone; documents as Library sources, a one-time move of the phone's memories, how changes, deletions, edits made in Mem and duplicates are handled, what is never sent, the order to build and open questions.
status: draft
tags: [design, memory, mem, folders, health, privacy, sync]
---

# More than chats in your Mem

A discovery, not a build spec. Today Caboose sends chats to [Nowledge Mem](../architecture/memory-source.md) and saves a decision when asked. What the person knows best about their own life sits elsewhere in the app: in [folders](dossiers.md), in [documents](documents.md) and in the phone's own memory list. The owner, on 18 December 2026, asked whether more of it should reach Mem, for example a diagnosis or the medicines in a [health folder](health-folder.md), turned on for chosen folders, each going to a Mem space the person picks. Every person, folder, medicine and value here is invented. Mem's docs were read on 18 December 2026; the sources are at the end.

## Recommendation

**A folder can be kept in your Mem, one folder at a time, off for every folder until the person turns it on. What goes is the folder's facts, one memory each, and its two-line summary: not the letters and mails themselves. The person picks the space; the app preselects it. One line says what leaves the phone and where it goes. Caboose stays the one truth: the copy in Mem follows every change and deletion in the folder, and nothing is read back from Mem into a folder.**

| Rank | Idea | Verdict |
|---|---|---|
| 1 | Folder facts as memories, per folder, with a space | Build first. The owner's case, and the facts are already checked one by one against their sentence |
| 2 | Chats of a folder follow the folder | Build with 1. Today a chat opened with **Ask about this** on a folder goes to Mem like any other chat when chat sync is on, so a health chat can reach Mem while its folder never does |
| 3 | A document kept in Mem as a Library source | Next. One action on a document, whole text, updated with each version |
| 4 | The phone's own memories kept in Mem | Next. One switch, on or off; while on, every new, changed or deleted memory follows. Today they are left behind when Mem is turned on |
| 5 | A paper (letter, PDF) kept in Mem's Library | Later, a switch per paper that stays in step. Never with the folder switch |
| Not planned | Folder facts read back from Mem, Timetable runs, files and pictures, contacts, a model choosing what is sensitive or what to send | See [What never goes](#what-never-goes) |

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

Mem's create call documents no external id and no idempotency key for a memory [2]. Caboose keeps its own map from entry to memory, see [Lost answers](#lost-answers-and-duplicates).

## Who owns the data

Caboose has no server of its own. Every request goes from the phone to the Mem address the person typed, as for chats today, with redirects not followed. So the owner's rule holds: "we don't process the data over our servers". What Mem does next, such as its own model reading memories for its graph, is set in Mem by the person. The line in the app says so, see [The line](#the-line-that-says-what-leaves).

## Design

### Where it lives

On the folder's page, in its menu, one row: **Keep in your Mem**. It is there only while Mem is on and answers its check (Invariant 2: only offer what is there). The Mem page in [Connections](connections.md) gets one line under chat sync: "Folders kept in your Mem: Your health, Car repair", each a link to its folder.

| State | Row reads |
|---|---|
| Off (every folder at first) | **Keep in your Mem** |
| On | "In your Mem, space Health. Last sent 10:42" |
| Waiting for Mem | "In your Mem, space Health. Mem did not answer, it tries again later" |
| Space gone from Mem | "Space Health is gone from your Mem. **Choose a space**". Nothing is sent meanwhile |

### Turning it on

A tap opens one sheet. Turning it on is the consent ([ADR 0003](../adr/0003-approvals-are-the-users-to-set.md)); after that, changes go without asking, as chat sync does. Auto mode never turns it on, and no tool can.

```
Keep "Your health" in your Mem

Space            Health (new)            >

Sends to your Mem at mem.example.com, space Health:
14 facts (3 medicines, 2 diagnoses, 5 dates,
4 people) and the folder's summary.
Not the letters, photos or mails.
Changes go too. Deleting the folder removes them there.

          [Not now]      [Send to my Mem]
```

| Part | Rule |
|---|---|
| Space | The list Mem gives (`GET /spaces`) plus **New space: Your health**. Shown only when Mem has spaces, as for chats. With no list, the default space and no row |
| Preselected | The space chats use. For a folder started as a health folder: **New space** with the folder's name, so recall in other spaces does not bring it up. Mem creates it when the person taps **Send to my Mem** |
| Counts | Counted from the folder's own entries by kind, not by a model. They change on the sheet if the folder changes while it is open |
| Locked folder | The sheet opens only after the folder is unlocked |

### The line that says what leaves

One sentence pattern, on the sheet and under the row on the page: what (counted), where (the Mem address and space), what not (letters, photos, mails), and what happens on change and delete. For a health folder it adds: "Health facts. Who can see them is set in your Mem." No other folder kind gets a second sentence, and no folder gets a warning colour.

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

Caboose's folder is the truth; the memory in Mem follows it.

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
| The folder is deleted | Every memory of it is deleted. The delete question says so: "Also removes its 14 memories from your Mem" |
| Keeping in Mem turned off | A choice: **Stop, keep what is there** or **Stop and remove it from Mem**. Neither is preselected |
| Another space chosen | The folder's memories are moved: deleted in the old space and sent to the new one, so no folder is spread over two |
| Another Mem address | Every folder is turned off. A new Mem gets nothing without a new yes |
| Mem cannot be reached | The change waits in order and is sent later, deletions too. Mem unreachable never blocks the page |

Changes go after the folder is quiet for a few minutes, in one pass with chat sync, so a letter read in five steps is one visit to Mem.

### Edits and deletions made in Mem

Caboose keeps a hash of what it sent for each memory.

| Done in Mem | Caboose |
|---|---|
| Edited (the text there differs from the hash) | Never writes over it. When the fact changes in the folder, a new memory goes and supersedes the edited one |
| Deleted | Not sent again. A later change of that fact sends a new memory |
| Moved to another space | Followed: Caboose deletes and changes by id, which works in any space |
| The whole space deleted | The folder pauses and its row asks for a space. It never falls back to the default space, unlike chats, because a health folder must not land where the person did not choose |

Nothing comes back into the folder. Mem is a copy for the person's other tools and for recall in chats; the folder is fixed only on its own page or in a chat.

### Lost answers and duplicates

| Case | Rule |
|---|---|
| A create whose answer was lost | Each memory ends with a fixed line "Caboose folder entry 4812". Before it is sent again, a keyword search in the space for that line finds the first one |
| The same fact from a chat Mem distilled | Not merged by Caboose. Mem's own knowledge links mark one as confirming the other, when the person has that on in Mem [1]. Caboose does not judge two wordings to be one |
| The same fact in two folders | Two memories, each with its folder. As on the phone |
| A Mem match in a chat that is a copy of a folder on this phone | Dropped from the tail of the message; the folder's own card, which is fresher, stands there instead. Known by the line above |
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

### Documents to the Library (rank 3)

A document's menu gets **Keep in your Mem**, shown while Mem is on. The text goes whole as a Markdown source to the space of the chat it was written in. Each new version replaces the source. Deleting the document, or its chat, deletes the source. Mem makes memories from it only if the person asks Mem to study or extract it [3]. The same line pattern: "Sends the text of this document to your Mem at mem.example.com, space Work. Not its pictures."

### The phone's memories (rank 4)

The Mem page gets one switch, **Keep your memories in your Mem**, off until the person turns it on, with the same kind of line: "Sends the 12 memories on this phone to your Mem at mem.example.com, space Personal, and keeps them in step." It is a sync, not a copy: while it is on, a memory added, changed or deleted on the phone is added, changed or deleted in Mem, the same rules as folder facts. Turning it off stops sending and asks whether to keep or remove what is in Mem, like a folder. Each goes as a memory with no type, so Mem gives it one [1]; Caboose does not guess. The phone's list stays, so turning Mem off later finds it as it was.

### Papers (rank 5)

Later, a paper's menu gets **Keep in your Mem**, a switch per paper: the file goes to Mem's Library in the folder's space and stays in step while it is on; a newer scan replaces it. Deleting the paper or the folder deletes the source. Not with the folder switch, because a whole letter carries far more than the facts the person saw on the page.

### What is hidden when something is missing

| Missing | What shows |
|---|---|
| Mem not set up or off | No row on any folder, no line on documents. The Connections row offers **Use Nowledge Mem** as today |
| Mem set up, not checked yet | The row shows; the sheet's button waits for the check |
| Mem has one space, or no spaces call | No space row; the default space |
| Mem refuses to make a space | The sheet says "Your Mem did not make the space. Choose one it has." |
| A temporary chat | Nothing of this |

### Storage

The state is one more value in the preferences file `mem_sync`: folder ids, their space, entry ids, memory ids and hashes, and no text. It is not in Android backup or the app's own backup, like the chat cursors. A restored phone starts with every folder off.

### Screen reader, largest text, light and dark

| Case | Rule |
|---|---|
| Row | Read as one: "Keep in your Mem. Off. Button", or "In your Mem, space Health, last sent 10:42. Button" |
| Sheet | The line is read in full before the buttons. Counts are words, not icons |
| Largest text | The two buttons stack, each 48 dp or 44 pt. The line wraps, never cut |
| Light and dark | Theme colours only; no colour carries meaning |

## Decisions this would change

| Today | With this design |
|---|---|
| [Dossiers](dossiers.md#in-a-chat): folder facts are not copied into memory, so there are not two truths | Not into the phone's memory, still. A copy in Mem only by the person's yes per folder, owned and kept in step by Caboose, never read back |
| [Health folder](health-folder.md#what-stays-on-the-phone): "Folder facts are not copied into memory" | The same row gains: "To your Mem only when the person keeps the folder there" |
| [Documents](documents.md#storage): Nowledge Mem, not sent | By a tap per document |

## Order to build

| Slice | What | Both apps |
|---|---|---|
| 1 | Chats of a folder follow the folder; folder facts and summary to Mem with the switch, space and line; changes, deletion, edits in Mem, retry search | Yes, together, with a stand-in Mem for tests that holds invented memories |
| 2 | Documents to the Library | Yes |
| 3 | The phone's memories kept in step, on or off | Yes |
| 4 | A paper kept in the Library, a switch per paper | After the health folder's phase 1 |

## Open questions

1. **Every folder off until the person turns it on, health or not?** Recommended: yes. It needs no judgement of what is sensitive, and one rule is easy to say.
2. **Which space is preselected?** Recommended: the space chats use, and for a health folder a new space with the folder's name.
3. **Turning it off: keep or remove what is in Mem?** Recommended: ask with two buttons and preselect neither. Chats keep what is there; a folder is more often a matter that ended.
4. **Deleting a folder removes its memories in Mem?** Recommended: yes, and the delete question says so with the count.
5. **A memory edited in Mem: overwrite it on the next change?** Recommended: never. Send the new fact and supersede the edited one.
6. **A memory deleted in Mem: send it again?** Recommended: no, only a later change sends a new one.
7. **Do chats of a folder not kept in Mem stay off Mem, also when chat sync is on?** Recommended: yes. It closes the way a health chat reaches Mem today.
8. **A folder's card inside an ordinary chat travels with that chat. Leave it?** Recommended: leave it for now, and say so in the chat sync line. Cutting it would change the chat's words in Mem.
9. **Suspected and ruled-out diagnoses: send them?** Recommended: yes, as the letter states them, with the certainty in words. That is what the folder shows.
10. **Read anything back from Mem into a folder?** Recommended: no. Mem is a copy; the folder has one truth.
11. **Documents and the phone's memories next, papers later and one at a time?** Recommended: yes, in that order.
12. **A Mem in a team workspace: warn?** Recommended: say "Who can see them is set in your Mem" for every folder kept there, as the line does. Revisit if Mem's spaces call tells sharing.
13. **Ask Nowledge for an external id on memories?** Recommended: yes, the owner asks; until then the search before a retry.

## Sources

| # | Source | Read |
|---|---|---|
| 1 | [Nowledge Mem, Memories](https://mem.nowledge.co/docs/memories) | 18 December 2026 |
| 2 | [Nowledge Mem API: create, update and supersede a memory](https://mem.nowledge.co/docs/api/memories/post) | 18 December 2026 |
| 3 | [Nowledge Mem, Library](https://mem.nowledge.co/docs/library) | 18 December 2026 |
| 4 | [Nowledge Mem, Spaces](https://mem.nowledge.co/docs/spaces) | 18 December 2026 |
