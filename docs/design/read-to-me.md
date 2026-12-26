---
type: Design
title: Read this to me
description: "When someone asks to hear a page, a file or an answer, the app reads its own words out and keeps them as audio in the chat, in the background and with the screen off, on Android and iPhone."
status: draft
tags: [design, voice, audio, chat, tools]
---

# Read this to me

Someone asked in a chat: "Can you read this page out to me please" and a link. The model fetched the page and typed a long summary. They wanted to hear the page.

The fix is a tool that takes a **source**, not text. The app fetches the words itself, starts speaking at once and keeps the sound in the chat. The model only says that it plays.

## What the person sees

| Step | What happens |
|---|---|
| They ask to hear a page, a file or an answer | The model calls `read_out` with the source. No summary is typed. |
| The first words | Heard after one short part is made, a few seconds. A card stands in the chat. |
| The card | Title, length so far, play and pause, a bar to move in what is made, speed, share. While it is still made it says so, and the length grows. |
| They press Home or lock the phone | It goes on. The notice (Android) or the lock screen (iPhone) has the title, play and pause. Headset buttons work. Of a chat under the lock of [Your health](health-folder.md) it stops when that lock shuts, 5 minutes later. |
| Later | The card plays the whole file again, also without a connection. Share sends the file. |
| The file is gone (cache full or old) | "Audio no longer stored." with **Make it again**, which reads the source again. |

Words on the card: `Making audio · 2:10 so far`, `Could not make audio.`, `Audio no longer stored.` and **Make it again**, **Share**.

## The tool

| | |
|---|---|
| Name | `read_out`, label `read.out`, shown as "Read out a page or file" |
| Argument | `source`: a full web address, the name of a file or document in this chat, or `answer` for the last answer |
| Description | Read a web page, a file or document in this chat, or the last answer out loud and keep it as audio. For "read this out", "read it to me", "I want to listen to it". It plays at once, so write none of its words |
| Result | `Playing to the user now: "<title>", about <n> minutes. A player is in the chat. Do not write out or summarise its text; one short line is enough.` The minutes are counted from the words, at 150 a minute |
| Errors | The page could not be read, no file of that name, nothing to read, no voice |
| Risk and default | `remote`, allowed without asking, like `clip_make`: it sends nothing to anyone but the speech server and changes nothing |

`clip_make` stays for words the model writes itself, such as "make a clip that says good morning". Its description now points to `read_out` for a page, a file or an earlier answer. Which tool fits is left to the model and the decision model, by these descriptions. The word list of the planner without a decision model is only its last fallback, as before.

### Where the words come from

| Source | Android | iPhone |
|---|---|---|
| Web address | `WebPages.page`: the page text without scripts, styles, templates, JSON islands, hidden parts, menus, headers, footers, forms or buttons, with `article` ahead of `main`. PDF pages too | `WebPages` and its readable text, the same rules |
| File or document in the chat | `DocTool.whole`, the same file names as `document_read` | The text of the attached file or document |
| `answer` | The newest answer in the chat with words | The same |

The title is that of the page, the name of the file, or the first line of the answer. The words go through `Speakable` as for Read aloud, so numbers, links and marks are said the same way.

The page reader is the same one that `web_fetch` uses for the model, so neither the model nor the voice sees HTML tags, script, JSON of a framework page, hidden menus, cookies notices or footers. A code block or inline code is not read symbol by symbol: the voice says once "A code example is shown on the page." and goes on. Tables read as rows in words. Images are not loaded and their alt text is not read.

## Making the sound

```mermaid
flowchart LR
  S[Source] --> W[Words]
  W --> P["Parts: first short, then larger"]
  P --> M["Speech: server, else phone"]
  M --> F["File grows part by part"]
  F --> Pl[Player]
  M -.->|next part made while one plays| P
```

- **No length cap.** The 2000 characters of a clip do not apply. `ReadAloud.parts` cuts the words at lines, sentences and clauses, the first part about 120 letters so that it is heard soon, each next one up to three times the last, at most 1200.
- **The next part is made while one plays**, as for Read aloud. A long page plays from the start while the rest is made.
- **One file, written as it grows.** Each part is added to one WAV file, and its header is written again after each part. A file cut off by a crash is still a whole, shorter file. It plays from this WAV while it is made.
- **Kept small.** When the making ends, the WAV becomes AAC in an `.m4a` file, about 0.4 MB a minute in place of 2.9 MB, and the WAV goes. What plays reads on from the WAV it has open. Share sends the m4a under the title, made safe for file names, or `Caboose audio`; it stays stored under its own name. Clips are kept the same way, and old WAV clips still play.
- **One rate.** When the server fails and the phone reads the rest, the phone's parts are converted to the rate of the first part.
- **Who speaks** is the rule of Read aloud ([who speaks](../architecture/speech.md#who-speaks)): the server's voice when it has one, else the phone's. With the phone's voice the words stay on the phone.
- **Where it is kept**: Android puts it with the clips, in the cache, evicted past 200 MB or 14 days. A temporary chat keeps it in its own folder, deleted with it. The iPhone keeps it in its caches folder by the same rules.

## Offering it

`read_out` is offered when someone can speak: a server with a speech model, or the phone's own voice. That is the rule of Read aloud. `clip_make` keeps its own rule, a server with a speech model.

The tool block stays the same from turn to turn: `read_out` is added at the end of the built-in tools, so the tools before it keep their place, and it is in or out by the same capability that shows Read aloud, not by the words of a message.

## Playing in the background

| | Android | iPhone |
|---|---|---|
| Keeps playing | A foreground service of type `mediaPlayback`, started when playing starts | `AVAudioSession` category `.playback`, mode `.spokenAudio`. `audio` is in `UIBackgroundModes` |
| Controls outside the app | A `MediaSession` and a media notice with the title, play, pause and stop | `MPNowPlayingInfoCenter` with title, length and place, `MPRemoteCommandCenter` with play, pause, toggle, seek and skip by 15 seconds |
| Headset | Media buttons through the session. Playing pauses when the headset is pulled out | The same, through the remote commands and the route change |
| Another app plays | Audio focus is asked for. Playing pauses when it is taken, and goes on after a short loss | The session interruption pauses it, and it goes on when iOS says it may |
| Ends | At the end of the file, on stop, or when another card plays | The same |

Only one thing plays at a time. A card, the answer's Read aloud and Live stop what plays.

## The answer's Read aloud

The menu of an answer has **Keep as audio** next to **Read aloud**. It makes the same card from that answer. Read aloud itself keeps nothing, and plays through the same player and service, so it too goes on with the screen off and has controls on the lock screen.

## Privacy

With the server's voice, the words of the page, the file or the answer go to the speech server, as for Read aloud. With the phone's voice they stay on the phone. The page itself is fetched by the phone, as for `web_fetch`. The privacy policy says that reading a page or a file aloud and making a clip send their words to the server that speaks.

## Rules kept

- The prompt prefix does not move: one fixed tool at the end, in or out by capability only.
- Only offered when a voice exists.
- Logs carry lengths and hashes, never the words.
- Waits are on events: the player's end, a part that is made, the service that started. Time limits only bound a failure.

## Not in this

- Pages that need a sign-in or are drawn by scripts. `read_out` says it could not read them, and the model can use the browser and then read out the answer.
