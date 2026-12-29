---
type: Design
title: Web search with several services
description: One web search tool for the model with several search services behind it, the free ones on by default in a measured order with rests after a refusal, a person's own key first, what each service allows and keeps, the Web search page, the source line under an answer, a test plan with a stand-in server and the order to build.
status: stable
tags: [design, search, privacy, cost]
---

# Web search with several services

**Recommendation.** The model keeps one tool, `web_search`, with the words it has today. Behind it the app asks a chain of services. With nothing set up, the free ones answer: Parallel, Tavily, Firecrawl and Exa, each on its own keyless offer, in an order set by a measured check, then Wikipedia last. A service that refuses rests, for the time it asks for or 60 seconds after "too many", 15 minutes after "no more" or a fault, and the next one answers. A service with the person's own key, such as Brave, Kagi or Mojeek, goes first. When it fails, the free ones answer unless the person turned that off, and never another paid one. Every search goes from the phone straight to the service, as Caboose, with no key or name borrowed from another app. DuckDuckGo leaves the list: its address rules shut out `/html`, and today it only answers a phone dressed as a browser.

Settings, Web search becomes one plain list in the order of use, each row saying when it last answered or why it rests. Under an answer, one line says who searched, and opens to the sources with their sites and dates.

Mock: `design/mocks/search-providers.html`, light and dark, at the normal and the largest text size. Nothing of this is built.

## What the owner asked

17 December 2026, about Exa and [OpenCode's web search](https://opencode.ai/docs/websearch/): "Yes add it [Exa] as a choice. And is useful https://opencode.ai/docs/websearch/ we can also include out of the box free providers to fall back I guess to circumvent limits and support natively? And provide the models and abstract tool right?"

| Asked | Answer on this page |
|---|---|
| Exa as a choice | Yes: keyless in the free chain, and with the person's key on its row |
| Free services out of the box, to fall back and get round limits | Yes: four free services and Wikipedia, with rests like OpenCode's |
| Support them natively | Yes: each is asked by the app itself, by REST or by MCP, as Caboose |
| One abstract tool for the model | Yes: `web_search` stays, byte for byte. Which service answered is never in the prompt or the tool block |

## The problem

| Today | What it costs the person |
|---|---|
| One free engine, DuckDuckGo, and Wikipedia behind it | DuckDuckGo turns the phone away after some searches (202 and a check for people). Then only encyclopedia pages are found, and research ends thin |
| DuckDuckGo is asked with a browser's name | Caboose borrows an identity, against the owner's rule, and DuckDuckGo's rules do not allow that address for programs |
| One chosen service at a time, and nothing in between | A person with no key has one free engine. A person with a key falls back straight to DuckDuckGo |
| The answer says "Searched the web" | Nobody can tell which service found the sources, or how old they are |

## Who it is for

Everyone who asks Caboose something that needs the web, which [no modes](no-modes.md) makes most questions about the present. Most never set anything up and should get good results anyway. A few pay for a search service, and want theirs used first.

## What exists today

Read in the code on 17 December 2026. Both apps do the same thing, with the differences marked.

| Part | Android | iPhone |
|---|---|---|
| The tool the model sees | `agent/Tools.kt`: `web_search`, a fixed text, the field `query` and the optional `place` and `country` ([where a search leans](../architecture/web-search.md#where-a-search-leans)), group **Search and read the web**, runs by itself. It names no service | `Agent/Tools.swift`: the same name, words and field |
| Built-in search | `agent/WebSearch.kt`: `POST https://html.duckduckgo.com/html/`, the HTML page read with two patterns, six results | `Agent/Web.swift`: the same |
| How it names itself to DuckDuckGo | A Chrome on Android `User-Agent` | A Safari on iPhone `User-Agent` |
| A refusal | 202, any 4xx or an `anomaly-modal` page counts as turned away, not as nothing found | The same |
| Wikipedia fallback | `action=query&list=search` in English and in the phone's language, mixed, `User-Agent: Caboose (Android app)`. Results are marked, and the model is told to read pages with `web_fetch` | English only, `Caboose (iPhone app)`. Marked the same way |
| Rest after a refusal | `WebSearch.Rest`: DuckDuckGo is left alone for five minutes once the connection is known to work | None: every search asks DuckDuckGo again |
| Services with a key | `agent/SearchProviders.kt`: Kagi, Tavily, Staan, each billed, and SearXNG at the person's own address. Six results, query cut at 400 characters, `Authorization: Bearer` | `Agent/Search.swift`: the same four |
| One choice | `searchBy` in `Prefs`: Built in or one service. No order, no second service | `settings.search` in `AppModel` |
| When the chosen one fails | `Searching`: the built-in search answers for the rest of that answer, and a note says "Kagi could not be used: ... The built-in search answered instead." | `WebSearches`, the same. A fault is also kept for self-help (`SelfHelpFaults`) |
| Settings | `ui/SearchUi.kt`: chips, a key, an address, **Save and check** (one real search), **Remove** | `UI/SearchView.swift`: a list in a form, the same fields |
| Where the key is kept | `data/SearchLogin.kt`, sealed by the Keystore, never in a backup | Keychain, this iPhone only |
| What the screen says after an answer | `PartReads.line()`: "Searched the web" or "The web search did not work". Which service answered is not said | The same, in the step list |
| Status | `SearchHub` feeds the Web search row of Connections and `app_status` | `onStatus`, the same |
| Tests | `SearchProvidersTest`, `WebSearchTest` with canned pages, `MockWebServerTest` | `SearchTests` |

So the one tool, the normalised hit (`Builtins.Hit` and `WebHit`: title, address, snippet) and a fallback chain of two already exist. What is missing: more than one free service, an order, rests per service on iPhone, a date on a hit, the name of the service that answered, and a way to add Exa or Brave.

Two things today do not hold to the rule that Caboose talks to each service as Caboose:

| Today | Fix |
|---|---|
| DuckDuckGo is asked with a browser's `User-Agent` on both apps | Name the app, as for Wikipedia. If DuckDuckGo then refuses every time, it leaves the list; it is not asked in disguise |
| The Wikipedia `User-Agent` has no way to reach the project, which Wikimedia's policy asks for | `Caboose/<version> (Android app; <project address>)` with the public project page, never a person's address |

## What OpenCode does

Read on 17 December 2026 at [opencode.ai/docs/websearch](https://opencode.ai/docs/websearch/).

| Part | OpenCode | Caboose takes it? |
|---|---|---|
| Services | Exa, Firecrawl, Parallel, Tavily, TinyFish, each with a key in an environment variable | The same family, keyless first, a key on the service's row |
| Keyless | Its keyless option is Claude Code's own search on a Claude plan. Exa's hosted MCP server answers without a key | Each service's own keyless offer, asked as Caboose |
| `random` | Picks an available service, keeps it for the session, fails over to another one | A fixed order, set by measurement, so the same question gets the same service |
| Rests | 429: `Retry-After`, or 60 seconds. Quota, plan limit or a fault: 15 minutes. All resting: the search fails at once | The same times. All resting: the search says so at once |
| A chosen service | "A provider you chose directly never fails over" | Fails over to the free ones only, and the person can turn that off |
| The model | One web search tool | One tool, `web_search`, unchanged |

## The services

Read on 17 December 2026 from each service's own documentation, terms, prices and privacy pages; dates are those the pages give. No search was run and no account was opened. Price is for 1,000 searches at the cheapest paid step.

| Service | Without a key | Limit | Paid | Keeps the searches | Terms for an app | Place |
|---|---|---|---|---|---|---|
| Parallel | Yes, its search MCP server `search.parallel.ai/mcp`, "free to use, no API key required" [S1] | Lower without a key, not stated | $1 | May train on them [S2] | Customer apps allowed; no copying of one person's results to another [S2] | Free chain |
| Tavily | Yes, header `X-Tavily-Access-Mode: keyless` on `/search` [S3] | Not stated. At the end, words instead of results | $8 | May keep and train on them (terms 6.5) [S4] | Integration in customer apps allowed; "reasonable use" is no breach [S4] | Free chain, and with a key |
| Firecrawl | Yes, `/v2/search` without `Authorization` since June 2026 [S5] | A daily cap per address, not stated. 429 | About $7.60 | Kept until deletion is asked; training not named [S6] | No attribution, no AI clause. No commercial use without leave; a free app is not commercial [S6] | Free chain, and with a key |
| Exa | Yes, hosted MCP `mcp.exa.ai/mcp`, tools `web_search_exa` and `web_fetch_exa`, "at a free rate limit" [S7] | Not stated. Keyless only over a direct IPv4 connection: IPv6 gets 403 | $4 to $7; a free key has $10 a month | Used to train models [S8] | Docs invite any MCP client; boilerplate bans scrapers [S8] | Free chain, and with a key |
| Wikipedia | Yes, MediaWiki search | 10 a minute without a proper name, 200 with one; 429 with `Retry-After` [S9] | Free | Not a search company | A `User-Agent` with a contact is required [S10] | Free, always last |
| Brave | No | $5 of searches a month with a card | $5 | Up to 90 days [S11] | Results only held briefly; "Powered by Brave" shown; no training on results [S11] | With a key |
| Kagi | No | None | $12 | See [Kagi](kagi-search.md) | Apps allowed, no proxying, keys not built in | With a key, or the sign-in of [Kagi search without a key](kagi-search.md) |
| Mojeek | No | Credit at sign-up | £2 | Never for training, up to 90 days for faults [S12] | AI use included, no attribution [S12] | With a key |
| Staan | No | None | Billed per search | Not read again | Built today | With a key, as today |
| SearXNG | The person's own instance | The person's | Free | The person's | Public instances often refuse programs and JSON [S13] | With an address, as today |
| DuckDuckGo | Only by reading its HTML page | 202 and checks for people | n/a | n/a | `robots.txt` shuts out `/html` and `/lite`; no disrupting the service [S14] | Leaves the list |

Not offered, and why:

| Service | Why not |
|---|---|
| TinyFish | Needs a key even for its free use, and no terms or privacy page was found |
| Jina search | Needs a key, priced in tokens with no clear price. Its keyless reader is a page reader, and Caboose has one |
| Marginalia, Mwmbl | Results under a non-commercial share-alike licence, a small index, and Mwmbl's terms ban "excessive automated queries" |
| Google Programmable Search, Bing | Closed to new customers, and shut on 1 January 2027; Bing's API retired in August 2025 |
| Serper and other resellers of Google pages | Reselling scraped results; a legal risk Caboose does not take |
| Public SearXNG instances | Their owners mostly refuse programs. A person's own one stays |

Three free services may keep the words searched for and train on them (Parallel, Tavily, Exa). The search words go to some service in any case, and a search service is trusted like the server; so they stay on, and each row says so in one line, with **Do not use** beside it. Mojeek is the one to add for someone who wants no training.

## The design

### One tool, unchanged

| Part | Rule |
|---|---|
| Name and words | `web_search`, a fixed text with no country in it, the field `query` and the optional `place` and `country`. The same on both apps, byte for byte, whatever answers ([invariant 1](../architecture/context-engine.md)) |
| Service names | Never in the system prompt or the tool block. Adding a key, a rest or a failover changes nothing there |
| What the model reads | The numbered list of today, with a date line when the service gave one. A note only when it changes what the model should do: Wikipedia-only results keep today's `STILL_READS`; nothing answering says "The web search does not answer right now" as today |
| Hidden | Never: Wikipedia is always there, so the tool always has something behind it (invariant 2: only offer what is there) |

### The chain

```mermaid
flowchart TD
  Q[web_search query] --> O{Own service set?}
  O -->|yes| P[Own service]
  O -->|no| F
  P -->|answers| R[Results]
  P -->|fails| S{Free ones allowed?}
  S -->|yes| F[Next free one not resting]
  S -->|no| X[Say why, no results]
  F -->|answers| R
  F -->|refused| T[Rest it] --> F
  F -->|none left| W[Wikipedia]
  W -->|answers| R2[Results, marked Wikipedia only]
  W -->|nothing| N[Nothing answers right now]
```

| Rule | Detail |
|---|---|
| Order of the free ones | Fixed, the same on both apps, held in one shared table with the date of the check that set it. Set by the measured check below, never by a guess at quality. Wikipedia is always last, since it only knows encyclopedia pages |
| An answer with no results | Is an answer. The next service is not asked, so one question costs one search |
| An answer that cannot be read | Is a fault of that service, never "nothing found" (as `parse` does today) |
| Own service | One at a time, as today. It goes first. It is never rested away: its fault is said and the free ones answer that search |
| Never another paid one | A service with the person's key is never a fallback for another. A free service with a key added counts as the person's own |
| Research | The same chain for each search. Searches of one report go out a few at a time, never all at once, and Wikipedia's one at a time as Wikimedia asks |

### Rests

| Answer | Rest | Said on its row |
|---|---|---|
| 429 with `Retry-After` | That long, at most an hour | "Too many searches. Rests until 14:20." |
| 429 without it, or Tavily's keyless words in place of results | 60 seconds | The same |
| 402, 432, 433, a quota or plan message | 15 minutes | "Took no more searches. Rests until 14:35." |
| 5xx, an unreadable answer, a timeout once the connection works | 15 minutes | "Had a fault. Rests until 14:35." |
| 403 to a keyless call (Exa over IPv6, a blocked address) | 15 minutes | "Turned the phone away. Rests until 14:35." |
| 401 with the person's key, or a 403 whose reason is the key | No rest: the key is wrong | "Did not accept the key", with **Paste key** |
| 403 with the person's key for another reason | No rest | "Did not allow the search" |
| A redirect of the person's own SearXNG to another host | No rest, and the key does not go there | The address it leads to, to enter in Settings |
| No connection at all | No rest, the chain stops | "No connection. Nothing was searched." |

Rests are kept on the phone with their end time, so they last across a restart, and are shared by chats, Live, runs and research. **Try again now** on the fault card clears them. This replaces `WebSearch.Rest` on Android and gives the iPhone the rest it lacks.

### Talking to each service as Caboose

| Part | Rule |
|---|---|
| Name | `User-Agent: Caboose/<version> (Android app; <project page>)` or `(iPhone app; ...)` everywhere, Wikipedia included, as its policy asks. Never a browser's name, never another app's |
| Keys | Only the person's own, pasted or made by a sign-in. No key of ours or anyone else's is built in |
| MCP services | Parallel and Exa through the app's own MCP client: `initialize`, then `tools/call`. The tool's input is read from `tools/list` once a day, so a renamed field does not break a search |
| Session ids | Where a service keys its free limit on a session (Parallel), a random id made fresh each day, tied to nothing of the person's |
| Courtesy | Before a store build, a short note to Parallel, Tavily, Firecrawl and Exa that a free app uses their keyless offer by default, as Tavily says it expects |

### One result, from any service

| Field | From |
|---|---|
| Title | `title` everywhere; tags stripped |
| Address | `url`; only `http` and `https`; the same address once |
| Snippet | Tavily `content`, Brave `description`, Firecrawl `description`, Parallel `excerpts` joined, Exa `text` or highlights, Mojeek `desc`, Wikipedia `snippet`; at most 600 characters |
| Date | `published_date`, `publishedDate`, `publish_date`, `date`, `age`, Wikipedia `timestamp`; kept as a day, left empty when there is none or it cannot be read. Never guessed |
| Service | The name of the service that answered, kept with the hit for the source line |

MCP answers come as text. Each is read with its own small reader, tested on stored answers, and an answer that does not fit is a fault, not an empty list. `Builtins.Hit` and `WebHit` gain `date` and `service`.

### Under an answer

| State | Line |
|---|---|
| One service answered | "Searched with Parallel · 6 results", tap to open: each source as its title, its site and its date or "no date" |
| Brave answered | The same, and "Powered by Brave" under the sources, as Brave's terms ask |
| Own service failed | "Brave had no credit left, so Parallel answered." The reason is one of the rows of Rests in plain words |
| Only Wikipedia | "Only Wikipedia answered. The web searches are resting." |
| Several searches in one answer | "Searched with Parallel and Tavily · 14 results" |
| Pages read for the answer | "Searched with Brave · 6 results · read 2 pages"; the pages read come first when it opens, see [Browser and automation 2.1](browser-and-automation.md#21-pages-read-for-an-answer-phase-1) |

Today's `PartReads.line()` and the iPhone step list say "Searched the web"; they take the service name from the hits.

### Settings, Web search

| Part | What it shows |
|---|---|
| The list | "Who answers when Caboose searches the web, in this order." **Your own** first when set, then **Free, nothing to set up** in the order of use, then **With your own account** for those not set up |
| A row | The name, a lamp and one line: "Answered last, 2 min ago", "Ready", "Rests until 14:20" or "Used when Brave fails" |
| A free row, tapped | Its state, **What leaves the phone** (with what it keeps), **Add your key for more searches** where it has one, **Do not use** |
| A service with a key | **What it costs** and **What leaves the phone**, **Open the key page**, **Paste key**, as on the guided key page of [hosted and home servers](hosted-providers.md#sign-in-by-type). Kagi has its sign-in |
| In use | "In use, first", one switch **When Brave fails, use the free ones** (on), **Remove** |
| Not there | No sorting, no switch per service on the list, no test search button for the free ones |

The levers that remain are money (a key) and privacy (**Do not use**, the one switch), as the owner's rules ask.

### Errors in plain words

| Case | Words | Action |
|---|---|---|
| Every service resting, Wikipedia empty | "Parallel, Tavily, Firecrawl and Exa took too many searches and rest until 14:20. Wikipedia had nothing on it. Pages can still be opened by their address." | **Try again now** |
| Own key refused | "Brave did not accept the key. The free ones answer meanwhile. Copy the key again at Brave." | **Paste key** |
| Own service out of credit | "Brave took no more searches. Your credit at Brave may be used up." | **Open Brave** |
| Offline | "This phone cannot reach the web. Nothing was searched." | None |
| Free ones off and own service fails | "Brave could not be used: it did not answer in time. Nothing else was asked, as you set." | **Try again** |
| Free ones off and the key is refused, or the credit is used up | "Brave could not be used: it did not accept the key. Nothing else was asked, as you set. That service needs a look in Settings." | **Paste key** for a key, none for credit |

These are what `app_status` reads for [self-help](self-help.md), so "Why does search not work?" gets the same words.

What a service said in its own words is never on a card or in a line, because it can name a key or an address. Under an answer, a search that did not work is one sentence: "The web search did not work. Ask again in a little while.", or "That service needs a look in Settings." in place of the advice where a key was refused or the credit is used up. Beside a search that found something, the line keeps "Searched with Brave · 5 results" and ends with "One of the web searches did not work." There is no card then.

## Privacy

| Question | Answer |
|---|---|
| Where do the search words go | From the phone to the one service that answers, and to the next only when the first fails. Never through a server of ours or through your server |
| Are they kept | By the service, as its row says. On the phone, with the chat, as today |
| What else is sent | The query, cut at 400 characters, the app's name and version, the key if the person gave one. No account, no location, no chat text |
| Logs | Debug logs carry the service, the status and a hash of the query, never its words (invariant 3) |
| Backup | The order of use and **Do not use** choices, never a key |

## Edge cases

| Case | What happens |
|---|---|
| Nothing set up, first run | The free chain answers. Nothing to do |
| IPv6-only mobile network | Exa refuses keyless calls; it rests and the others answer. Its row says "Turned the phone away" |
| A free service ends its keyless offer | It refuses every time and rests; an app update takes it off the list. The chain still answers |
| A service changes its answer format | Its reader fails, it rests 15 minutes, the next answers. A test on stored answers catches it in the next build |
| A scheduled run at night | The same chain; a rest set by a chat holds for it too |
| Temporary chat | The same chain, and nothing about the search is kept after the chat |
| Screen reader | The source line is one button, "Searched with Parallel, 6 results, opens the sources". Each row reads its name and state. A rest change is announced only on the Web search page |
| Largest text | Rows wrap their lines, the lamp stays beside the name, cards stack. The source line wraps under the answer. Checked in the mock at 200 % and the largest iPhone size |
| Light and dark | Solid card grounds from the theme (`--amber-bg`, `--red-bg`, `--green-bg`), contrast as measured by `ContrastTest` and `InkTests` |

## How it is checked

### Tests with a stand-in server

No test reaches a real service. A stand-in server on the test machine plays every service: `MockWebServer` on Android, a `URLProtocol` stub on iPhone.

| Part | Content |
|---|---|
| Shared cases | One folder of stored answers per service, the same files for both apps: a normal answer, empty, unreadable, 429 with and without `Retry-After`, 402, Tavily's keyless limit words, 403, 5xx, a slow answer, an MCP error, a Wikipedia answer |
| Chain | Order, an empty answer stops the chain, a fault moves on, own service first, never another paid one, the switch off, everything resting, offline |
| Rests | With a clock the test moves: each time in the Rests table, kept across a restart, cleared by **Try again now** |
| Reading | Each service's answer read into the same hits, dates included and left empty when missing |
| Identity | Every request carries Caboose's `User-Agent` and no other app's headers; no key in a request to a keyless service |
| Prompt | The tool block and system prompt are the same bytes with no service, one, or a key added (the existing prefix tests) |

### The owner's real check

Agents run no real searches. The owner runs one check by hand, on the test phone, and its numbers set the order.

| Step | What |
|---|---|
| Questions | 20 everyday ones, written once and kept with the test cases: weather, opening hours, a recent result, a price, a how-to, a person, a law, a product, in English and German |
| How | A debug page sends each question to each free service alone, one search every 30 seconds, about an hour in all |
| Recorded | Answered, refused or empty; time to answer; for the top three results, the owner marks whether one answers the question |
| Result | A table per service. The order is by answered share first, then useful share, then time. It goes into the shared table with the date |
| Again | When a service is added, changes its offer, or rests more than a fifth of the time in the app's own counts |

## Order to build

| Step | What | Both apps |
|---|---|---|
| 1 | Caboose's own `User-Agent` everywhere, the Wikipedia contact, rests on iPhone | Yes |
| 2 | The chain, rests as in the table, hits with date and service, the stand-in server and shared cases | Yes |
| 3 | Tavily and Firecrawl keyless (REST), then Parallel and Exa keyless (MCP) | Yes |
| 4 | The owner's real check; the order set; DuckDuckGo taken out | Owner |
| 5 | The source line under an answer and the Web search list | Yes |
| 6 | Keys: on the free rows (Tavily, Firecrawl, Parallel, Exa), and Brave and Mojeek as new services. Kagi's sign-in after its spike | Yes |

## Questions for the owner

1. **Take DuckDuckGo out?** Recommended: yes, in step 4, once the free chain has passed the check. Its rules shut out the address Caboose uses, and it only answers a phone that names itself a browser.
2. **Keep on, by default, the free services that may train on search words (Parallel, Tavily, Exa)?** Recommended: yes, with one line on each row and **Do not use**. The words go to some service in any case, and a person who cares adds Mojeek.
3. **When the person's own service fails, use the free ones by default?** Recommended: yes, as today with the built-in search, with one switch to stop it.
4. **One own service at a time, or several in an order?** Recommended: one, as today. Two paid services would need an order and a money question that nobody asked for.
5. **Write to Parallel, Tavily, Firecrawl and Exa before a store build?** Recommended: yes, a short note that a free app uses their keyless offer by default, naming the app and its page.
6. **Offer Marginalia or Mwmbl as free fallbacks?** Recommended: no. Their licence is non-commercial share-alike, their indexes are small, and Mwmbl bans heavy automated use.
7. **Will you run the real check: 20 questions, each free service, about an hour?** Recommended: yes, on the test phone, before the order is set. It is the only way the order is measured rather than guessed.

## Decisions

17 December 2026. The owner decided to build the page as recommended, with the designer's answers to the open questions.

| Question | Decision |
|---|---|
| Take DuckDuckGo out? | Yes, in step 4, once the free chain has passed the owner's real check. Until then DuckDuckGo stays in the chain, asked as Caboose and never in disguise. |
| Keep the free services that may train on search words on by default? | Yes, Parallel, Tavily and Exa stay on, each with one line on its row and **Do not use** beside it. |
| Use the free services when the person's own service fails? | Yes, by default, with one switch to stop it. Never another paid service. |
| One own service at a time, or several in an order? | One at a time, as today. |
| Write to Parallel, Tavily, Firecrawl and Exa before a store build? | Yes, a short note naming the app and its page that a free app uses their keyless offer by default. |
| Offer Marginalia or Mwmbl as free fallbacks? | No. |
| Run the real check? | Yes, the owner runs it on the test phone: 20 questions, each free service alone, about an hour, before the order is set. |

## Sources

Read on 17 December 2026.

[S1] [Parallel search MCP](https://docs.parallel.ai/integrations/mcp/search-mcp). [S2] [Parallel customer terms](https://parallel.ai/customer-terms) and [pricing](https://parallel.ai/pricing). [S3] [Tavily keyless](https://docs.tavily.com/documentation/keyless). [S4] [Tavily terms](https://www.tavily.com/terms), updated 4 May 2026, and [credits](https://docs.tavily.com/documentation/api-credits). [S5] [Firecrawl keyless launch](https://www.firecrawl.dev/blog/firecrawl-keyless-launch), 16 June 2026, and [search](https://docs.firecrawl.dev/features/search). [S6] [Firecrawl terms](https://www.firecrawl.dev/terms-of-service), revised 7 October 2026. [S7] [Exa MCP](https://docs.exa.ai/reference/exa-mcp), [rate limits](https://docs.exa.ai/reference/rate-limits) and [pricing](https://exa.ai/pricing). [S8] [Exa terms](https://exa.ai/terms-of-service) and privacy policy of 29 June 2026. [S9] [Wikimedia API rate limits](https://www.mediawiki.org/wiki/Wikimedia_APIs/Rate_limits). [S10] [Wikimedia User-Agent policy](https://foundation.wikimedia.org/wiki/Policy:User-Agent_policy). [S11] [Brave Search API terms](https://api-dashboard.search.brave.com/documentation/resources/terms-of-service), updated 1 September 2026, and [pricing](https://brave.com/search/api/). [S12] [Mojeek web search API](https://www.mojeek.com/services/search/web-search-api/) and privacy policy of 5 November 2026. [S13] [SearXNG search API](https://docs.searxng.org/dev/search_api.html) and [limiter](https://docs.searxng.org/admin/searx.limiter.html). [S14] [DuckDuckGo terms](https://duckduckgo.com/terms), [acceptable use](https://duckduckgo.com/acceptable-use) and `duckduckgo.com/robots.txt`. [S15] [OpenCode web search](https://opencode.ai/docs/websearch/).
