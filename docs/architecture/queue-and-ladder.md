---
type: Architecture
title: Queue, second answers and image takes
description: How messages wait for the gateway, how a second answer leaves the chat's prefix alone, and how images are stored and changed.
status: stable
tags: [chat, offline, routing, images, storage]
---

# Queue, second answers and image takes

Behaviour for the user is in [cards, pictures, clips and research](../usage/rich-chat.md). Rules that need no Android are pure and tested: `agent/SendQueue.kt`, `agent/AnswerTag.kt`, `ui/AskAnother.kt`, `agent/Tiles.kt`, `agent/ImageChange.kt`. The view model `ui/Vms.kt` does the work.

## Offline queue

```
send ── gateway down, or others wait in this chat ──▶ send_queue ──▶ thread ──▶ turn
  │                                                       ▲
  └── gateway up ──▶ thread ──▶ turn ── no connection ────┘
```

| Part | How it holds |
|---|---|
| Store | `send_queue` in the open database. A waiting message is not a `messages` row, so it never reaches a replay, a summary or the context meter. |
| Leaving the queue | Deleting the row and writing the thread message are one transaction, so a message is never in both or in neither. |
| Going back | `Rh.chat` throws `Unreachable` only when no connection was made on the last attempt, or when the gateway went away before it answered. Silence is not enough: after 5 seconds of it the app tries a new connection, and two failures in a row end the call. This matters behind a VPN, which keeps its connections open when the network under it drops. A gateway that stays reachable and sends nothing never ends the call, since a long prompt can be read in silence for minutes. After 90 seconds without a byte, `Silence` puts "Nothing from the server for 1 min 30 s" under the working line with Try again beside Stop; the next byte takes it away. If nothing of an answer arrived either, the thread rows are removed and the row returns under its old id, which is its place in the order. Any other failure is an error card. |
| Tried once more | `Rh.chat` sends a request a second time when the connection was lost before the first byte, or when the server reports a fault of its own in the stream (`Broke`) before the first word or tool call. Thinking does not count as a word. This holds for a chat and for every other caller, and none of them has a retry of its own for it. A refusal is not tried again: codes 400 to 499, a known service with a reason, a photo that the model does not take, a chat that is too long. `said` keeps what the server said, word for word. |
| Reachability | `GatewayLink` holds one state per [server](model-servers.md), and the queue looks only at the one chats run on. The model list request sets it, as does a failed connect. A lost default network marks all of them at once, and a new one starts a check of each. |
| When it sends | `ChatVm.runQueue` runs from the chat screen while it is started, for the open chat only. A turn may need an approval, so no turn starts where it cannot be seen. One that has started goes on, see [Answers without a screen](background-answers.md). |
| Time | The tail is built when the turn runs, so the time hint is the send time. `createdAt` keeps the time it was typed. |
| Photos | Copied into the media folder when queued: a picked address does not survive a restart. |

## A second answer

One call of the agent with `Action.Second`, the history up to your message, and the model that was picked.

| What must not change | How |
|---|---|
| The chat's session number | Only `Action.Main` and `Action.Live` write the model of the last turn. |
| The gateway session | The call uses the chat's session id with `.think` added. |
| The summary | No compaction before, during or after the call. An answer that does not fit fails. |
| The window last seen | Not recorded, so the next ordinary turn does not compact as if the chat had moved to a smaller window. |
| The skill ledger | A separate one, emptied for each call. |
| The cached prefix | The new answer comes after the first, before either was replayed, so the next turn extends the bytes sent before. See below. |

A text answer carries the name the app asked for in `mediaPath`: `by:<model>`, `instead:<model>` when that was not the chat model, as for a photo, and `also:<server id>|<model>` for one that Ask another model added. Chats from earlier versions also hold `think:<model>`, an added answer from the server chats ran on. It is shown and replayed like the others. The stored `model` is what the server says served the turn. Answers without a tag go by the chat model in Settings.

`AnswerTag.unusual` decides whether the line under an answer names its model. Servers spell one model in several ways, such as the path of its file, so a name that differs is not enough: it is another model when the server lists both names and the one that was asked is no pool. An answer from `auto` is never marked, because a pool always answers under another name.

## Ask another model

The model comes from the job `ModelJob.Second`, or from the list. The job has no usual model: `Jobs.use` gives nothing until a person chose, and it never puts another model in the place of one that is gone. It uses the endpoint of chats, so it has no path of its own. `AskAnother.tap` decides between asking and the list, and says why the chosen model is not asked. A server list that has not loaded rules nothing out.

The same call with the model and the server that the person picked. `Agent.run` takes the id of the server, and for this one turn the Chat job of the settings points at it. So its key, its model list, its photo and tool support and what was learned about it are used. Helpers and the small calls of a tool stay on the usual servers, because the other one may have nomodel for short jobs. The prompt, the tools and the approvals are those of any turn, and everything in the table above holds.

### Two answers in the history

The conversation continues from **both**, in their order. Picking one would mean a question nobody wants to answer, or a rule that hides what is on the screen. The next message can be about either.

They are replayed as one assistant message, because the chat templates of some models refuse two in a row:

```
<first answer>

[The same message was also answered by another model, <model>:]

<second answer>
```

The words of that line were tried with the real prompt and five pairs of answers on two models. A shorter line, "Another answer, by", made one model deny the second answer when both were nearly the same.

The name comes from the stored tag, so the bytes are the same on every turn. An added answer is always the last thing in the chat and is written before its first replay, so nothing that was sent changes. When the first try was an error there is no first answer, and the other one is replayed as an ordinary answer. After a drawn picture it is a message of its own, behind the result of the draw call.

### The list

`AskAnother.choices` takes the chat models of every server that has its key, in the order of the lists, groups of models last. The names `haiku`, `sonnet` and `opus` are left out where the list marks them as aliases: they are there for programs that only know Claude. Missing lists are read when the sheet opens. The menu line is hidden only when every list is known and has nobody else. The last pick is kept in the preferences, not in a backup and not from a temporary chat.

## Image takes

| Part | How |
|---|---|
| Requests | One request for one image per take, all started together. A take therefore arrives, fails and retries alone, and any image model will do. When the model lists `seed`, each take gets its own, and so does a single image. The seed is stored with the picture. |
| Storage | One `image` message with a list of takes in `messages.tiles`. A single image keeps `mediaPath` and has no tiles. The full prompt is the message's content. `messages.made` holds how the image came to be: the seed, what it was made from and the words that asked for it. |
| Replay | A drawn image is replayed as the `image_generate` call that draws it, with the first 600 characters of the prompt, and a fixed result. It does not depend on the takes, so a retry does not change the prefix. As plain text of the assistant it taught the chat model to answer a follow-up with that text in place of a call: 18 of 72 tries on six models, against 0 of 72 as a call. |
| Drawn again | A new image message at the end, with the prompt, model and number of the first and a new seed. An edited image is edited from the same source again. A model the server no longer lists gives way to the one in Settings. A failure is a notice. |
| Try again | On the error card of a drawing, the card goes only when the new image or a new error is there. Nothing above it is dropped. |
| Cut off | A take still marked as being made when nothing is making it is shown as failed. |
| Library | Files and the History count read every finished take. |

## Changing an image

`agent/ImageMaker.kt` turns a request into what is drawn. **Make a picture** and the `image_generate` tool use the same code.

```
words + image ──▶ change or new? ── new ──▶ draw the words alone
                        │ change or unsure
                        ▼
              model for short jobs writes the whole new prompt
                        │
        server can edit? ── yes ──▶ picture + words ──▶ "Edited from image 2"
                        └── no ───▶ new prompt, old seed ──▶ "Drawn again from the new description"
```

| Part | How |
|---|---|
| Which image | The one the user picked with Change, else the newest of the chat. The chip above the text box and the request use the same function, `ImageChange.chip`. The tag of the message names the image, so Try again asks for the same. |
| Change or new | The [decision client](model-routing.md) is asked, unless the user picked the image. A chance of 0.6 or more is a change, 0.25 or less is new. Anything between, and no answer, is a change that also offers **New picture**. Without a decision model the small chat model is asked. |
| New prompt | The model for short jobs gets the old prompt and the change and keeps the rest word for word. If it says nothing usable, the change is put behind the old prompt. |
| Same seed | The first picture of a change uses the seed of the image it came from, and its model. More pictures get other seeds. |
| Can the server edit | `net/ImageEdits.kt`. A model that lists image input can. On Roundhouse and OpenRouter no other model can, because their lists say it. Elsewhere any other model is asked with a form that holds only the model name. 404, 405 and 501 mean no, kept for 24 hours. A complaint about the form means yes, kept for 7 days. Other answers are not kept. What is learned belongs to one address, path and model, and starts anew when the list says that the model takes images. |
| Which model changes it | The one that the server names for changes, `image-edit`, when it lists image input, also when another model is chosen to draw. Some models list image input and give a photo back as it was, so the server's own word comes first. Without that name it is the model that drew the picture, then the first one that lists image input. **Draw again** on an edited image asks the same way. |
| When that model fails | A model can be listed and still not answer. When `image-edit` turns the change down or breaks, the next model that can change pictures does it in the same request, and its name stands with the picture. A wrong key, no credit and a limit are said as they are, since they are the same for every model. |
| Several pictures | `ImageAsk.with` holds the pictures that are only used. The one to change is sent first, because the model puts the others into the first, and `ImageChange.order` says so in front of the words. `ImageEdits.most` says how many the model takes, the changed one included: `RhModel.pictures` when the list states a number, else 5 for `image-edit` and 1 for any other. A 400, 415 or 422 to several, from a server that states no number, ends the request with `NoSeveral` and a card. Nothing is remembered about the model, because such an answer can also be about the words or about one of the pictures. A picture is never left out after a refusal: no other model gets a part of them, and only the button of the card asks for one picture. **Try again** sends all of them again. |
| Which of several | `Role.of` gives each picture its name over the text box and the order of the request. The tag of the message keeps the choice as a fifth part, the place among the photos of the one that was tapped, as in `mode:image:1:4:-:1:0`. The photos themselves are the messages in front of it. So Try again, Draw again, a restart and a backup lead to the same request. A picture that is gone ends it before anything is sent. |
| Which one the words mean | With a photo next to a picture of the chat, the draw tool asks the decision client one question with four answers, `ImageChange.WHICH`. A chance of 0.55 or more for the picture of the chat changes that one with the photo, 0.25 or less changes the photo. Anything between, or no answer, draws nothing and the chat model asks, once. It is only asked when the server can change pictures at all. |
| Can the model draw | Some image models only change a picture. The model list of OpenRouter does not say so, its list at `/v1/images/models` does: `input_references` with a `min` above 0. It is read with the model list and kept as `RhModel.needsPicture`. Such a model is never taken by itself to draw from words and is not offered as the image model, but it may change a picture. While nothing says so, nothing is hidden. When a model of unknown kind answers 400, that list is asked again, and only if it says that the model needs a picture does the next one draw, once. A model that the person chose stays, gets no request without a picture, and the app says `krea/k3-edit only changes pictures.` |
| The edit | `Rh.edit` sends one multipart request for each picture to `ModelServer.edits`, `/v1/images/edits` unless the person set another path. No size is sent. When the server turns it down after all and no other model can, the image is drawn again from the new prompt instead, by the model chosen to draw. |
| Photo | Edited where the server can. Elsewhere a model that reads images writes a prompt from the photo and the words, and that is drawn. If it cannot, the request fails and nothing is drawn. When no model reads images, the words are drawn alone. |
| Saying so | `ImageMaker` gives `ImageChange.NO_PHOTO_EDITS` or `WORDS_ONLY` to its `note` before it asks for a description or a picture. **Make a picture** shows it under the working line, the draw tool puts it on its running step, which chat and Live both show. `ImageChange.note` gives the same line for the finished row. The tool result tells the chat model that the photo was not edited. |
| Live frame | Never stored, so it is not edited. When the turn has the frame marker and the user clearly asks for a picture of what was seen, the chat model's own description is drawn and the line is said. |
| Draw tool | Its one parameter is a description or a change. Whether the user means the newest photo, the newest image or a new picture is decided from the user's message, the description that the chat model gave, and what the picture shows. A photo that came with the message is meant when that is likely. When it is not clear nothing is drawn, and the chat model answers about the photo or asks. A photo from before has to be asked for clearly, and what was answered to it says what it shows. "Take the bicycle out" alone reads like a ride, so the description of the chat model has to be there. Once a chat holds a drawn image, the tool stays in its tool set. |

On a gateway with no edits path, `POST /v1/images/edits` answers 404 and image models list text input only. A Roundhouse with the path lists image input for the models that can edit, and answers 400 to the form for every model.

### Changing an image on iPhone

`App/ImageMaker.swift` takes the same steps, and `Agent/ImageChange.swift` holds the same questions, limits and words. Both apps have tests with the same cases. The differences:

- How a picture came to be, and the picture that a question was to change, are fields of the message. In a backup they have the form of Android, so a picture changed on one phone still knows its origin on the other.
- What is learned of a model belongs to one address and model, because the iPhone has no path of its own for edits.
- The picture that was tapped is `Entry.turned`, and what was only used is in `Made.with`.
- There is no Live frame.
- Several pictures of one request are messages of their own, one for each, so each is kept, deleted, changed and backed up like any other. The thread shows pictures in a row with the same words as one (`ChatModel.takes`), and the model reads one call for them. One that failed leaves no message.

## Schema 5

`MIGRATION_4_5` adds `send_queue` and the nullable column `messages.tiles`. There is no destructive fallback. Schema 6 is in [Storage](storage.md). `MIGRATION_6_7` adds the nullable column `messages.made`.

## Tests

`SendQueueTest`, `AnswerTagTest` (with the replay of two answers), `AskAnotherTest`, `TilesTest`, `ImageChangeTest`, `DrawsFromWordsTest` (cases in `servers/openrouter/pictures.json`), `ImageMakerTest` and `ImageEditsTest` (a local server with and without the edits path), `UnreachableTest` (a local server that refuses, drops or fails) and `MigrationTest`, which compares the migration with what Room generates for a new database. The queue runner, the transaction and the turn need an Android context and are checked by hand.
