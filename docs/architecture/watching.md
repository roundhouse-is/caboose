---
type: Architecture
title: Standing watch
description: "Storage schema, two-stage check pipeline, feed and parent blog-index discovery, timestamp normalization, quote/URL grounding, ADR 0003 tool behavior, Android WorkManager and iPhone round-robin scheduling, backups, RunTimes, and shared watch-rules.json vectors."
status: draft
tags: [architecture, watching, scheduling, storage, privacy, android, ios]
---

# Standing watch

Standing watch ("Keep an eye on") shares one data model, pure rule set, and JSON test contract across Android (Kotlin / Room) and iPhone (Swift / SwiftData). For product decisions and surfaces, see [Standing watch](../design/watching.md). For user behavior, see [Standing watch](../usage/standing-watch.md).

## Storage and schema

Local persistence uses three tables in Room (`caboose.db` on Android, incremented migration) and matching SwiftData/store entities on iPhone, with backward-compatible defaults and no raw HTML stored on disk beyond compact normalized section hashes (`<=64 KB` baseline snapshot, excluded from backups).

| Table | Role | Key fields |
|---|---|---|
| `watches` | Watch config, lifecycle, scheduling state, and links | `id`, `title`, `kind` (`page`, `topic`, `compound`, `entity`), `goal`, `state` (`draft`, `reading`, `on` [design: `watching`], `on_open`, `new` [design: `updated`], `needs_you`, `failing`, `paused`, `snoozed`, `ended`, `archived`), `substate` (`action`, `blocked`, `landed`, `final`, `cancelled`, `gone`), `notify_mode` (`essential`, `action_only`, `quiet`), `followUpMode` (`report`, `report_deep`; Swift `followUpModeName`), `event_day`, `event_window_end`, `event_day_interval_hours` (Android opt-in, default null/off), `snooze_until`, `stillAt` (last `WatchStill` check-in response), `chat_id` (nullable until chat opened or created), `folder_id` (nullable; inherits `AppLock` when linked to `Your health`), `last_attempted_at`, `last_succeeded_at`, `next_check_at`, `miss_count`, `gone_days`, `created_at`, `ended_at`, plus optional latest entity status facts snapshot (up to 3 short verified facts and checked time, empty by default for non-entity and legacy rows) |
| `watch_sources` | Source slots (1 or 2 per watch: `official` and optional `external`) | `id`, `watch_id` (FK cascade), `slot` (`official`, `external`), `url`, `canonical_url`, `feed_url`, `index_url`, `query`, `etag`, `last_modified`, `body_hash`, `section_hashes_json` (local only, `<=64 KB`), `seen_urls_json`, `seen_fingerprints_json`, `state` (`on`, `on_open`, `blocked`, `ended`), `miss_count`, `gone_days`, `last_checked_at` |
| `watch_events` | Verified updates, baseline marker, and dedup history | `id`, `watch_id` (FK cascade), `source_id`, `source_kind` (`official`, `external`, `mail`), `level` (`baseline`, `fyi`, `action`, `ended`), `title`, `summary` (1 line), `quote` (verified verbatim quote, short), `url` (verified canonical URL), `host`, `page_date`, `checked_at`, `due_day` (nullable ISO date), `fingerprint` (64-bit), `read_at`, `done_at`, `notified_at`, `notice_key`, plus optional entity status facts snapshot (up to 3 short verified facts and checked time, empty by default) |

- **Cap:** At most **15 active non-price watches** (states `reading`, `on`, `on_open`, `new`, `needs_you`, `failing`). `paused`, `snoozed`, `ended`, and `archived` do not count toward the cap.
- **No prompt pollution:** Watch rows never enter the frozen system prompt or tool block (invariant 1 in [Context engine](context-engine.md)).
- **Last-20 summary history:** Dedup and post-restore comparisons retain the newest 20 event summaries per watch alongside canonical URLs, normalized titles, and 64-bit fingerprints.

## Two-stage check pipeline

```mermaid
flowchart LR
    S["Due watch source"] --> P{"Paused or snoozed?"}
    P -->|"Yes"| X["Skip: 0 HTTP, 0 model calls"]
    P -->|"No"| G["Ssrf.check + Closed + PoliteFetch/Robots (24h)"]
    G -->|"Disallowed / Closed"| O["source.state = on_open"]
    G -->|"Allowed"| F["Direct ShopFetch only\n(ETag / Last-Modified)"]
    F -->|"304"| Q["Silent unchanged (0 model calls)"]
    F -->|"401/403/paywall/CAPTCHA"| B["source.state = blocked"]
    F -->|"404/410"| G4["gone_days++ (2 days -> ended)"]
    F -->|"200"| E["Feed parser or HtmlText\n(normalize relative times + counters)"]
    E --> T{"<200 chars and no feed?"}
    T -->|"Yes"| O
    T -->|"No"| H{"Hash diff or unseen item URL?"}
    H -->|"No"| Q
    H -->|"Yes"| M["Off-chat decision gate + quote/URL verification"]
    M -->|"Noise / dup / ungrounded"| Q
    M -->|"Verified"| W["Persist watch_events + update state + deduped notice"]
```

### Reused primitives and strict boundaries

| Layer | Reused primitive | Watch-specific rule |
|---|---|---|
| Network safety | `Ssrf.check`, `Closed.isClosed`, `PoliteFetch` + `Robots` (RFC 9309, 24h cache) | Disallowed or closed hosts (`amazon.*`, `kleinanzeigen.de`, `vinted.*`, `facebook.com`, `fb.com`) skip background polls and set `on_open` |
| Conditional fetch | `ShopFetch.get` (direct HTTP, max 5 redirects, 25s call / 15s read timeout, `ETag`, `Last-Modified`, `304`) | `304` ends with 0 model calls. Background polls **never** invoke [Page reading](page-reading.md)'s third-party free fallback readers |
| HTML extraction | `HtmlText` (`<main>`/`<article>`, strips chrome, consent overlays, scripts/styles) | Normalize relative timestamps (for example `"2 days ago"` -> `"3 days ago"`, `"just now"`, `"updated N hours ago"`) and volatile counters (comment/view counts) before hashing |
| Section diffing | Local per-heading section hashes (`<=64 KB`) | Send only added or changed blocks (`<=30 KB`) to the off-chat model |
| Thin JS / SPA | Extracted length `<200 chars` | No background `PageBrowser` / `DrawnPage`; marks `on_open` unless a feed/index was discovered or the watch is `entity` (which uses `web_search`) |
| Topic / external search | `WebSearch` + shared `searchRests` + `Addresses` / [Found links](found-links.md) | 1 query per watch per check, `<=3` new pages fetched per check; skips while `searchRests` is active; strips `utm_*`/`fbclid`/`gclid`; URL-only watches never auto-attach an `external` leg |
| Grounding | `ResearchGround.quoteFound` | Every update (`fyi` and `action`) requires a verified quote or verified new canonical URL |
| Injection boundary | `<web_text trust="untrusted">` | Watch runs carry zero mutating or send tools; page instructions can never send mail, submit forms, or modify state |

### Feed and parent blog-index discovery (Slice 1)

A compact pure-code parser supports **RSS 2.0**, **Atom**, and **JSON Feed** without external dependencies:

1. On setup (and baseline fetch), inspect `<link rel="alternate">` tags for `application/rss+xml`, `application/atom+xml`, and `application/feed+json` (resolving relative URLs through `Ssrf.check`).
2. When the watched URL matches a dated blog post permalink pattern (for example `/blog/november-log` or `/log/2026-11-update`), also inspect the parent index path (`/blog`, `/log`) for newer dated post permalinks.
3. Subsequent checks poll the discovered `feed_url` / `index_url` alongside the watched URL (conditional `ETag`/`Last-Modified`), so new posts are detected even when the original permalink returns `304`.
4. Unseen item canonical URLs are tracked in `seen_urls_json` and feed directly into the grounding check as verified new URLs.

### Entity status checks and `EntityStatusCard`

Airline, rail, and scoreboard sites are typically script-rendered SPAs (`<200 chars`). Caboose checks `entity` watches with `web_search` snippets as primary/fallback alongside direct HTTP when readable. Status output is bounded to day/event-window schedule, delay, and final results (no live gate or baggage-belt claims) and auto-ends on `landed`, `final`, or `cancelled` (or 24 hours after `event_window_end`).

- **Optional judge `facts` array:** The entity judge prompt and output accept an optional `facts` array alongside existing fields (backward-compatible when omitted or empty). Non-entity watches ignore `facts`.
- **Grounding and limits:** Code normalizes and verifies each candidate fact against the verified quote or fetched source text, dropping any ungrounded, duplicate, oversized, or live gate/baggage-belt claim. At most **3 short verified facts** are persisted alongside the honest checked timestamp snapshot on the watch and latest event.
- **Storage compatibility:** Schema extensions on `watches` and `watch_events` (Room migration on Android and SwiftData defaults on iPhone) default to empty when absent so legacy rows load cleanly without migration failures.
- **Rendering and fallback:** `EntityStatusCard` renders up to 3 compact fact tiles or rows, the honest `Checked ...` time, and source/quote context on **Watch detail** (latest status/hero) and on **`WATCH UPDATE` / final cards** for entity watches. Terminal states (`landed`, `final`, `cancelled`) use the neutral hollow `ENDED` lamp (not a green active lamp) with no new red CTA. When no verified facts exist, cards fall back to the existing summary prose.

## Grounding, semantic gate, and failure rules

| Rule | Exact behavior |
|---|---|
| **Semantic gate** | Decision model (fallback: small/chat model) checks goal relevance and action/deadline necessity. Start threshold: `WatchRules.SURE` (`0.6`) |
| **Dedup** | Canonical URL (`Addresses`), normalized title, 64-bit fingerprint, last-20 told summaries, and same-event score (`>=0.7`) drop syndicated duplicates before alerting |
| **Grounding gate** | Missing verified quote AND missing verified new canonical URL -> drop silently (never enters `FYI` digest). Verified change quote/URL without verified action/deadline quote -> downgrade `action` to `fyi`. Verified quote + action flag -> `action` |
| **`dueDay` parsing** | Optional ISO `due_day` parsed only from the verified action quote (never guessed). Maps into `ActionRules` (`Overdue`, `Today`, `Tomorrow`, `Later`) and enables the 1-tap `Remind me` chip |
| **Baseline** | First fetch on **Start watching** records hashes and seen URLs with `level = baseline` and zero alerts |
| **Post-restore baseline** | When a fetched hash differs and `section_hashes_json` is empty (post-restore), re-baseline silently and compare any candidate update against the last 20 stored `watch_events.summary` rows so old news does not re-alert |
| **Partial compound failure** | On a `compound` watch, `404`/`410`, sign-in, or `robots.txt` disallow on the `official` source updates only `watch_sources.state`; the `external` search slot keeps running and prompts the user (search-only, replace link, or stop) |
| **Transient offline / 5xx** | Silent retry for 2 misses; mark `failing` / `FAILED` in **Your turn** after 3 consecutive misses or 48 hours unreachable |
| **Page gone (`404`/`410`)** | Increment `gone_days` on consecutive days; on day 2 mark `ended` (`substate = gone`) on single-source watches (or prompt source replacement on compound watches) |
| **Snooze** | Sets `snooze_until` and skips all HTTP and model work until that date, then resumes automatically |

## PriceWatch unification, follow-up pass, and `WatchStill`

- **PriceWatch unification:** Existing `price_watches` / `PriceWatch` rows keep their own engine, rules, checks, caps, and quiet hours (no duplicate tables or engines). **Watching** surfaces those rows in the unified **All watches** list (`Prices` filter chip when `>5` watches or `>1` type), Timetable strip/summary, and detail linking to the existing price watch UI, while preserving `ActionKind.DEAL` in **Your turn** (`Today`) and morning notices, the **Your shopping** shortcut, and `GiftLooks` with zero duplicate rows.
- **Follow-up mode (`report` vs `report_deep`):** Per-watch toggle in setup, **Change settings**, and watch detail. The default `report` mode stops after saving and notifying the verified update. When `report_deep` (**Report & look deeper**) is opted in, a verified update triggers one bounded read-only pass (`<=3` linked official pages via direct safe fetch or `1` confirming search) using existing model routing, with no loops. It prepares only safe next steps: a verified portal/action URL (**Open page** only when named in a verified quote), an optional `dueDay` reminder, or an unsent mail draft card. It carries zero mutating or send tools (every send, submit, cancel, or booking stays behind ADR 0003 approval), stores its outcome on the watch/event record, and is hidden or disabled in local-only, offline, or temporary chats. Watches linked to `Your health` never send health terms to public web search.
- **`WatchStill` check-ins:** Reuses pure `WatchStill` rules (`3` months quiet since start or last verified update/drop, or `6` months old since start). Standing watches surface a calm `"Still watching ...?"` check-in in notifications, **Your turn**, and watch detail with **Keep watching** (persists `stillAt`), **Pause**, and **Stop**; existing price watches keep `"Still want ...?"` in **Your turn** with **Keep watching** and **Stop watching** (no separate notice). Each check-in fires at most once per window (`3` months after a quiet check-in, `6` months after an age check-in); standing-watch notices obey quiet hours (`22:00-07:00`), `AppLock` / lock-screen redaction, and morning-notice deduplication.

## Tool contract, cards, and privacy

- **ADR 0003 consent:** The `watch` tool defaults to **Asks first** (client-drawn `WATCH · DRAFT`, 0 polls until tap), supports **Always for this tool**, and obeys **Auto mode** by starting immediately with a client-drawn receipt showing `auto mode` and **Undo**. See [Approvals are the user's to set](../adr/0003-approvals-are-the-users-to-set.md).
- **Client-owned cards (not `ui_show`):** `WATCH · DRAFT`, `WATCH UPDATE`, and `Undo` receipts are dedicated client `FactCard`/message kinds (like `FactCard.WATCH` and `ResearchCard`). They never use `ui_show`, which disallows amber/consent/red-CTA styling ([Generative UI](generative-ui.md)).
- **Assistant-visible summary context:** Every `WATCH UPDATE` card writes a compact assistant-visible summary record (verified quote, source URL, checked time, optional `due_day`) or injects it into the turn tail on reply / **Ask about this**, so follow-up questions directly under the card see grounded facts.
- **Non-chat origin linking:** Share-chip and **Add a watch** watches start with `chat_id = null`. Tapping **Ask about this** or replying to a notice creates a dedicated chat thread seeded with the watch goal and verified quote/summary (no raw HTML) and stores `watch.chat_id`.
- **Temporary chat:** `TempChat.offer` removes the `watch` tool and hides the share chip. `ContextEngine.template(tier, temporary)` instructs the assistant to answer in plain prose that watches need a saved chat (no phantom card). See [Temporary chat](temporary-chat.md).
- **`Your health` lock inheritance:** No standalone Private watch lock. When `folder_id` points to `Your health`, the watch inherits `AppLock` and excludes health terms from public `web_search` queries.
- **Lock-screen redaction:** Every watch notification uses public/hidden-preview text `"An update from your watches. Unlock to view."`

## Background scheduling and notice deduplication

| Platform | Mechanism | Budget and cadence |
|---|---|---|
| **Android** | `WorkManager` worker with jittered morning window (`07:00-09:59`), quiet hours `22:00-07:00`, plus refresh on open if `>12h` | Optional opt-in 2-4h event-day interval (`event_day_interval_hours`, default off) for `entity` watches during the event window; `MorningAlarm` deduplication keys |
| **iPhone** | `BGAppRefreshTask` (shared wake budget with folders and price watches; see [Scheduling](scheduling.md#on-iphone)) | **Round-robin batch of 3 to 5 oldest-due watches per wake**, persisted via `last_attempted_at` per watch; remainder runs on next wake or app open. No Android event-day interval setting on iOS |

- **`MorningNotice` / `Planned.stands` dedup:** When an `ACTION` update fires immediately (for example `08:12`), it marks its `notice_key` as `said` in `MorningAlarm` (Android) or `Planned.stands` (iPhone). A later watch digest (for example at `08:20`) gathers only unsaid `FYI` items (max 1 digest/day), and the `09:00` `MorningNotice` skips any key already notified that day.
- **iPhone 64-notice ceiling:** Scheduled watch digest and `dueDay` reminder slots share the 64-notice `PlannedNotices` budget with timetable runs, bills, letters, and folders.
- **`RunTimes` tracking:** `watching` is the fourth `RunTimes.Kind` (beside `timetable`, `mail`, and `watch`) in `run-times.json`, logging planned time, start time, trigger (`background`, `app`), and end (`done`, `cut`, `failed`) with zero watch names, URLs, or quotes.

## Backup and restore

- Included in backups (see [Storage](storage.md)): watch config (`watches`), source URLs/feed URLs/queries/compact hashes (`watch_sources` without `section_hashes_json`), short verified event rows (`watch_events`, keeping last-20 summaries and short quotes), and optional entity status facts snapshots (up to 3 short verified facts plus checked time, with optional backward-compatible decode defaults so older backups restore with empty facts).
- Excluded from backups: raw HTML, full fetched bodies, local `section_hashes_json`, and `run-times.json`.
- After restore, watches with empty local baseline snapshots re-baseline silently on the next due check and deduplicate against restored `watch_events` summaries.

## Shared test contract (`watch-rules.json`)

Android owns `android/app/src/test/resources/watch-rules.json`; iOS Swift tests consume the same file by relative path (no duplicate copy). Vectors cover accepted specs 1 to 8 from [Standing watch design](../design/watching.md#acceptance-specs) using invented data only:

- Chat draft vs Auto mode / Always receipt, compound 2-slot creation, URL-only no auto external slot.
- Feed (`<link rel="alternate">` RSS/Atom/JSON Feed) and parent blog-index discovery after permalink `304`.
- `304`, chrome-only diff, relative-time/counter normalization (0 model calls).
- Quote/new-URL grounding (`action`, downgrade to `fyi`, silent drop when ungrounded, `dueDay` parsing).
- Canonical URL / title / fingerprint / same-event dedup and `MorningNotice` / digest dedup keys.
- Partial compound failure, `on_open` vs `blocked`, transient miss/backoff vs `failed`, 2-day `gone`, post-restore summary comparison.
- Untrusted page instruction rejection, `report_deep` bounded read-only follow-up (portal link, reminder, unsent draft; never auto-send; disabled local-only/offline/temporary), Temporary chat offer/prose flag, lock-screen redaction string, `snooze_until` skip rule, `PriceWatch` unification preserving `ActionKind.DEAL`, `Your shopping`, and `GiftLooks`, `WatchStill` 3m quiet / 6m old once-per-window check-ins, and `landed`/`final`/`cancelled` auto-end.
- Entity status cards (#553): grounded `facts` kept (capped at 3 short entries with checked time), ungrounded or live gate/baggage-belt claims dropped, non-entity `facts` ignored, legacy omitted/empty `facts` defaulting cleanly to summary fallback, and `landed`/`final`/`cancelled` rendering neutral hollow `ENDED`. Android owns shared `watch-rules.json` and `watch-ui.json`; Android unit/UI tests and iOS Swift tests verify the contract.
