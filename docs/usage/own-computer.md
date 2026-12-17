---
type: Guide
title: Use your own computer
description: Connect Caboose to Lemonade, Ollama, LM Studio or another program on a computer at home, and what to do when it does not answer or forgets early.
status: stable
tags: [models, setup]
---

# Use your own computer

A program on a computer at home can run the models. Lemonade, Ollama and LM Studio are known by name. Any other one with OpenAI-compatible paths works too.

## Connect

At the first start choose **Yes, on my computer**. Later it is in Settings, Models, **Add another server**.

| Program | Let the phone in |
|---|---|
| Lemonade | Run `lemonade config set host=0.0.0.0` on the computer |
| Ollama | In the app's Settings, turn on **Expose Ollama to the network**. Without the app, start it with `OLLAMA_HOST=0.0.0.0:11434` |
| LM Studio | In Developer, Server Settings, turn on **Serve on Local Network**. Without the app, run `lms server start --bind 0.0.0.0` |

A computer with Lemonade on the same Wi-Fi shows up by itself under **Found on your Wi-Fi**. Tap it. If it keeps the phone out, do the step above first.

Else type the address of the computer, such as `192.168.1.20`, and tap **Connect**. Caboose tries the usual ports at that one address. Type a port, such as `192.168.1.20:9000`, and it tries only that one. When two programs answer, the first is used and the other is offered below.

Caboose says which program it found and what its models can do. Under each chat model it says whether it sees photos, uses tools and is loaded. The server gets the name of the program.

A key is asked for only when the program wants one. It is sent to the server that was found, not to the other ports.

## When it does not connect

| Caboose says | Do this |
|---|---|
| The computer does not answer | Switch it on, put the phone on the same Wi-Fi, check the address, and look at the computer's firewall |
| The computer is there, but keeps the phone out | Start the program, and let the phone in as above |
| Another program answered | Check the port, or the address |
| That address means this phone | `localhost` works only on the computer itself. Use its address on your Wi-Fi |
| It has no models yet | Get a chat model in the program, then connect again |

## The first message

A program at home loads a model when it is needed. Until then the chat says `Your computer is starting the model.` That takes seconds to minutes. If the program cannot load it, the chat shows the reason it gave.

Caboose starts early: when you begin to type or to dictate, the computer loads the model and reads everything but your message. You see nothing of it, and the first word comes sooner. Looking at a server or opening the app never loads a model. When a long chat takes a while to read, it says `Reading your chat`.

## When the computer is asleep or off

The line over the text box says `Your computer is not answering.` Your message waits and goes out when the computer is back and the chat is open. The phone cannot wake a computer.

If you have another server that answers, the chat asks once whether that one may stand in while your computer is away. Your chat then goes there, and it may cost money.

| You choose | Then |
|---|---|
| **Wait for my computer** | The message waits, and you are not asked again |
| **Ask** that server | It answers until your computer is back, also the next time. Each answer says who gave it |

The answer counts for the servers you have now. A server that you add later is a new question. It can be changed in Settings, Models, with **Ask** that server **while your computer is away**.

## Room for long chats

How much of a chat a model can hold is decided when it is loaded. Lemonade gives it as much as fits. In Ollama, Caboose measures once for each model, while you type, what more room takes there. It asks for more when that fits in the memory of the graphics card. A model that is already loaded, and a size you chose yourself, stay as they are.

Where little room is left, Caboose sums up [long chats](long-chats.md) early and offers the model fewer tools. Nothing has to be done. For more room, Settings, Models says what to change:

| Program | Change |
|---|---|
| Lemonade | `lemonade load MODEL --ctx-size 32768 --save-options` |
| Ollama | The context length in the app's Settings, 32k or higher. Without the app, start it with `OLLAMA_CONTEXT_LENGTH=32768` |
| LM Studio | Unload the model, then load it with a context length of 32768 or higher. Loaded twice, it has two names, and Caboose stays with the first |

## On iPhone

It works in the same way, with these differences:

| Part | On iPhone |
|---|---|
| Where | **My own computer** on the first page. Later in Settings, **Add a server** |
| Local network | The page says before **Connect** that iPhone will ask to let Caboose find devices on your Wi-Fi. iOS asks once; say yes. If you said no, turn it on in the iPhone's Settings, Privacy & Security, Local Network |
| What its models can do | In Settings, in the list for each job |
| Little room | **What to do** on the line over the chat opens Settings, where the change is under the servers |
| Found on your Wi-Fi | Not yet. Type the address |
| Asleep or off | `Your computer is not answering.` stands over the chat. Your message waits and goes out by itself when the computer is back and the chat is open, see [without a server](rich-chat.md#without-a-gateway) |
| Another server that stands in | The same question and the same two answers. It needs a second server in Settings. One that you gave no job is not contacted before your yes, so Caboose cannot know yet whether it answers. The switch to change your answer is in Settings, below the chat model. A message with a photo waits for your computer when the other model cannot see it, and says so. Live, pictures, research and scheduled runs wait as before |
| Starting early | When you begin to type, the computer loads the model. It does not read the chat early, so the first word still waits for that. Not on mobile data |
| Room in Ollama | What Ollama gives by itself. Caboose does not ask for more there. Before a long message it asks whether it fits |
| Long chats | The same, see [long chats](long-chats.md) |
