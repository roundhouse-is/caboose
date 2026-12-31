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
| The list of the chat server marks a model as realtime, stated or found by probing, see below, and it has not refused lately | Realtime, with the first such model in the list's order. No setting and no ranking |
| No model is marked, the server is signed in to (a ChatGPT plan), or the marked one refused | The loop (**One at a time**). Always uses the chosen chat model for reasoning; a realtime model is voice only and is never used as the loop reasoning model, though it may be offered for text to speech when it exposes voices |
| `Caps.live` | True when the loop can run (something hears and something speaks) or a realtime model is marked |

On 19 December 2026 the owner decided that realtime voice is found implicitly on any OpenAI-compatible server, not through a table of known providers. A realtime model reached over `/v1/responses` or chat completions is not used for voice; only a real `/v1/realtime` session counts.

A row is marked from what the list states, never from a name:

| Stated | Marked |
|---|---|
| `roundhouse.caps.realtime` true | That row |
| An alias whose `roundhouse.target.kind` is `voice` | That alias |
| An alias whose `roundhouse.target.model` is another row of the list that is marked | That alias. An alias that states nothing, such as a pool that names itself, is skipped |
| `endpoints` or `supported_endpoints` with a path ending in `/realtime` | That row |
| A top-level `caps` object, a name such as `voice` or `realtime` | Nothing |

When the list states no realtime model, both phones probe in the background after the list loads. The page for adding a server does the same as soon as its check has a list, and offers **Live voice** with the other jobs, ticked when nobody does it yet. Adding the server takes up a look that still runs or that ran out of time, as with a model that is still loading; what is known is not asked again. After that, only a server that has a job is asked: one without any, or a spare that waits for a yes, is not. The rules of the probe:

| Probe | Rule |
|---|---|
| Server, once per server and key | A WebSocket upgrade to `{base}/v1/realtime`, with the chat path's prefix rules (`/v1/chat/completions` gives `/v1/realtime`, a bare server `/realtime`). 404 or not upgraded means no; an upgrade, or an error that names the model or the session, means yes. Close at once; never send audio or `session.update` |
| Model, after a yes and a list that states nothing | Open `{base}/v1/realtime?model=<id>` per candidate, wait for `session.created`, close at once: no audio, `session.update` or response. A session that opens marks the model realtime exactly as a stated one |
| Candidates | Chat rows plus rows whose stated modalities include audio, never from a name. Audio modalities first, then names order the rest as hints. At most 6 per list, one at a time with a short gap |
| Kept | A yes counts for a day, and a no as the table below says. What passes and a timeout are unknown, and the next list asks again. An unchanged list is never probed twice, and a stated fact needs no probe at all |
| Live info | The way sheet's small print says "Listed by your server." or "Checked by Caboose." No new setting |

A session that Live opens is also its own check. Only an answer that says it is not possible is remembered. One rule decides for Live and for the probe, `RtProbe.no` and `RealtimeProbeRules.no`, held to the `refusals` cases of `realtime.json`:

| Refusal | Counts |
|---|---|
| 401, or an error event with the code `invalid_api_key` or the type `authentication_error` | Until the key is another one |
| 403, 404, 405, 501 and other answers without an upgrade, a session without turn detection that states no sound for its answers, takes no end of speech or answers by itself, or an error event that says the request or the model is not possible | A day |
| No answer until the bound of 15 s, while the server does not say that the model loads, or three minutes while it does | Until the model list of the server loads again |
| 402, 408, 429, other 5xx, any other error event, no network | Not at all: the next Live tries again |
| The server takes the socket and closes it before the session opens | Not at all, but from the third in a row on an hour. A session that opens starts the count again |

An error event is judged by its code and its type (`errors` cases): the key and what passes, such as `rate_limit_exceeded`, first, then the types `invalid_request_error` and `not_found_error`, which count a day whatever the code. The memory holds for the key that was refused. It lives while the app runs, and an app restart or an update asks again. While it holds, the Live voice row and its list in Settings say so ("Talk 2B did not start, so Live goes one at a time.", or "Using ... for now." where another model steps in; never at the start of one at a time, as with Look on), and Live says it when it starts one at a time for that reason.

## The session

```mermaid
sequenceDiagram
  participant P as Phone
  participant S as Server
  P->>S: GET /v1/realtime?model=id, Authorization: Bearer key
  S-->>P: session.created
  P->>S: session.update (instructions with the chat's history, tools, PCM16 in and out, server VAD: 500 ms, no answer of its own)
  S-->>P: session.updated
  loop Live is on and not muted
    P->>S: input_audio_buffer.append (40 ms of PCM16, 24 kHz)
  end
  S-->>P: speech_started, speech_stopped, committed
  P->>S: conversation.item.create: the tail, then response.create
  S-->>P: transcription, response.created
  S-->>P: response.output_audio.delta, output_audio_transcript.delta
  S-->>P: response.done (a message, or function calls)
  P->>S: function_call_output items, response.create
```

| Part | Rule |
|---|---|
| Key | The server's own key in the upgrade request, sealed as for every request. Client secrets are for browsers and are not used |
| Opening | The session goes on at `session.created` and `session.updated`. A model that was not in memory is waited for as long as the model list of the server says that it loads (`RtProbe.loads`, `RealtimeProbeRules.loads`, the `loads` cases of `realtime.json`). Live says "Starting" and "One moment" then, the microphone is not open, and closing Live ends the wait. After three minutes Live says that it did not start: a model that finds no room is "on demand" for ever. 15 s only bound a server that says nothing of the kind |
| Pings | Every 20 s on the socket |
| Instructions | The chat's frozen system prompt from the [context engine](context-engine.md), then one fixed line that the person is talking by voice in Live on their phone, the model hears their audio directly, answers as in a spoken conversation, briefly, never says it cannot hear them, and a word that looks wrong may be misheard. Sent once per session, so the session stays stable; the chat keeps the frozen prompt without it. A [server without turn detection](#a-server-without-turn-detection) gets fewer words |
| Tools | The one tool `ask`, in every session, see below |
| Room | Prompt, `ask` and room for one answer (the tier's most output, at most 4096 tokens) must fit 85% of the model's window. The oldest history goes first. Where they do not fit, Live takes the loop |
| History | The chat's replayed text as user and assistant items. Before the person's words stands the day they were said, like `[Thu 24 Dec 2026]`, so that "tomorrow" in them still means a day |
| Turns | `turn_detection` is `server_vad` with `silence_duration_ms` 500 and `create_response` false, the same bytes in every session. Roundhouse's default of 200 ms split one spoken sentence at a short pause in the first real run; 500 ms is OpenAI's default for server VAD, so the app states it instead of taking each server's own. Over the loudspeaker, without a headset when the session opens, it also sends `interrupt_response` false: the server then never cancels an answer on its own VAD, and the app decides (see the next section). With a headset the server's default stays. The choice is made once per session, so the first event stays the same bytes; a headset that comes or goes later changes nothing in the session, since the app cuts on speech by itself where it has no doubt |
| How turns end | As the server states in `session.updated`. With any other `turn_detection` than null, by the server, as above. With null, by the phone, see [A server without turn detection](#a-server-without-turn-detection) |
| Tail | The time and the next six days, tomorrow and the day after by their names, as the context engine writes them, in one user text item of its own. When the server says in `session.updated` that it waits to be asked (`create_response` false), the item goes in at each `input_audio_buffer.committed`, after the person's words, and `response.create` follows it: so the time is that of the question. A server that does not say so answers by itself, and the item goes in at the start and after each answer. Never in the instructions or the tools. It holds no memories and no language line: the words are not written down when it goes, so nothing can be matched to them, and the item is the same bytes apart from the time |
| Answers that wait | Words said while an answer is made or cancelled are answered once it is done. Words said during a look-up are kept, see [Words during a look-up](#words-during-a-look-up) |
| Transcription | The speech-to-text model of the same server, when it has one, so the person's words can be shown and saved |
| Rounds | The tier's rounds of a turn. After the last, `response.create` carries `tool_choice: none` |

`RtTalk` is the session as a pure state machine: server events, the ms heard and tool results go in, events to send and things to do come out. Both apps run the same cases, `realtime.json`, beside `chatgpt.json`.

## A server without turn detection

A server such as llama.cpp states `turn_detection` null: it takes every sound into the conversation at once, never finds the end of speech, and answers only when asked. The phone does that part (`RtTalk.own`). What the server states decides, never its name, and a server that states anything else gets the talk above unchanged.

| Part | Rule |
|---|---|
| Opening | After the `session.updated` that states null, a second `session.update` goes before any sound, and the session is ready at its answer. It has no `turn_detection` and no transcription, and asks for text with the sound, since such a server writes its words down only as text. Where text and sound together are refused, sound alone is asked for |
| Instructions | Without what the prompt says of the tools of the chat model, since the voice model has only `ask` (`withoutTools`). In both sizes of the prompt it still says never to claim an action without a tool result, never to write an address from memory, and that a temporary chat keeps nothing. The `untold` words of `live.json` hold both phones to it |
| History | Such a server takes no assistant items, so the chat's turns go at the end of the instructions: the newest that fit in 6000 characters, at most 800 of each |
| Where words begin | `TurnEar` hears with the `Ear` of the loop, and only what `EchoGuard` says is not the answer. Six parts louder than the room (240 ms) with no pause of 500 ms between them begin the words; the 200 ms before them go too. Nothing is sent while nobody speaks |
| Where words end | After 500 ms of quiet, or 60 s: `input_audio_buffer.commit`, then the tail and `response.create`. Sound that was no louder than the room after all, or that a mute cut off, gets `input_audio_buffer.clear` and no answer |
| Going on after a pause | An answer that was asked for and has not begun is cancelled, and one answer is for both parts |
| Speaking over | The sound stops when the guard confirms the person, or words begin with a headset. `conversation.item.truncate` is tried once; a server that does not know it is only told `response.cancel` from then on. The chat keeps what was heard by the ms, but the model still remembers what it made until the cancel |
| While a call runs | As with every server, see [Words during a look-up](#words-during-a-look-up) |
| The person's words | Where the server writes nothing down, Parakeet does on the phone, if it is the one that hears there today, and else the turn stays `[Spoken]`. The sound is not sent anywhere else for it, apart from words during a look-up |
| Not possible | No sound stated (`no_sound_out`), an end of words that is refused, or an answer that nobody asked for (`turn_detection_off`): the loop, and the model rests for a day. Only an error that lasts by the `refusals` rules counts so, and only before the first answer |
| Passing faults | A busy server at the first end of words ends the session with its own code: the loop, and the next Live tries again. Later an error costs one answer, and Live says so in the words a chat has for it. So does an answer that begins and then fails (`response.done` with the status `failed`), with every kind of server. The question is saved. The second lost answer with no whole one between ends the session: the loop, and nothing is kept. An answer that comes on top of the one asked for is dropped |

The `own`, `ear` and `earlier` cases of `realtime.json` hold both phones to it.

Both apps talked with the real llama.cpp server (build b13712, LFM3-Audio 2B in Q4_K_M, December 2026), by its address alone. What it sent agrees with the rules above and with the stand-ins. The first event of an answer came about 0.1 seconds after `response.create`, so a person waits for the 500 ms of quiet and little more. That model is weak at asking for help: of 7 requests that need `ask`, it called it for 0 to 4, whatever the instructions, the words about the tool and the place of the tail were, and else it said that it would look. With the paragraph about tools it answered 2 of 8 plain questions, and without the whole paragraph 6. The cut that is made now leaves three short sentences of it, and was not measured.

## Speaking over, echo and captions

| Topic | Rule |
|---|---|
| Speaking over | On `input_audio_buffer.speech_started` while an answer plays or is made: what waits to be played is dropped, `conversation.item.truncate` goes with the ms heard, and `response.cancel` while the response is still made. Its late deltas are ignored. Over the loudspeaker, speech that starts while the answer sounds stops nothing: the guard opening the microphone does (`Interrupt`, as a tap), and speech the guard let by stops the answer only once its transcript shows it is not an echo |
| An answer the server stopped | When a server cancels an answer for speech that turns out to be an echo (one that ignores `interrupt_response`), the answer is saved whole as far as it was made, and not marked as cut |
| What a cut answer keeps | As much of its transcript as the ms heard are of the ms received, back to the end of a whole word |
| Echo, Android | `RtCallAudio` sets `MODE_IN_COMMUNICATION` and the call's device (a headset, else the loudspeaker) before the player and the microphone, and restores the mode at the end. The answer plays as `USAGE_VOICE_COMMUNICATION`, the microphone is `VOICE_COMMUNICATION` with `AcousticEchoCanceler` on its session |
| Echo, iPhone | `AVAudioSession` in `.voiceChat` with voice processing on the input node of Live's one engine |
| Echo guard | `EchoGuard`, both apps: over the loudspeaker each microphone part goes only where it is 10 dB above the measured echo, else as silence, and in turns where the echo cannot be told from the person's voice. A headset is full duplex. Thresholds and why: [realtime voice design](../design/realtime-voice.md#echo-on-the-loudspeaker) |
| Echo rule | Speech that starts while the answer sounds (`Sounding`, from the guard) waits for its transcript. Words close to the answer's words near where its sound was are deleted with `conversation.item.delete`; what they started is cancelled, not played and not run |
| Tap to speak over | Over the loudspeaker, a tap on the circle, or on **Speak over the answer** under it, stops the answer as above: truncate, and cancel while it is still made. It is the same input, `Interrupt`, in `RtTalk` |
| Mute | Nothing is sent. The socket stays |
| Captions | In a chat on a locked [health folder](../design/health-folder.md) one line stands in their place and the talk goes on. The answer from the output transcript, the person's words from the input transcript. The last words stay until the next turn has some. While a call of `ask` runs, the words it was made for stay as the question (`RtTalk.question`), and words said meanwhile show when they are answered |
| Calls in the words | A model may write a call into its output transcript as well as, or instead of, making it: `<tool_call>`, `<function=...>` or DSML blocks. `TextCalls.lift` takes them out of the captions and the saved answer, also a block that is still being written. At `response.done` a written call that the turn did not also make, with the same name and arguments, is a call of the turn as one made through the tool interface is: `ask` runs, any other name gets the line that `ask` is the only tool, and the guards below count it. Its result goes back as the user's text (`RtWire.found`), never as a `function_call` item: some servers refuse that with "only user messages and function call outputs are supported", and the model then had no result. Markup is never shown |
| No words at the end | A turn that ends without a word, such as an answer that is only a written call, left the person waiting on Thinking for good. The app then says the last result of `ask` with its own voice, or "I could not answer that. Please say it again." (`RtOut.Say`), and saves it as the answer. Not where the person called the answer off, spoke over it or speaks now, and not after an answer with sound that has no transcript |
| An error during a turn | It does not say what it answers, so the answer may still come. If none has begun 4 s later (`LOST_MS`), the turn ends in the same words of the app and counts as a lost answer. The second in a row ends the session, and the loop goes on |
| Phases | Listening while the session waits, Thinking from the end of speech to the first sound and while a tool runs, Speaking while sound plays |

## Tools and the gate

The voice model talks, the chat model acts. Every session has one tool, `ask`, whatever the voice model could take: the model the person chose for the chat picks the tools, and the approvals stay in one place. This is one rule for every realtime model, never a choice by its size or name. A small voice model with the chat's tools searched the web for nearly everything it heard, once with a query made of private memory on the word "Oh,". With `ask` alone, the web and every other tool run only through the chat model with the usual approvals, so a voice fragment cannot send memory text to a search. A call of any other name gets the line that `ask` is the only tool.

| Guard | Rule |
|---|---|
| A fragment | Calls wait until the person's words are written down, where the server writes them down. Fewer than two words, or a transcript that failed, is a fragment: a reply in speech may answer it, a call does not run, and nothing leaves the phone. One word is enough when the last answer ended with a question mark (`?`, `？` or `؟`), so "Yes" to "Shall I look it up?" is acted on. The question waits 20 s for it, and a word that began while the answer still played, or that repeats one of the question's last words just after it, does not count: it may be the question's own sound. The server may write that sound down slightly wrong, so a word within half a second of the question that is one letter off its last word does not count either. After that half second it is an answer, since "no" is only one letter off "now". In scripts without spaces between words (Chinese, Japanese, Thai, Lao, Khmer, Burmese) four letters are enough. By counts and marks, never a word list, held to the `acts`, `answers` and `repeats` cases of `realtime.json`. The echo rule keeps its own limits |
| Runaway calls | A second call with no spoken words since the one before, or a third call in a turn, does not run. Words of the person that came after the last call start the count again. By counts alone |
| What the model hears | Each call that does not run gets a `function_call_output` that says so and asks for no tool, then one `response.create` with `tool_choice: none`, so the model answers in words: a short question about what the person meant. A call after that ends the turn |

### `ask`

`ask` has the argument `question`. Its description tells the voice model to call it once with the whole request for every request that needs reasoning, calculation, planning, general knowledge, current facts, tools or actions, even if the voice model thinks it knows the answer; only greetings, thanks, short social replies and simple clarifications stay local. It runs one turn of the chat model as the loop does: `Agent.run` with the chat's full tool set, its gate and auto mode, the chat's history and the question as the last user message. The question is not written to the chat, the spoken turn is. Its tool steps show as the turn's, its cards and documents are saved, and its answer, capped, with the first line of each tool that set, sent or changed something, is the result that the realtime model says. Its definition is the same bytes in both apps, the `ask` object of `realtime.json`. When speech recognition wrote down what the person said by then, the chat model is sent those words first and the question behind them (`LiveText.asked`), and everything else in the turn reads the question alone: the voice model made 4:30 of "quarter past eight". With their words first 29 of 30 calls had the right time, with the question first 18 of 30.

### Words during a look-up

A server takes the result of a call only right after that call. The person's sound is in its conversation as soon as they speak, so with newer words there it refuses the result, the model has nothing to say it from, and it asks the person to say it again. So from the call until its answer has been heard, the microphone does not go to the server (`RtTalk.holds`). The phone finds where the words begin and end, as for [a server without turn detection](#a-server-without-turn-detection), and keeps them. Words that began before the call go to the server to their end, and words that began on the phone stay there to theirs (`RtHold`, `HoldEar`). The first loud part decides, though the phone needs 240 ms to know that words begin: a server that got only the first syllable stopped the answer and waited for the rest, and Live went silent.

At the end of the words, `RtMeant` (`RealtimeMeant` on iPhone) says what they are for. Whoever writes down what the person says when Live goes one at a time writes them down here too, on the phone or on the server. The [decision model](model-routing.md) gets them with the question that is looked up, or the chat model where there is none. There is no word list.

| The words | What follows |
|---|---|
| One more question, or an addition | The first answer comes, and then the words go to the server as a turn of their own. The model knows the first answer by then, so "And is it open?" is understood |
| "Stop", "Never mind" | The look-up ends, its result is not told, and nothing is said. The same goes while its answer sounds |
| "No, I meant the bakery" | The look-up ends as well, and the words go to the server as a turn of their own |
| A remark, a filler, words to somebody else | Dropped. The answer comes as if nobody had spoken, also when it begins while they are still said. Words that stopped an answer which already sounded are always answered |
| Not clear, or no judgement in time (3 s, 5 s for each question to the chat model) | One more question |
| Still being said when the result comes | The answer waits until the person is done |
| Said over the answer, with a headset or a tap | The answer stops, and the words are answered with those kept before |

Where words reached the server all the same, since they began before the call was made, the result goes in as a user text item that says where it comes from. A server takes that at any place.

The loop does not hear while it thinks, so none of this can happen there.

The `meant`, `hold`, `talks` and `own` cases of `realtime.json` hold both phones to it.

Measured with LFM3-Audio 2B in Q8_0 behind a gateway, once with its turn detection and once without. Two synthetic voices asked, and spoke again 0.3 s after `ask` began: 10 tries of each kind. The results of `ask` were invented. One voice says remarks and stops very quietly, and was made as loud as the other for those tries of now.

| Came out right | Turn detection, before | Now | None, before | Now |
|---|---|---|---|---|
| An addition ("And on Monday?"): both answered | 0 of 10 | 10 | 0 of 10 | 10 |
| Another question: both answered | 0 of 10 | 9 | 0 of 10 | 9 |
| A remark ("This is the best."): the answer comes | 2 of 10 | 9 | 9 of 10 | 10 |
| "Stop", "Never mind": nothing more is told | 1 of 10 | 10 | 0 of 10 | 9 |

Before, most answers were a question back, such as "Could you clarify what you mean by the next train to Linz?". Where a gateway shares the work of the decision model with a smaller one, a remark was sometimes taken for a stop. So a look-up ends only from a chance of 0.75: a stop that is missed is answered, which only says more than was wanted. Of 64 written examples, 3 of 20 stops are missed so, and 1 of the others is taken for a stop.

For a server that hears the turns, the phone hears quieter words during a look-up than the loop does: from -44 dBFS, not -34. Of 25 sentences of a clear voice, turned down by 18 dB, it hears 24 (14 with the level of the loop); of a very soft one, not turned down, 23 (16). What is quieter still is lost during a look-up, also where the ear of the server would have heard it.

### A promise without a call

Small voice models often say "Let me check your calendar" and call nothing, or answer a reasoning, calculation or knowledge question directly without calling `ask`. So each answer without a call is judged while its sound plays (`RtOwes`, `RealtimeOwes`): does it still owe the person a look-up or an action? A second question asks whether the answer waits for the person, such as "Which Anna?" or "Shall I send it?": then it owes nothing. Only a yes to the first and a clear no to the second count. A third question asks whether the answer says that something was just done, such as "Your haircut is scheduled". Nothing ran, so it is not true, and the call is made too. A fourth substantive-answer check (with its own threshold) catches direct reasoning, calculation, planning or knowledge answers given without calling `ask`, while short social replies, greetings, thanks, clarifications, stops and fillers stay local and do not trigger it. The [decision model](model-routing.md) answers the questions, or the chat model where there is none, one after the other. They get the person's words where those are written down, and wait for them where the server writes them. There is no word list, and no model is told apart by its name.

| Judged | What follows |
|---|---|
| It owes nothing, is small talk, clarification, stop or filler, or no judgement came in 3 s (5 s from the chat model) | Nothing. The turn is saved as it is |
| It owes a look-up, says that something was done, or gives a direct substantive answer | The model is told in one user text item to call `ask` now, then `response.create` goes with `tool_choice: required` and text alone. That answer has no sound, and its words are dropped. The call runs like any other `ask`, with the same gate, and its result is spoken after the promise, in the same turn. Meanwhile Live shows Thinking and the steps |
| The person speaks or taps first, also after the sound has ended | The turn is saved, a call that has not begun is dropped, and the new words are answered |
| The result says nearly the same, in the same words, as the answer the person heard | It is not said again |
| The server refuses to be told to call | The turn is saved, and nothing is judged for the rest of the session. After an error that passes, such as a busy server, the next answer is judged again |
| Live ends, or the line drops | The turn is saved as it was heard |

The sentence that was not true may have been heard by then. So the result is spoken after it, "It was not added" or what is in the calendar now, unless the person heard those very words. It happens once in a turn, and never after a call that the model made by itself. Once the model has called by itself in three turns with no look-up owed between them, its answers are judged for one thing only in that session: whether they say that something was done. Nothing ran, so it is not true, and the call is made. Until then a model that calls when it should has its plain answers judged too, which delays only the saving of the turn.

**What changes something needs the person's own words.** The question of such a call is the model's, so no yes of the person stands behind it. A tool that changes something then runs only when a check says clearly that what the person said asks for it, or agrees to an offer. Else the card comes, also with auto mode on and for a tool that is always allowed, and it has no "Always" (`Unasked` in both apps). Where nobody wrote the words down, the card always comes. The browser asks as if auto mode were off and no site trusted. Reading is not held up. See [approvals](../adr/0003-approvals-are-the-users-to-set.md).

The `owes` cases of `realtime.json` hold both phones to it, covering direct reasoning answers (such as arithmetic), direct knowledge answers, small talk, clarifications and action promises.

Measured with the real llama.cpp server and LFM3-Audio 2B in Q4_K_M, with a small chat model as the judge and invented results of `ask`. 20 spoken questions, 10 that need a look-up and 10 that do not, each in a session of its own and in sessions of five:

| | Without the judgement | With it |
|---|---|---|
| Look-ups that reached `ask` | 2 of 51 | 21 of 30 |
| Plain questions sent on too | 0 of 50 | 3 of 30 |
| Questions back to the person, spoken, taken for a promise | | 3 of 12 |

The person's words were not written down there. With the first question alone 52 of 58 look-ups came through, but nearly every question back was taken for a promise. On written examples that the wording was not made with, 8 of 12 promises were found, and of 14 questions back 0 were taken for one with the person's words and 1 without. What is lost most is an answer that only repeats the request as a question.

The judgement took 112 ms at the median and the call 143 ms, which the sound of the answer mostly covers. A plain question that is sent on costs one more answer of the chat model. Most of those had only been said back to the person. Before the substantive-answer check was added, an answer that stated an invented fact, such as weather that nobody looked up, was not caught.

With a decision model, on 28 written examples of which 11 owe something: the first two questions alone found 1 of 9 answers that say something was done. With the third all 11 were found, and 1 of 17 others was sent on, "Yes, it is on Thursday at three", which the chat model then looks up.

A computer that holds one model at a time was tried with the router of llama.cpp and a limit of one model. While the session is open the chat model is not loaded and its request waits, so the voice model is not pushed out. The judgement gives up after 5 s, the turn is saved then, and the talk goes on. An `ask` cannot be answered there either. Other servers, such as Ollama, were not tried.

## Saving

| What | Where |
|---|---|
| Each turn | A user message (the server's transcript, else `[Spoken]`) and an assistant message with its tool steps, as a turn of the loop. A new chat is made at the first turn, with the frozen prompt the session used. A stored `[Spoken]` placeholder reads to the model in history as "[The person spoke in Live, and speech recognition did not write down their words.]", so it is never taken for typed text |
| A late transcript | The input transcript may come after a short answer was played and saved. It is matched to the saved turn by its input item, and the saved user message is rewritten with it |
| The answers' sound | Not kept. The text of each answer is in the chat, and **Read aloud** replays it. Clips that earlier versions kept as "Spoken answers" stay in their chats and are not listed under Files |
| The person's voice | Never kept |

## Falling back

| Case | What Live does |
|---|---|
| The upgrade is refused, an `error` comes before `session.updated`, a server without turn detection cannot take the turns from the phone, or nothing comes within the bound | The loop, with "Talk anytime did not start, so Live goes one at a time." The refusal is kept, see above |
| The socket goes after it opened | One new session with the saved history. If that fails too, the loop with "Talk anytime stopped, so Live goes one at a time." |
| Look is turned on and the list does not state image input for the model | The loop, with "Live goes one at a time, so it can see." |
| The loop cannot run either | The reason, and **Try again** |
| The person picks One at a time, or Talk anytime again | `LiveDrive` cancels the way that runs and starts the other with the same chat, with "Now one at a time." or "Now talk anytime." A failure above never changes the kept choice |

## Parts

| Android | iPhone | What it does |
|---|---|---|
| `realtime/RtTalk.kt`, `RtWire.kt` | `Voice/Realtime.swift` | The state machine and the events it sends |
| `realtime/RtOwes.kt` | `Voice/RealtimeOwes.swift` | Whether an answer without a call still owes a look-up |
| `realtime/RtMeant.kt` | `Voice/RealtimeMeant.swift` | What words said during a look-up are for it |
| `realtime/RtSession.kt` | `Voice/RealtimeSocket.swift` | The socket (`OkHttp` WebSocket, `URLSessionWebSocketTask`), the pings and the bound |
| `realtime/RtAudio.kt` | `Voice/RealtimeAudio.swift` | Call mode, microphone and streamed player that says when all was played and how loud it plays now. On iPhone both on one engine, so voice processing hears the answer |
| `realtime/EchoGuard.kt` | `Voice/EchoGuard.swift` | What of the microphone the server gets while an answer sounds |
| `realtime/TurnEar.kt` | `Voice/TurnEar.swift` | Where the person's words begin and end, for a server without turn detection and during a look-up |
| `agent/RtSetup.kt` | `App/ChatRealtime.swift`, `App/Talker.swift` | Prompt, tools, room, tail, the gate and saving; route and refusals |
| `ui/LiveRealtime.kt` | `Voice/RealtimeVoice.swift` | Captions, phases and falling back |
| `realtime/RtProbe.kt`, `agent/RealtimeProbe.kt` | `Voice/RealtimeProbe.swift` | The server and model probes, their rules and caches |
| `RealtimeStandIn` in `RtSessionTest.kt` | `StandIn/RealtimeStandIn.swift`, `RealtimeUITests` | A stand-in server on the GA events for tests |
| `HearingServer` in `RtOwnTurnsTest.kt` | `RealtimeStandIn(waits: true)` | A server that hears the turns and waits to be asked |
| `TurnlessServer` in `RtOwnTurnsTest.kt` | `RealtimeStandIn(hearsTurns: false)` | The same without turn detection, with the rules of llama.cpp |

The chip names the way, "Talk anytime" or "One at a time", never the model, and is there only where both ways can run (`LiveWays.offered` on Android, `liveWayOffered` on iPhone). A tap opens the choice (`LiveWayUi.kt`, `LiveWayView.swift`), whose small print names the model by the name of the list, else by its id, without details in brackets at its end such as "(R9700 Vulkan Realtime)". A screen reader hears the whole name with the chip. Beside the clock the chip takes the width the status leaves and no more; in the largest text sizes it has a line of its own. The drawing tool is not offered in a session on iPhone.
