---
type: Design
title: Realtime voice in Live
description: "When a server can hear and speak in one session, Live talks to it directly, with the same tools, approvals, memory and stable prompt, and keeps today's loop for every other server. What each service offers, how it is found from facts, the session on both phones, saving, privacy and the order to build."
status: stable
tags: [design, live, voice, audio, tools, providers]
---

# Realtime voice in Live

The owner asked why Live cannot use ChatGPT's live voice "or similar endpoints when they exist, for example Gemini and OpenRouter", and set the rule: "We need to work well with any model thrown at us."

**Live is a loop over three plain HTTP jobs that every OpenAI-compatible server shares: hear (`/v1/audio/transcriptions`), think (`/v1/chat/completions`) and speak (`/v1/audio/speech`). A realtime model is another protocol, one open WebSocket that hears and speaks itself, and no code in either app speaks it yet. ChatGPT's own voice is not reachable at all: the ChatGPT plan route allows the Responses API only, and says that audio input is not supported.**

Built for both apps on 16 December 2026 on OpenAI's GA events, see [realtime voice](../architecture/realtime-voice.md). On 19 December 2026 the owner changed how realtime voice is found: any OpenAI-compatible server is probed in the background, see section 2. Where the build differs: of the mix of section 7 every session gets the `ask` tool alone, see below; over the loudspeaker a measured echo guard and an echo rule on the input transcript keep the model from hearing itself, and a tap on the circle speaks over an answer, see section 6. Facts were read on 15 December 2026 from the providers' own pages, linked at the end. No account was made and no server was called but OpenRouter's public model list. See also [speech](../architecture/speech.md), [model servers](providers.md), [hosted and home servers](hosted-providers.md) and [Live vision](live-vision-widget-adaptive.md).

## 1. What each server offers

| Server | Realtime voice | Transport and form | Tools in the session | Key on the phone | How its list says so |
|---|---|---|---|---|---|
| OpenAI API key | Yes. `gpt-realtime-2.1`, `gpt-realtime-2.1-mini`, and `gpt-live-1.1` with its own protocol [O1] [O6] | WebRTC (`/v1/realtime/calls`), recommended for mobile, or WebSocket `wss://api.openai.com/v1/realtime?model=` [O1] [O2] | Function tools in `session.update`, calls in `response.done`, results as `function_call_output` [O3] [O4] | The API key, or a client secret of 10 s to 2 h made with it at `/v1/realtime/client_secrets` [O5] | Not at all. A model row has `id`, `created`, `object`, `owned_by`, `shutdown_date` [O7] |
| ChatGPT plan | **No.** The route is `POST /v1/responses` and `GET /v1/models` only. "Audio/video input, the Files upload API, and the transcription API aren't supported." Realtime is not named [P1] [P2]. GPT-Live needs "a trusted server with an OpenAI project API key" [O6] | | | | |
| Gemini key | Yes, the Live API. `gemini-4-live`, `gemini-3.8-live`, `gemini-3.1-flash-live-preview` and an older 2.5 preview [G2] | Its own WebSocket, `BidiGenerateContent` on `wss://generativelanguage.googleapis.com/ws/`, not OpenAI's events. Sound in: PCM 16 kHz. Out: PCM 24 kHz [G1] [G3] | Declared in `setup`, called with `toolCall`, answered with `toolResponse`. Newer models run calls `NON_BLOCKING` by default, `BLOCKING` where the model allows it [G4] | The key, or an ephemeral token for the Live API only, 30 min, 1 min to start [G5] | The native list has `supportedGenerationMethods` [G6]. That a Live model lists `bidiGenerateContent` there is **unverified**: the reference names only `generateContent` and `generateMessage` as examples |
| Gemini through its OpenAI address | **No.** `…/v1beta/openai/` documents audio input only, and no realtime path [G7] | | | | |
| OpenRouter | **Alpha.** `wss://openrouter.ai/api/alpha/realtime?model=`. Path, form, models, prices and limits "can change without notice". Access "can be limited to accounts OpenRouter enables", else 403 before the socket opens [R1] | OpenAI's realtime events for most models, with a flat GA `session.update`. Not for `gpt-live-1` | Function tools only. Supported for OpenAI's and Gemini's realtime models, passed on unchanged for some others. Hosted tools end the session [R1] | The key in the upgrade request. "Connections are server-side only for now: browser client secrets are not available during the alpha" [R1] | **Not in the list.** On 15 December the public list (`output_modalities=all`, 767 rows) had no realtime model and no realtime path in `endpoints`. A single model's page (`/models/{id}/endpoints`) shows `text+image+audio->text+audio` |
| OpenRouter, chat with sound | Audio in as `input_audio`, audio out with `modalities: ["text","audio"]` on chat completions, streamed as `pcm16` over SSE [R2] | One HTTP request per turn, not a session | As in any chat | The key | `architecture` modalities |
| llama.cpp | Yes, for some models. `/v1/realtime` on the OpenAI schema: transcription (Voxtral Realtime, live ASR), conversation (LFM3-Audio, LFM3-Omni) and full duplex (Hibiki) [L1] | WebSocket, PCM16 mono, any input rate from 8 to 192 kHz is resampled | Yes in a conversation: `tools` before the first audio, calls parsed as in chat completions [L1] | None, or the server's key | `architecture.input_modalities` and `output_modalities`. `audio` out means speech through `/tts` [L1]. Nothing says realtime |
| vLLM | Transcription only in vLLM itself: `/v1/realtime` gives `transcription.delta` [V1]. vLLM-Omni has a turn-based and a full-duplex `/v1/realtime`, "currently only supported for Qwen3-Omni" [V2] | WebSocket, a subset of OpenAI's GA events | vLLM-Omni: function tools with a tool parser switched on [V2] | | Not stated |
| LM Studio | No. Its OpenAI page lists models, responses, decisions, chat, embeddings and completions [S1] | | | | |
| Ollama | No. Chat, completions, models, embeddings, speech, transcriptions, translations and responses, no WebSocket [S2] | | | | |
| Roundhouse | Yes, by its own docs: `WS /v1/realtime` on OpenAI's GA events with a shim for the Beta ones, and `POST /v1/realtime/client_secrets`. Native speech-to-speech models, and a `voice` alias that chains hearing, a model with tools and a voice, with VAD and cut answers on speaking over. "Shipped, mock-proven", and the decision is a draft [H1] [H2] | WebSocket. WebRTC only in a later, opt-in phase [H1] | Not stated for the session in [H1]. The `voice` chain runs a model that takes tools | Its own key, as today | Local models carry `caps.realtime`, `caps.audio_in` and `caps.audio_out`, each only when true. A `voice` alias has `roundhouse.target.kind` `voice`. Cloud models carry no such flags [H3] |

Two forms cover almost all of it: **OpenAI's realtime events over a WebSocket** (OpenAI, Roundhouse, OpenRouter, llama.cpp, vLLM-Omni) and **Gemini's Live API**. WebRTC is offered by OpenAI alone, and planned by Roundhouse as an option.

**One client first: OpenAI's GA realtime events over a WebSocket.** It reaches OpenAI, Roundhouse and the home servers above, and OpenRouter once its list names realtime models. Gemini's Live API is a protocol of its own, and Roundhouse decided against serving it to clients [H1]. So Caboose reaches Gemini Live only through a server that converts it to OpenAI's form, and has no Gemini client of its own. Whether Roundhouse forwards realtime to cloud models is not stated in [H1], and its cloud rows carry no realtime flag [H3].

## 2. Finding a realtime model

Caboose never guesses from a name, a size or a price. A model becomes **realtime** from a stated fact, or from a background probe when the server's list states nothing. A name is never the fact; the probe result is.

### Stated facts win

| Step | Fact | Marked |
|---|---|---|
| Stated in the list | A row with `caps.realtime` true, or whose `roundhouse.target.kind` is `voice` (Roundhouse) | That row, the strongest fact |
| Stated in the list | An alias whose `roundhouse.target.model` is another row that states realtime | That alias |
| Stated in the list | A row whose `endpoints` or `supported_endpoints` names a path ending in `/realtime` | That row |

When the list states a realtime model, no probe is made at all. A Roundhouse states it, so its realtime models and its `voice` alias are found without any choice. The test is the field, never the name `voice`. A plain OpenAI key and most other servers state nothing, so there Caboose probes for a real server session instead.

### The probe

On 19 December 2026 the owner decided that realtime voice is found on any OpenAI-compatible server, not through a table of known providers. A realtime model reached over `/v1/responses` or chat completions is not used for voice; only a real `/v1/realtime` session counts. Where no realtime session works, Live stays the loop: hear, chat model, speak.

**Server level, once per server and key.** In the background after the model list loads, Caboose asks whether the server has a realtime endpoint at all. It tries a WebSocket upgrade to `{base}/v1/realtime`, using the server's own path prefix rules as for chat: `/v1/chat/completions` gives `/v1/realtime`, and a bare server gives `/realtime`. It closes at once and never sends audio or `session.update`.

| Answer to the upgrade | Result |
|---|---|
| Upgrade, or an error that names the model or the session | Yes: the server has the endpoint |
| 404, 405, or not upgraded without naming the model or the session | No |
| 401 or 403 | Refused for this key until the key changes |
| No answer within the time limit | Unknown: ask again with the next list |

A yes or no is kept for a day for that address and key, like the refusal memory of a session.

**Model level, only when the server has the endpoint and the list states nothing.** Caboose opens one session per candidate at `{base}/v1/realtime?model=<id>`, waits for `session.created`, and closes at once: no audio, no `session.update`, no response. Candidates are the chat rows plus rows whose stated modalities include audio. Rows that state audio come first, then names only order the rest of the probing (a name such as `realtime` or `audio` is a hint, never a fact). At most 6 models are probed per list, one at a time with a short gap, and an unchanged list is never probed twice. A model that opened a session is marked realtime exactly as one the list states, so `Caps.live` is true and Live offers **Talk anytime**. A timeout is unknown and the next list asks again; a no is kept for a day and a 401 or 403 until the key changes.

Where nothing passed, Live stays the loop and nothing is hidden. Live's way sheet says where a realtime voice came from in plain words: "Listed by your server." for a stated fact, "Checked by Caboose." for a probed model. Choosing which realtime model Talk anytime uses is described in [Decisions of the owner](#decisions-of-the-owner) (since 20 December 2026, "Chosen by Caboose" stays the default and a "Live voice" row lets the person pick another realtime model).

## 3. Which route Live takes

| Case | Route |
|---|---|
| The server of the Live voice job has a realtime model, stated or found by the probe | Realtime |
| More than one passed | The one the person picked for Live voice, else the first in the server's order. No ranking |
| None stated or found, or the probe is not done | The loop, as today |
| Only a realtime model, no hearing or voice job | Realtime. `Caps.live` becomes "the loop can run, or a realtime model passed" |

## 4. The session

```mermaid
stateDiagram-v2
  [*] --> Opening
  Opening --> Ready: session.created
  Opening --> Loop: refused or no answer
  Ready --> Listening
  Listening --> Answering: the server hears the end of speech
  Answering --> Listening: the answer is played
  Answering --> Listening: the person speaks over it
  Answering --> Asking: a tool call
  Asking --> Answering: the result is sent
  Listening --> Ending: End or five quiet minutes
  Answering --> Reopening: the socket drops or the time is up
  Reopening --> Listening: the transcript is sent again
  Reopening --> Loop: it fails once more
  Ending --> [*]
```

| Part | Android | iPhone |
|---|---|---|
| Socket | `OkHttpClient.newWebSocket`, the client every request already uses, with a ping each 20 s | `URLSessionWebSocketTask`, `sendPing` each 20 s |
| Microphone | `AudioRecord` with `VOICE_COMMUNICATION` and `AcousticEchoCanceler`, in `MODE_IN_COMMUNICATION`, see section 6 | The one `AVAudioEngine` of Live with voice processing on the input node |
| Sound in | PCM16 mono at the rate the session states: 24 kHz for OpenAI, the model's own for llama.cpp. Cut into 40 ms parts, base64 | The same |
| Sound out | PCM16 on one `AudioTrack` with `USAGE_VOICE_COMMUNICATION`, to the loudspeaker without a headset | The same, through `AVAudioPlayerNode` |
| Screen off | The Live foreground service holds the socket as it holds the loop | `audio` in `UIBackgroundModes`, as today |
| Mute | Nothing is sent. The socket stays | Nothing is sent. What the microphone hears is dropped at once, as today |
| Session length | OpenAI and Roundhouse end a session after 60 minutes [O4] [H1]. A new session gets the transcript so far as text items, and Live goes on |

**Why WebSocket and not WebRTC.** OpenAI recommends WebRTC for phones [O2]. Only OpenAI offers it today, and Roundhouse, OpenRouter, llama.cpp and vLLM-Omni have a WebSocket. WebRTC would add a large native library for one service. What WebRTC brings, echo cancelling and cutting unheard sound, the phones and two events do here.

**The key.** The person's own key goes in the upgrade request from the phone, sealed as for every request (invariant 3). Client secrets exist so that a developer's key stays on the developer's server, and Roundhouse makes them for browsers [H1]. Caboose has no server and the key is the person's, so it does not need them.

## 5. Tools, approvals, memory and the prompt

| Topic | Rule |
|---|---|
| Instructions | The chat's frozen system prompt, `ContextEngine.freeze`, byte for byte, as `instructions`. Sent once when the session opens, never changed in the session (invariant 1) |
| Tools | One tool, `ask`, sent once, the same bytes in every session. Calls it once with the whole request for reasoning, calculation, planning, general knowledge, current facts, tools or actions; only greetings, thanks, short social replies and simple clarifications stay local. See [the mix](#7-falling-back-and-mixing) |
| The history | A Live in an open chat sends the replayed history as text items before the first sound, the same bytes as a chat turn |
| Volatile context | The tail of [the context engine](../architecture/context-engine.md#rules): the time, the next days, matching memories, a folder card and the language. In a session it is only the time and the next days, as one user text item after the person's words and before each answer, see [the session](../architecture/realtime-voice.md#the-session). It never goes into the instructions. So the time is that of the end of the last answer |
| A call | It goes into the same gate as a call in the loop: the bottom sheet in Live, **Always allow**, auto mode, the notification with the screen off (invariant 4). Nothing runs before a yes |
| While it waits | The model waits for the result and a new `response.create`. Speech while a question waits is heard, but it is no yes |
| No | The same result as **Not now** in a chat |
| Results | Capped by `capResult` and marked as untrusted service text, as in a chat |
| Rounds | The same limit as a turn of the loop. After that the next `response.create` carries `tool_choice: none` |
| Memory | The same memory tools and tail. What the session learns is saved as in a chat |

## 6. Speaking over it, echo, captions and saving

| Topic | Rule |
|---|---|
| Speaking over an answer | With a headset, on `input_audio_buffer.speech_started`: playback stops and what waits to be played is dropped. The server gets `conversation.item.truncate` with the milliseconds heard, and `response.cancel` while it is still made [O4]. Roundhouse then cuts the text of the answer at that point too [H1] |
| Echo | Three layers, below. A headset: full duplex. The loudspeaker: the microphone goes through only where it is clearly louder than the measured echo, else talking in turns, and a tap on the circle speaks over the answer. Words that are still the answer heard back are dropped |
| Captions | The answer from the output transcript (`response.output_audio_transcript.delta`), never the words of a reply to an echo. The person's words from the input transcript where the server gives one. OpenRouter refuses transcription settings for several models [R1], so there the caption of the person shows "Listening" only |
| Saved text | Each turn becomes a user message and an answer, with its tool calls and results, as a turn of the loop. A cut answer keeps the words that were heard. The person's words come from the server's transcript, else from the ear of the phone after the turn when it is loaded, else the line `[Spoken]` |
| Saved sound | None. The text of each answer stays and Read aloud replays it. Clips that earlier versions kept stay in their chats and are not listed under Files. The sound of the person is never kept |
| Later chats | The saved turns replay as text, so a chat that went through realtime reads like one that went through the loop |
| Look | A frame goes in as an image item where the list states image input for that model. Where it does not, turning on the camera moves that Live to the loop |

### Echo on the loudspeaker

On the owner's first real run (17 December 2026, Android, loudspeaker, Roundhouse's `lfm3-audio-2b`) the app heard its own answer: the input transcripts read "Stand.", "Stat,", "Stay at?" and "San is a" while the answer said "Staan is a European search API". Each echo cut the answer and started a turn, and Live looped into searches. A second run in the stand-in, with the echo rule in place, still saved "It is ten past six in the evening in" and 1 s of sound: dropping the echo's words was not enough, the speech it started had already cut the answer. The phone had `AcousticEchoCanceler.isAvailable()`, so the microphone sent all the time, but the answer played as `USAGE_ASSISTANT` outside the call path, where most phones take the canceller's reference. `isAvailable()` says nothing about whether it works.

| Layer | Android | iPhone |
|---|---|---|
| 1. The call path | `MODE_IN_COMMUNICATION` is set before the player and the microphone, the answer plays as `USAGE_VOICE_COMMUNICATION`, and `setCommunicationDevice` (API 31+, `setSpeakerphoneOn` before) picks a headset that can carry a call, else the loudspeaker. The canceller sits on the microphone's own session, opened after the mode. On End the device is cleared and the mode the phone had comes back. Needs `MODIFY_AUDIO_SETTINGS` | `.playAndRecord` in `.voiceChat` with voice processing on the one engine, as before |
| 2. The measured guard | `EchoGuard`, the same rule as on iPhone | `EchoGuard`. It costs nothing where voice processing works: the echo it measures is then low, and the person gets through at once |
| 3. The echo rule | `RtWire.echo` in `RtTalk` | `Realtime.isEcho` in `RealtimeTalk` |

On the owner's second run (0.8.0, the same phone and model) the answer still stopped with nobody speaking: the caption read "…not provided in the conversation", Live was back to Listening, and the input transcript was "In the name.". Two paths could cut it on echo alone: the guard opened on echo that came in bursts its percentile did not foresee, as a canceller that adapts or is not linear lets through, and an opening stopped the answer at once; and "In the name." was 0.56 close to the answer, under the 0.6 of the echo rule, so it counted as the person's.

**The guard.** For each 40 ms part it compares the microphone's level with the loudest part played in the 400 ms before, which covers output latency, the microphone's buffer and the room. The played level includes the volume the answer is turned to. While the answer sounds, it measures the 90th percentile of microphone minus played level over the last 3 s: the echo. A part is louder when it is above -55 dBFS, 10 dB, about twice as loud to the ear, above that echo, and above the loudest echo of the last second. Three louder parts in a row (120 ms) open the microphone, and the parts that waited go first, so the server hears the first syllable. Until then each part waits 120 ms and goes as silence, so the server's turn detection hears quiet, not the answer. Nothing opens during the first 400 ms of echo, which are measured. With a headset every part goes as heard. When the echo of an ordinary part of the answer plus the 10 dB reaches the person's own voice, measured between answers as parts 15 dB above the room's floor, the two cannot be told apart: nothing opens while the answer sounds, and the microphone opens 400 ms after it drained. The tap speaks over it then.

| Guard | Value | Why |
|---|---|---|
| Opens | 3 louder parts in a row, 120 ms | A click or one loud syllable of the answer does not |
| The bar | 90th percentile of the echo + 10 dB, at least the loudest echo of the last 1 s | A burst louder than the percentile is not taken for the person when one like it came a moment before |
| The person | 15 parts of an opening louder than the bar it opened at, 600 ms | Three syllables or more of a clear voice. The owner's echoes were written down as one to three short words, under a second of speech, and echo in bursts is louder only in parts of it; a voice speaking over an answer is louder nearly all the time |
| Echo after all | Not the person within 1 s, or 600 ms at the echo's level | Its parts are the floor of the bar for the next second. They stay out of the percentile, so a voice that stopped too soon does not make the echo look as loud as the person |
| Turned down | To a third of the volume, about 10 dB | Clearly softer, still easy to follow, and less echo while it is decided |

**The echo rule.** Words whose speech started while the answer sounded, or up to 2 s after it drained, are held until their transcript comes. They show nowhere and nothing is asked for them, and a reply the server made by itself is not played yet. Near the character the answer's sound had reached when the speech started, the rule takes the run of the answer's whole words that is closest to them by edit distance over letters and digits. The window reaches 45 characters back, about 3 s of speech, since `speech_started` comes after the server's turn detection, the network and the guard's hold, and the answer's text can run ahead of its sound; and 15 characters ahead plus the length of the heard words, since an item's words run on from where its speech started. The transcript's own delay, 0.5 to 3.7 s on Roundhouse, does not move the place: it is taken when the speech starts.

| Words held | Taken for | Then |
|---|---|---|
| At least 0.6 close | The echo | Gone from the session, nothing saved, the answer plays on |
| After the guard let sound through over that answer: at least 0.5 close, or fewer than 2 words or 10 letters, or a transcript that failed | Maybe the echo | The same as the echo. The owner's garbled echoes had 4 to 9 letters, and "In the name." was 0.56 close |
| Anything else | The person | The answer stops, and they are answered |

Fewer than 4 letters are never close to anything, so "yes" or "no" while the guard held the answer back stay the person's. The trade-offs, measured on invented answers and interjections: the person's own words reach 0.5 by chance about once in 30 near the sound, and 0.6 never; with the wider window that is 3.5 % in place of 2.6 %. A person who repeats the answer's last words while it still sounds can be taken for its echo, and a short "stop" over the answer is no turn: the guard hears a voice that goes on, and the tap stops the answer at once.

**What stops an answer.** Over the loudspeaker the app decides, not the server's VAD, which hears the answer as well as the person. The session sends `interrupt_response` false (OpenAI's field: on false, a VAD start no longer cancels the answer; Roundhouse honours it in both of its realtime modes). Nothing stops the answer on sound alone:

| What happens | The answer |
|---|---|
| The guard opens | Turned down, and the microphone's sound goes to the server |
| The guard hears the person for 600 ms | Stops: truncated at the ms heard, cancelled while it is made |
| Words held over it are the person's, see the echo rule | Stops the same way |
| The guard closes as echo and no held words wait, or they turn out to be the echo or a fragment | Back to full volume, the words are dropped, nothing is cut |
| A tap | Stops at once |

If a server cancels an answer anyway and the words were an echo, what the model made of the answer is saved whole and nothing is marked as cut. The field is set once, when the session opens; a headset that comes later needs no change, because the app then cuts on speech by itself.

Debug builds of both apps write one line per answer with numbers only, see [debug flags](../reference/debug-flags.md): what the guard measured and when it opened, turned down, turned up and stopped, and the echo rule's scores.

The cases of all three are in `realtime.json`: `guard`, `echo`, `heard` and the echo talks.

## 7. Falling back and mixing

| Case | What Live does |
|---|---|
| The session does not open | The loop, without a word, when it can run. Else the reason, in the app's own words |
| The socket drops | One new session with the transcript. If that fails, the loop with the same chat, and the caption says "Talk anytime stopped, so Live goes one at a time." |
| The person picks the other way | The same chat moves to it at once, with the line "Now one at a time." or "Now talk anytime.", see below |
| Every session | **The mix.** The session gets one tool, `ask`, whose argument is the question. It runs one turn of the loop's think step, `Agent.run` on the chat model with the chat's full tool set and the same gate, and returns its answer as the result, which the realtime model says |
| The person turns on the camera without stated image input | The loop, see above |

**The choice.** Where both can run, the person picks by a tap between **Talk anytime** (realtime: it answers at once and can be spoken over) and **One at a time** (the loop: it waits until the person has finished, and works with every model and over the loudspeaker). **One at a time** always uses the chosen chat model for reasoning; the realtime model is voice only (it may be offered for text to speech when it exposes voices, never as the loop reasoning model). The chip at the top of Live names the way, never the model. A tap opens a small sheet with the two ways, one plain line each, and the model's name in its small print; screen readers hear the name with the chip. An alias such as Auto names no model, so for One at a time the small print names the model that gave the last answer in the chat, else "Chosen by Caboose". The sheet opens in full and scrolls, so its last line stays above the gesture bar. The choice is kept per server that chats run on (`liveWays`, by server id on Android and by address on iPhone, not in a backup), and until a pick it is Talk anytime, as before. A pick during Live cancels the running way and starts the other with the same chat: in the loop a question that waits gets a no and an answer on its way stops. The app never switches by itself for echo. Only the failures above move Live to the loop, and they leave the kept choice alone; a tap on Talk anytime then tries again. Where only one way runs, because no realtime model passed or nobody hears or speaks for the loop, the chip is not drawn (invariant 2). `LiveDrive` is the same on both apps.

The mix is the "realtime speech with tools on another model" case. It is OpenAI's GPT-Live idea with Caboose as the backend [O6]. The voice model talks, the chat model acts and reasons: the model the person chose for the chat handles reasoning, calculation, planning, general knowledge, current facts and tools, and the approvals stay in one place. Only greetings, thanks, short social replies and simple clarifications stay local, and the after-answer judgement (`RtOwes`, `RealtimeOwes`) sends direct substantive answers through `ask` alongside promised look-ups and claimed actions. It is one rule for every realtime model, never a choice by its size or name. The first real sessions showed why: a small voice model with the chat's tools searched the web for nearly everything it heard, built a query from private memory on a filler word, and wrote calls into its captions. With `ask` alone, the web and every other tool run only through the chat model with the usual approvals, so a voice fragment cannot send memory text to a search.

### How soon the answer comes

The voice model gets the answer as one result, so its voice begins when the chat model is done, not with its first sentence. The loop reads sentence by sentence. What keeps the wait short, on both apps:

| When | What happens |
|---|---|
| Live opens | On the person's own server the chat model reads the prompt and the tools at once, so that it is loaded and has read them. How much of that a server keeps is its own matter. Also on mobile data, where its 30 to 60 KB are less than a second of the sound that Live sends. Not for a model of a service that would bill it, and not while the chat answers |
| A question comes | No look at the missing tools goes before it, see the [context engine](../architecture/context-engine.md#which-tools-a-chat-carries) |
| A round of calls only set things in the calendar or a reminder, and all of them worked | Two questions to the decision model (`besides` and `kind`) say whether the message holds one more wish or a question. If neither sees one, the results are the answer. In doubt the chat model goes on, which takes 2 to 3 seconds more and drops nothing. The voice model has its own words, so no round goes by for the wording. Realtime only, because the loop reads the answer aloud |
| The voice model asks again after a result, and the person said nothing since | It gets that result again. The chat model had the words of the person with the first question and answered all of them. Where nobody wrote the words down, only the same question counts. A fault is asked again |
| The server states that it still loads a model | Live says so: "Your server is loading the voice model. This can take a minute.", or the chat model. The line goes when the session is ready or the first words are there. The question for it goes beside the wait and never before it |

What is said while a question is worked on is kept. When it calls the question off or replaces it, the question stops. Otherwise it goes to the voice model once the first answer was heard.

## 8. Any model in the loop

The loop's think step meets models that write a tool call as text instead of the tool field, and models with no tool support at all. A model with none answers in words, after one refused request rules tools out for 24 hours ([context engine](../architecture/context-engine.md#rules)), and Live speaks that answer. A fix that is under way reads a tool call written as plain text, runs it through the same gate, and keeps its text out of the caption and the voice, as Live already does for a card written as text ([speech](../architecture/speech.md#the-three-users)). Realtime sessions deliver calls as events, so they do not need it.

## 9. Privacy

Today the phone decides where a sentence ends and sends each recording after it. A realtime session streams the microphone while Live is on and not muted, silence and the room included. The [policy](../contribution/website.md#the-privacy-policy) would need, before release:

> In Live, when your server can talk in real time, the sound from the microphone goes to it all the time Live is on and not muted, not only after each sentence. It hears and answers with its own voice. Caboose keeps the words of both sides in the chat, never the sound of your voice or of the answers.

The line "A ChatGPT plan never gets the sound of your voice" stays true. The [store answers](../reference/store-privacy-answers.md) are checked in the same change.

## 10. What the person sees

| Topic | Rule |
|---|---|
| Choice | One, in Live itself: Talk anytime or One at a time, see [section 7](#7-falling-back-and-mixing). Realtime is the first way where a probe passed. Under Settings > Models, "Live voice" (after Text to speech) lets the person pick among the realtime models found (stated facts first, then probed models; never by name), each marked "Listed by your server" or "Checked by Caboose", with "Chosen by Caboose" as the default; hidden when no realtime model exists. Tapping the "Model: ..." line under Talk anytime in Live's "How Live talks" sheet opens the same picker |
| Live screen | The chip names the way, never the model: beside the clock, or on a line of its own in large text so it never crowds ON AIR. At least 48 dp or 44 pt high. Speaking over an answer works |
| Cost | Nothing is shown, no limit and no warning, as everywhere in Caboose |
| Who wrote this | Names the realtime model, or both models in the mix |
| Where the realtime voice came from | The way sheet's small print says "Listed by your server." or "Checked by Caboose." The Live voice picker marks each model "Listed by your server" or "Checked by Caboose" |

## 11. Order to build

| Step | What | Size |
|---|---|---|
| 1 | Shared cases `realtime.json` beside `chatgpt.json`: probe answers and their result, event streams and the states they give, truncate times, the gate | S |
| 2 | Android: OpenAI-form session and probe, `Caps.live`, route choice, the tail item, the gate, captions, saving | L |
| 3 | Android: speaking over, echo cases, reopening, the mix | M |
| 4 | iPhone: steps 2 and 3 on `URLSessionWebSocketTask` | L |
| 5 | Privacy line and store answers, shown to the owner first | S |
| 6 | A trial against a Roundhouse and with real accounts, only with the owner's yes | S |

### Tests without accounts

| Test | Stand-in |
|---|---|
| Android unit tests | OkHttp's `MockWebServer` with `withWebSocketUpgrade`: a scripted realtime server that answers `session.update`, streams sound and transcript deltas, calls a tool, drops the socket and answers 403 |
| iPhone | A `RealtimeStandIn` in `ios/StandIn` on the Network framework's WebSocket, run by the same `realtime.json` |
| Sound | Recorded PCM of a few spoken lines goes in, and the timing of the stand-in's sound out is checked against truncate times |
| Real servers | Later, and only with a yes: a Roundhouse, whose realtime is mock-proven and not yet tried in the field, and llama.cpp with LFM3-Audio. No account at a service |

## Decisions of the owner

On 15 and 16 December: the microphone may stream all the time Live is on and not muted (question 3), and the policy says so. The chat keeps the text, never the person's voice, and since 19 December not the answers' sound either (4). The app picks the realtime model itself with no new setting (5, changed on 17 and 20 December, below). Look moves Live to the loop unless the list states that the model takes images (6). Questions 1 and 2 are open.

On 19 December 2026 the owner decided that realtime voice is found implicitly on any OpenAI-compatible server, not through a table of known providers: "A realtime model reached over /v1/responses or chat completions is not used for voice (it gets nowhere); only a real /v1/realtime session counts. Where no realtime session works, Live stays the loop (hear, chat model, speak), as today." Stated facts still win and need no probe; where the list states nothing, the server and then its models are probed in the background.

On 17 December 2026 the owner changed decision 5: the person chooses by a tap between the realtime voice and the usual loop, because a person knows best which suits the room, and the app does not switch by itself for echo, because "automatic switching is error-prone". The switches on real failure stay: the session does not open, the socket drops twice, or the camera needs a model that can see. The chip had named the model ("LFM3 Audio 2B"), which says nothing to people who are not technical, so it names what the person gets.

On 20 December 2026 the owner changed decision 5 and open question 5 again: on Android with Roundhouse, Live's "How Live talks" sheet showed "Talk anytime ... Model: LFM3 Audio 2B, Listed by your server", yet Settings > Models had no row for it and nothing let the person pick another realtime model or switch it in Settings. The owner wants to choose. Settings > Models now has a "Live voice" row after Text to speech, defaulting to "Chosen by Caboose" (the automatic pick) and hidden when no realtime model exists (invariant 2). Its picker lists only models the app already counts as realtime (stated facts first, then the background probe; never by name), each marked "Listed by your server" or "Checked by Caboose", plus "Chosen by Caboose", with the same multi-server rules as the other job rows. Tapping the "Model: ..." line under Talk anytime in the "How Live talks" sheet opens the same picker; the choice applies at once (restarting an open realtime session cleanly, else used from the next Live). The pick is stored like the other job picks, per server, and falls back to the automatic pick with a quiet line when the picked model disappears.

## Open questions for the owner

1. Roundhouse states `caps.realtime` for local models only. Should its cloud rows say so too, and does a realtime session forward to cloud models, Gemini Live among them?
2. OpenRouter's alpha says "server-side only for now". A person's own key on their own phone is not a developer key in client code, but should OpenRouter be asked before Caboose connects from phones?
3. The privacy line in section 9: may sound stream all the time Live is on, or should the phone still cut silence before sending?
4. Answered on 19 December 2026: only the text. The sound of the answers is not kept.
5. Answered on 19 December 2026 and updated on 20 December 2026: a plain OpenAI key or any other server whose list states nothing is probed in the background and stated facts still win; a "Live voice" row in Settings > Models (and tapping the "Model: ..." line under Talk anytime in "How Live talks") now lets the person choose which realtime model to use, with "Chosen by Caboose" as the default and hidden when no realtime model exists.
6. Look without stated image input moves Live to the loop. Is the switch acceptable, or should Look be hidden in a realtime session?

## Sources

**OpenAI.** [O1] [Realtime API](https://developers.openai.com/api/docs/guides/realtime). [O2] [Realtime with WebSocket](https://developers.openai.com/api/docs/guides/voice-websockets.md?api=realtime). [O3] [Tools and MCP](https://developers.openai.com/api/docs/guides/realtime-mcp.md). [O4] [Managing conversations](https://developers.openai.com/api/docs/guides/realtime-conversations.md). [O5] [Client secrets](https://developers.openai.com/api/reference/resources/realtime/subresources/client_secrets/methods/create). [O6] [GPT-Live](https://developers.openai.com/api/docs/guides/live.md) and [voice agents](https://developers.openai.com/api/docs/guides/voice-agents.md). [O7] [Models list](https://developers.openai.com/api/reference/resources/models/methods/list) and [models](https://developers.openai.com/api/docs/models). [P1] [Plan use: models and requests](https://developers.openai.com/siwc/token-sharing-open-source/models-and-inference.md). [P2] [Limits of the preview](https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations.md).

**Google.** [G1] [Live API](https://aistudio.google.com/docs/live-api). [G2] [Capabilities](https://aistudio.google.com/docs/live-api/capabilities). [G3] [WebSocket start](https://aistudio.google.com/docs/live-api/get-started-websocket). [G4] [Tools](https://aistudio.google.com/docs/live-api/tools). [G5] [Ephemeral tokens](https://aistudio.google.com/docs/live-api/ephemeral-tokens). [G6] [Models reference](https://aistudio.google.com/api-reference/models). [G7] [OpenAI compatibility](https://aistudio.google.com/docs/openai).

**OpenRouter.** [R1] [Realtime audio (alpha)](https://openrouter.ai/docs/guides/overview/multimodal/realtime). [R2] [Audio](https://openrouter.ai/docs/guides/overview/multimodal/audio.md). Also the [model list](https://openrouter.ai/api/v1/models?output_modalities=all) and [one model's endpoints](https://openrouter.ai/api/v1/models/openai/gpt-realtime-2.1/endpoints).

**Roundhouse**, in its own repository. [H1] The Roundhouse server's D1062, `docs/adr/0098-realtime-and-audio.md` (draft). [H2] `docs/capabilities.md`, the rows on audio and real-time voice. [H3] `crates/rh-gateway/src/pipeline/model_listing.rs`, the `caps` and `roundhouse.target` objects of `/v1/models`.

**Home servers.** [L1] [llama.cpp server](https://github.com/ggml-org/llama.cpp/blob/master/tools/server/README.md). [V1] [vLLM speech to text](https://docs.vllm.ai/en/stable/serving/online_serving/speech_to_text/). [V2] [vLLM-Omni realtime](https://docs.vllm.ai/projects/vllm-omni/en/latest/serving/realtime_openai_duplex_api/). [S1] [LM Studio](https://lmstudio.ai/docs/developer/openai-compat). [S2] [Ollama](https://docs.ollama.com/api/openai-compatibility).
