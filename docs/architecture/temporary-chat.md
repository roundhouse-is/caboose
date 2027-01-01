---
type: Architecture
title: Temporary chat
description: In-memory store, closed paths, per-chat privacy switches, redaction pipeline, provider controls, metadata stripping, pause-only recents cover and memory reset.
status: stable
tags: [chat, privacy, storage, redaction]
---

# Temporary chat

A temporary chat is an ordinary chat run against a different store, with approved privacy controls (issues #478 to #484) layered on top without turning it into a fake anonymity mode. The temporary flag is fixed when the first message creates the chat, so the system prompt, the tool block and the prefix stay byte-stable (invariant 1). Behaviour for the user is in [Temporary chat](../usage/temporary-chat.md); approved design and decisions are in [Temporary chat privacy](../design/temporary-chat.md); the in-memory store decision is in [ADR 0004](../adr/0004-temporary-chat-uses-an-in-memory-store.md).

Existing store and hook code: Android `agent/TempChat.kt` (with hooks in `agent/Agent.kt`, `agent/Context.kt`, `agent/Tools.kt`, `agent/Sub.kt` and `ui/Vms.kt`) and iOS `Data/Store.swift`. The privacy controls, redaction pipeline, metadata stripping audit, pause-only overlay cover and memory reset described below reflect the owner-approved design of 1 January 2027 being implemented across Android and iOS.

## Store

- **Android**: `ChatVm.newTemporaryChat` opens `TempChat.start`: a Room database built with `inMemoryDatabaseBuilder` (same schema as `caboose.db`, never a file) and a folder `cache/temp/<chat>/`. `ChatVm.setTemporary` is the switch in the header; it works only while `TempChat.canSwitch` says that the chat has no id and no turn. The view model, `Agent`, `ContextEngine` and `ToolRegistry` take that database instead of `AppDb.get`. Every turn captures its database and agent when it starts, so a late write from a turn cannot land in the saved database after the user has moved on.
- **iOS**: `Store.temporary()` creates a SwiftData `ModelContainer` with `isStoredInMemoryOnly: true`, `cloudKitDatabase: .none`, a unique store name, `DraftStore(dir: nil)`, and a folder under `temporary-chats/<uuid>/`.
- **No schema migration**: per-chat privacy overrides and the remembered web search choice live in preferences, JSON or in-memory state, not in Room or SwiftData tables.

## Closed paths

| Path | In a temporary chat |
|---|---|
| Conversation and message rows | Written only to the in-memory database. |
| What tools said in a turn | `turn_log` of the in-memory database. |
| Offline queue | `send_queue` of the in-memory database, and photos in the chat's folder. |
| Frozen system prompt | `ContextEngine.template(tier, temporary)` drops the `memory_save` sentence and says the chat is temporary. `freeze` reads no Working Memory and nothing from About me. |
| Tail of the newest message | `NoRecall` replaces the Mem search and what fits from About me. The time hint still applies. |
| Tools | `TempChat.offer` removes `memory_save`, `memory_search`, `chats_search` and both Mem tools in `ToolRegistry.all`. `planTools` ranks only tools that are present, so the rest keep their order. The parts of `delegate` get the same filtered list. |
| Mem switch | `TempChat.memActive` is false whatever the setting. |
| Mem thread sync | Reads only the saved database, so a temporary chat is never listed. The sync chip is not drawn. |
| Generated images, uploads, PDF pages, camera pictures, audio clips | Written under the chat's folder (`ToolEnv.mediaDir`, `ChatVm.filesDir`, `ChatVm.pageFiles`, `ChatVm.cameraFile` on Android; `temporary-chats/<uuid>/` on iOS). Once the chat is closed the folder is not made again, so a clip or a page that finishes later is not written. Clips skip the shared audio cache and its trimming. |
| Sensor notes | Which tools the chat was given: `TempChat.Memo` in memory instead of the `sensor` preferences. |
| Telemetry | `Telemetry.last` is not set. |
| Memory actions in the UI | Pin, Save as decision, the Working Memory card and the memory suggestion are not drawn. `saveToMemory` refuses. |
| Notices about an answer | `turns/Away.kt` is told that the chat is temporary. The notice has no name, and its tap opens the app and no chat. A question is posted without what it is about. |
| The copy of an unfinished answer | `Turns.keep` is not called, so nothing of the answer is on disk. |
| Research job | `planResearch` and `startResearch` return at once and the chip is not drawn, because the job runs in WorkManager against the saved database and posts notifications. |
| Standing watch | `TempChat.offer` removes the `watch` tool and hides the share chip; `ContextEngine.template(tier, temporary)` adds one line so the assistant answers in plain prose that watches need a saved chat (no phantom card). See [Standing watch](watching.md). |
| Backups | The backup reads `AppDb.get` only (Android) and excludes temporary stores (iOS). Cache folders are excluded from device backups. |

## Switches, tool gating and Private mode (#479)

Per-chat switches sit behind the header **Privacy** `(i)` button and drive both the live status line (`No save · Web on/off · Readers off · Tools off · Redact on`) and runtime gating in `TempChat`, `Agent`, `ContextEngine`, `Tools`, search and page reading:

| Switch | Default | Gating contract |
|---|---|---|
| **Web search** | **ON** (persisted last choice) | Remembered per person; gates web search dispatch and updates the status line live (`Web on` with provider name or `Web off`) |
| **Page reading** | **OFF** | Disables free reader fallbacks (**Parallel**, **Firecrawl**, **Exa**) for temporary chat |
| **Research and tools** | **OFF** | Filters browser, mail, phone-action and research tools while keeping allowed local/needed tools |
| **Local only** | **OFF** (exposed only when an on-device model is ready) | Routes the turn exclusively to the on-device model so no prompt or query leaves the phone |
| **Hide personal details** | **ON** | Enables the redaction pipeline on outgoing message text and search queries |
| Attachment **Redact** | **OFF** (per attachment) | Opt-in flag per attached file, PDF or image; attachment content is never silently redacted |

**Use Private mode** is a one-tap action that applies these safe defaults to new ordinary chats without modifying existing chats or temporary-chat isolation.

## Redaction pipeline and memory-only mapping (#480)

```mermaid
flowchart LR
  A["Draft text or search query"] --> B["Local detectors + optional model"]
  B --> C["Review state: Edit, Keep, or Turn off"]
  C --> D["Send placeholders only ([NAME_1], ...)"]
  D --> E["Model reply with placeholders"]
  E --> F["Local RAM restore in displayed UI"]
```

| Stage | Contract |
|---|---|
| Detectors | Deterministic local detectors (plus model where required) for names, emails, phone numbers, card/IBAN/account numbers, tax/social-security IDs and street addresses |
| Placeholders | Typed tokens (`[NAME_1]`, `[EMAIL_1]`, `[PHONE_1]`, `[IBAN_1]`, etc.); handles overlapping spans deterministically |
| Review controls | Proposed replacements support **Edit**, **Keep** (send raw value) and an explicit off switch for the chat |
| Attachment opt-in | Per-attachment **Redact** toggle defaults to **OFF**; when off, extracted PDF/file words and images are not silently redacted |
| Mapping store | Held strictly in process RAM for the active temporary chat; never written to disk, the in-memory database, backups or logs |
| Restore and follow-ups | Displayed replies restore real values locally in memory; follow-up turns send placeholders unless the person explicitly retypes a real value |
| Failure fallback | If no model is available or detection fails, falls back gracefully to deterministic checks or passes through without crashing |

## Provider and network controls (#483)

- **Search recommendation**: **Own SearXNG** / private search is exposed as the recommended option in temporary chat.
- **Reader fallbacks**: turned off by default when **Page reading** is off in temporary chat so refused URLs are not sent to Parallel, Firecrawl or Exa.
- **Provider facts and headers**: exposes retention/training metadata and proxy/relay availability state for the UI card (exact provider terms must be verified per provider before shipping user promises). Ephemeral or no-log headers are sent where supported without promising anonymity.
- **Identity disclosure**: requests still go directly from the phone with the app `User-Agent`, region/language parameters (and town when relevant to a nearby query) unless a proxy or relay is configured; state exposes that the IP address is visible without a proxy.
- **Ordinary chats**: existing search behavior stays unchanged unless **Use Private mode** is chosen.

## Metadata stripping paths (#481)

| Path | Behaviour |
|---|---|
| Images and photos | Re-encoded from pixels while preserving orientation to drop EXIF, GPS and device tags across camera, picker, share sheet and form-page paths. On Android, `vision/Photo.kt` and `vision/FrameEncoder.kt` already re-encode from pixels; parity covers all remaining Android and iOS image send paths |
| PDFs and files | Strip author, title and creation metadata before extracted text leaves the phone |
| Forms | Mask locked form fields before images or words leave the phone where feasible; keep an honest limit label when a whole-page scan is required before field detection |

## Residue, overlay and copy/share behavior (#482)

- **Pause-only app-switcher overlay (no `FLAG_SECURE`)**: on Android, temporary chat must **not** set `FLAG_SECURE` so screenshots stay enabled while the chat is visible. On both Android and iOS, a pause-only overlay covers the app-switcher / recents thumbnail when leaving or backgrounding, and snapshots are cleared where the OS allows.
- **Cache wipe**: temporary media/cache folders wipe on close and on background where OS lifecycle allows; leftovers from crashes or hard kills are swept at next launch (`TempChat.sweep` called from `CabooseApp.onCreate` in `MainActivity.kt` on Android; `Store.sweep()` called from `CabooseApp.swift` on iOS).
- **Copy and share warning**: exposes trigger/state for the brief `Copy outside chat?` confirmation before text, images or files leave the temporary chat via clipboard or share sheet.
- **Existing privacy locks**: health/medical covered-name and lock rules remain intact alongside temporary-chat isolation.

## Memory summary and reset (#484)

- Computes a read-only summary of ordinary-chat memory across **About me** (mode and saved fact count), **Nowledge Mem** and **Past-chat search**, leaving temporary chats untouched.
- One **Reset memory** action sets **About me** to **Nothing** and deletes stored facts together through existing memory services, returning updated counts and state. It does not delete chats in Chats or Nowledge Mem.
- Exposes the honest limit note that earlier ordinary chats sent to the AI provider may still exist there.

## Discard

| Trigger | Action |
|---|---|
| `open` or `newChat` (Android) | Switch the store first, then wait for the running turn and close the database once none of the screen's flows reads it (`UNREAD_MS`, ten seconds at most). Delete the folder. |
| `ChatVm.onCleared` (Android) | Cancel the turn and Live, delete the folder at once and close the database as soon as they have ended. |
| `Store.discard()` (iOS) | Deletes `temporary-chats/<uuid>/` and drops the in-memory container. |
| Backgrounding | Covers the app-switcher snapshot and wipes temporary cache where the OS allows. |
| Process death | The database was never on disk. `CabooseApp.onCreate` (`MainActivity.kt`) deletes `cache/temp/` on Android; `Store.sweep()` deletes `temporary-chats/` on iOS. |

An attachment makes a copy in the cache too: a shared picture, the pages of a PDF, a camera picture. Each is deleted once its message has its own file, and a message that was not sent has [copies of its own](storage.md). A draft of a new chat that turns temporary moves to `cache/temp/`. The next start of the app deletes the rest, and camera pictures after a day on Android, because a camera app can be the reason that Android ended the process.

## OS crash, analytics and external limits

- Caboose ships no ads, analytics, crash reporting or chat relay server.
- Platform-level services remain outside Caboose control: iOS TestFlight crash logs, OS crash diagnostics, Android Safe Browsing (in-app browser) and Google ML Kit document scanner diagnostics when enabled.
- Also outside Caboose control: the gateway's own retention, the phone's public IP without a proxy, any text copied to the clipboard, and any file exported with Share.

## Tests

- **Existing**: Android `TempChatTest` covers when a chat can switch, the tool filter and its order, planning with the filter, helper tools, the Mem switch, both prompts, `NoRecall`, the folder and its deletion, the media folder choice and the in-memory sensor notes. On iOS, `Store.temporary()` is used across unit tests as an in-memory store; there is no dedicated temporary-chat isolation test suite yet.
- **Privacy suite (being implemented)**: shared JSON vectors (owned by Android under `android/app/src/test/resources`, mirrored by Swift tests on iOS) for every PII class, overlapping matches, placeholder restore, per-attachment **Redact** toggle (default OFF), off switch and fallback; per-chat switch defaults and tool/network gating; metadata stripping across every send path; pause-only overlay state asserting `FLAG_SECURE` is not set; cache cleanup; copy/share warning state; and memory summary/reset behavior.
