---
type: Architecture
title: Service sign-in and plans
description: "How Caboose signs in to OpenRouter, takes the key of a plan, tells limit, credit and a lost sign-in apart, and what it sends differently to a known service."
status: draft
tags: [models, sign-in, security, setup]
---

# Service sign-in and plans

A known service becomes one of the [model servers](model-servers.md), with the same storage, jobs and rules. The design and the sources are in [hosted and home servers](../design/hosted-providers.md). Nothing here was run against a real service. Tests and screens used a stand-in.

## Parts

| Part | Code | Holds |
|---|---|---|
| Service | `net/Services.kt` | Address, list address, paths that differ, the jobs its documentation gives, and for a plan its cost and data text and the site of its key page. `Service.at(url)` finds it from the address of a server, so nothing new is stored |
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

The kind and the id of the server are kept in the row (`Fault.service`), so the buttons are right after a restart. Any other server keeps the general texts of `Rh`. The message is kept in every case, and no other server gets it without a tap.

An answer that [Ask another model](queue-and-ladder.md#ask-another-model) asked for leaves the same card in its place. The first answer stands above it. The row also names the model that was asked, see [Answers asked for after a first one](background-answers.md#answers-asked-for-after-a-first-one). Its buttons are for the server that was asked: **Try again** asks that model again, and **Ask another model** opens the list. The usual server stays as it is.

## Requests that differ

| Topic | Sent | To |
|---|---|---|
| Pictures | `/v1/images` with model and prompt only, since sizes differ by model. A picture to change goes into `input_references` | OpenRouter |
| Voice | A voice the list names for that model, or none | OpenRouter |
| Cache marks | `cache_control` on the system prompt and on the last answer before the newest message, and one on the request during tool rounds | Claude models at OpenRouter |
| Cost | Nothing. `usage.cost` is added up for a turn and shown under the answer only when it was sent | Any server |

Marks are added when a request is written and are never stored. Taking them away gives the same bytes as before, so the [prefix](context-engine.md) stays stable, and a mark that moves with the chat leaves the text before it alone. Every other server gets the body it always got.

## The example

`ExampleChat` draws fixed words with `StepsView`, `GateCard`, `Receipt` and `Markdown` of the real chat. It has no model, tool, database or preferences in reach, and `ExampleTest` keeps it so. Nothing of it can be in the history, the Library, memory or a backup.

## Where more plugs in

| Next | Place |
|---|---|
| What a home server says about itself | `HomeServer.find` returns `Found` with the address and its list. `net/HomeProgram.kt` says which program it is, and `HomeGuide` in `ui/ServicesUi.kt` holds the instructions for each |
| ChatGPT | A `Service` with its own sign-in, and one more `ChoiceCard` |
| A connect link from Roundhouse | `Connect` in `ui/Setup.kt` takes an address and a key |

## Tests

| Test | Shows |
|---|---|
| `OpenRouterTest` | Challenge, limit, state, the listener, the exchange, pasted codes, a sign-in that waits |
| `ServicesTest`, `HomeServerTest` | Paths, jobs, starting model, usual ports |
| `ServiceFaultTest` | Every row above, cost, pictures and voices |
| `CacheMarksTest` | Where marks go, that nothing else changes, and that other servers get none |
| `ServicePagesTest`, one for each flavor | `play` has no page that takes money, also not in shared code |

For a stand-in see `svc_base` in [debug flags](../reference/debug-flags.md).
