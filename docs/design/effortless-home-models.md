---
type: Design
title: Effortless home models
description: What Caboose does by itself for a model on one's own computer, what a person ever sees of it, and the one new question it asks.
status: draft
tags: [design, models, home, waiting]
---

# Effortless home models

**One rule: nothing here gives a person more to think about.** Caboose chooses by itself and says nothing when all is well. It asks only what it cannot know: money, where private text goes, permission. Then it asks once, in the moment, with a good default.

## What happens

| | Caboose does | A person sees | New lever |
|---|---|---|---|
| A. Warm up | Loads the model and lets it read the fixed front of the prompt when typing or speaking starts | Nothing. The first word comes sooner | None |
| B. Room | Measures in Ollama what a larger window takes, and asks for one that fits | Nothing | None |
| C. Waiting | Tells loading, reading and thinking apart | `Reading your chat` after a few seconds | None |
| D. Asleep | Keeps the message and sends it when the computer is back | `Your computer is not answering.` over the box, and `Sends when your computer is back` in it. With a second server, one card that names it, in place of the line over the box | **Ask the other server**, once: private text goes somewhere else and it may cost money. Until there is a yes it waits. A switch in Settings, Models changes the answer |
| E. Finding | Listens for Lemonade, which announces itself, while the page is open | What was found, to tap | None. Typing an address stays |

One new lever in all.

## A. Warm up

A model reads the whole prompt before its first word. Most of it does not depend on the message: the system prompt, the tools and the earlier chat. Measured on a computer without a graphics card, with a front of 1,000 to 2,500 tokens:

| Program, model | Warm-up ends with | Read again by the real request | First word, cold | First word, warmed |
|---|---|---|---|---|
| Ollama, Qwen3 0.6B, new chat | A stand-in message | 19 of 1,511 tokens | 4.9 s | 0.2 s |
| LM Studio, Qwen3 0.6B, new chat | A stand-in message | Not reported | 7.0 s | 0.2 s |
| Ollama, Qwen3.5 4B, new chat | A stand-in message | 1,035 of 1,268 | about 20 s | 19.5 s |
| Ollama, Qwen3.5 4B, new chat | The tools, no message | 21 of 1,266 | about 20 s | 0.9 s |
| Ollama, Qwen3.5 4B, running chat | A stand-in message | 1,035 of 2,457 | 31.9 s | 15.8 s |

Qwen3.5 cannot go back to any point of what it has read, only to a few it kept: the newest are 4 and 1,024 tokens before the end. So in a new chat the warm-up has no message at all. A program that refuses that gets the stand-in.

- It starts with the first character or the first spoken word, never when the app or a chat is opened.
- Once for each state of a chat. Deleting and typing again does not repeat it. After four minutes it does, because Ollama puts a model away after five.
- Only for a program known to run on one's own computer. A service that costs money never gets one, nor does a model that Ollama only passes on to a service.
- Only for the chat that is open, and not while any chat waits for an answer. An answer that starts ends it.
- Not for Live, whose answers are not among the ones it makes way for.
- With a window of 32,768 or less the tools depend on the message. If it brings another one, the reading starts again at the tools.
- Sending, opening another chat or leaving the chat ends it. Ollama keeps the part that was read: 512 of about 650 tokens after a cut in the middle. A load that has begun is handed to the message, since it would have to wait for the same load.
- Not on mobile data.
- The bytes come from the code that builds the real request, and nothing is written down.

## B. Room

| Program | The window it gives by itself | What Caboose does |
|---|---|---|
| Lemonade | The largest that fits into free memory, unless somebody set one [D1] | Nothing. A smaller one is somebody's choice |
| Ollama | 4,096 below 24 GiB of graphics memory [O1] | Asks for 32,768, 16,384 or 8,192, when it has measured that this fits |
| LM Studio | What its owner set. Its load request takes `context_length` and no time limit, so the model would stay in memory for good [N1]. A time limit exists only for models that a question loads, and there no window can be given [N2] | Nothing. Settings says how to change it |

**A large window is never tried to see what happens.** Ollama does not refuse one that is too large: what misses the graphics card goes to the memory of the computer, and the limit of a container does not count graphics memory. Where both are one memory, it even says that all of the model is in graphics memory, at any size. So asking and looking can bring a computer down.

**The shape of a model is not enough either.** It says what a window should take for one answer at a time. An owner can let Ollama write several side by side (`OLLAMA_NUM_PARALLEL`), and each takes a window. Caboose cannot see that setting, but it can see what it does:

| Step | Window | Only if |
|---|---|---|
| 1. Load as usual, note `size` from `/api/ps` | 4,096 | Nothing else is loaded, the window is 4,096 and all of the model is in graphics memory. Any other window was set by somebody, and without a graphics card a long chat would be slow anyway |
| 2. A small step | 8,192 | Four times the growth that the shape of the model gives is 4 GiB or less |
| 3. Read `size` again and work out the bytes that each token really takes | | It has grown, and by no less than a sixteenth of what the shape says. Else it was not measured, and Ollama gets its own window back |
| 4. The large window | 32,768, else 16,384, else stay | The measured growth gives 4 GiB or less in all |
| 5. Read `size` once more | | It grew by more than 4 GiB, or a part left the graphics card: back to 8,192 |

| Qwen3 0.6B | One answer at a time | Four side by side |
|---|---|---|
| The shape gives for 32,768 | 3.3 GB more | 3.3 GB more |
| It takes | 3.4 GB more | 13.5 GB more |
| It gets | 32,768 | 8,192 |

The first column is recorded from Ollama 0.40.22, the second follows its source [O2].

- The steps belong to the warm-up. When a message is waiting, what is loaded by then is used, and a later warm-up measures.
- The result counts for a week, so later loads happen once. If the model then takes a tenth more than it did, somebody changed a setting, and it goes back to the window of Ollama.

Ollama keeps a larger window only on its own path `/api/chat`. `/v1/chat/completions` knows no window and loads the model again with 4,096. So every chat with Ollama goes to `/api/chat`, with the window the model has. That path also refuses a chat that is too long, where the other one drops its start, so the question before long messages goes away.

## C. Waiting

| After | The chat says |
|---|---|
| At once | `Thinking` |
| While a model is loaded | `Your computer is starting the model.` |
| 4 seconds without a word, when the chat has an earlier answer or a long message | `Reading your chat` |
| The first word or thought | The answer, or `Thinking` |

No bar. Ollama and LM Studio report no progress on the paths a chat uses. llama.cpp does when asked (`return_progress`), and whether Lemonade passes that on is not known. A bar comes only with a program that really reports it.

## D. Asleep

Caboose cannot wake a computer. Wake-on-LAN needs the hardware address, and Android keeps the list of neighbours from apps: `/proc/net` since Android 10, the netlink question since 13 [A1] [A2]. None of the three programs tells its address. Asking a person to type one would be a lever for something the app should do, so this is dropped.

So the message waits, as it does [without a gateway](../usage/rich-chat.md#without-a-gateway), and goes out when the computer is back. With another server there is one question:

| Rule | Why |
|---|---|
| The card names the server and the model, and says when it may cost money | That is what the person decides about |
| Only a server that answers right now, never one on the same computer | An offer that fails is no offer |
| The answer is kept by the address of the server | A yes for one is no yes for the next. A no counts for all there are. A server that is added later is a new question |
| A yes lasts only while the computer is away | The next message after it is back goes there |
| The answer says who gave it, `Answered by` with the model and the server | Nobody has to guess where a text went |
| A message with a photo waits when the other model cannot see it | |
| Not when the phone has no network | Then nobody can answer |

## E. Finding

| | |
|---|---|
| Who announces itself | Lemonade, by a UDP broadcast on port 13305 every two seconds, on by default [D1] [D2]. Ollama and LM Studio: nothing found in their source or documentation |
| What counts | Only an address that is the sender's own, in a private network. Else anybody on the Wi-Fi could send the phone somewhere. The name is cut to letters and digits. The key is not sent before the person connects |
| While nothing is heard | The page says nothing about it. Typing an address is there as before |
| Permission today | None. Caboose targets Android 16 |
| When it targets Android 17, see [the plan](../architecture/android-target.md) | `ACCESS_LOCAL_NETWORK`, for any connection on the Wi-Fi, also to a typed address [A3]. It is asked for when a person taps **Connect** or the page starts to listen, with the reason on the page |
| Asking every address | No. It would be hundreds of connections that look like an attack to a router, for two programs whose address is typed once |

## What can go away

| Shown today | Then |
|---|---|
| Banner `Your computer gives this model little room` | Gone. Caboose sums up before a chat no longer fits, so there is nothing to worry about |
| Hint of three sentences under the chat model in Models | One, and what to change, in the same cases |
| The question to Ollama before long messages | Gone, with B |

# Citations

Read on 2026-12-12.

- [A1] [Android 10 privacy changes](https://developer.android.com/about/versions/10/privacy/changes)
- [A2] [Android kernel: RTM_GETNEIGH blocked for apps](https://android.googlesource.com/kernel/common/+/9152b8d66c22c271e29ccfb381a121f1ec6eaeac%5E%21/)
- [A3] [Local network permission](https://developer.android.com/privacy-and-security/local-network-permission)
- [D1] [Lemonade configuration](https://github.com/lemonade-sdk/lemonade/blob/main/docs/guide/configuration/README.md)
- [D2] [Lemonade: the announcement](https://github.com/lemonade-sdk/lemonade/blob/main/src/cpp/server/utils/network_beacon.cpp)
- [O1] [Ollama context length](https://docs.ollama.com/context-length)
- [O2] [Ollama: the window is multiplied by the answers side by side](https://github.com/ollama/ollama/blob/v0.40.22/server/sched.go)
- [N1] [LM Studio: load a model](https://lmstudio.ai/docs/developer/rest/load)
- [N2] [LM Studio: time to live](https://lmstudio.ai/docs/developer/core/ttl-and-auto-evict)
