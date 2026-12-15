---
type: Architecture
title: Programs on one's own computer
description: How Lemonade, Ollama and LM Studio are found and recognized, when a model is loaded, and where the size of its window comes from.
status: stable
tags: [models, setup, context]
---

# Programs on one's own computer

Behaviour for the user is in [use your own computer](../usage/own-computer.md). How a plain model list is read is in [model servers](model-servers.md).

## Finding

`HomeServer.find` asks one typed address at the usual ports, `http` before `https`. The first pass carries no key. Only the server that is chosen is asked again with it. Once one port has sent models, the others get three seconds more, because a firewall lets them run into the time limit.

| `Checked` | Means |
|---|---|
| `Shut` | Nothing listens at the port, or the call is taken and dropped, so the computer is on. Also a 403 without a body to a request without a key: Ollama does that when it is bound to its own computer and a proxy passes on another host name |
| `NoAnswer` | Silence |
| `NotAServer` | A page that is no model list. Without a typed port, closed ports beside it count more, since a router or a web server answers on 80 |

## Recognizing

`HomeReader.read` runs after every good look at a list, and the result is kept as `SavedList.program`. It reads other pages only where the list is not enough.

| Program | Known by | Other pages |
|---|---|---|
| Lemonade | `owned_by` in the list | `/v1/health`: what is loaded, with its window. Before a model is loaded its list repeats the largest window |
| Ollama | `/` says "Ollama is running" | `/api/tags` for abilities, `/api/show` for each model when an older version leaves them out, `/api/ps` for what is loaded, with its window |
| LM Studio | `loaded_instances` in `/api/v1/models`, or `max_context_length` in the older `/api/v0/models` | The same page has all. A model loaded twice has a row for each copy in the plain list, and each copy its own window |

Lemonade and others answer on Ollama's paths too, and LM Studio answers 200 with an error for every path it does not have, so a status proves nothing and only the content counts. A list that says what its models do, from any other server, causes no further request. Neither does a hosted service.

## Loading

The window is decided when the model is loaded, and the prompt is built for the window. So `HomeStart.before` runs at the start of a turn, before the budget is worked out:

1. Ask what is loaded.
2. If the model is not, emit `AgentEvent.Working` and send the request that only loads it: `/v1/load` on Lemonade, `/api/generate` without a prompt on Ollama, and a completion of one token on LM Studio.
3. Ask again and write the window into the list.

A loaded model is never loaded again: Lemonade would go back to its default window. If the program does not say what is loaded, the turn goes on as with any server. Two who wait for the same model share one load, and it goes on for three seconds after the last of them has left, because Ollama gives a load up when the one who asked goes away.

On Ollama a warm-up goes on after step 2, so that a message never waits for it. `HomeStart` loads the model again with 8,192 tokens, reads from `HomeReader.weight` what it really grew by, and asks for 32,768 or 16,384 only if that growth stays within 4 GiB. The small step itself is refused when four times the growth worked out from `HomeReader.shape` would be more. A message that joins ends the measuring after the load that is running. The result is kept a week in `SavedList.room`, with the bytes, so that a changed setting is noticed. Ollama takes windows that bring a computer down, and where graphics and system memory are one it reports nothing unusual. See [effortless home models](../design/effortless-home-models.md#b-room).

LM Studio has a request that only loads, `/api/v1/models/load`, and Caboose does not use it: such a model stays in memory for good, beside the next one. A model that a question loaded leaves after an hour or when the next one comes, as the owner of the computer set it.

## Chatting with Ollama

`OllamaChat` sends every chat to Ollama's own `/api/chat` and turns each line of its answer into the piece another server would send, so the rest of `Rh` does not know the difference.

| | `/v1/chat/completions` | `/api/chat` |
|---|---|---|
| Window | Cannot be given. A model with a larger one is loaded again with 4,096 | `options.num_ctx`. The window the model has changes nothing |
| A chat that is too long | Text-only models lose the start of it, with status 200 | `truncate: false` refuses it, which takes the usual path for an overflow |
| Tool calls | Arguments as text | Arguments as an object, in their order |

## Warm-up

`WarmUp` starts with the first character typed or with dictation, and sends what `Agent.turn` would send next, without the message, for an answer of one token. It is the same function up to that point, and both take their messages from `Front`, so the bytes are the same. It only reads: no row of `turn_log`, no cut, no summary, no cost, no mark in `PlainHistory` and no question to a decision model. If the next turn is about to cut or sum up the chat, there is no warm-up.

| Rule | Why |
|---|---|
| One for each state of a chat, again after four minutes | Typing on gains nothing, and Ollama puts an idle model away after five |
| None while any chat waits for an answer, and it ends when one starts | The computer does one thing at a time |
| Ends when the message is sent or the chat is left | The message goes first. What was read until then stays in the program's cache |
| A new chat ends with its tools, a running one with a stand-in message | Qwen3.5 can go back only to a few points. The end of the tools is one when nothing follows |
| Not on mobile data, also under a VPN | The front of a prompt with photos can be large |
| Only with `HomeStart.program` | No service that costs money, and no model that Ollama passes on to one |

`HomeStart.reading` says `Reading your chat` when a request is silent for four seconds and the chat has an earlier answer or a long message.

### On iPhone

`Warm` does the first part only: it starts the model with `AppModel.startModel`, the call that a message makes before it is sent, and sends no request to read the front of the prompt. So the load is early and the reading of the chat is not. It begins at the same moment as on Android, with the first character in a chat in text mode, and not when a chat is opened or for Live, a picture or research. It ends in the same ways, except that a start on its way is not cut when the message comes: the message waits for it and says `Your computer is starting the model.`, because it would wait for the same load.

| Rule | Same as on Android |
|---|---|
| One for each state of a chat, again after four minutes | Yes |
| None while any chat waits for an answer, and an answer in another chat ends it | Yes |
| Ends when the chat is left | Yes |
| Not on mobile data | A hotspot counts too, as `NWPath.isExpensive` says |
| Only with a program at home, and not for a model that it passes on to a service | Yes. Nothing goes to a service that costs money or to a ChatGPT plan |
| Also in a temporary chat | Yes. It starts a model and sends no text, so nothing is left behind |
| Dictation | There is none in the chat. Live does not start it |

## Errors in a stream

LM Studio sends an error without a code inside the stream, with the answer of its engine as text in the message.

The window reaches the prompt through `Budget.forCtx`, like any other. Within one loaded instance it does not change, so the prefix stays the same between turns. `HomeWords.tight` is true in the smallest tier of `Budget`.

## Finding Lemonade on the Wi-Fi

`HomeBeacon` listens on UDP port 13305 while the page for one's own computer is on screen, and sends nothing. It needs `CHANGE_WIFI_MULTICAST_STATE`, which Android grants without a question, because many phones drop broadcasts without a multicast lock. A message counts only when the address in it is the one it came from, in a private network. A computer that is silent for ten seconds leaves the list, which has five places at most. A tap goes through `HomeServer.find` like a typed address. No address is ever tried by itself.

## When the computer is away

`Spare.now` says who could answer, from the settings, the lists and the links. `Ask` shows the card under the message that waits, `Use` lets `ChatVm.runQueue` send it.

| | |
|---|---|
| The turn | `Action.Second` with the model and server of the other one, as for [Ask another model](queue-and-ladder.md#ask-another-model). The chat, its session and what its tools said stay as they were for the usual model |
| The answer | Stored as `also:<server id>\|<model>` |
| What was agreed | `Settings.spares`, by address. Not in a backup: a permission holds for the phone it was given on |
| Looking at others | Only while the computer is away, once for each, and every 15 seconds only for the one that was agreed on |

## Tests

| Test | Shows |
|---|---|
| `HomeProgramTest` | Each program from its pages, which requests a look may send, loading before a turn, and recorded streams of a tool call and a photo. The pages of all three are recorded |
| `HomeStartTest` | When Ollama is asked for a larger window, when not, and the way back: several answers side by side, shared memory, a size that is missing or does not grow. The stand-in takes any window, as Ollama does, and the added memory never passes 4 GiB |
| `OllamaChatTest` | Both directions of the translation, refusals and cut answers. Checked once by hand with Ollama 0.40.22 and Qwen3 0.6B on a processor: answer, thinking, a tool call with its result, stop, the refusal of a photo and of a chat that is too long, a warm-up without a message and one that was cut. An answer about a photo was not |
| `FrontTest` | What a warm-up sends is, byte for byte, how the next request starts: a new chat, kept tool rounds, cut ones, a summary, words only, a stopped answer, each for both ways to ask |
| `WarmUpTest`, `ReadingTest` | When a warm-up starts and ends, what it sends, and when the chat speaks |
| `HomeProgramTests` on iPhone | Typing starts the model once and the message waits for it instead of loading it again, again after four minutes, and no request on mobile data, while an answer comes, in a picture or research, without a network, for a server that is no program or that passes a model on |
| `HomeServerTest` | Order of ports, the key, silent ports, and which failure wins |
| `HomeWordsTest` | A cure for each failure, and when Settings says how to get more room |
| `HomeBeaconTest` | What counts as an announcement, who cannot speak for whom, and that the list stays short. The message is the one in Lemonade's source |
| `SpareTest` | When there is a question, and that a yes never moves to another server |
| `SpareTests`, `SpareUITests` on iPhone | The same cases, and what two servers are sent: nothing before a yes, a photo only to a model that sees, and the message back in its place when the other one is away too |
