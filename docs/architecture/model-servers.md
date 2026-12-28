---
type: Architecture
title: Model servers
description: How servers, keys and jobs are stored, how old settings move over, and how lists, link state and features are kept per server.
status: stable
tags: [models, settings, storage, offline]
---

# Model servers

Behaviour for the user is in [model servers](../usage/model-servers.md). The reasons and the steps not built yet are in the [design](../design/providers.md).

## Parts

| Part | Code | Holds |
|---|---|---|
| Server | `ModelServer` in `data/ModelServers.kt` | id, name, address, key, typed model names, paths that are not the standard ones, and whether it lost its key |
| Job | `ModelJob` | chat, images, stt, tts, decisions: the kind of model each needs, its usual name and its standard path |
| Choice | `JobPick` | server id and model name in two fields. A blank server is the main one, a blank name means nothing was chosen |
| What does a job now | `Jobs.use` in `agent/Catalog.kt` | server, model, and the chosen model when that is not listed |
| Client | `Rh` in `net/Rh.kt`, `Decide` in `net/Decide.kt` | one server each. `Rh(settings)` is the server chats run on, `Rh(settings, job)` the one with that job |
| Model probe | `ModelProbe` in `ui/ModelProbe.kt` and `App/FirstRun.swift` | for a Names list, one short message per model to find the one that chats |
| Lists | `Catalog` | the last good model list of each server |
| Link | `GatewayLink` and `ServerWatch` in `ui/Links.kt` | whether each server answers |

The main server is the first in the list. It does every job without a server of its own, and removing it promotes the next one. Chat is a job like the others. `Settings.url`, `key` and `chatModel` are views of the server with that job, and `Catalog.chat` holds its id, so code that only chats does not know about servers.

There is no model or server per chat. `Conversation.model` holds the chat model of the last turn, and `Router.follow` raises `epoch` when Settings names another one. Old chats with a model of their own follow Settings the same way.

A server at the address of a known service behaves a little differently: [service sign-in and plans](service-sign-in.md). One with a `login` was signed in to with [a ChatGPT plan](service-sign-in.md#a-chatgpt-plan). It has no key here, and it is never found by its address.

## A computer as a server

A computer of the person, see [its design](../design/your-computer.md#chats-with-a-computer), is a `ModelServer` with the address `computer://` and its id. That names no place, so no request can go there over plain HTTP.

| Part | Code | What it does |
|---|---|---|
| The entry | `computer/ComputerAsServer.kt`, `Computer/ComputerAsServer.swift` | Which jobs a computer can do, its list of models, whether a question goes out now, and who had the chats before. A further ability is one row in `Does` |
| What nobody does | `ComputerAsServer.nobody` | Decisions while a computer has the chats. Pictures ask once which server may draw, see `PictureServer` |
| The one place where a question leaves | `Rh.computer` in `net/Rh.kt`, `Server.asks` in `Net/Server.swift` | It hands the body to `ComputerDesk.ask` instead of an address. Everything above it, such as the queue and the tools, knows only a server |
| One question | `computer/ComputerQuestion.kt`, `Computer/ComputerQuestion.swift` | One id, who answers, and the rest of an answer after a break |
| How it ends | `Unreachable` when nobody had it, `CutOff` with `again` when somebody may have | The first goes back into the queue, the second is only for the person |

Both apps test the list `computer/server.json`. The pages call it a computer, never by an address.

## Paths

`ModelServer.paths` holds only what differs from `ModelJob.path`. Images have a second one, `ModelServer.edits`, for changing a picture, and the model list and the Responses format have `list` and `responses`. A typed server whose list is not under `/v1` is asked once more without it; when that answers, every path of the server leaves `/v1` out (`ModelServer.BARE`). The iPhone keeps that fact with the list (`ModelList.bare`). A known service is never asked so. `Rh` and `Decide` take the path from the server they were made with. `Address.path` decides what can be a path. `Rh.test(job, model)` sends the smallest real request of a job and is run only when a person asks for it, or during setup's model probe.

## Storage

| Rule | How |
|---|---|
| One sealed key per server | `ServerStore` writes two preference entries, `servers` and `jobs`. Each key is sealed on its own inside `servers` |
| A key that cannot be opened | Its sealed text is kept and written back, so a Keystore fault that passes does not cost the key. While it does not open now, the server reads as "Its key does not open right now", no request is sent, and Save and check with an empty field asks and changes nothing. One that never opens again reads as "Needs its key", see [Sealed secrets](storage.md#sealed-secrets) |
| A key with a character that no header can carry | It is refused in the field, before anything is sent, with the same sentence for every service. Spaces and invisible characters around a key are taken off. One that is already stored ends each request with that sentence. Both apps test the list `copied-keys.json` |
| A key that did not change | Its sealed text is written back as it is |
| Writers do not undo each other | `Prefs.update` is synchronized, because workers write settings too |
| No key in logs | `toString` of a server prints its id and `***`. The address is left out as well |

**Moving over.** Versions before this kept one `url`, `key` and four model names. `ServerStore.migrate` runs when there is an address and no `servers` entry. It writes the new entries and removes the old ones in one commit, so a crash leaves all of the old state or all of the new. The sealed key is moved without being opened. A stored name that equals the old default becomes "nothing chosen", except for chat. Every moved job gets a blank server.

## Lists

`parseList` in `net/ModelList.kt` reads `/v1/models` and grades it. `ModelRow` there is the only code that knows how servers describe their models. Every fact is looked up in all known fields, and one that no field states stays null. Only a kind that no field states is read from the name.

| Fact | Looked for in |
|---|---|
| Kind | `modality`, then the words in `type`, `mode`, `labels` and `capabilities`, then `output_modalities`. A chat word wins over the others, then a word for decisions (`systemone` on Lemonade). `mode` from LiteLLM names `image_generation` among the kinds, and `responses` means chat served only in the Responses format, with `wires` set to `responses`. `audio_transcription`, `audio_speech`, `rerank`, `moderation` and `completion` map to their kinds. When none of them says it, a name with `gpt-image`, `dall-e`, `embed`, `rerank`, `tts`, `whisper`, `transcribe` or `asr` in it is not a chat model |
| Reachable | `endpoints` or `supported_endpoints`: a model with no path that Caboose uses for its kind becomes `other` and is offered for nothing |
| Draws from words, on iPhone | OpenRouter lists its picture models a second time under `/v1/images/models`. One whose `input_references.min` is above 0 only changes a picture, so it becomes `other`. The case in `servers/openrouter/pictures.json` is there for both apps |
| Pictures at once | `input_references.max` of the same list. Unknown when none is stated. Both apps keep it as `pictures` of the model. See [Changing an image](queue-and-ladder.md#changing-an-image) |
| Photos | `input_modalities`, `capabilities.vision`, `type` `vlm`, or `vision` in the words of a model that says it chats |
| Tools | `supported_parameters`, `supported_features`, `providers[].supports_tools` when all agree, `capabilities.function_calling`, or the words. LM Studio's `trained_for_tool_use` counts only as a yes, and a Lemonade label that is missing is no answer |
| Context | Roundhouse's `context_min`, the window of the loaded instance, `context_length`, `context_window`, `max_model_len`, `context_size`, `meta.n_ctx`, the smallest of `providers`. `max_context_length` only where the server does not say what is loaded. A `context_length` equal to `max_context_window` is not used: Lemonade repeats the largest there until the model is loaded. `max_input_tokens` comes after all of these |
| Loaded | `status.value`, `state`, `loaded_instances`, `loaded` |

| State | When | Effect |
|---|---|---|
| Full | Some entry states its kind | Features follow the kinds listed |
| Names | No entry does | Only a picked or typed model does a job. Chat offers every name that is not one of those above, the other jobs offer all of them. During setup, `ModelProbe` sends one word to each chat candidate and keeps the first that answers, instead of asking the person to choose from bare names |
| None | The path answers 404 or 405 | Only a typed model does a job |

`SavedList.open` says whether a name can be typed for a job: the list has names only, or it is not from a Roundhouse and has nothing for that job. OpenRouter leaves out models that draw or speak.

Lists are stored in the preferences file `model_lists` with the address they came from, and are read before the first turn of a process. One from another address is ignored. An empty answer does not replace a list that has models.

The words for names were checked with the 758 names that OpenRouter listed on 12 December 2026, which do state a kind: 98 have one, and none of these chats. `image` alone is not among them, because some models draw and also answer. Mammouth's old public list needed this, because it gave names and prices only; its `/v1/models` states a kind in `mode`, a model served only in Responses in `mode: responses`, and the window in `max_input_tokens`.

A model flagged as a decision model that states no kind gets the kind `decision`, so it is not offered for chat. One that is also listed as text stays.

## Features

`Caps.of(settings)` asks `Jobs.use` for images, both speech jobs and decisions, each on its own server. `tts` is also true when the [phone has a voice](speech.md#who-speaks), and `clips` only when the server has one. So the tools a model is offered never depend on the phone. The rest comes from the chat server's list.

**Photos** have three answers, `Tri` from `Router.vision`. Not known counts as maybe: the photo is sent, and `Caps.visionKnown` keeps the app from claiming that it works. When the server refuses it, `PhotoRefusal` reads the error, `SavedList.noPhotos` keeps the model for a day, and that beats the list. It lives with the list, so it belongs to one server and address, is saved, and ends early when the list says something new about the model. A refusal by one member of a pool is told but not kept. When only an older message of the chat has a photo, the turn is sent again at once with the placeholder in its place, so the prompt changes once and then stays.

The code of a refusal says little: Lemonade sends 500 inside a stream that began with 200. `Overflow` must know the words for a chat that is too long, or its 400 is taken for a model without tools.

Some servers send every field of a part and put null where there is nothing to say, such as `"tool_calls": null`. It means the same as a field that is left out, also inside a list (`stream-nulls.json`).

A 400 to a request with tools is tried again without them. That the model has no tools is learned only when the second try went through.

For a person with one server the result is what it was before there could be several.

## Link state

Each server has its own state and its own check. `ServerWatch` checks the servers that have a job: at start, when an address or key changes, when the network changes and every 15 seconds while one is away. A server with no job is not contacted. An answer that belongs to an old address or key is dropped.

A request that cannot connect throws `Unreachable` with the id of its server, and only that one is marked as down. The watch on a running stream checks the server of that stream. Losing the default network marks all of them.

## What servers do not change in a prompt

The name, address and state of a server never enter the system prompt, the tools or the message tail. A chat started on a server that is known not to be a Roundhouse says "their model server" in its frozen text. Headers named `x-roundhouse-*` are left out for such a server, and `Authorization` is left out when there is no key.

## Backup

A backup holds the id, name and address of each server, whether it had a key, typed names, paths and the jobs. It never holds a key. A path in a file that the form would refuse is left out. `withServersFrom` joins them with the phone:

| In the file | Result |
|---|---|
| No server list, from an older version | Every job goes to the main server here, with the model names of the file |
| Its main server | Becomes the main one here, also at another address. When the main one here is another server of the file, both are kept |
| An address the phone has | Joined. The key on the phone stays |
| Any other server | Added with its paths, and asks for its key if it had one |
| A ChatGPT plan | Added, or joined with the one of the same name or id, and asks for the sign-in. Neither a token nor the account is in the file |
| An id the phone uses for another address | Added under a new id, and its jobs follow |

The single model names are still written, so an older version can open a new file.

## On iPhone

The parts and rules are the same. What differs:

| Part | Code | How |
|---|---|---|
| Servers and jobs | `Net/ModelServers.swift`, `Settings` in `App/AppModel.swift` | Values without side effects. `out` says that the person signed out or restored and has not connected yet |
| Lists, voices and links | `ServerStates` in `App/Servers.swift` | By address, so nothing learned of one server speaks for another, and one that moved starts anew |
| Keys | `Net/Keychain.swift` | By address, so two servers never have the same one. They are in no settings and no backup |
| Client | `AppModel.client(job)` | `server`, `key`, `list` and `link` are views of the server with the job chat |
| Decisions, meanings, summaries, research, scheduled runs | `AppModel.server` | The server of the chats, because they read the words of chats |
| An added answer or a fault of another server | `Entry.place` | Its id. When that server is removed, nobody else is asked in its place |
| Looking | `AppModel.refresh`, `lookAgain` | The servers with a job, at start, when the app comes back, when the network changes and every 15 seconds while one is away |
| Standing in | `App/Spare.swift`, `Settings.spares` | [The rules of Android](own-computer.md#when-the-computer-is-away). A server without a job is not looked at before the yes, so it is offered from its kept list. A yes goes with its server |

**Moving over.** Older settings hold one `url`, `lastURL` and `models`. Reading them makes the first server and its jobs. The old text stays until something is changed and is then replaced by one value, so a crash leaves all of the old or all of the new. The keys do not move.

**Backup.** `JoinedServers` has the rules above, with two differences. A path is not taken over: the job goes to the main server, and the report names it. A file without a server list brings only names that the main server here lists.

## Tests

| Test | Shows |
|---|---|
| `ChatBodyTest` | Chat request bodies are byte for byte those of the last version with one server: after the update, a rename, a new key, an added server, a lost one, and a move of the chats to another server |
| `ModelServersTest` | The move, a crash during it, a lost key, two writers, removal, the main server, addresses, paths, backup and restore |
| `KnownServersTest` | One folder per server under `src/test/resources/servers/`: its list, its errors, and what must be concluded. Each file names its source, its date, and whether it is from documentation or recorded. Also lists saved by older versions |
| `ServerAnswersTest` | The errors and streams in those folders: plain words, a chat that is too long, and thinking apart from the answer |
| `PhotoRefusalTest` | Every known refusal of a photo, and how it is remembered |
| `ServerCheckTest` | Every check result, keyless requests, the path of each job, saved lists, and one server's state apart from another's |
| `JobsTest` | Which model does a job, what happens when a job moves, the session number after a model change, features per job, and the words on the screens |
| `ModelServersTests`, `ServersUITests` on iPhone | The same move, removal and backup cases, requests of each job to its server with its key and to no other, the same start of an open chat after a server came, and adding and removing one on the screens |
