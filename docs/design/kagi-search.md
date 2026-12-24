---
type: Design
title: Kagi search without a key
description: How a person who pays for Kagi turns on Kagi search with a sign-in instead of a pasted key, what it costs and where that is said, the key path that stays for Family and Team members, and why Kagi's MCP server is the sign-in itself and is not offered a second time.
status: draft
tags: [design, search, sign-in, mcp, cost]
---

# Kagi search without a key

**Recommendation.** Settings, Web search, Kagi, **Agree and sign in with Kagi**. The sign-in is the OAuth sign-in that Kagi gives MCP clients for its hosted MCP server, with Kagi's public client id, PKCE and the app's existing loopback listener. Kagi then makes an API key for the account by itself. Searches go to Kagi's `kagi_search_fetch` tool with the token. The price, $12 for 1,000 searches, stands at the choice, on the page before the browser opens and on every research plan. **Use a key instead** stays, as a guided key page with one button to Kagi's key page and one to paste, for Family and Team members and for when the sign-in cannot finish.

Kagi's MCP server (issue 10) is not offered as a second service: after the sign-in, Caboose is already connected to it. Its one tool beyond search, `kagi_extract`, does what the built-in page reader does without charge, so it is not offered either. Should Kagi add a tool that Caboose does not have, such as the summarizer it removed, it shows on the Kagi page under **Also from Kagi**, with the same sign-in, its price and Asks first.

Mock: `design/mocks/kagi-search.html`, light and dark, at the normal and the largest text size. Nothing of this is built.

## The problem

Today Kagi asks for the most work of all search services, and says least about money.

| Step today | What it takes |
|---|---|
| Find the key | Leave the app, find Kagi's API page by oneself, copy a key |
| Bring it | Paste it into a secret field in Settings, Web search |
| Check | **Save and check** makes one real search, which Kagi bills |
| Cost | "Kagi bills each one to your account". No price, and nothing says that a Kagi plan does not cover it |

A person who already pays for Kagi expects their plan to be enough, and it is not: Kagi bills searches from other apps apart from the plan [K2].

## Who it is for

Someone who searches with Kagi every day, pays for a plan, and wants Caboose to find what Kagi finds, with their own blocked and raised sites [K5]. They do not know what an API key is and should not need to.

## What exists today

| Part | Android | iPhone |
|---|---|---|
| Services and request | `agent/SearchProviders.kt`: `SearchKind.Kagi`, `POST https://kagi.com/api/v1/search` with `Authorization: Bearer`, six results | `Agent/Search.swift`, the same |
| Settings page | `ui/SearchUi.kt`: chips, a secret key field, an address, **Save and check** with one billed search, **Remove** | `UI/SearchView.swift`, the same in a form |
| Where the key is kept | `data/SearchLogin.kt` in `Prefs`, sealed by the Keystore, never in a backup | `App/AppModel.swift`, `useSearch`, Keychain for this device only |
| Cost on a plan | `ui/Vms.kt` and `ui/RichChat.kt`: "N paid searches", no amount | `App/ResearchRun.swift`, the same |
| Fallback | `Searching`: when the service fails, the built-in search answers and says why | `WebSearches`, the same |
| MCP sign-in | `net/McpAuth.kt`, `net/OAuth.kt`: discovery, dynamic registration, PKCE, redirect `is.roundhouse.caboose:/oauth`. No registration endpoint asks the person for a client id | `Net/OAuth.swift`, `Net/MCP.swift` |
| Loopback listener | `net/Loopback.kt`, used for OpenRouter | `Net/Loopback.swift`, used for OpenRouter and ChatGPT |
| Guided key page | `ui/ServicesUi.kt`: cost and data, **Agree and open**, **Paste key** that reads the clipboard once on the tap, `looksLikeKey` | `UI/PowerView.swift`: `PasteWords`, the system Paste button |
| Store build pages | `ServicePages` in `src/play`: a page that takes money is named in words only | No store rule in code yet |

History: Caboose once suggested the hosted Kagi MCP server with a pasted key, and research called `kagi_search_fetch` on it. That was replaced by the search setting, which holds for all searches ([log](../logs/2026-12/12-web-search-can-use-kagi-tavily.md)).

Adding `https://mcp.kagi.com/mcp` under Tools today does not work: Kagi has no registration endpoint, so Caboose asks for a client id, and with one Kagi refuses the custom-scheme redirect [P2].

## What Kagi offers

Read on 17 December 2026. The sources are at the end, the probes are in [P1] to [P4].

| Question | Answer |
|---|---|
| Sign-in for the search API | None documented. Kagi's API client says OAuth is "on our roadmap" [K6] |
| Sign-in for the MCP server | Yes. `https://mcp.kagi.com/mcp` takes OAuth from `account.kagi.com`, with Kagi's public client id `393794653092071821` and no secret. "An API key is set up for your account automatically" [K4] |
| Who can sign in | On Team plans, only the owner gets the key made by itself. Others ask the owner for a key [K4]. On Family and Team plans only the owner opens the API portal [K2] |
| Protocol | Protected-resource metadata names `account.kagi.com`. PKCE `S256`, public client, `refresh_token` and `offline_access`, a device-code endpoint, no registration endpoint [P1] |
| Redirects | Custom schemes are refused for this client. `http://localhost` and `http://127.0.0.1` with a port reach the login page [P2] |
| Device code | The client may start a device-code sign-in: a code, `account.kagi.com/device`, 5 minutes [P3] |
| Does the token work on the REST API | Unknown. A refused key on v1 says "If you are using MCP auth, try logging in again through your client", which hints so |
| Keys | Made with **Generate Key** at `kagi.com/api/keys`, or made by itself on first use [K1] [K2]. No deep link that makes or fills in a key was found |
| Billing | Apart from the plan. Pay as used, invoiced at $100 or monthly, prepaid credit, a spending cap in USD set at `kagi.com/api/billing` [K1] [K2] |
| Price | Search $12 per 1,000. Extract $4 per 1,000 pages [K3]. No free allowance stated |
| When the money stops | v1 documents 429 for "rate limited or usage limit exhausted", no 402. v1 answers carry no balance |
| MCP tools | `kagi_search_fetch` (web, news, video, podcast and image search, optional page extracts) and `kagi_extract` (a page as markdown). `kagi_fastgpt` and `kagi_summarizer` were removed, "planned to return" [K4] |
| Terms | An app may give results to its users and to a model. No proxying or reselling, only short caching, keys not built into an app [K7] |
| Session link | A private browser link with a token that signs a browser in [K8]. Some tools use it to read Kagi's web pages without the API. It is made for browsers, and the terms say nothing of this use |
| How other apps do it | Open WebUI: paste a key, or add the hosted MCP server [K9]. Claude, Codex CLI and OpenCode: MCP OAuth with Kagi's client id [K4]. Raycast: a key and the session token [K10] |

## Options for turning Kagi on

| | A. Sign in with Kagi | B. Guided key | C. Today's field | D. Session link |
|---|---|---|---|---|
| Steps | Agree, sign in at Kagi, back | Agree, open Kagi's key page, copy, back, **Paste key** | Find the page alone, copy, paste, check | Copy a private link from Kagi's settings |
| Sees a key | No | Yes | Yes | A token in a link |
| Who can use it | The owner of a plan | Anyone with a key, also Family and Team members | Anyone with a key | Anyone signed in |
| Cost | Kagi's API price | The same | The same | None from the API |
| Ends | **Sign out** deletes the tokens on the phone. The key Kagi made stays at Kagi | **Remove** deletes the key on the phone | The same | Kagi ends it at its own sign-out |
| Risk | Kagi's client id, not ours: Kagi could change what it allows | A key in the clipboard | The same | Not an API. Breaks when the page changes, and the terms do not cover it |
| Cost to build | Loopback redirect in MCP sign-in, a fixed client id, MCP search through the tool | Already built for model services: reuse the page | None | Not to be built |

**Why A, with B behind it.** A is the only way without a key, and it is the way Kagi documents for other apps. B covers what A cannot: a member of a Family or Team plan, a sign-in that will not finish, and a person who has a key already. C goes. D is refused: it would scrape Kagi's own pages with the person's browser sign-in, which no Kagi page allows for apps, and it bills nothing because it is not the product Kagi sells to apps.

## The flow

```mermaid
flowchart TD
  W[Settings, Web search] --> K[Kagi, with its price]
  K --> P[What it costs, what leaves the phone]
  P -->|Agree and sign in with Kagi| B[Kagi's page in the system browser]
  P -->|Use a key instead| G[Guided key page]
  B -->|back through the loopback| T[Token, sealed]
  B -->|no answer| D[Code to type at account.kagi.com/device]
  D --> T
  T --> C[Check: list Kagi's tools, no search]
  G --> C
  C -->|works| U[In use]
  C -->|refused| E[Say why, one action]
```

| Step | What happens |
|---|---|
| The choice | The Kagi row says "With your Kagi account. Kagi bills about 1.2 cents a search, apart from your plan." |
| Before the browser | Two cards: **What it costs** ("$12 for 1,000 searches. About 1.2 cents each. Kagi bills searches from apps apart from your Kagi plan. A research report makes 10 to 30. You can set a monthly limit at Kagi: Settings, API, Billing.") and **What leaves the phone** ("The words searched for go from this phone to Kagi, never through your server. Your blocked and raised sites at Kagi apply."). One button, **Agree and sign in with Kagi**, and the link **Use a key instead** |
| Sign-in | Custom Tab on Android, the sign-in sheet on iPhone, at `account.kagi.com`, with PKCE, `state`, the resource `https://mcp.kagi.com/mcp`, scopes `openid offline_access` and Kagi's project audience. The redirect is the loopback listener, as for OpenRouter. It takes one request, checks `state`, then closes |
| No answer from the browser | After the person comes back without one, the page offers the device code: the address, the code in large type, **Open the page**, and "Waiting for Kagi" while it polls at Kagi's interval. The code is good for 5 minutes |
| Check | An MCP `initialize` and `tools/list` with the token. It must list `kagi_search_fetch`. That sends no search, so the check costs nothing |
| In use | Green card "In use. Signed in to Kagi. Every web search in chats, Live, runs and research goes to Kagi." The cost card stays. **Sign out**, and **Use the built-in search** |
| A search | `tools/call` `kagi_search_fetch` with the words and `limit` 6, never `extract_count`, which Kagi bills as extracts. The answer is read into the same hits as today |
| Token ends | Refreshed in silence when it can be. Otherwise the line above the chat that MCP sign-in already has: "Kagi signed out. Sign in again." The built-in search answers meanwhile |
| Sign out | Deletes the tokens on the phone and ends the refresh token at Kagi when Kagi offers that. Says: "The key Kagi made for you stays at Kagi. You can delete it there: Settings, API." |

The key path is the guided key page of [hosted and home servers](hosted-providers.md#sign-in-by-type): step 1 **Open kagi.com/api/keys** with "On a Family or Team plan, ask its owner for one", step 2 **Paste key** (Android reads the clipboard once, on the tap; iPhone uses the system Paste button, so iOS does not ask), and a field to type. It is checked the same way, with `tools/list` on Kagi's server and the key as Bearer, so it also costs nothing. A key found to work is used for REST search as today, so a key person and a signed-in person get the same results.

## Where the cost is said

| Place | Words |
|---|---|
| The Kagi row in Web search | "Kagi bills about 1.2 cents a search, apart from your plan." |
| Before sign-in, and on the key page | The **What it costs** card above, with $12 for 1,000 |
| In use | "About 1.2 cents a search, billed by Kagi. A research plan says how many it makes before it starts." |
| A research plan | "Searches with Kagi: 16, about $0.19. Kagi bills them." The amount is the count times Kagi's price, rounded to a cent |
| After a run | Nothing new. Kagi's answers carry no cost and v1 no balance, and nothing is guessed |

The price is Kagi's public one, held in the app with the date it was read, like the key page of a model service. When Kagi changes it, the app is wrong until updated, so the words say "about". No cap is built into Caboose: Kagi has one, and the page says where.

## Kagi's MCP server (issue 10)

| Question | Answer |
|---|---|
| Does it add something useful beyond search | Not today. Its tools are search, which Caboose already does through it, and `kagi_extract`, which the built-in page reader does for free. The summarizer and FastGPT are gone from it [K4] |
| Same sign-in | Yes. It is the server the sign-in is for. A key works on it too [K4] |
| Offer it in Tools | No. A second row for the same server would show the same search twice and invite a second sign-in |
| When does Caboose offer something | When `tools/list` on Kagi's server holds a tool that is neither search nor extract. The Kagi page then shows **Also from Kagi** with the tool's title, one line from Kagi, "billed by Kagi" and **Add**. Added tools ask first, as every new server tool does, and get their level under Tools |
| Approvals | Search stays under **Search and read the web**, which runs by itself, as for every service that bills. A tool added from **Also from Kagi** asks first until the person changes it |
| Only offer what the server has | The section is not drawn when there is nothing to add, which is the case today |

## Edge cases

| Case | What happens |
|---|---|
| A Family or Team member signs in | Kagi does not make a key for them. When Kagi's answer to a refused call names the owner: "Only the owner can sign in. On a Kagi Family or Team plan, Kagi makes keys for the owner only. Ask the owner for a key." with **Use a key instead**. How Kagi says this is not known yet, so any other refusal is told as what it is: not accepted (401), not allowed (403), or no search for this account. A sign-in from before stays until a new one works |
| No card at Kagi, or the limit is reached | Kagi answers 429. "Kagi took no more searches. Your limit at Kagi may be reached, or Kagi needs a card on file: Settings, API, Billing. The built-in search answers meanwhile." with **Try again**. The same 429 also means too many at once; the words cover both, since Kagi does not tell them apart |
| Came back without saying yes | "Not signed in. You came back without saying yes. Nothing was changed." with **Try again** |
| Offline | **Agree and sign in** says "No connection" and opens nothing. A search offline is already the built-in path's fault line |
| Killed while the browser is open | As for OpenRouter: state and verifier wait sealed for 20 minutes; on return the page says it was closed and offers to start again |
| Kagi changes its client | The sign-in fails at Kagi's page. The page says "Kagi did not accept the sign-in" and offers **Use a key instead**. Searches already set up keep working until the token ends |
| Kagi stops being chosen | **Use the built-in search** keeps the sign-in for later, as today a key is kept. **Sign out** deletes it |
| Backup and a new phone | The choice and the address go in the backup, never a token or key. On the new phone the Kagi row says "Sign in again" |
| Store builds | `kagi.com/api/keys` sells nothing and is linked. `kagi.com/api/billing` takes a card, so the `play` build names it in words: "Settings, API, Billing at Kagi" |
| Screen reader | Each card is one element and is read when it appears. The device code is read letter by letter. **Agree and sign in with Kagi** names where it goes: "Opens Kagi's sign-in page" |
| Largest text | Cards stack, buttons stretch to the width and wrap their words, the cost card leads. The device code keeps one line by size, the address may break. Checked in the mock at 200 % and the largest iPhone size |
| Light and dark | Solid card grounds from the theme (`--green-bg`, `--amber-bg`, `--red-bg`), contrast as measured by `ContrastTest` and `InkTests` |

## Not known yet

A spike with a real Kagi account settles these before anything is built. Each has a fallback above.

| Unknown | Fallback |
|---|---|
| Whether the loopback redirect completes after sign-in, not only reaches the login page | The device code |
| Whether the token also works on `kagi.com/api/v1/search` | Search through `kagi_search_fetch` on MCP, as designed |
| Whether MCP search is billed at the Search API price | The price says "about" and the plan count stays right |
| What Kagi answers for a Family or Team member, and for an account with no card | Words that cover both cases |
| Whether `tools/list` with a refused key fails at `initialize` | Fall back to one search, said as billed |

## Decisions

Decided on 18 December 2026:

1. **Build the design.** Sign in with Kagi via Kagi's hosted MCP OAuth (`https://mcp.kagi.com/mcp`, `account.kagi.com`), keep the guided key path behind it for Family and Team members, and do not offer Kagi's MCP server as a second service in Tools.
2. **Use Kagi's public OAuth client id for the spike.** Use `393794653092071821` from Kagi's MCP README for the spike. Write to Kagi before any store build, and keep Kagi sign-in behind a debug or internal flag (not in store releases) until then.
3. **Owner runs the spike.** The owner runs one sign-in, one search and sign out on the test phone to settle the rows under **Not known yet**.
4. **Leave `kagi_extract` and the session link out.** Built-in page reading stays separate, and session links are not used.
5. **Store links.** Store builds link `kagi.com/api/keys` (sells nothing) and name billing in words ("Settings, API, Billing at Kagi").

## Running the spike

Run only on a debug build (`fullDebug` on Android or a `Debug` iPhone build; store release builds hide Kagi OAuth sign-in and **Kagi spike** until Kagi is contacted):

1. Open **Web search** (`Tools > Web search` or `Settings > Connections > Web search`) and tap **Kagi**.
2. Check **What it costs** (`$12 for 1,000 searches`, about `1.2 cents` each) and **What leaves the phone**, then tap **Agree and sign in with Kagi**.
3. Sign in on `account.kagi.com` and approve access. If Kagi returns to `127.0.0.1`, Caboose checks the MCP connection (`initialize` + `tools/list`, zero searches billed) and shows **In use**. If the browser does not come back, tap **The browser did not come back** to try the device-code flow at `account.kagi.com/device`.
4. Open **Kagi spike** at the bottom of the Kagi page. Tap **Run one MCP search** (calls `kagi_search_fetch` with `limit = 6` and no `extract_count`) to settle the loopback and MCP search/billing rows.
5. Tap **Check token on REST API** to see whether Kagi accepts the OAuth bearer token on `kagi.com/api/v1/search`, and tap **Check refused key** to see whether a bad token fails at `initialize` or `tools/list`.
6. Read the five spike rows or tap **Copy spike report**. Safe logs (step ids, states and HTTP codes only; never tokens, verifiers or queries) are also written under `CabooseKagi` (`adb logcat -s CabooseKagi`) on Android and `is.roundhouse.caboose` category `kagi` in Console on iPhone.
7. Tap **Sign out** when the spike check is done (revokes the token at Kagi when a revocation endpoint is offered and clears local sealed storage).

## Sources

Read on 17 December 2026.

**Kagi.** [K1] [API quick start](https://help.kagi.com/kagi/api/quick-start.html). [K2] [API overview](https://help.kagi.com/kagi/api/overview.html). [K3] [API pricing](https://kagi.com/api/pricing). [K4] [Kagi MCP server README](https://github.com/kagisearch/kagimcp) and [MCP in the API reference](https://kagi.com/api/docs/openapi/section/mcp). [K5] [Search API](https://help.kagi.com/kagi/api/search.html): "The Search API inherits settings from your account". [K6] [Python API client](https://github.com/kagisearch/kagi-api-python). [K7] [API terms and privacy](https://kagi.com/privacy/api). [K8] [Private browser sessions](https://help.kagi.com/kagi/privacy/private-browser-sessions.html).

**Other apps.** [K9] [Open WebUI, Kagi](https://docs.openwebui.com/features/chat-conversations/web-search/providers/kagi.md). [K10] [Raycast, Kagi Search](https://www.raycast.com/fearoffish/kagi-search).

**Probes**, unauthenticated requests on 17 December 2026, with no account. [P1] `GET https://mcp.kagi.com/.well-known/oauth-protected-resource` and `GET https://account.kagi.com/.well-known/openid-configuration`. [P2] `GET https://account.kagi.com/oauth/v2/authorize` with the public client id and PKCE: a custom-scheme redirect gets "This client's redirect_uri is using a custom schema and is not allowed"; a loopback redirect gets the login page. [P3] `POST https://account.kagi.com/oauth/v2/device_authorization` with the client id returns a user code, `https://account.kagi.com/device`, 300 seconds and a 5 second interval. [P4] `POST https://mcp.kagi.com/mcp` without a token returns 401 with `WWW-Authenticate: Bearer resource_metadata=...`.
