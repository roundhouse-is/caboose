---
type: Log Entry
title: "Web search with several services"
description: "Built the free search chain on both apps: Parallel, Tavily, Firecrawl, Exa, DuckDuckGo for now and Wikipedia, rests kept on the phone, an own keyed service first with one switch, normalised hits with dates and service, the source line, the Web search list, shared stand-in tests and screenshots."
tags: [log, search, privacy]
kind: Update
status: stable
---

Built the design in [Web search with several services](../../design/search-providers.md) as decided by the owner on 17 December 2026.

- **Both apps**: one `web_search` tool with its words unchanged; free chain order in one shared table with its check date and 20 questions; rests (`Retry-After` capped at an hour, 60 s, 15 min) kept across restarts and cleared by **Try again now**; keyed service first, free fallback by default with one switch, never another paid service; MCP for Parallel and Exa with daily `tools/list`; REST for Tavily keyless and Firecrawl keyless; Brave and Mojeek added; keys sealed like the other keys and never logged; every request names Caboose and the project page, no browser identity, no key to a keyless service. DuckDuckGo stays in the chain until the owner's real check, asked as Caboose. Wikipedia is searched in the person's language.
- **Screens**: the Web search list (free chain, own service, keyed services), free and keyed service pages, the source line under an answer with its sources and dates, and the "No web search answers right now" fault card with **Try again now**, on Android and iPhone.
- **Tests and vectors**: shared stored answers in `android/app/src/test/resources/search/` (`normal`, `empty`, `unreadable`, 429 with and without `Retry-After`, 402, Tavily keyless limit, 403, 5xx, slow, MCP error, Wikipedia), `providers.json` order and questions, `expected.json` hits and dates. `SearchChainTest` and `SearchChainTests` cover order, rests, own first, switch, never another paid service, empty stops, faults, identity headers, source line and dates with stand-in servers only.
- **Checks**: `make lint test` passed for both Android flavors. On the Mac the touched suites passed and full `CabooseTests` passed (1359 tests in 142 suites). A deliberate break of the free order in `SearchTable` made `SearchChainTest.sharedOrderQuestionsAndDates`, `chainOrderEmptyStopsAndFaultMovesOn`, `restsKeepTheirTimesAcrossARestartAndTryAgainClearsThem` and `ownServiceGoesFirstAndFallsBackOnlyToFreeServices` fail; it was reverted and the suite passed again. 20 screenshots per app in light and dark, normal and largest text, for the free list, the list with a key, a service page, the source line and the no web search answers state are in the search-shots folder with invented data.
- **Docs**: updated [Web search](../../usage/web-search.md), added [Web search chain](../../architecture/web-search.md), updated the [privacy policy](https://caboose.roundhouse.is/privacy/), store privacy answers and [debug flags](../../reference/debug-flags.md). The owner's real check remains open and sets the measured order.
