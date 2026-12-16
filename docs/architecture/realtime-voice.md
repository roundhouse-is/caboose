---
type: Architecture
title: Realtime voice
description: "How Live talks to a model that hears and speaks in one WebSocket session: finding it from the model list, the session and its events, the same prompt, tools and gate as a turn, speaking over an answer, saving, and falling back to the loop."
status: stable
tags: [live, voice, audio, tools, realtime]
---

# Realtime voice

Live has two routes. The **loop** records a sentence, has it written down, runs a chat turn and speaks the answer ([speech](speech.md)). The **realtime** route opens one WebSocket to a model that hears and speaks itself, on OpenAI's GA realtime events. Both write into the same screen, chat and gate. The design and the survey of servers are in [Realtime voice in Live](../design/realtime-voice.md).

## Which route

| Fact | Route |
|---|---|
| The list of the chat server marks a model as realtime, see below, and it has not refused lately | Realtime, with the first such model in the list's order. No setting and no ranking |
| No model is marked, the server is signed in to (a ChatGPT plan), or the marked one refused | The loop |
| `Caps.live` | True when the loop can run (something hears and something speaks) or a realtime model is marked |

A row is marked from what the list states, never from a name:

| Stated | Marked |
|---|---|
| `roundhouse.caps.realtime` true | That row |
| An alias whose `roundhouse.target.kind` is `voice` | That alias |
| An alias whose `roundhouse.target.model` is another row of the list that is marked | That alias. An alias that states nothing, such as a pool that names itself, is skipped |
| `endpoints` or `supported_endpoints` with a path ending in `/realtime` | That row |
| A top-level `caps` object, a name such as `voice` or `realtime` | Nothing |

There is no separate probe: opening the session is the probe. A refusal is kept while the app runs, so Live does not ask again and again. A 401 or 403 waits until the key changes, anything else a day. An app restart asks again.

## The session

```mermaid
sequenceDiagram
  participant P as Phone
  participant S as Server
  P->>S: GET /v1/realtime?model=id, Authorization: Bearer key
  S-->>P: session.created
  P->>S: session.update (instructions, tools, PCM16 in and out, server VAD)
  S-->>P: session.updated
  P->>S: conversation.item.create: the chat's history, then the tail
  loop Live is on and not muted
    P->>S: input_audio_buffer.append (40 ms of PCM16, 24 kHz)
  end
  S-->>P: speech_started, transcription, response.created
  S-->>P: response.output_audio.delta, output_audio_transcript.delta
  S-->>P: response.done (a message, or function calls)
  P->>S: function_call_output items, response.create
```

| Part | Rule |
|---|---|
| Key | The server's own key in the upgrade request, sealed as for every request. Client secrets are for browsers and are not used |
| Opening | The session goes on at `session.created` and `session.updated`. 15 s only bound a server that never answers |
| Pings | Every 20 s on the socket |
| Instructions | The chat's frozen system prompt from the [context engine](context-engine.md), byte for byte, sent once |
| Tools | The chat's tools by the same rules as a turn (core tools of the window's tier, plus what the chat has used), as plain function definitions without strict mode, sent once and never changed in the session. Cards, documents, skills, Read out and the list of more tools stay out, because they need the machinery of a turn. Where the model takes no tools, or the chat's tools do not fit, the session gets the one tool `ask` instead, see below |
| Room | Prompt, tools and room for one answer (the tier's most output, at most 4096 tokens) must fit 85% of the model's window. The oldest history goes first. Where the prompt with `ask` alone does not fit, Live takes the loop |
| History | The chat's replayed text as user and assistant items |
| Tail | The context engine's tail (time, matching memories, language) as one user text item: at the start and after each answer. Never in the instructions |
| Transcription | The speech-to-text model of the same server, when it has one, so the person's words can be shown and saved |
| Rounds | The tier's rounds of a turn. After the last, `response.create` carries `tool_choice: none` |

`RtTalk` is the session as a pure state machine: server events, the ms heard and tool results go in, events to send and things to do come out. Both apps run the same cases, `realtime.json`, beside `chatgpt.json`.

## Speaking over, echo and captions

| Topic | Rule |
|---|---|
| Speaking over | On `input_audio_buffer.speech_started` while an answer plays or is made: what waits to be played is dropped, `conversation.item.truncate` goes with the ms heard, and `response.cancel` while the response is still made. Its late deltas are ignored |
| What a cut answer keeps | As much of its transcript as the ms heard are of the ms received, back to the end of a whole word |
| Echo, Android | `VOICE_COMMUNICATION` with `AcousticEchoCanceler` where `isAvailable()`. With it or a headset the microphone always sends. Without both it sends nothing while an answer plays |
| Tap to speak over | Without echo cancelling and headset, a tap on the circle, or on **Speak over the answer** under it, stops the answer as above: truncate, and cancel while it is still made. Then the microphone opens. It is the same input, `Interrupt`, in `RtTalk` |
| Echo, iPhone | `AVAudioSession` in `.voiceChat` with voice processing on the input node of Live's one engine |
| Mute | Nothing is sent. The socket stays |
| Captions | The answer from the output transcript, the person's words from the input transcript. The last words stay until the next turn has some |
| Phases | Listening while the session waits, Thinking from the end of speech to the first sound and while a tool runs, Speaking while sound plays |

## Tools and the gate

A call goes through the same gate as a call in a turn: the sheet in Live, **Always allow**, auto mode, the notification with the screen off. Nothing runs before a yes. A no is the same result as **Not now** in a chat. The result is capped and marked as service text as in a chat, and goes back as a `function_call_output` item. On Android `Agent.once` is that gate, also behind **Try again** on a declined step.

### `ask`

A realtime model that takes no tools, or one whose window has no room for the chat's tools, gets one tool, `ask`, with the argument `question`. It runs one turn of the chat model as the loop does: `Agent.run` with the chat's full tool set, its gate and auto mode, the chat's history and the question as the last user message. The question is not written to the chat, the spoken turn is. Its tool steps show as the turn's, its cards and documents are saved, and its answer, capped, is the result that the realtime model says. Its definition is the same bytes in both apps, the `ask` object of `realtime.json`.

## Saving

| What | Where |
|---|---|
| Each turn | A user message (the server's transcript, else `[Spoken]`) and an assistant message with its tool steps, as a turn of the loop. A new chat is made at the first turn, with the frozen prompt the session used |
| The answers' sound | One m4a for each session, an audio card "Spoken answers" as in [Read this to me](../usage/rich-chat.md#read-this-to-me). Only what was played is kept |
| The person's voice | Never kept |

## Falling back

| Case | What Live does |
|---|---|
| The upgrade is refused, an `error` comes before `session.updated`, `session.updated` states `turn_detection` null, or nothing comes within the bound | The loop, with "The live voice did not start, so Live uses the usual voice." The refusal is kept, see above |
| The socket goes after it opened | One new session with the saved history. If that fails too, the loop with "Switched to the usual voice." |
| Look is turned on and the list does not state image input for the model | The loop, with "Switched to the usual voice, which can see." |
| The loop cannot run either | The reason, and **Try again** |

## Parts

| Android | iPhone | What it does |
|---|---|---|
| `realtime/RtTalk.kt`, `RtWire.kt` | `Voice/Realtime.swift` | The state machine and the events it sends |
| `realtime/RtSession.kt` | `Voice/RealtimeSocket.swift` | The socket (`OkHttp` WebSocket, `URLSessionWebSocketTask`), the pings and the bound |
| `realtime/RtAudio.kt` | `Voice/RealtimeAudio.swift` | Microphone and streamed player that says when all was played. On iPhone both on one engine, so voice processing hears the answer |
| `agent/RtSetup.kt` | `App/ChatRealtime.swift`, `App/Talker.swift` | Prompt, tools, room, tail, the gate and saving; route and refusals |
| `ui/LiveRealtime.kt` | `Voice/RealtimeVoice.swift` | Captions, phases, the answers' sound and falling back |
| `RealtimeStandIn` in `RtSessionTest.kt` | `StandIn/RealtimeStandIn.swift`, `RealtimeUITests` | A stand-in server on the GA events for tests |

The chip names the realtime model by the name of the list, else by its id. On iPhone a line under the chat title does that in place of the chip, and the drawing tool is not offered in a session.
