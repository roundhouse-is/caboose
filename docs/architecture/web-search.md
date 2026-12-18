---
type: Architecture
title: Web search chain
description: One web_search tool, a chain of free services and an own keyed service, rests kept on the phone, normalised hits with dates and service, the source line, stand-in tests and shared vectors.
status: stable
tags: [search, architecture, privacy]
---

# Web search chain

Both apps keep one tool for the model, `web_search` with the words "Search the web. Returns titles, links and snippets." and one field `query`, byte for byte. No service name is put in the system prompt or the tool block, so adding a key, a rest or a failover keeps the prefix stable ([invariant 1](context-engine.md)).

## Order and chain

The free chain is a shared order: Parallel, Tavily, Firecrawl and Exa on their keyless offers, then DuckDuckGo until the owner's real check, then Wikipedia last. The order and check date are in one shared table, checked by both apps against `search/providers.json`. The owner's real check runs 20 everyday questions in English and German, one search every 30 seconds per service, and sets the order by answered share, then useful share, then time. DuckDuckGo leaves the chain in step 4 once the free services pass that check.

1. The person's own service, if one is set, goes first. A free service with a key added counts as the person's own.
2. On failure, the free chain answers unless **When your service fails, use the free ones** is off. It never fails over to another paid service. The own service is never rested away.
3. A free service is skipped while it rests or is marked **Do not use**.
4. An answer with no results stops the chain. An unreadable answer is a fault of that service.
5. Wikipedia is last. Its results are marked Wikipedia only and searched in the person's language.
6. When all free services rest and Wikipedia has nothing, the result is the fault "No web search answers right now" with **Try again now**.

Responses are read by each service's own reader into `Builtins.Hit` (Android) and `WebHit` (iPhone): title, http or https address, snippet at most 600 characters, date kept as a day or empty when absent or unreadable, and the service that answered. Addresses are deduplicated and limited to six. MCP services, Parallel and Exa, use `initialize`, `tools/list` cached once a day to find the tool and its input field, then `tools/call`; a renamed field does not break a search.

## Rests

| Answer | Rest | Reason |
|---|---|---|
| 429 with `Retry-After` | That long, capped at 3600 s | `too_many` |
| 429 without it, or Tavily's keyless limit words | 60 s | `too_many` |
| 402, 432, 433, or quota or plan words | 15 min | `no_more` |
| 5xx, unreadable answer, timeout after a working connection | 15 min | `fault` |
| 403 to a keyless call | 15 min | `turned_away` |
| 401 or 403 with the person's key | No rest | key refused |
| No connection at all | No rest, chain stops | `offline` |

Rests and last-answered times are kept in `Settings` on the phone, so they survive a restart and are shared by chats, Live, runs and research. **Try again now** clears them. They are not put in a backup; the backup holds the own service, addresses and **Do not use** choices, never a key.

## Identity and keys

Every search request, MCP request and Wikipedia request carries `User-Agent: Caboose/<version> (Android app; https://caboose.roundhouse.is/)` or `(iPhone app; ...)`, never a browser's name and no other app's identity. Keys are only the person's own, sealed by the Android Keystore `SearchLogin` or the iPhone Keychain, never logged and never in a backup. A keyless call sends no Authorization header; Tavily keyless sends `X-Tavily-Access-Mode: keyless`; Brave uses `X-Subscription-Token`; Mojeek uses Bearer. Requests go from the phone straight to the service.

## Kagi MCP sign-in and spike

Kagi supports both a guided API key check (zero-cost MCP `initialize` + `tools/list` on `https://mcp.kagi.com/mcp`, with searches via `kagi_search_fetch` at `limit = 6` and no `extract_count`) and a debug-gated OAuth 2.0 PKCE (`S256`) sign-in spike using Kagi's public MCP client id `393794653092071821`:

- **Release gating**: `KagiBuild.signInEnabled = false` on Android release flavors and `#if !DEBUG` on iPhone keep OAuth sign-in and the **Kagi spike** screen disabled in store builds until Kagi is contacted; only the guided key path is shown in release builds.
- **Auth and fallback**: discovery via `https://mcp.kagi.com/.well-known/oauth-protected-resource` and `https://account.kagi.com/.well-known/openid-configuration`, constant-time `state` and `iss` validation on the loopback redirect, single-flight refresh on HTTP 401, token revocation on **Sign out**, and conditional device-code fallback if Kagi's discovery offers `device_authorization_endpoint`.
- **Storage**: OAuth tokens are sealed in `kagi_auth.xml` via Android Keystore (`VaultBox`, excluded from full backup, cloud backup and device transfer) and in iPhone Keychain drawer `kagi-auth` (`kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`).
- **Spike ledger**: settles the five open Kagi questions (`KagiSpike` / `KagiSpikeLedger`) under safe logs (`CabooseKagi` on Android, `is.roundhouse.caboose` category `kagi` on iPhone) carrying step ids and HTTP status codes only, never tokens, verifiers or search queries.

## Source line and settings

Tool steps keep the normalised hits as sources, plus a note for a fallback or Wikipedia-only result, and a `SearchProblem` when nothing answered. Under an answer, one line says who searched and opens the sources with sites and dates; Brave shows **Powered by Brave**. The Web search list shows **Your own** first, then **Free, nothing to set up** in order, then **With your own account**; each row has a lamp and its state, rest or last answer. A free row opens what leaves the phone, adding a key and **Do not use**. A keyed row opens what it costs, what leaves the phone, the key page, **Paste key**, the in-use card, the fallback switch and **Remove**.

## Tests with a stand-in server

No test reaches a real service. Stored answers per service live in `android/app/src/test/resources/search/<service>/` and are read by both apps: normal, empty, unreadable, 429 with and without `Retry-After`, 402, Tavily keyless limit words, 403, 5xx, slow, MCP error, and a Wikipedia answer. `expected.json` fixes the normalised hits and dates; `providers.json` fixes the order, check date and 20 questions. Both apps test with a stand-in server (Android `MockWebServer`, iPhone `URLProtocol`-free local `StandIn` socket) for identity headers, keys, chain order, empty stops, faults, rests with a movable clock, own service first, the switch, never another paid service, the source line and the faults.

## Owner's real check

Agents run no real searches. The owner runs one check by hand on the test phone:

1. Use the 20 questions in `search/providers.json`.
2. Open a debug build and send each question to each free service alone, one search every 30 seconds, about an hour in all.
3. Record answered, refused or empty; time to answer; and for the top three results mark whether one answers the question.
4. Make a table per service and set the order by answered share first, then useful share, then time; write it in the shared table with the date.
5. Run it again when a service is added, changes its offer, or rests more than a fifth of the time in the app's own counts.
