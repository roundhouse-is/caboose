---
type: Guide
title: Features follow the server
description: The app hides features the connected server has no model for.
status: stable
tags: [capabilities]
---

# Features follow the server

Caboose reads the model list of each [server](model-servers.md) and shows only what it can use. Images, speech and decisions each follow the server that has that job. Everything else follows the server chats run on.

| Server has no | Hidden |
|---|---|
| image generation model | **Make a picture**, the "Draw" suggestion, **Draw an image** in Tools / What Caboose may do, the image tool |
| speech-to-text model | the dictation microphone on Android, and Live. Both stay when the phone can [listen by itself](voice.md#who-listens), also before the download for it |
| text-to-speech model | **Make a clip of my words** and **Make an audio clip** in Tools / What Caboose may do. **Read aloud**, **Read answers aloud** in the **+** menu, **Read out a page or file** in What Caboose may do and the Live tab stay when the phone has a [voice of its own](voice.md#who-speaks) |
| anyone who listens, or any voice | the Live tab |
| a model that can read images, and says so | the Photo and Camera attach options (documents stay, but not scans), and the camera in Live |
| a model that can call tools, also [in words](#a-model-without-tools) | the web page and research tools, jobs in parts, cards, skills, mail, and **Auto mode**, **Search the web**, **Research a question** and **Do something on this phone** in the **+** menu |
| a second chat model, on any of your servers | [Ask another model](rich-chat.md#ask-another-model) |
| an embedding model | nothing. Without it, [a question about an earlier chat](chat.md#asking-about-an-earlier-chat) finds words and not meanings, and so does the search in Library |
| a decision model | nothing. Without it, words in your message decide which tools of your servers and mail a chat starts with, and the model can still get the others itself. The small chat model answers the other yes-or-no questions, such as whether a message is private. Message replies are then never sent on their own: drafts wait for you |

A [ChatGPT plan](model-servers.md#your-chatgpt-plan) has chat models only. So pictures, clips, dictation and Live are gone unless another server or the phone does them, and Settings, Models says once `Pictures and voice need another service.` An earlier chat is found by words and not by meaning.

[Change](rich-chat.md#change-an-image) under an image is never hidden by itself: a server that cannot edit a picture draws it again from a new description, and the result says so.

Matching pickers disappear from Settings. If a server has never sent a list, nothing is hidden because of it. The last good list is kept on the phone, so a server that goes away changes nothing. While a server cannot be reached, features that cannot wait stay in place, dimmed, and say `Needs the server.`, or the server's name when there are several. When a chosen model is no longer listed, the first of its kind stands in and Settings says so. A saved voice the server does not have is replaced by the first one it has.

A server that gives only model names, an empty list or no list gets no guesses: a job other than chat is off until you pick or type a model for it. Where there are no names to pick from, Settings says `Your server has no list of its models.` The picker of a list with names only says `Could not tell what these do.` On a server without a list, a chat that has no model yet says `Choose a chat model for your server.`, and nothing is sent until you have given a name. A server that says what its models do offers only chat models for chats: models for search, ranking, safety, speech or pictures, and ones that only run in batches, are left out. When such a list has nothing for a job, you can still type a name, because some services leave models out of their list. A model that the server has to load first says `Not loaded yet`.

## A model without tools

Some models take no tools, by what their server says or because it refused them. Such a model still gets them: Caboose tells it how to write a call in its answer, runs the call with the same approvals as any other, and hands it the result. You see the same steps and cards as with any model.

| What happens | What you see |
|---|---|
| The model writes its calls as told | Nothing different |
| It writes one that cannot be read | It is told the way once. A second time in a row, `The model wrote a tool call instead of an answer, and nothing ran. Try again, or pick another model in Settings.` |
| That happened twice within a day | Over the text box: `This model can't use tools here, so mail, folders and the phone are off. Pick another model in Settings.` A day later it is tried again |

Where the server says that it holds a model to the shape of each tool, calls go in that strict mode, and a malformed call cannot happen. A server that refuses it is asked once more without it.

## When nobody knows whether a model reads photos

Many servers do not say. Photo and Camera then stay, and About says that the server does not say. The first photo settles it:

| What happens | What you see |
|---|---|
| The model reads it | The answer. Nothing else changes |
| The server says the model takes no photos | `This model could not read the photo.` The photo stays in your message |

**Pick another model** opens the list, and **Try again** then sends the photo to the new one. **It can, try again** sends it to the same model. Until then Photo and Camera are gone for that model on that server, for a day or until the server says something else about it. Older photos in the chat are left out of what this model gets, so you can go on writing.

Only an error about photos counts. A slow server, a limit or a picture that is too large teaches nothing.

On iPhone the refusal is remembered for a day in the same way. There are no buttons for it yet: the message asks you to pick another chat model in Settings and then to tap **Try again**.

Settings, About lists what the server offers and what is hidden, with the reason for each.

On iPhone no model name is made up. A server without a list gets the names that you give it in Settings, and pictures and speech are offered once they have one. A server with a list is asked for the first model it states for pictures or speech, and the chat goes to its `auto`. Without one the [only chat model](model-servers.md#when-a-model-is-gone) is used, and with several you choose.
