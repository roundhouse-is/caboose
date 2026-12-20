---
type: Design
title: Model servers
description: "How a person adds more than one model server and picks which one does each job, with states, copy, data model, migration and slices."
status: draft
tags: [design, models, routing, settings, offline]
---

# Model servers

The first slice of section 14 is built: see [model servers](../usage/model-servers.md) for what it does and [the architecture page](../architecture/model-servers.md) for how. Slices 2 and 3 are a draft. The owner's decisions are in section 16, and the rest of the page follows them. "Provider" and "model server" mean the same thing here; the app says "server". Mock: `design/mocks/providers.html`. Siblings: [model selection](../architecture/model-routing.md), [queue and second answers](../architecture/queue-and-ladder.md), [features follow the server](../usage/capabilities-follow-the-server.md).

## 1. Shape

**One server does everything. Any single job can have a server of its own, and a path of its own when that server is unusual. Server names show only when there are two or more.**

- With one server a person sees an address, a key and the models. The rest stays out of sight until asked for.
- The main server is the first one. A job without a server of its own runs there and says "Same server".
- The jobs are separate. Chat, images, speech to text, text to speech and decisions each move alone. Nothing treats some of them as a group.
- Decisions are one job like the others. The decision API is used when the server with that job has it.
- The chat model is one setting for all chats, so the database does not change.

### Structures compared

| Structure | For | Against | Verdict |
|---|---|---|---|
| A. Two sections, Providers and Models (the starting idea) | Clean split. Any job, any server | Two places to look at with one server. An unset job has no clear owner | Right model, wrong layout |
| B. Server first: each server page holds its own chat, image, speech and decision model | Easy to build. All about one server in one place | "What draws my images?" means opening every server. Two servers with an image model need an order of preference, and that is a hidden fallback | Rejected |
| **C. One main server plus exceptions** | Short. Matches how people think of it: one server, and perhaps another for one thing | Moving everything to a new server means changing the address of the main one | **Chosen by the owner** |
| D. Servers on top, jobs below, each job names its server | Nothing follows anything unseen | Every job has to name a server, also for a person who never thinks about it | Its layout is kept, its rule is not |

## 2. What happened before the first slice

Read in the code for this page.

| Area | Before |
|---|---|
| Server | One address and one key in `Settings`. Both must be set, so a server without a key cannot be used |
| Choices | Chat, image, speech to text, text to speech and voice. A model picked inside a chat also became the default for new chats |
| Kinds | `parseModels` reads `modality`. Since [step 1 of hosted servers](hosted-providers.md#9-build-plan) it reads the fields of other servers too. A missing value counts as text, so on a list with names only every model is a chat model and images and speech are hidden |
| Decision models | Aliases that state no kind count as text too. On the gateway read for this page, five decision aliases state no kind, so the chat pickers would offer them |
| Default `auto` | It is a model name, not a feature of Caboose. Not every server has it, so it counts as a guess until a person types it. Without it the only chat model there is used, and with several a person chooses |
| Missing model | A saved image or speech model that is gone is replaced by the first of its kind, with no message |
| Model list | Kept in memory only. Until it loads, nothing is hidden, so the tools offered to a chat may differ before and after |
| Wrong address | A page that answers but is not a model server reads as "Cannot reach" |
| Plain `http` | Allowed. Setup adds `https://` when no scheme is typed |
| Backup | Holds the model names, not the address and never the key |

## 3. Jobs

Every place in the app that asks a model for something.

| Job | What uses it now | Model today | Own choice? | If not chosen |
|---|---|---|---|---|
| Chat | Chat turns | One model for all chats | **Yes, in Settings** | `auto`. Without it the only chat model of the server, or asked for when there are several |
| Images | Image mode, the draw tool, new takes | `imageModel` | **Yes, in Settings** | First image model on its server |
| Speech to text | Dictation, Live | `sttModel` | **Yes, in Settings** | First of its kind on its server |
| Text to speech, with voice | Read aloud, Audio mode, Live | `ttsModel`, `ttsVoice` | **Yes, in Settings** | First of its kind on its server |
| Decisions | Is a research question vague, does a mail fit a rule, which tools a message needs | `decision`, else the first decision model by id | **Yes, in Settings** | The decision model of its server |
| Small jobs | Shortening long chats, research plan and notes, helpers, mail rules, skill improvements, skill tests | The alias a Roundhouse has for them, else the chat model | **Yes, under More jobs** | Same rule, on the server of the Chat job |
| Reading pictures | A photo when the chat model cannot see | `vision` if listed | **Yes, under More jobs** | Same rule, on the server of the Chat job |
| Live voice | The answers in Live | The chat model | **Yes, under More jobs** | Same rule, on the server of the Chat job |
| Second opinion | Ask another model | None until chosen | **Yes, in Settings** | Its own server, like any job |
| Timetable runs | Scheduled work | `background`, else the default chat model | No, follows Chat | |
| Research report | The writing step | The chat model | No, follows Chat | |
| Message drafts, "say it in words" in Timetable | One short text | The default chat model | No, follows Chat | |
| Chat titles | First words of the first message | No model | Never shown | |
| Web search | A search tool on the phone | No model | Never shown | |
| Embeddings | Nothing uses them | None | Never shown | |

Live needs three jobs: speech to text, Live voice and text to speech. They may be on different servers.

Nowledge Mem, mail and MCP servers are not model servers and keep their own screens.

## 4. Screens and states

### With one server

The section is **Models**. One row shows the host name, the lamp and the model count, and opens the page with the address and key. Below it each job has a row with its model. Tapping one opens the models of the server for that job. No server name appears beside a model, in the chat or in any error.

### A server for one job

The model list of a job has one more way on: **Server and path**. It opens the page of that job.

| Part | What it has |
|---|---|
| Server | The servers as a choice of one. The main one reads "Same server" with its name below. One that lists no model for the job is greyed and says so. **Add a server for this** opens the form for this job only |
| Model | The same picker |
| Advanced, closed | The path, filled with the standard one, **Test and save**, and **Use the standard path** once it or the typed text differs |

| Job | Standard path | What the test does |
|---|---|---|
| Chat | `/v1/chat/completions` | Sends "Reply with OK" |
| Images | `/v1/images/generations` | Makes one picture |
| Images, to change one | `/v1/images/edits` | Asks with a form that holds no picture |
| Speech to text | `/v1/audio/transcriptions` | Sends half a second of silence |
| Text to speech | `/v1/audio/speech` | Speaks one word |
| Decisions | `/v1/systemone` | Asks one fixed question |

A path belongs to the job on that server. It starts with a slash and has no `?`, `#`, space or `..`. It is kept only when the test worked. A new address of the server puts all its paths back to the standard ones.

### What a second server adds

| Place | Change |
|---|---|
| Settings | One row per server. A job shows a server name under its model only when chats run on another server, such as "Studio" |
| Errors | Name the server: "Cannot reach Studio." |

Removing the second server brings back the simple view.

### Add a server

1. Address and optional key, then **Check**. Nothing is saved yet.
2. The result, in the words of the table below.
3. Name, filled with the host name.
4. **Use it for**: a tick per job the server can do. Ticked at the start: jobs no other server does. Each row says who does it now.
5. **Add**.

Opened from a job's page, the form asks about that job only. If the server does not list `auto` and has several chat models, first-run setup asks for one before it goes on.

| Check result | Text |
|---|---|
| Full list | "Connected, 9 models" / "Lists: chat, images, decisions." / "Does not list: speech to text, text to speech." |
| Names only | "Connected, 3 models" / "Chats use {model}." Other jobs stay hidden: "Your server does not say which model makes pictures or speaks. Name one in Settings, Server, if it has one." |
| No list (404 or 405) | "It answers, but has no model list" / "Type the model names yourself." |
| Empty list | "Connected, no models" / "Add a model on the server, then check again." |
| Key refused | "The server refused this key" |
| Key needed, none typed | "This server needs a key" |
| Not a model server | "No model server at this address" / "Something answered, but not with a model list." |
| No answer | "Cannot reach this address". With no scheme typed, also: "Only https was tried. A server at home often uses http." |
| Name unknown | "No server has this name. Is this phone on the right network?" |
| Already added | "You already have this server" with **Open** |

"Lists" is the honest word: it is what the server says, not something Caboose proved. **Test with a short message** sends "Reply with OK" to the typed model. It runs only on a tap.

**Presets: only the way in.** For a service Caboose may hold its address, its sign-in and its key page, and say what its owner says about cost and data, with the source in [Hosted and home servers](hosted-providers.md). It never holds model names or prices of models, which come from the list. The one exception is the name under which a service picks a model itself, such as `openrouter/auto`, used only while the list has it. A service gets a place only when it has its own sign-in or its own key page. Any other server needs an address and a key, and the check reads the rest. On the first page Roundhouse comes first and is the only one marked as recommended.

Address rules: outer spaces, a final slash and a final `/v1` are dropped, because Caboose adds `/v1` itself. Any other path stays. With no scheme typed, `https://` is tried. If that fails, **Use http instead** appears.

### A server's page

Status, name, address, key, **Save and check**, what it offers, what it is used for, **Remove this server**. Removing the main one promotes the next. With only one server the last action is **Sign out**, as today. There is no on and off switch: a server with no job and no chat is not contacted, so a switch would add a state with no use.

### More jobs

Not built. Small jobs, Reading pictures, Live voice. Each row shows the model in use and "Default" when the person has not chosen. A picker starts with **Default**. The word "auto" is not used for this, because it is a model name.

### Accessibility and large screens

| Topic | Rule |
|---|---|
| Targets | Every row, tick and text action is at least 48 dp high, also Edit and Cancel on a queued message |
| 200% text | The model and server drop below the label. Two buttons side by side become a column. Names wrap and are never cut |
| TalkBack, server row | "Studio. Not answering. Images need it. Button." |
| TalkBack, job row | "Image model. local-draw, Studio. Button." One stop per row |
| TalkBack order | Title, servers, jobs, More jobs, Add another server. On a job's page: servers, model, Advanced |
| Status | A check result is announced politely. A lamp always has words beside it |
| Light and dark | Existing tokens only. Small text uses `text-2`, since `text-3` is weak on paper |
| Wide window | Where the split rule in [adaptive layouts](../architecture/adaptive-layouts.md) allows it, the server page, More jobs or a picker opens beside the Settings list. Otherwise the single column of at most 720 dp stays |

## 5. Naming a model

| Question | Answer |
|---|---|
| Identity | Server id plus model name. The same name on two servers is two choices |
| Shown | The name alone with one server; name and server with more |
| Stored | Two fields, never one joined string. Model names may hold any character |
| `auto` | A name its server offers. Caboose never chooses between servers. `auto` on Home stays on Home |
| The server has answered without `auto`, and nobody typed it | `Jobs.use`: the service's own word for "pick one for me", else the only chat model, and nothing is said or kept as a choice. With several nothing is sent, because no name is better than another. Setup, a restored backup and a changed address go the same way. The cases are in `chat-models.json`, for both apps |
| Ask another model | The server of the job Second opinion, else the one of the model that is picked |
| A picked model is gone from the list | The job uses the first of its kind on the **same** server and says so: "local-draw is not listed. Using image for now." The choice is kept. A missing chat model is not replaced: "Your server does not list local-large." |

## 6. Chats and the chat model

There is no model or server per chat. All chats use the Chat job in Settings, also the open ones and those that had a model of their own in an older version. The header has no model. **Who wrote this** in the menu of an answer says which model gave it.

A change in Settings raises a chat's `epoch` at its next turn, so each chat is read again from the start once. Features may use another model for their own work by their own rule: Research, the Timetable, Live, and Ask another model for one answer.

What keeps the prefix stable:

- The server's name, address, paths and state never go into the system prompt, the tools or the message tail.
- The frozen system prompt of a chat is not rewritten when the server changes.
- What a chat may use is worked out from the last good model list, saved on the phone. A server going up or down changes nothing in the prompt.
- Adding a server changes no open chat. Moving or removing the Images job can add or drop the draw tool, which costs one fresh read. That follows from a choice the person made.

| Event | Open chat |
|---|---|
| Renamed | Nothing changes but the label |
| New key | Next turn uses it |
| New address | Next turn goes to the new address. Its cache may be cold, and what was learned per address starts again |
| Chat job moved to another server | Next turn goes there. Messages that wait go there too |
| The chosen model is not listed | "Your server does not list local-large." with a way to Settings |
| Nobody chose a model and the server has several, without `auto` | "Choose a chat model for your server." with **Choose**, which opens the list. Settings says "Not chosen" |
| A reply is running | It ends with the details it started with |

## 7. Decisions

One client replaces the three copies of the request in `Sensor`, `ResearchPrep` and `GatewayJudge`.

| Step | Rule |
|---|---|
| 1. Decision API | Used when the job's model is flagged as a decision model in the list, or was typed by hand and passed the test |
| 2. Chat model | Used when step 1 does not exist. The Small jobs model gets the same question and must answer `yes`, `no` or `unsure` in a fixed format. This is not a score, so the score limits do not apply to it |
| 3. Last fallback | What the feature does with no answer, below |

| Feature | Step 1 | Step 2 | Step 3 |
|---|---|---|---|
| Is the research question vague | Yes | The model for short jobs decides while it writes its questions, as now | Go to the plan |
| Does a mail fit a rule in plain words | Yes. A middle score goes to step 2, as now | Yes or no | Late: tried again for 24 hours. No model at all: the rule does not run |
| Which tools a message needs that its chat lacks | Yes, within 3 seconds, as now | Not used | Word rules, and the chat model can ask for more tools itself |

What counts as having it:

| Evidence | Meaning | Shown as |
|---|---|---|
| The list flags a model with `roundhouse.caps.decision` | The server says so | "Lists: decisions" |
| A well-formed answer from `/v1/systemone` | It works | "Decisions: worked, today 09:14" |
| 404, 405 or 501, or an answer Caboose cannot read | Not there. Step 2 for 24 hours, then one more try | "Decisions: listed, but did not work" |
| Timeout, 429 or 5xx | Says nothing about the API. Step 3 for this one question | Nothing |

Caboose does not probe servers that say nothing about decisions. A person can type a model name on the Decisions row of a server without a full list. Caboose then sends one fixed question with no private text and saves the choice only if the answer is well formed.

A failed decision server is not replaced by another server. Step 2 is for servers that lack the API, not for servers that are down.

**What the person sees:** one row, Decisions, with the model in use. Without the API it says: "This server lists no decision model, so Small jobs answers these with yes or no." Nothing appears in the chat.

## 8. Offering only what exists

`Caps` is worked out per job instead of per app.

| Feature | Shown when |
|---|---|
| Image mode, draw tool | The Images job has a model |
| Dictation; read aloud and Audio mode | Its speech job has a model |
| Live | Both speech jobs and Live voice have a model |
| Photos | The chat model, or the Reading pictures model, can see or is unknown |
| Tools, cards, research, skills, mail | The server of the Chat job lists a model that may use tools |
| Ask another model | Any server lists another chat model |

| State of a job's server | Effect |
|---|---|
| List never loaded | Nothing is hidden, as today |
| Not answering, list loaded before | The saved list is used. Features stay, dimmed: "Studio is not answering." |
| Full list, no model of that kind | The job is hidden for that server |
| Names only, or no list | No guess from the name. The job is offered once a person picked or typed a model, and counts as not used until then |

A flagged decision model that states no kind is not a chat model and leaves the chat pickers. One that the server also lists as text stays.

## 9. Failure and the queue

No request moves to another server by itself. The person can choose another model, and that is the only way.

| Topic | Today | With several servers |
|---|---|---|
| Reachable or not | One state for the app | One per server. No network sets all of them |
| What is checked | The one server, at start and when the network changes | Servers with a job |
| When a message waits | The gateway is down | The server of the Chat job is down |
| What goes out next | The oldest waiting message of the open chat | The same |
| Limits | 5 waiting, old after 24 hours, only with the app open | The same, for all servers together |
| **Retry now** | Checks the gateway | Checks that server |
| The Chat job moves to another server while messages wait | Not possible | They go to the new server |

| Case | Text with several servers |
|---|---|
| Chat server down | "Studio is not answering. 1 queued." with **Retry now** |
| No network | "OFFLINE. 1 queued." as today |
| Another job's server down | The button is dimmed: "Studio is not answering." The chat goes on |
| Live, one of three missing | "Live needs Studio. It is not answering." |
| Key refused | "Studio refused this key. Check it in Settings." Not queued |
| Scheduled run | "Morning brief did not run" / "Cannot reach Studio." |
| Shortening a long chat fails | Nothing, as today. It is tried again later |

With one server all texts stay as they are.

## 10. Keys

| Topic | Rule |
|---|---|
| Storage | One key per server, each sealed by `Vault` like today's key |
| Display | Never shown again. "Key saved. Paste a new one to replace it." |
| Logs | The server type hides its key in `toString`, like `Settings` does |
| No key | Allowed. The `Authorization` header is left out, not sent empty |
| Change | The new key is checked first. If it is refused the old one stays |
| Removal | The sealed key is deleted with its server, and no old copy stays in the preferences |
| Backup | Never included, encrypted or not, like today's key |
| `http` | Works as today. The address is shown with its scheme. No extra warning |
| `x-roundhouse-*` headers | Left out once a loaded list shows the server is not a Roundhouse |

## 11. Data model

```
ModelServer   id, name, url, key (sealed on disk), typed (model name, job), paths (job, path)
JobPick       server id ("" = main), model ("" = usual)
Settings      servers: List<ModelServer>, the first one is the main one
              jobs:    Map<Job, JobPick>
Job           chat, images, stt, tts, decisions; later small, pictures, live
SavedList     server id, time, state (full | names | none), models
```

- `servers` and `jobs` are stored through `Prefs`. `conversations` and `messages` have no server column, because chats have none.
- `Rh` takes a `ModelServer`. `Catalog`, `Caps`, `Router` and the link state take a server id.
- `Learned` and `ContextWindow` already use address and model, so they stay as they are.
- The saved list holds names and abilities only.

## 12. Moving over

**Update.** On the first start, when there is no `servers` entry and an address is set, Caboose writes one server with the fixed id `first`, which is the main one, and keeps every stored model choice. Writing the new entries and deleting the old address and key is one step, so a crash leaves either the old or the new state. The person sees their chats, models and voice as before, and the key is not asked for.

**Backup.** New files add `modelServers` (id, name, address, paths) and `jobs`. The old model fields are still written, so an older app can open a new file. The address is new in the file. MCP server addresses are there already.

| Restoring | Result |
|---|---|
| Old file | Every job goes to the main server here. Model names as today |
| The main server of a new file | Becomes the main one here, also when the address differs. When the main one here is another server of the file, both are kept and the one of the file comes first |
| Another server, same address | Joined to the server on the phone. Its key stays |
| Another server, other address | Added with "Needs its key". Its jobs stay on it |
| Same id, other address | The restored one gets a new id, and its jobs follow |

"What did not come back" reads: "Keys for model servers. They are never written to a backup. Enter them in Settings."

## 13. Other edge cases

| Case | Behaviour |
|---|---|
| Sealed key cannot be opened | "Needs its key." Other servers go on |
| Retry of one image after Images moved | The old model if the current server lists it, else the current one. The message names what drew it |
| Voice not on the new speech server | The first voice there. With no voice list, a voice name can be typed |
| Temporary chat | Same rules. Its server and model go with it |
| Server removed while research runs | The run ends with the details it started with |
| Last server | **Sign out** only. Chats stay |
| Prompt text | New chats say "their model server" instead of "their Roundhouse" when it is not one. Existing chats keep their frozen text |

## 14. Slices

| Slice | What a person gets | Database |
|---|---|---|
| **1. A server for any job** (built) | Server rows and pages, a page per job, add and check, paths, servers without a key, saved and names-only lists, per-server state, one decision client, restore, one chat model for all chats | No change |
| 2. More jobs | Own choices for Small jobs, Reading pictures and Live voice | No change |
| 3. Comfort | Wide-window split | No change |

Decisions has its row directly in Settings. It appears only when a server lists a decision model or a second server exists.

### What slice 1 does differently

| Topic | Design | Built |
|---|---|---|
| A server with no list | Type a model, then test it with a short message | Type a name per job. A chat or decision name is tried before it is kept. An image or speech name is not, because that test costs a picture or a clip |
| A server that answers with an error | No text | "The server has a fault" with the error code |
| Server page | Decisions: worked, with the time | Only the other case is shown: "Decisions: listed, but did not work." |
| Decisions row without a model | Names Small jobs | "No model for this is chosen or listed." Small jobs arrives with slice 2 |
| Last server with a chat model | Not covered | It cannot be removed while chats run on it and no other one lists a chat model |

## 15. Acceptance checks

- [ ] After an update with one server: same chats, models and voice, no key asked, and no server name beside a model.
- [ ] The request body of an open chat is byte for byte the same before and after the update, a rename, a key change, an added server, a server going down and a move of the Chat job.
- [ ] Two servers with the same model name get their own requests, learned facts and windows.
- [ ] With any server down, no request for its jobs reaches another server.
- [ ] A new chat model is used by every chat at its next turn, with a new session number.
- [ ] A job with its own path is tested and sent there, and the other jobs of that server are not.
- [ ] Names only, no list, an empty list, a web page and a refused key each show their own text.
- [ ] A server without a key gets no `Authorization` header.
- [ ] A decision 404 moves to the chat model. A timeout does not, and is not remembered.
- [ ] Decision aliases that state no kind are not in any chat picker.
- [ ] No key appears in logs, `toString`, the saved list or a backup, encrypted or not.
- [ ] Old and new backups restore as in section 12, on an empty phone and on a phone with servers.
- [ ] Every screen works at 200% text, with TalkBack in the order above, with 48 dp targets, in light and dark, and in a split window.

## 16. Decided by the owner

| # | Decision |
|---|---|
| 1 | The word in the app is "server". The MCP screen keeps saying "MCP server" |
| 2 | The chat model is one setting. There is no model per chat, no model sheet and no model in the chat header. Ask another model is always one answer |
| 3 | Any job, chat included, may run on any server |
| 4 | One server does everything by default. A single job can have its own server and its own path. The jobs never read as a group |
| 5 | For a person with one server: address, key, models. Everything else appears when asked for |
