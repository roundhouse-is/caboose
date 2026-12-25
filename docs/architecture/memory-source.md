---
type: Architecture
title: Nowledge Mem source
description: How the app reads and writes one shared Nowledge Mem and keeps its content out of the stable prompt prefix.
status: draft
tags: [memory, context, security]
---

# Nowledge Mem source

Code: `mem/MemClient.kt` (REST), `mem/MemHub.kt` (the one door, status and check timestamp), `mem/MemSpaces.kt` (which space), `agent/MemTools.kt` (tools), `mem/MemText.kt` (its text made readable), `ui/MemCard.kt` (card and whole text), `ui/MemUi.kt` and `ui/MemSpaceUi.kt` (reached from Tools, Connections on Android). Thread sync is in `mem/MemSync.kt` (rules and one pass), `mem/MemSyncState.kt` (stored state), `mem/MemSyncWork.kt` (WorkManager) and `ui/MemSyncUi.kt`. Settings are `memOn`, `memUrl`, `memKey`, `memCard`, `memSync`, `memSpace` and `memSpaceName` in `Prefs`.

## Calls

| Use | Request | Where it names a chosen space |
|---|---|---|
| Check | `GET /health`, then `GET /agent/working-memory` (health needs no key on some setups) | As for Working Memory |
| Spaces | `GET /spaces`, read as `spaces[].id` and `spaces[].name` | |
| Working Memory | `GET /agent/working-memory`, text taken from `content`, `briefing`, `markdown`, `text` or `summary` | `space_id` in the query |
| Search | `POST /memories/search` with `query` and `limit` | `space_id` in the body |
| Save | `POST /memories` with `title`, `content`, `unit_type` and `source` | `space_id` in the body. An answer without the id of the new memory is a fault, not a save |
| One memory, for a link in Working Memory | `GET /memories/{id}` | Not named. `space_id` is only a guard there |
| Undo | `DELETE /memories/{id}` | Not named, for the same reason |
| Skills | `GET /skills` and `GET /skills/{id}`, read only, made by `skills/SkillMem.kt`. See [Skills](skills.md). | Not named. The list takes a `space_id`, reading one skill takes none |
| Thread sync | `POST /threads/import` with `thread_id`, `title`, `source` and `messages` | `space_id` in the body |

The key is sent as `Authorization: Bearer` and `X-NMEM-API-Key`. Timeout is 8 s per call, 3 s for the reads a turn waits for, and 60 s for a thread.

## Spaces

`memSpace` holds the id of the space, blank for the default one. Blank means that no request names a space, as in every build before. Mem takes the visible name of a space where it takes an id, so a typed name works too.

| Question | Answer |
|---|---|
| When is the row shown | When `GET /spaces` lists two or more. The space with the id `default` is the row "Default". If the server has no such call (404, 405 or 501) or answers with no list, there is a field for a name instead. With no answer at all nothing is shown, except a space that was chosen before. |
| Card | Is read again from the new space. |
| A chat that exists | Keeps its frozen prompt. Matches, searches and saves from its next message on use the new space. |
| Thread sync | A chat stays in the space it first went to, also when it goes on. Only chats that are not in Mem yet go to the new space. So no thread is spread over two. |
| Undo | Works after a change, because a memory is deleted by its id alone. |
| Skills | Come from all spaces, as before. Mem does not list skills among what follows the active space. |
| Another address | Goes back to the default space. |
| Renamed in Mem | Still chosen, with its new name. |
| Deleted in Mem | The app goes back to the default space and says so once, in one line. It checks when the card is read, when settings open, at a check, before a sync, and when Mem refuses a call with a space. Only a list without the space counts: an error never moves anybody. The refused call runs again in the default space. |

The space is not in the app's own backup, because the address is not either.

## Where Mem content goes

| Content | Place | Reason |
|---|---|---|
| Working Memory bundle (1200 characters) | Frozen system prompt, once, at the first message | The prompt is stored per chat and never rebuilt, so the prefix stays byte-stable. It takes the place of what [About me](../design/about-me.md) knows. |
| Matches for this message | Tail of the newest user message | Volatile. |
| Card lines, whole text, decision sheet | Screen only | Never reach the prompt. |

Mem cites memories as links such as `[4bf92e1a](nowledgemem://memory/...)`. `MemText.clean` takes out every link whose label is only an id, with the brackets, commas and spaces around it, for the screen and for the model. This happens before the 1200 characters are counted. The model has no tool that opens a memory by its address, so for it a link with a name is the name alone. Chats that exist keep the prompt they were frozen with.

In the whole text a named memory opens in a sheet above it. Everywhere else in the app a link with an address the app does not open is shown as its label, and is not tappable. An address inside such a label is no link either.

`MemHub.active` is checked before every call. Off means no network use. Any failure returns null or empty.

A chat whose first read gets no answer is marked offline in the sync state. `ContextEngine.tail` then takes matches from About me for the rest of that chat and Mem is not asked again, and the header shows the chip. An answer with no content is not offline. The Mem tools stay in the tool block either way, so the prefix does not change.

## Tools

`nowledge_mem__search` (default Auto) and `nowledge_mem__save` (default Ask) join the tool list while the switch is on. The set does not depend on whether Mem answers, so the tool block does not change mid-chat. From a window of 128k on the two tools are in the base of every chat (a small service within the small-service cost cap), so they add the same bytes at every turn.

## Secrets

The key is sealed by `Vault` in the `caboose` preferences, redacted in `Settings.toString`, and has no backup field. Errors never carry the key or a response body.

## Thread sync

```mermaid
flowchart LR
    M[New message] --> Q[Unique work, delayed until a chat is quiet]
    Q --> D{Due chats}
    D -->|no cursor| F[Import the whole chat]
    D -->|cursor| S[Import the new messages with the expected count]
    S -->|refused| F
    F --> C[Store cursor]
    S --> C
```

| Rule | How |
|---|---|
| Off means nothing | `MemSync.on` needs both switches. Off cancels the queued work, and the switch is read again before each request. |
| Temporary chats | The pass reads only `AppDb.get`. A temporary chat is in another, in-memory database, so it cannot be listed. |
| Same space every time | A cursor notes the space before the first part of a chat goes out, so a lost answer or a run that stops half way cannot lead to a copy in another space. If the request never reached Mem, the note is taken back. A cursor from before spaces means the default space. A chat whose space was deleted is sent again in full to the space in use. |
| Same thread every time | `thread_id` is `caboose-` plus the chat id. Each message carries `metadata.external_id` from its row id and a hash of its text, which Mem compares on import. |
| Incremental | A cursor per chat holds the last message id and the count Mem reported. A suffix goes with `expected_message_count` and an `idempotency_key`, so a retry after a lost answer adds nothing. |
| Repair | If Mem refuses the suffix (the thread was changed or deleted there), the whole chat is imported without those two fields. |
| Long chats | At most 128 messages or 400000 characters per request. |
| Refusals | Import answers 200 for a refused thread too, so the result row must report success and a count before the cursor moves. |
| Failure | Mem unreachable or key refused: the work retries with linear backoff from 15 minutes. One refused chat waits an hour and does not hold back the others. |
| Redirects | Not followed, so a chat is sent to the set address only. |

The state is one JSON value in the preferences file `mem_sync`: the Mem address, chat ids, message ids, counts and times, and no text. Android backup excludes it. The app's own backup carries only the ids of chats set to not sync. A new Mem address clears the cursors. With no cursor a chat is imported in full, which adds only what is missing.

## On iPhone

The code is in `Mem/` of the iPhone app: `MemClient.swift` (REST), `Mem.swift` (the one door, status, tools), `MemText.swift`, `MemSync.swift` and `MemView.swift` (page, card, decision, skill). Calls, spaces, places in the prompt, tools and the rules of sync are those above. These parts differ:

| Part | On iPhone |
|---|---|
| Key | In the Keychain for this device only, stored together with its address. Another address never gets it, and it is in no backup. |
| Address without `http` or `https` | Only `https` is tried, because the key goes out with the check. If that gets no answer, the page says to write `http://` in front. |
| A wrong key or address | Nothing is saved. What worked before stays. |
| What the model gets from a search | Marked as text from outside, `<service_text trust="untrusted">`. |
| Skills | Names and descriptions are in memory only and are read when the app opens. A skill is loaded with the tool `skill`, and its name in `SkillTurn` comes after those of the phone. |
| When a chat is sent | While the app is open, and by a task in the background (`BGProcessingTask` `is.roundhouse.caboose.mem`) that iOS starts when it likes. Opening the app catches up. |
| The id of a message | Made from the time it was written and a hash of its words, because a row has no number. |
| Temporary chats and runs of the Timetable | A temporary chat is in another store that the pass never opens. A run is marked `Chat.scheduled` and left out. |
| State of sync | One value in the settings of the app: chat ids, counts and times, and no text. A backup has the ids of the chats that stay out and nothing else of it. |
| An offline chat | The line above the text box says so. |
| A memory named in Working Memory | Shown by its name, without a link. |

The tests run against `StandIn/StandMem.swift`, a small Mem with invented memories.

The request and answer shapes follow the [Nowledge Mem API reference](https://mem.nowledge.co/docs/api/threads/import/post).
