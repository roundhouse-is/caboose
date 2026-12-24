---
type: Architecture
title: Service sign-in and plans
description: "How Caboose signs in to OpenRouter and to a ChatGPT plan, takes the key of a plan, tells limit, credit and a lost sign-in apart, and what it sends differently to a known service."
status: draft
tags: [models, sign-in, security, setup]
---

# Service sign-in and plans

A known service becomes one of the [model servers](model-servers.md), with the same storage, jobs and rules. The design and the sources are in [hosted and home servers](../design/hosted-providers.md). Tests and screens used a stand-in. Only the ChatGPT plan was also tried with a real account, for the sign-in and a chat.

## Parts

| Part | Code | Holds |
|---|---|---|
| Service | `net/Services.kt` | Address, list address, paths that differ, the jobs its documentation gives, and for a plan its cost and data text and the site of its key page. `Service.at(url)` finds it from the address of a server. Only a ChatGPT plan is marked, in `ModelServer.login`, because its address also serves people with a key |
| Pages | `ServicePages` in `src/play` and `src/full` | The pages a build may open. Where `play` has none, the screen says the place in words |
| Sign-in | `net/ModelSignIn.kt`, `net/OpenRouter.kt`, `net/Loopback.kt` | The browser round trip, the exchange for a key, the account |
| Home | `net/HomeServer.kt` | The usual ports, asked at the one address a person typed |
| Reasons | `net/ServiceFault.kt` | What an error of a known service means |
| Requests | `net/ServiceRequests.kt` | `CostMeter` and `CacheMarks` |
| Screens | `ui/Setup.kt`, `ui/ServicesUi.kt`, `ui/ServiceChoices.kt`, `ui/ExampleUi.kt` | First run, the same pages under Settings, what to do after an error, the example |

A service holds no model names. The exception is `auto`, the name under which it picks a model itself. It is chosen only when the list has it. Otherwise the person picks, so no model is suggested that only looks like a chat model.

## Signing in to OpenRouter

```mermaid
sequenceDiagram
    participant A as Caboose
    participant B as Browser tab
    participant O as OpenRouter
    A->>A: verifier, state, listener on 127.0.0.1
    A->>B: sign-in page with challenge, limit, callback
    B->>O: the person agrees
    O->>B: go to http://localhost:port/signed-in?code&state
    B->>A: one request
    A->>A: check state, close the listener
    A->>O: code and verifier
    O->>A: key
```

| Rule | How |
|---|---|
| No app secret | PKCE with S256. The code is worthless without the verifier, which never leaves the phone before the exchange |
| The browser is the system's own | A Custom Tab, so the address is visible and Caboose never sees a password |
| The listener | Bound to the loopback address only. It takes one request, then closes. Another `state` ends the sign-in and changes nothing |
| No listener, or it does not come back | The page is opened again without a callback and shows a code to paste |
| Android closes the app meanwhile | `SignInService`, a short foreground service, makes that less likely. The state, verifier, port and limit wait sealed in `model_sign_in` for 20 minutes, and the page is there again when the app opens |
| The key | Stored like every server key: sealed, not in backups, not in logs |
| Already there | A second sign-in replaces the key and keeps jobs and models |

The limit is sent with the sign-in page. `GET /api/v1/key` says what OpenRouter made of it, and the app shows that and not what it asked for.

### On iPhone

The service, the limit, the exchange and the kinds of errors are the same. The way back differs. OpenRouter [documents](https://openrouter.ai/docs/guides/overview/auth/oauth.md) `https` and `http://localhost` as addresses to go back to, and no scheme of an app. An `https` address that opens an app needs a file on a server and a signed entitlement, so the iPhone listens too.

| Part | How |
|---|---|
| Browser | `ASWebAuthenticationSession`, the sign-in sheet of iOS. It asks first whether Caboose may use the service to sign in |
| Way back | `Loopback` listens on the loopback interface only. It answers the one request with a redirect to the scheme of the app, which ends the sheet |
| Caboose was in the background | iOS takes the port away. The listener opens again on the same port when the app comes to the front |
| It does not come back | **It does not come back** opens the page without a callback, and the code is pasted |
| iOS ends the app meanwhile | Nothing is stored, so the person starts again |
| Credit | No button and no advice, see [App Store rules](../reference/app-store-policy.md) |
| More than one server | Signing in adds the service beside the others. At a service that is there already it only takes the new key |

Code: `Net/Services.swift`, `Net/Loopback.swift`, `Net/ServiceFault.swift`, `Net/ServiceRequests.swift`, `App/ModelSignIn.swift`, `UI/PowerView.swift`. A computer at home: `Net/Home.swift`, `UI/HomeView.swift`.

## A ChatGPT plan

OpenAI lets open source apps use the ChatGPT plan of the person who signs in. Its [pages](https://developers.openai.com/siwc/token-sharing-open-source.md) are the contract, as read on 14 December 2026. Caboose uses the addresses and fields named there and the client id that OpenAI issues to it, and nothing of another app.

| Part | Code |
|---|---|
| Addresses, the page, the way back, exchange, refresh, sign-out, the model list | `net/ChatGpt.kt` |
| The check of the signed identity | `net/IdToken.kt` |
| Accounts and tokens | `net/ChatGptAccounts.kt` |
| The browser round trip | `net/ChatGptSignIn.kt`, with the `Loopback`, `SignInService` and page of the sign-in above |
| Requests and answers | `net/Responses.kt`: `ResponsesBody` writes, `ResponsesReader` reads, neither touches the network |
| Errors | `net/ChatGptFault.kt` |

### Signing in

```mermaid
sequenceDiagram
    participant A as Caboose
    participant B as Browser tab
    participant O as OpenAI
    A->>A: state, nonce, verifier, listener on 127.0.0.1
    A->>B: sign-in page, as a new client or with the issued id
    B->>O: the person agrees
    O->>B: go to http://127.0.0.1:port/auth/callback?code&state&client_id
    B->>A: one request
    A->>A: check state, then the id
    A->>O: code and verifier
    O->>A: access, refresh and identity token
    A->>O: the keys that sign identities
    A->>A: check the identity and the granted scopes
```

| Rule | How |
|---|---|
| First time | The page is opened as `dynamic_agent_client`, with Caboose as the name. The answer must bring an issued id, else it is not complete. That id is kept and used from then on. The id of the start is never kept |
| Later | The issued id, the last identity token and the email address are sent along. An answer with another id, or for another person, is refused |
| Identity | RS256 with a key from OpenAI's own list, and the right issuer, client, nonce and time. Any other signature is refused, and nothing is saved |
| Permission for the plan | Read from the granted scopes. Without it the sign-in stays, nothing is asked of a model, and **Continue with ChatGPT** asks for it again with `prompt=consent` |
| This phone | A random `urn:uuid:` that stays for the life of the installation. It is in no backup, so a new phone gets its own |
| OpenAI refuses the code | The card names the plan as a possible reason and shows OpenAI's error code and the status, and only if it looks like such a code. After `invalid_grant` the next try uses the issued id, as OpenAI asks. That id belongs to one account and workspace, so after a second refusal the next try is a new registration |
| An identity without an access token | Signed in, without the plan |
| Killed while the browser is open | State, nonce, verifier and port wait sealed for 20 minutes. The app then says that it was closed, and the page is opened again. There is no code to paste, because OpenAI describes none |

### Tokens

`ChatGptAccounts` keeps one sealed record for each registration in the preferences file `chatgpt_auth`, which both backup rules leave out. A write is on the disk before anything uses it. While a record does not open, the plan says so and nobody is asked to sign in again.

| Rule | How |
|---|---|
| Renewal | Five minutes before the end, or once after a 401. One at a time, since every refresh token is good once. All four values are replaced together |
| Stop | The renewal runs in a scope of its own, so stopping an answer cannot lose a token that was just replaced |
| The sign-in ended | Only for the codes that OpenAI lists. The tokens are deleted, the server says **Signed out**, and the id stays. `invalid_client` makes the next sign-in a new registration |
| A fault that may pass | The old token is used while it is good. Nobody is signed out |
| Signing out | No request from that moment, the refresh token is revoked with up to three tries, then everything but the registration is deleted. Removing the server deletes that too. If OpenAI did not confirm it, the app says so. A sign-out that was cut short goes on at the next start |
| Several accounts | One server each, and the email address on its page |

### Requests

`Rh.chatOnce` hands a server with this login to `Rh.responses`, and everything that asks a chat model goes through there: chats, titles, summaries, decisions, skills, research, the Timetable and browser tasks. The events are those of every other server.

| Topic | How |
|---|---|
| Form | The first system message is `instructions`, later ones are from the developer. Each message becomes its items by itself, and `input` comes last in the body, so one turn is byte for byte the beginning of the next |
| Tools | One namespace, `caboose`, with `strict` false in every function. Without it every field would be required |
| Ids of calls | Unique in the body. Those of a server that counted from 0 in each round get a number |
| Not sent | Every field that the preview refuses, also the limit for the length of an answer, and headers of Caboose |
| The end | Only `response.completed` is an answer, and only then are calls carried out. `response.incomplete` is a cut-off one |
| No room (503) | Two more tries, after 1 and 4 seconds, if nothing was heard |
| Used up | Work that nobody waits for leaves the plan alone for ten minutes, or until an answer came |

The list keeps the order of OpenAI and shows its names. The first one is used until the person chooses, see `SavedList.ordered`. It holds chat models only, so pictures, voice and finding by meaning are hidden.

### A ChatGPT plan on iPhone

The rules, words and test cases (`chatgpt.json`) are those of Android. The way back and the store differ.

| Part | How |
|---|---|
| Browser | The sign-in sheet of iOS, `ASWebAuthenticationSession`, as for OpenRouter. Caboose stays in front under it, so its listener keeps running |
| Way back | `Loopback` listens on `127.0.0.1` at `/auth/callback`, the address that OpenAI names. It answers the one request with a redirect to the scheme of the app, which closes the sheet. A connection that does not begin with `GET` is closed at once, so a page that tries `https` first falls back to `http` |
| The sheet is closed | The card says that ChatGPT did not take the sign-in and names the plan as a possible reason |
| iOS ends the app meanwhile | Nothing of the attempt is stored, so the person starts again from the page of the plan |
| Store | One Keychain item, for this device only and after the first unlock, holds the accounts, the issued id and the `urn:uuid:` of this iPhone. It is in no backup and no log |
| Several accounts | Each plan server has an address of its own, `chatgpt://` and an id, which is never sent anywhere. Requests go to `https://api.openai.com` |
| A backup | It names the plan with the address of the API and `login: chatgpt`, without tokens. A restore on the same iPhone finds its plan again, another iPhone gets a plan server that needs a sign-in |
| Live | Asks **How should Caboose listen?**, with a voice service first and the download on this iPhone second. The iPhone has no microphone button in a chat |

Code: `Net/ChatGpt.swift`, `Net/IdToken.swift`, `Net/ChatGptFault.swift`, `Net/Responses.swift`, `App/ChatGptAccounts.swift`, `App/ChatGptSignIn.swift`, `UI/ChatGptView.swift`. Tests: `ResponsesTests` and `ChatGptTests`, against `StandIn/PlanStandIn.swift`, and `ChatGptUITests`.

### What the pages leave open

| Open | What Caboose does |
|---|---|
| Phones are not mentioned | It uses the route as described. If OpenAI refuses, the card says so and quotes the reason |
| How much a model reads at once | It assumes 128,000 tokens, or takes what the list says. A request that is too long is refused and not cut, and the number in that error then counts |
| Which models read photos | The first photo settles it, as with any server that does not say |
| A page for a sign-in that cannot come back | None is described, so the page is opened again |
| Training | The app says that OpenAI's terms decide it |

## What an error means

| The service says | Kind | The card |
|---|---|---|
| `openrouter_key_limit`, as 402 or 403 | Limit | The amount, that the account may still have credit, **Change limit** in `full` |
| `openrouter_credits`, as 402 | Credit | **Add credit** in `full` |
| A budget of the account | Limit | |
| 402 with no name | Limit or Credit | The account is asked once |
| Too much at once | Busy | Try again |
| 401 | SignedOut | **Sign in again** or **Paste a new key** |
| 403 with no name | Message | The message was refused, not the key |
| 402 or 429 from a plan | Plan | Its own words are quoted. Mammouth does not document what it sends when its three hours or its credit are used up |
| 403 `EntitlementError` | NoPlan | The key is known and has no plan there. Setup says so on the usage page |
| 403 from a service that keeps models for its own app (OpenCode Go) | Closed | The service lets only its own app use this model. The model is not offered for a day, and chats say why over the message box. The key is not blamed |

A ChatGPT plan has codes of its own:

| ChatGPT says | Kind | The card |
|---|---|---|
| `subscription_sharing_usage_limit_exceeded`, also in the middle of an answer | Usage | **Manage usage**. It can be the limit of the plan or of Caboose, and no time is named |
| `subscription_sharing_user_not_eligible` | NotCovered | The account cannot be used in other apps |
| `..._usage_unavailable`, `..._user_unavailable`, 503 | Later | Still signed in, try again |
| No permission for the plan | PlanOff | **Continue with ChatGPT** |
| `subscription_sharing_invalid_user`, or 401 with a fresh token | Refused | With the id of the request. The sign-in is kept |
| 403 with another code or with none, such as for a region | Refused | What OpenAI said, with the id of the request |
| `subscription_sharing_unsupported_capability` | none | The part it does not take. A photo or the tools are then left out as for any server |

The kind and the id of the server are kept in the row (`Fault.service`), so the buttons are right after a restart. Any other server keeps the general texts of `Rh`. The message is kept in every case, and no other server gets it without a tap.

An answer that [Ask another model](queue-and-ladder.md#ask-another-model) asked for leaves the same card in its place. The first answer stands above it. The row also names the model that was asked, see [Answers asked for after a first one](background-answers.md#answers-asked-for-after-a-first-one). Its buttons are for the server that was asked: **Try again** asks that model again, and **Ask another model** opens the list. The usual server stays as it is.

## Requests that differ

| Topic | Sent | To |
|---|---|---|
| Pictures | `/v1/images` with model and prompt only, since sizes differ by model. A picture to change goes into `input_references` | OpenRouter |
| Voice | A voice the list names for that model, or none | OpenRouter |
| Cache marks | `cache_control` on the system prompt and on the last answer before the newest message, and one on the request during tool rounds | Claude models at OpenRouter |
| Cost | Nothing. `usage.cost` is added up for a turn and shown under the answer only when it was sent | Any server |
| User agent | `Caboose/<version> (Android)` or `(iPhone)`, never a library's name | Any server |
| Session | The id of the chat in `x-opencode-session`, as a header and never in the prompt: the same bytes on every request of a chat, a new one after the model changes or the chat is compacted. A look or a key check, which belongs to no chat, sends `caboose`. Without it OpenCode answers 400 before it reads the key | OpenCode Go |
| Key check | `/v1/usage`, since the model list answers without a key. 401 is a bad key, 403 a key without Go | OpenCode Go |

Marks are added when a request is written and are never stored. Taking them away gives the same bytes as before, so the [prefix](context-engine.md) stays stable, and a mark that moves with the chat leaves the text before it alone. Every other server gets the body it always got.

## The example

`ExampleChat` draws fixed words with `StepsView`, `GateCard`, `Receipt` and `Markdown` of the real chat. It has no model, tool, database or preferences in reach, and `ExampleTest` keeps it so. Nothing of it can be in the history, the Library, memory or a backup.

## Where more plugs in

| Next | Place |
|---|---|
| What a home server says about itself | `HomeServer.find` returns `Found` with the address and its list. `net/HomeProgram.kt` says which program it is, and `HomeGuide` in `ui/ServicesUi.kt` holds the instructions for each |
| A connect link from Roundhouse | `Connect` in `ui/Setup.kt` takes an address and a key |

## Tests

| Test | Shows |
|---|---|
| `OpenRouterTest` | Challenge, limit, state, the listener, the exchange, pasted codes, a sign-in that waits |
| `ChatGptTest` | The page, every way back, identities that are not signed or not ours, renewal by many at once and under a stop, every end of a sign-in, signing out, and requests against a stand-in that rotates tokens |
| `ResponsesTest` | The cases in `src/test/resources/chatgpt.json`: requests, streams, errors, the list. They are there for both apps and were written from the pages, not recorded |
| `ServicesTest`, `HomeServerTest` | Paths, jobs, starting model, usual ports |
| `ServiceFaultTest` | Every row above, cost, pictures and voices |
| `OpenCodeGoTest` | Against a stand-in that answers 400 without the session or with a library's agent: the session and agent on every request and the same bytes per chat, the key check, a free model's 403, a model served only in Responses, formats that are not offered |
| `FreeFormServerTest` | A typed server found with `/v1` and without |
| `ModelsDevShapeTest` | The fields of models.dev and OpenCode, and that unknown stays unknown |
| `CacheMarksTest` | Where marks go, that nothing else changes, and that other servers get none |
| `ServicePagesTest`, one for each flavor | `play` has no page that takes money, also not in shared code |

For a stand-in see `svc_base` in [debug flags](../reference/debug-flags.md).
