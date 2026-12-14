---
type: Design
title: Hosted and home servers
description: "How a person who never heard of an API powers Caboose: their own Roundhouse or computer, a sign-in, or a plan they pay for. Ranking, terms, flow, copy, model-list quirks and a build plan."
status: draft
tags: [design, models, sign-in, setup, providers]
---

# Hosted and home servers

Steps 1 to 5 and 7 of the [build plan](#9-build-plan) are built on Android, and the rest is a plan. Step 7, the ChatGPT plan, was built from OpenAI's pages and tried against a stand-in. In the owner's trial with a Plus account the browser came back and chat worked. With a free account OpenAI did not let the sign-in through. How the built part works: [service sign-in](../architecture/service-sign-in.md). Facts were read on 12 December 2026 from the providers' own pages, linked at the end. Apart from that trial no account was made, nothing was signed in to, and no home server was installed on the machine used. So what a service does is read, not tested, and the app was tried against a stand-in. Mock: `design/mocks/hosted-providers.html`. Sibling: [model servers](providers.md).

| Mark | Meaning |
|---|---|
| no mark | Stated by the provider, or read in its source |
| (inferred) | Follows from what was read, not stated |
| unknown | Looked for and not found, or not looked at |

## 1. Recommendation

**The first page asks "Do you have an AI server?". Who has none, or does not know, goes to OpenRouter. For who has one, Roundhouse is the recommended way, and the only marked choice.** The owner decided this on 13 December 2026. ChatGPT stands below them, above the other plans.

### The first page

| Order | Title | Line under it | Leads to | Why here |
|---|---|---|---|---|
| Heading | Do you have an AI server? | It runs the models that answer you. You can add more ways later. | | A person can answer it without knowing a product |
| After a sign-out | Go on with {name} | Enter its key again. | The page of that server | Shown only then, above the rest |
| 1 | No, or I am not sure | Use OpenRouter on the internet. Many models with one account. You pay for what you use, up to a limit you set. | Sign in with OpenRouter | One sign-in and no computer needed |
| 2, marked Recommended | Yes, Roundhouse | Your own computers, joined into one private AI service that you run yourself. | Connect Roundhouse | The same people make Caboose |
| 3 | Yes, on my computer | With Lemonade, Ollama, LM Studio or another program. | My own computer | Free to run and private |
| 4 | Continue with ChatGPT | Needs ChatGPT Plus or Pro, not the free plan. For chats and photos. | Your ChatGPT plan | The wording that OpenAI asks for. Its own row, because it is a sign-in and not a key |
| 5 | I have an AI plan already | Mammouth, Mistral, Gemini and others. | Your AI plan | People look for the name of what they already pay for |
| Quiet lines | See an example, Type an address | | An example, Type an address | For looking around, and for people who know their server |

The page used to ask "How do you want to power Caboose?", with Roundhouse first. A walk through the app as a new person showed that the four answers were product names, and the marked one needs a computer that runs models. Who has none could not tell what to choose.

Android has this page. The iPhone takes over the same words and order for its first run, without the row for ChatGPT until it has that too. Its page for another server, in Settings, keeps its own words, since a person there has a server already.

The table below ranks the work, not the choices on the page.

| Rank | What | Effort for the person | Why here |
|---|---|---|---|
| 1 | Read every model list well | None | Helps every server already in use. Without it OpenRouter shows no pictures or voice, and Ollama shows no photos |
| 2 | OpenRouter | One sign-in | The only service found that has an open sign-in for any app, needs no registration or secret, and does every job: chat, photos, pictures, voice. The person sets a spending limit on the way in |
| 3 | My own computer: Ollama, LM Studio, Lemonade | Two steps | Free to run and private. Caboose already speaks their language. Needs three small readers, not three features |
| 4 | ChatGPT plan | One sign-in | The only large consumer plan whose owner invites other apps in. Chat and photos only, and it needs its own request format. One question must be answered first: does it work from a phone |
| 5 | Guided key: Mistral, Mammouth, Ollama Cloud, Gemini | Copy and paste | No sign-in for other apps was found, but the paid plans include some use of the key |
| 6 | Poe | One sign-in | Uses the points of a Poe plan. The owner must register the app first. Pictures and voice need an adapter |

The home path ranks above ChatGPT because it is smaller and certain. If the phone question is answered well, ChatGPT can move up: far more people have that plan (inferred).

### Plans that cannot be used

| Plan | Why not | What the person can do |
|---|---|---|
| Claude Free, Pro, Max | Anthropic: it "does not permit third-party developers to offer Claude.ai login into their own applications, or to route requests through Free, Pro, Max, or Ultra plan credentials" [A1] | Claude models through OpenRouter, or a separately paid API key [A2] |
| Gemini app, by signing in | Google calls using the Gemini CLI sign-in in other software a violation of its terms [G1], and the Antigravity terms forbid using their sign-in tokens in other tools [G2] | An AI Studio key. AI Pro and Ultra include a monthly API credit [G3] |
| Z.ai GLM Coding Plan | "Strictly limited to use within officially supported tools". Breaking this can freeze the account [Z1] | A normal pay-as-you-go key |
| opencode Go | Made for coding agents that send similar requests, and traffic is watched [O1]. A general assistant does not fit (inferred) | A pay-as-you-go key from the same company |
| Kimi Code, MiniMax M Plan | A key for other tools exists, but both are sold for developers and coding tools [K1][M1]. Whether an assistant is allowed: unknown | Ask the provider. Not offered until then |
| GitHub Copilot | Other apps may use a person's plan through the Copilot SDK [C1], but the SDK runs the Copilot program, which does not run on a phone (inferred), and its sign-in is shown with a server-side exchange | Nothing in Caboose for now |
| Vercel AI Gateway | Signing in for other apps: no sign-in that grants gateway use was found | Paste a key as an own server |

"ZML" is software for running models [Z2], not an account, so it belongs to the home path. The plan of a similar name is Z.ai.

Never done, whatever the gain: use another app's client id, copy a token out of another app, or pretend to be an official client.

## 2. Services compared

| | OpenRouter | ChatGPT plan | Poe | Mistral | Mammouth | Ollama Cloud | Gemini key |
|---|---|---|---|---|---|---|---|
| Plan includes use in other apps | No plan. Credit only | Yes, Plus and Pro [P1] | Yes, plan points [E1] | Yes, Pro and Team have a monthly API allowance [I1] | Yes, $3, $9 or $30 a month by plan, apart from its own chat [H1] | Yes, $60 or $300 of use a month on Pro or Max [L1] | Only as a credit: $10, $40 or $100 a month by plan [G3] |
| Way in | Sign-in, PKCE | Sign-in, PKCE | Sign-in, PKCE | Key | Key | Key | Key |
| Register the app | No | No, for open source apps [P2] | Yes, by form | No | No | No | No |
| Secret or own backend | No | No | No | No | No | No | No |
| Way back to the app | `https` or a local address [R1] | Local address only: `http://127.0.0.1` with any port [P3] | Registered address. App scheme: unknown | None needed | None needed | None needed | None needed |
| Same API as today | Yes. Pictures use another path | No. Responses API only [P4] | Yes. Pictures and voice go through chat | Yes | Yes | Yes | Yes, but the path has no `/v1` |
| Pictures, hearing, speaking | All three | None [P5] | Through chat, not the usual paths | No pictures on the usual path (unknown), both voice jobs | Pictures only inside a chat answer [H2]. Voice: not documented. Caboose offers chat only | Unknown | Pictures yes, voice unknown on this path |
| Repeated prompt costs less | Yes for most. Claude needs a marker in the request [R2] | Unknown | Price list shows a lower cached price | Unknown here | Not documented. Caboose claims nothing | Unknown | Own cache feature |
| Price | $0 a month, 5.5% card fee, at least $0.80 [R3] | Plus or Pro | Poe plan | Pro $14.99, Team $24.99 a month before tax [I1] | 12, 24 or 72 euro a month with VAT [H1] | Pro $20, Max $100 a month [L1] | Pay as you go, at least $5 to start [G4] |
| Free use | Small allowance, then 50 free-model requests a day, 1,000 once $10 was bought [R4] | None found for plain accounts. Two OpenAI pages differ | Unknown | No API use | No | Unknown | Yes, with lower limits |
| Spending limit | Per app, set while signing in | Weekly share per app, set in ChatGPT | Points run out | Monthly cap | A month and 3 hours. The included use stops at $1, $3 or $10 in 3 hours by plan [H2] | Unknown | Cap per tier |
| Empty says | 402 | 429 with its own code | Unknown | 402 | Not documented, so Caboose shows its own words and what the service said | Unknown | Unknown |
| Who may train on it | Off by default at OpenRouter. The model's host depends on a setting, split for paid and free [R5] | The account's ChatGPT setting (not checked for this route) | Model hosts may, in some cases [E2] | Depends on an account switch: some products start on, some off [I2]. Which one the plans use: unknown | Says no [H3]. The companies behind the models may keep messages up to 30 days against abuse [H4] | Says no [L2] | Free use: yes and people may read it, except in the EEA, Switzerland and UK. Paid: no [G5] |
| Age | 18 | Not checked | 13 | Not checked | Not stated | Not checked | 18 |

Hugging Face has the friendliest rules of all for a phone app: no secret, app scheme allowed, device code [F1]. It still ranks low, because a free account has no credit to spend and PRO includes $2 a month [F2]. Groq, Perplexity, xAI, Nous Portal, Requesty, Together, Cerebras and DeepSeek were looked at briefly or not at all. With a plain key they work as an own server.

## 3. What the stores allow

This is a reading, not a ruling.

| Topic | Google Play | Apple | What Caboose does |
|---|---|---|---|
| Using something paid for elsewhere | Allowed. An app may let a person "log in when the app opens and access content paid for somewhere else" [S1] | Rule 3.1.3(b) allows it for services also sold in the app [S2]. Caboose sells nothing, so the fit is unclear | Sign in only. Sell nothing |
| A button to buy credit | Not allowed if the page can lead to payment. Words without a link are allowed: "Go to our website to upgrade" [S1] | Outside the US store, no calls to buy elsewhere [S2] | Store builds say it in words. The `full` build may link |
| Sign-in page that can also sell | Sign-up flows that lead to another payment method are named as not allowed [S3] | Same direction | **Risk.** OpenRouter's page has a credit shop behind it. Ask before release |
| Several sign-in choices | None found | Rule 4.8 asks for a private login when a third party signs people in to the app's own account [S2]. Caboose has no account (inferred: does not apply) | Own server always works without a sign-in |
| Telling people who gets their data | User Data rules, see [Play policy](../reference/play-policy.md) | Rule 5.1.2(i): say where data goes, "including with third-party AI", and get a clear yes [S2] | The page before each sign-in says it, and the button says "Agree" |
| Reporting bad answers | Needed in the app [S4] | Rule 1.2, for apps that create content with AI [S2] | "Report this answer" exists on Android |
| Permission of the service | None found | Rule 5.2.2: show on request that the service allows it [S2] | Keep the linked pages. This also rules out the plans in section 1 |

OpenAI asks for a **Manage usage** link near its plan [P6]. That page can also turn on paid credit, so it pulls against the rule on buttons. This needs an answer before a store release.

## 4. Words

The app says "server" for anything with an address, and that stays in Settings. A person who signs in to OpenRouter does not think of a server, so the first run avoids the word.

| Word tried | Could be read as | Verdict |
|---|---|---|
| Provider | A phone or internet company | No |
| API, endpoint, key | Nothing at all. "Key" can be the backup passphrase, which Caboose also calls a key | "Key" only on the page that fetches one, with "It works like a password" |
| Account | An account with Caboose | Only with a name: "your OpenRouter account" |
| AI service | A company that answers | Yes, for hosted ones, in sentences |
| My own computer | The machine at home | Yes |
| Server | A machine someone runs | Yes, in Settings, and for "Type an address" |

This is a desk test only. Five people who do not build software should try screens 1, 2 and 6 before the copy is fixed.

## 5. The flow

```mermaid
flowchart TD
  A[Do you have an AI server?] --> B[No: Sign in with OpenRouter]
  A --> R[Yes, Roundhouse, recommended]
  A --> D[Yes, on my computer]
  A --> C[I have an AI plan already]
  A --> E[Type an address]
  A --> X[See an example] --> A
  R --> P[Address and key, each with Paste] --> H
  B --> F[Cost, limit, what leaves the phone]
  F --> G[Their page in the browser]
  G --> H[Ready: what works, which model]
  D --> I[Let the phone in, type the address]
  I --> J[Recognised by its answer, one note if needed]
  J --> H
  C --> K[Cost and data, open the key page, copy, paste] --> H
  E --> L[Address and key] --> H
  H --> M[Restore a backup, then the first message]
```

The page holds five choices and scrolls on a small phone and at large text.

**See an example** opens a short chat with fixed words: a question, two steps, an approval to answer and the result. It is drawn with the parts of the real chat and has no model, tool or storage behind it. It says that it is an example above, at the answer and at the end.

### Roundhouse in one tap

Today a person copies an address and a key. Both fields have **Paste**, and a wrong address or key says which of the two it was. Nothing from a Roundhouse makes it shorter yet. What would:

| Piece | What Roundhouse would need | What Caboose would do |
|---|---|---|
| A connect link | A page on the machine, behind its own sign-in, that shows `is.roundhouse.caboose://connect?address=...&code=...` | Open on the link, show the address and ask before it connects |
| The same as a QR code | The page draws it. The phone's camera app reads it, so Caboose needs no scanner | The same |
| A code, never the key | A path that trades a code for a key once. It ends after a few minutes and names the key after the phone, so it can be ended alone | Trade it, seal the key |

A key in a link or a picture would stay in the history of a browser or in the photos. This is a design. Nothing in the app assumes it.

### Sign-in by type

| Type | Steps | How it comes back |
|---|---|---|
| OpenRouter | Page with cost and limit, browser, back | Caboose listens on a local address of the phone while the browser is open. If that fails, OpenRouter can show a code to paste, good for 10 minutes |
| ChatGPT | Same | Same listener. OpenAI gives the app its own id during the first sign-in. Caboose must check the signed identity answer, and keep the id for the next time |
| Guided key | Button to the exact page, then **Paste key** | The clipboard is read once, on the tap. The key is checked with the model list, which costs nothing |
| Own computer | Section 6 | |

A browser tab must stay the system's own (Custom Tab, or the sign-in sheet on iPhone), never a page inside the app, so the person can see the address and Caboose never sees the password. The local listener takes one request, checks `state`, uses PKCE, then closes.

### Cost before the first message

- Say how it is paid, and where it stops, before the browser opens.
- OpenRouter takes a `limit` in the sign-in address, which fills in the limit of the new key. The person can still change it there [R1]. The choices are $5, $10 and $25, with $10 picked.
- After an answer, show the cost the service reports. Never an estimate with no source.
- "Automatic" is `openrouter/auto`. It picks a model per message, weighs what is cached [R6], and needs no list of names inside Caboose.
- Not built: free models under "See how to lower the cost", with two plain lines: "50 requests a day" and "The companies that run them may learn from what you write." One message can take several requests.

### States and copy

| State | Text | Actions |
|---|---|---|
| Limit for Caboose reached | "Caboose reached its $10 limit" / "Your OpenRouter account still has credit. Raise the limit for Caboose, then try again. Your message is kept." | `full`: **Change limit**, **Try again**. Stores: **Try again**, **Use another** |
| Account empty | "No credit left on OpenRouter" / "You can add credit on the OpenRouter website. Your message is kept." | **Try again**, **Use another** |
| A plan takes no more | "Mammouth takes no more for now. Try again later." and what the service said | **Try again**, **Use another server** |
| Usage limit | "ChatGPT usage limit reached" / "This can be the limit of your plan, or the one that is set for Caboose. ChatGPT shows which it is. Caboose does not know when it starts again. Your message is kept." OpenAI asks apps not to say that the whole plan is empty | **Manage usage**, **Try again**, **Use another server** |
| Sign-in refused | "Not signed in" / "ChatGPT did not take the sign-in. The reason can be the plan: this needs ChatGPT Plus or Pro, and the free plan does not work. If you have one of them, start again." with the code of OpenAI in small text | **Continue with ChatGPT**, **Choose another way** |
| Plan does not cover it | "This ChatGPT account cannot be used here" / "ChatGPT does not allow this account or workspace to be used in other apps. OpenAI names the Plus and Pro plans for it. Your message is kept." | **Try again**, **Use another server** |
| Signed in without the plan | "Your ChatGPT plan is not in use yet" / "You are signed in, but Caboose may not use your plan yet. Continue with ChatGPT and allow it there, or use another server. Your message is kept." | **Continue with ChatGPT**, **Use another server** |
| Sign-in ended | "Signed out" / "Sign in to ChatGPT again. Your chats are safe. Your message is kept." | **Continue with ChatGPT**, **Try again** |
| Key refused | "Mistral refused this key" / "It may have been deleted on their page." | **Get a new key** |
| Came back without saying yes | "Not signed in" / "Nothing was changed." | **Try again** |
| Paste holds no key | "That does not look like a key" / "Copy it again on the key page." | **Open Mistral** |
| Service is down | "OpenRouter is not answering" | As today: the message waits |

OpenRouter reports both the app limit and an empty account as 402 and names which one it was [R4]. **Use another server** lists servers already added. With none it is **Add another server**. Caboose never moves a message to another server by itself, as decided in [model servers](providers.md).

### Several at once, switching, signing out

Nothing new is needed. Each service is one row under Servers and each job may have its own. Someone with a ChatGPT plan adds OpenRouter for pictures and voice. Changing the chat server is the existing choice on the Chat job, and costs one fresh read of the open chat.

**Sign out** removes the sign-in from the phone and, for ChatGPT, ends it at OpenAI too. OpenRouter's key stays alive on its website until deleted there, so the page says so and links to that key (`full`) or names the place (stores).

### Chat only

With the ChatGPT plan, or a small model at home, there is no picture mode, no microphone, no Read aloud and no Live tab. Settings says once: "Pictures and voice need another service." with **Add pictures and voice**. No greyed buttons.

### Kept on the phone

Keys, refresh tokens and the id of this installation are sealed like server keys today and left out of backups. A restored phone lists the service and says "Sign in again". Logs carry no address with a code in it.

## 6. My own computer

One path for every program. Two steps, then Caboose works out what it talks to.

1. Let the phone in: one setting in the program.
2. Type the computer's address, or tap **Look for it on this Wi-Fi**.

With no port typed, Caboose asks the usual ports at that one address: 13305, 11434, 1234, 8080, 1337, 8000, 5001. It takes the first in this order that answers with a model list.

| | Ollama | LM Studio | Lemonade |
|---|---|---|---|
| Address | `:11434/v1`, no key | `:1234/v1`, key off at first | `:13305/v1`, key only if one was set |
| The one setting | Settings: **Expose Ollama to the network** [L3]. With no app: `OLLAMA_HOST=0.0.0.0:11434` | Developer, Server Settings: **Serve on Local Network** [N1] | `lemonade config set host=0.0.0.0` [D1]. A switch in its app: not found |
| Plain chat with tools, as it is today | Yes | Yes, for models trained for tools | Yes, for models labelled so |
| Its list says | Names only | Names only | Nearly all: kind, photos, tools, context |
| Better answer from | `/api/tags`, one call, loads nothing | `/api/v1/models`, one call, loads nothing | The same list. The real context only from `/v1/health`, once loaded |
| Trap | Forgets silently, below | The loaded context can be far below the model's largest. Its own example: 4,096 of 262,144 [N2] | None found |
| Pictures, hearing, speaking | Both speech paths. Pictures: none listed | None listed | All, on the usual paths |
| Needs | A reader and one warning | A reader | A few lines for `labels` |

**The trap in Ollama.** Without a setting, the room for a chat follows the graphics memory: 4k below 24 GiB, 32k up to 48 GiB, 256k above [L4]. When a chat is longer, Ollama drops the oldest messages and answers as if nothing happened. Only its debug log says so [L5]. The OpenAI path has no field to change it. Caboose sends a system prompt and tools with every message, so a home computer meets this early (inferred). What to do:

- Before use, ask `/api/ps` for the context of the loaded model. It loads nothing. If no model is loaded, the first message loads it before the prompt is built, with a request that does nothing else.
- Treat that number as the window, so Caboose shortens the chat itself instead of losing the start.
- At 16,384 or below, where Caboose starts to leave things out, show one note with the exact setting. Ollama advises 64,000 for agents [L4], but its own default on many computers is lower, so a note there would be shown to nearly everybody.

### The others

| Program | Matters | What Caboose needs |
|---|---|---|
| llama.cpp server | Yes, many programs are built on it | Nothing for the list: it already uses the field names Caboose reads. Optional: the real context from `/props`. It refuses a chat that is too long, so nothing is lost silently |
| Jan | Some | Nothing. Setting: Local API Server, **Server Host** `0.0.0.0` |
| LocalAI | Some | Optional: `/v1/models/capabilities`, which gives what the plain list lacks |
| vLLM | Work and experts | Read `max_model_len`. Tools work only when the server was started with two extra options |
| KoboldCpp | Few | Nothing |
| Open WebUI | It is a chat app in front of a server | Connect to the server behind it. Its own API was not checked |

### Reaching it

| Topic | Today | Needed |
|---|---|---|
| Plain `http` at home | Both apps allow it | Nothing. With no scheme typed and a home address, try `http` first. Today `https` goes first, which always fails here |
| Permission, iPhone | The local network question appears by itself, with a text that fits | If it was refused, say: "Let Caboose use your local network, in iPhone Settings" |
| Permission, Android | None. The app targets 35 | From target 37 the app must ask for `ACCESS_LOCAL_NETWORK`, or every home server stops [S5]. Put this in the plan now |
| Firewall | Not handled | When nothing answers: "Is the program running? Is the setting on? The computer may ask to allow it, choose private networks." The exact wording of each system was not checked |
| Address changes | The server goes silent | Offer **Look for it on this Wi-Fi** on the error |
| Away from home | Not reachable | One line under the server: "Works only on this Wi-Fi. A private network such as Tailscale makes it work anywhere." Never required. Never advise opening a port in the router |

### Finding it

| Way | Reliable | Verdict |
|---|---|---|
| Type the address | Yes | First |
| Listen for Lemonade, which calls out every few seconds on UDP 13305 with its name and address [D2] | For Lemonade. On iPhone, listening to broadcasts may need a special entitlement (not checked) | Android, with the search |
| Ask each device on the Wi-Fi at the known ports | Mostly. Guest networks and firewalls hide devices, and it looks like a scan | Only on a tap, once, home addresses only, small pace |
| mDNS | No. No program of the three was found to announce itself this way | No |
| QR code | Needs something on the computer to draw it | No. None of the programs draws one |

The search lists what it found, such as "Ollama, 192.168.1.20", and connects to nothing until a tap.

## 7. Model lists that say little, or say it differently

### What Caboose did before step 1

| In the list | Caboose reads | When missing |
|---|---|---|
| Kind of model | Top-level `modality` | The whole list counts as names only |
| Photos | `architecture.input_modalities` | Counts as **no** |
| Tools | `supported_parameters` | Unknown, so tools are sent, and the result is remembered per server and model |
| Context | `context_length`, `context_window` or Roundhouse's own field | Unknown, learned from the first overflow error |
| Thinking | `reasoning` | No |

So with a list of bare names:

| Wrongly hidden | Wrongly shown |
|---|---|
| Photos. [Model servers](providers.md) says an unknown model keeps the photo button, but the code answers no on both phones | Embedding, speech and ranking models in the chat picker |
| Pictures, dictation, Read aloud and Live, until a model is picked by hand | Tools with models that cannot use them, until the first failure |

OpenRouter suffers too. Its kind sits inside `architecture`, so Caboose sees names only. Its list also leaves out models that make pictures or sound unless asked with `output_modalities=all` [R7].

### Where each one says it

| Server | Example, shortened | Kind | Photos | Tools | Context |
|---|---|---|---|---|---|
| Roundhouse | `"modality":"text","roundhouse":{"context_min":...}` | `modality` | `architecture` | `supported_parameters` | `context_min` |
| OpenRouter | `"architecture":{"input_modalities":["image","text"],"output_modalities":["text"]},"supported_parameters":["tools"]` | `output_modalities` | `input_modalities` | `supported_parameters` | `context_length` |
| Poe | `"architecture":{...},"supported_features":["web_search","tools"]` | `output_modalities` | `input_modalities` | `supported_features` | `context_length` |
| Hugging Face | `"providers":[{"supports_tools":true,"context_length":1048576}]` | `output_modalities` | `input_modalities` | Per host | Per host |
| Mistral | `"capabilities":{"completion_chat":...,"function_calling":false,"vision":false},"max_context_length":32768` | `capabilities` | `vision` | `function_calling` | `max_context_length` |
| ChatGPT plan | `{"models":[{"slug":"...","display_name":"..."}]}` | All chat | Not stated | Not stated | Not stated |
| Ollama, `/v1/models` | `"id":"...","owned_by":"library"` | No | No | No | No |
| Ollama, `/api/tags` | `"capabilities":["completion","vision","tools"]` | `capabilities` | Same | Same | In `/api/ps`, when loaded |
| LM Studio, `/api/v1/models` | `"type":"llm","capabilities":{"vision":true,"trained_for_tool_use":true},"max_context_length":262144,"loaded_instances":[{"config":{"context_length":4096}}]` | `type` | `vision` | `trained_for_tool_use` | Loaded and largest |
| Lemonade | `"labels":["vision","tool-calling"],"context_length":...,"max_context_window":...` | `labels` | `vision` | `tool-calling` | Both |
| llama.cpp | `"architecture":{"input_modalities":["text","image"]},"meta":{"n_ctx_train":...}` | Text is only its default | `input_modalities` | Not stated | Real one in `/props` |
| LocalAI | `"id":"..."` | In `/v1/models/capabilities` | Same | Same | Not checked |
| vLLM | `"max_model_len":...` | No | No | No | `max_model_len` |
| KoboldCpp | `"owned_by":"koboldcpp"` | No | No | No | No |
| Mammouth | `"id":"...","model_info":{...prices and sizes...}`, read without a key at a second address [H5] | No | No | No | `model_info` |

Other traps:

- The largest context is not the loaded one. Use the loaded one when both are given.
- A claim can be wrong. Templates and older versions differ, so a real failure beats a claim.
- Names hold colons, slashes, dots and file paths. Keep them whole, and show the last part.
- One model can appear under several names. Mistral lists `aliases`: show one.
- LM Studio lists everything downloaded, or only what is loaded, depending on one of its settings. Say "not loaded yet", not "missing".

### Where behaviour differs

| Topic | Seen | Today | Change |
|---|---|---|---|
| Photos | Ollama takes the picture itself, not a link | The picture itself | None |
| Tool calls | In pieces with the id only in the first (LM Studio), or whole (Ollama, inferred) | Joined by position. A missing id is filled in | None. Add recorded tests |
| Thinking | `reasoning_content`, or `reasoning` (Ollama, OpenRouter), or `<think>` in the text | Only the first | Read the second too. Handle tags only at the start of an answer |
| Fields refused | ChatGPT plan refuses `temperature`, `max_output_tokens` and more [P5]. Claude ignores some | Sends few | On a 400 that names a field Caboose added, drop it once and remember |
| Pictures | OpenRouter: `/v1/images` | `/v1/images/generations` | Set the path for OpenRouter. Editing uses another field there |
| Dictation | OpenRouter also takes the usual form | Usual form | None |
| Errors | `{"error":{"message"}}`, `{"error":"..."}`, `{"detail":"..."}`, or inside a running answer | First two and the last | Read `detail`. Give 402 its own text |
| Slow start | A home computer may load a model for minutes | No time limit, with a check that the server is alive | Say "Your computer is starting the model" after 10 seconds |
| Claude through OpenRouter | Repeated text is cheaper only with `cache_control` [R2] | Not sent | Send it when the model is Claude, else a long chat costs far more |

### How to decide, in order

| Order | Source | Cost |
|---|---|---|
| 1 | What the person set by hand | None |
| 2 | What really happened, per server and model: it worked or it failed | None, a side effect of use |
| 3 | What the server's list says, in any known field | One call, made already |
| 4 | The server's own detail page: Ollama, LM Studio, LocalAI | One more call, loads no model |
| 5 | One small test | Only on a tap, with the words "It may start the model" or "It uses a little credit" |
| 6 | Not known | Treated as "maybe": the feature is offered and the first failure settles it |

- A real failure counts only when the error is about that feature. A time-out, 429 or 5xx teaches nothing.
- What was learned ends after a while, as it does for tools today, and when the list changes.
- **Names are not used.** Guessing from names is a word list that goes out of date. A wrong "maybe" costs one failed message with a clear way on. The one gap is an embedding model on a server with bare names: it stays in the picker, below the line "Could not tell what these do".
- "Maybe" fits photos and tools. Pictures and speech still wait for a pick by hand, since there is no model to send to. [Model servers](providers.md) decided that.

**A public list of models, such as models.dev:** MIT licence, 330 services, kept by a community [T1]. It knows hosted models well. It cannot know the context loaded on a computer at home, and the good hosted lists already say the same things. The file is about 7 MB. Fetching it whole tells its owner only that someone fetched it. Verdict: not now. If bare hosted lists become a problem, take a small copy at build time.

### When Caboose is wrong

Screen 10. The row of a model opens **This model can**, with three lines: Read photos, Use tools, Remember a long chat. Each shows Yes, No or Not sure, and where that comes from: "Ollama says yes", "Worked here today", "You chose this". One tap changes it, and that choice wins.

When a feature fails in a chat:

| Failure | What happens |
|---|---|
| Photo refused | "This model could not read the photo" with **Pick another** and **It can, try again**. The photo stays in the message. The button goes away for this model |
| Tools refused | The message is sent again once without tools, and the line under the answer says "This model cannot use tools" |
| Chat too long | Caboose shortens it and sends again, as today |

"Only offer what the server has" still holds: "maybe" is not a no, and it becomes yes or no after one use. Nothing is hidden while the list has not loaded.

A change in what a model can do changes the tools in the prompt, so an open chat is read again once. It must not flip back and forth: one change per chat at most, then the next chat takes it up.

### Recorded answers as tests

One folder per server under the test resources of each app, the same files for Android and iPhone:

| File | Holds |
|---|---|
| `models.json`, `detail.json` | The list and the detail page |
| `chat-tools.sse`, `chat-thinking.sse` | A streamed answer |
| `error-*.json` | Status and body for a bad key, no credit, too long, no photos |
| `expect.json` | What Caboose must conclude: kinds, photos, tools, context, text shown |

One test walks all folders. A new quirk is one new folder. Each file names where it came from: "official example" or "recorded", with the version. No keys, names or addresses. The first set comes from the official examples linked below. Recording against real home servers is open work.

**As built.** Step 1 follows this section for what `/v1/models` says. These things differ. `trained_for_tool_use` counts only as a yes, because LM Studio hands tools to other models too. Rows that name their endpoints are checked against them, which keeps OpenRouter's batch-only models out of chats. llama.cpp gives its real window as `meta.n_ctx`. A missing Lemonade tool label is not a no, and its `context_length` is the largest possible until the model is loaded. [Thinking in the text](../architecture/context-engine.md#thinking-that-comes-as-text) also works when only the closing tag comes. Not built yet: one row for a model with several names, dropping a refused field, and the line for a slow start. Code: [model servers](../architecture/model-servers.md#lists).

## 8. What changes in the app

| Part | Android | iPhone |
|---|---|---|
| List reading with yes, no and not known | `Rh`, `Catalog`, `Router`, `Caps` | `Models.swift` |
| What kind of server it is | New small type: plain, Ollama, LM Studio, Lemonade, OpenRouter, ChatGPT. Found from the answer or set by the sign-in | Same |
| Sign-in | `OAuthEngine` does PKCE already. New: the local listener, and OpenRouter's exchange, which gives a key and no refresh | New, with the system sign-in sheet |
| ChatGPT requests | New writer and reader for the Responses API behind the same events as today | Same |
| Servers | One more field: how it was signed in. Keys sealed as today | Same |
| First run | One new first page. The Roundhouse form moves behind it | Same |

A built-in list of services goes out of date, so [model servers](providers.md) keeps it narrow: a service gets a row only when it has its own way in or its own key page. Caboose holds its address, its key page and its sign-in. It never holds model names, prices of models or claims about what a model can do. Those come from the service. The one exception is the name under which a service picks a model itself: `openrouter/auto`, `mammouth-recommended`.

## 9. Build plan

Size: S is up to a day, M two to four days, L a week or more, for one person and one app. These are estimates.

| Step | What | Size | Needs | Android |
|---|---|---|---|---|
| 1 | Read all known list fields. "Not known" for photos. `reasoning`, `detail` and 402. Recorded tests from official examples | M | Nothing | Built |
| 2 | OpenRouter: local listener, sign-in, limit, all kinds in the list, picture path, marker for Claude | M | 1 | Built |
| 3 | First-run page, "Ready" page, out-of-credit and sign-in-ended cards | M | 2 | Built |
| 4 | My own computer: usual ports, `http` first, readers for Ollama, LM Studio and Lemonade, the Ollama note | M | 1 | Built. Tested with a real Lemonade, Ollama and LM Studio |
| 5 | Guided key page for Mistral, Mammouth, Ollama Cloud and Gemini | S | 3 | Built |
| 6 | ChatGPT trial: does the sign-in come back on a phone, do tools and photos work | S | The owner's own account | Sign-in and chat work |
| 7 | ChatGPT for real | L | 6 went well | Built before 6, against a stand-in |
| 8 | This model can, with **Try it now** | S | 1 | |
| 9 | Look for it on this Wi-Fi. Local network permission when the target moves to 37 | M | 4 | |
| 10 | Poe | M | Registration by the owner | |

The iPhone follows each step with the same test files.

## 10. Risks

| Risk | What softens it |
|---|---|
| A store refuses a sign-in whose site also sells credit | No payment links in store builds. Ask the store before step 3 ships. Own server always works |
| OpenAI's open source route is meant for tools on a computer. No page says phone apps may or may not use it | Step 6, and ask OpenAI. Their mobile guide covers only registered clients with `https` links [P7] |
| OpenAI changes or ends the route | It is one server among others. Chats stay on the phone |
| The phone closes the listener while the browser is in front | Keep it short, and fall back to the code to paste on OpenRouter |
| OpenRouter shows a local address instead of the name Caboose, as its docs say for local callbacks [R1] | Set the key label. Later, an `https` link on the project site that opens the app. That is a static file, not a server |
| A surprise bill | Limit on by default, cost under each answer, no test without a tap |
| People think Caboose is made by OpenAI or OpenRouter | Names in plain text, their button wording, no logos without permission |
| A home server open to the whole Wi-Fi | Say "Anyone on your Wi-Fi can then use it" beside the setting |

## 11. Questions for the owner

Answered on 12 December 2026: Roundhouse is the only marked choice. The own computer is a full choice with Lemonade first. Plans people already pay for are named on the first page. Caboose may hold the address, sign-in and key page of a service. The limit starts at $10.

1. The sign-in page of OpenRouter has a credit shop behind it. Will the store be asked before a store build ships with it?
2. The key page of Mammouth also sells credit, so the `play` build names it in words only. The key pages of Mistral, Gemini and Ollama are linked there. Is that fine?
3. Should Roundhouse get a connect link or a QR code?
4. May the owner's own ChatGPT account be used for the trial in step 6, and will the owner ask OpenAI about phone apps?
5. Should Poe be registered? It needs a form in the owner's name.
6. Store builds with no link to buy credit, only words: agreed?
7. Is Z.ai what was meant by "zml"?

## 12. Not verified

- Any sign-in, any paid request and any home server in action.
- Whether OpenRouter or Poe accept an app scheme as the way back. Not needed with the listener.
- Whether the local listener survives on an iPhone while the sign-in sheet is open.
- Prompt caching and the exact plan list on the ChatGPT route. OpenAI's pages name Plus and Pro in one place and more plans in another.
- Training on the ChatGPT route. The app says that OpenAI's terms decide it.
- How much a model of the ChatGPT route reads at once. Its list does not say, see [service sign-in](../architecture/service-sign-in.md#what-the-pages-leave-open).
- A real key of Mammouth, Mistral, Gemini or Ollama Cloud, and what Mammouth answers when a limit is reached. Its home page says the model companies keep nothing, and its data page says up to 30 days. Caboose repeats the longer one.
- How each of Windows, macOS and Linux words its firewall question.

## Sources

All read on 12 December 2026.

**OpenRouter.** [R1] [Sign-in](https://openrouter.ai/docs/guides/overview/auth/oauth.md). [R2] [Prompt caching](https://openrouter.ai/docs/guides/best-practices/prompt-caching.md). [R3] [FAQ, fees](https://openrouter.ai/docs/faq.md). [R4] [Limits](https://openrouter.ai/docs/api/reference/limits.md). [R5] [Data](https://openrouter.ai/docs/guides/privacy/data-collection.md). [R6] [Auto router](https://openrouter.ai/docs/guides/routing/routers/auto-router.md). [R7] [Model list](https://openrouter.ai/api/v1/models). Also [pictures](https://openrouter.ai/docs/guides/overview/multimodal/image-generation.md), [speech to text](https://openrouter.ai/docs/guides/overview/multimodal/stt.md) and [terms](https://openrouter.ai/terms).

**OpenAI.** [P1] [Quickstart](https://developers.openai.com/siwc/quickstart.md). [P2] [Plan use in open source apps](https://developers.openai.com/siwc/token-sharing-open-source.md). [P3] [Sign-in](https://developers.openai.com/siwc/token-sharing-open-source/sign-in.md). [P4] [Models and requests](https://developers.openai.com/siwc/token-sharing-open-source/models-and-inference.md). [P5] [Limits of the preview](https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations.md). [P6] [Interface rules](https://developers.openai.com/siwc/ui-ux-guidelines.md). [P7] [Mobile apps](https://developers.openai.com/siwc/native-mobile.md). Also [errors](https://developers.openai.com/siwc/token-sharing-open-source/errors-and-recovery.md) and the [walkthrough](https://developers.openai.com/cookbook/articles/sign-in-with-chatgpt).

**Anthropic.** [A1] [Legal and compliance](https://code.claude.com/docs/en/legal-and-compliance.md). [A2] [API is paid apart](https://support.claude.com/en/articles/9876003).

**Google.** [G1] [Gemini CLI terms](https://geminicli.com/docs/resources/tos-privacy/). [G2] [Antigravity terms](https://antigravity.google/terms). [G3] [Plans and API credit](https://aistudio.google.com/docs/google-ai-plans.md). [G4] [Billing](https://aistudio.google.com/docs/billing.md). [G5] [API terms](https://ai.google.dev/gemini-api/terms). Also the [key page](https://aistudio.google.com/apikey) and [OpenAI-style requests](https://aistudio.google.com/docs/openai.md).

**Other services.** [E1] [Sign in with Poe](https://creator.poe.com/docs/external-applications/sign-in-with-poe). [E2] [Poe terms](https://poe.com/tos). [I1] [Mistral pricing](https://mistral.ai/pricing). [I2] [Mistral terms](https://legal.mistral.ai/terms). [H1] [Mammouth pricing](https://mammouth.ai/pricing). [H2] [Mammouth API](https://info.mammouth.ai/docs/api-quick-start/) and [its limits](https://mammouth.ai/mammouth-api). [H3] [Mammouth](https://mammouth.ai/). [H4] [Mammouth and the model companies](https://info.mammouth.ai/docs/privacy-with-model-providers/). [H5] [Mammouth, public list](https://api.mammouth.ai/public/models). [L1] [Ollama pricing](https://ollama.com/pricing). [L2] [Ollama Cloud](https://docs.ollama.com/cloud). [F1] [Hugging Face sign-in](https://huggingface.co/docs/hub/oauth). [F2] [Hugging Face pricing](https://huggingface.co/docs/inference-providers/pricing). [Z1] [Z.ai usage policy](https://docs.z.ai/devpack/usage-policy.md). [Z2] [ZML](https://zml.ai). [O1] [opencode Go](https://opencode.ai/docs/go). [K1] [Kimi Code membership](https://www.kimi.com/code/docs/en/kimi-code/membership.html). [M1] [MiniMax M Plan FAQ](https://platform.minimax.io/docs/m-plan/faq.md). [C1] [Copilot SDK sign-in](https://docs.github.com/en/copilot/how-tos/copilot-sdk/setup/github-oauth). [T1] [models.dev](https://models.dev).

**Home servers.** [L3] [Ollama FAQ](https://docs.ollama.com/faq). [L4] [Ollama context length](https://docs.ollama.com/context-length). [L5] [Ollama `server/prompt.go`](https://github.com/ollama/ollama/blob/main/server/prompt.go). [N1] [LM Studio on the network](https://lmstudio.ai/docs/developer/core/server/serve-on-network). [N2] [LM Studio model list](https://lmstudio.ai/docs/developer/rest/list). [D1] [Lemonade configuration](https://github.com/lemonade-sdk/lemonade/tree/main/docs/guide/configuration). [D2] [Lemonade beacon](https://github.com/lemonade-sdk/lemonade/blob/main/src/cpp/server/utils/network_beacon.cpp). Also [llama.cpp server](https://github.com/ggml-org/llama.cpp/blob/master/tools/server/README.md), [LocalAI routes](https://github.com/mudler/LocalAI/blob/master/core/http/routes/openai.go), [vLLM tools](https://docs.vllm.ai/en/latest/features/tool_calling.html) and [KoboldCpp](https://github.com/LostRuins/koboldcpp).

**Stores and phones.** [S1] [Play billing questions](https://support.google.com/googleplay/android-developer/answer/10281818). [S2] [App Review Guidelines](https://developer.apple.com/app-store/review/guidelines/). [S3] [Play payments](https://support.google.com/googleplay/android-developer/answer/9858738). [S4] [Play, AI content](https://support.google.com/googleplay/android-developer/answer/13985936). [S5] [Android local network permission](https://developer.android.com/privacy-and-security/local-network-permission).
