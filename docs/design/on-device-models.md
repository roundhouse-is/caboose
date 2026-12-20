---
type: Design
title: On-device models
description: "Whether a small model on the phone is worth it, job by job, with runtimes and models compared, one narrow slice designed and a pass or fail spike plan."
status: draft
tags: [design, on-device, models, privacy, messages, routing]
---

# On-device models

Nothing on this page is built. It answers one question: should Caboose run a small model on the phone next to the gateway, and for what?

Hearing and speaking are not on this page. They have another answer, because Android and iOS bring both: [speech on the phone](speech-on-the-phone.md).

## 1. Recommendation

**Not worth it yet for chat, offline answers, compaction or tool choice. One narrow job deserves a spike: checking on the phone whether an incoming message looks private, before its text goes to the gateway.** It ships only if the spike in section 8 passes.

**20 December 2026 update:** The 12 December verdict still holds for full agentic chat, compaction, and tool choice. What changed is that a single 2B omni model (`LFM3-Omni-2B` on `llama.cpp`) now handles text, photos, hearing, and 24 kHz speech in one runtime (about 1.4 to 1.6 GB). That reopens an offline voice, vision, and light-chat fallback, evaluated first on the user's own server and only conditionally on the phone: see [One omni model](omni-model.md).

| Job | Verdict | Deciding reason |
|---|---|---|
| Tool choice (the [sensor](../architecture/model-routing.md)) | No | The message goes to the gateway anyway, so nothing stays private. The gateway's decision models answered in about 50 and 130 ms (section 5), so there is little time to win. |
| Offline drafts and answers | Not yet | A useful model is a 2.6 GB download and there are open bug reports of wrong output on this phone's chip (section 4). Search, mail and remote tools need a network anyway. The [queue](../usage/rich-chat.md#without-a-gateway) covers the main case. |
| Compaction | No | It runs after an answer, so the gateway was just there. The input is about 4k to 67k tokens, by window, where small models on phones are slowest and copy numbers wrongly (section 4). A bad summary damages the rest of the chat. |
| Message drafts | No | A draft needs the same large model, in the background, in a process Android may kill. |
| Message check: private or not | Spike | The only job where the phone gives something the gateway cannot: the text does not leave. It needs a 165 MB model, gives one yes or no, and a wrong answer costs a tap. |

How claims are marked: **[S]** sourced, **[D]** measured on a desktop or against the gateway for this page, **[I]** inferred, **[M]** must be measured on the phone. All sources were read on 2026-12-12.

## 2. The test phone

| Fact | Value | Mark |
|---|---|---|
| Model | XQ-DQ54 is the Sony Xperia 1 V, European version | [S1] |
| Chip and memory | Snapdragon 8 Gen 2 (SM8550, Adreno 740, Hexagon V73), 12 GB | [S1], confirm in the spike |
| Android AI service (AICore) | Not listed. The only Sony on the list is the Xperia 1 VIII | [S2] |
| Published speeds for this exact phone | None found | |
| Nearest published data | Galaxy S23 and Z Flip5 (same chip family), S24 Ultra (one generation newer), S26 (three newer) | |

Speeds from an S26 do not carry over to this phone. They are an upper bound at best [I].

## 3. Runtimes

APK growth is the uncompressed size of the arm64 libraries in the published packages, because the Android build stores native libraries uncompressed at this `minSdk`. It is read from the files, not from a built APK [I, M]. The build has no ABI filter today, so every ABI a library ships would be added unless one is set.

| Runtime | State | arm64 libraries | Device support | Tool calls | Licence | Fit |
|---|---|---|---|---|---|---|
| LiteRT-LM 0.20.1 (2026-12-03) | Active, Kotlin API marked stable | 20.2 MB, of which 3.4 MB is the GPU part | Android 7 and up; CPU, GPU, NPU | Yes, manual or automatic, for models that support it | Apache 2.0 | **Best fit.** Text models and embeddings in one library, no analytics dependency in its package. Compiled for Kotlin 2.4 and this project uses 2.0.21, so it needs a Kotlin upgrade first [I, M]. |
| MediaPipe LLM Inference 0.10.35 (2026-04-27) | Maintenance only; its docs point to LiteRT-LM [S5] | 26.6 MB | Pixel 8, S23 or newer | | Apache 2.0 | No. |
| MediaPipe Decision Maker 1.3.0 (2026-12-03) | Active | 30.4 MB | Android 9 and up | Typed questions, close to the sensor's format | Apache 2.0 | **No.** MediaPipe Tasks sends usage metrics to Google, the app must get consent for it [S6], and the maintainers said there will be no official switch [S7]. That defeats a privacy feature. |
| ML Kit GenAI on AICore 1.0.0 (2026-12-07) | Prompt API released, Decisions API in alpha | 1.3 MB package, no native code | Listed devices only, not this phone [S2] | Experimental | ML Kit terms | No for now. The system holds the model, so no download by the app. But calls from the background may be blocked except for embeddings [S2], and the message check is background work. |
| llama.cpp b13171 (2026-12-11) | Active, several builds a day | Not stated per app. Must be built with the NDK, which the project does not use [M] | CPU, Adreno through OpenCL, Hexagon marked experimental [S8] | Through chat templates | MIT | Only needed for Bonsai. Highest upkeep. |

## 4. Models

Download sizes are the files on Hugging Face. Speeds are prefill and decode in tokens per second, as reported by the source.

| Model | Download | Reported memory | Reported speed, nearest hardware | Tool calling | Licence |
|---|---|---|---|---|---|
| **Gemma 4 E2B** (LiteRT-LM) | 2.59 GB | S26 Ultra: 1.7 GB CPU, 0.7 GB GPU (GPU memory not counted) [S3] | S26 Ultra: 557 / 47 CPU, 3808 / 52 GPU [S3]. Galaxy S23 on NPU, one user report: about 3000 / 21, 1.4 GB [S9] | Native. Tau2 24.5% against 76.9% for the 31B [S4] | Apache 2.0 |
| **Qwen3.5 0.8B** (LiteRT-LM) | 0.49 to 0.96 GB | S25 Ultra: 0.7 GB GPU, 1.3 GB CPU | S25 Ultra: 1569 / 67 GPU, 146 / 46 CPU [S10] | BFCLv4 18.7% [S11] | Apache 2.0 |
| **LFM2.5 350M** (LiteRT-LM) | 0.25 to 0.41 GB | S26: 0.5 GB GPU, 1.1 to 1.3 GB CPU | S26: 876 to 1753 / 80 to 91 CPU [S12] | BFCLv4 21.9% [S11] | LFM 1.0: commercial use only below 10 million USD yearly revenue |
| **FunctionGemma 270M** (LiteRT-LM) | 0.29 GB | Not read, the card is gated | S25 Ultra: 2238 / 154 CPU [S3] | Made for it, meant to be fine-tuned per app | Gemma terms, gated |
| **Bonsai 2 2B** (llama.cpp) | 0.55 GB in the format stock llama.cpp runs | None for Android | None for Android. Backends on its card are CUDA, Metal and CPU [S13] | No score on its card. The older Bonsai 1.7B reports BFCLv3 51.0% [S14] | Apache 2.0 |
| **EmbeddingGemma 2 Text 270M** (LiteRT-LM) | 0.165 GB | S26 Ultra: 334 MB | S26 Ultra: 27 ms per text of up to 128 tokens, CPU [S15] | None. Returns a vector, not text | Apache 2.0 |
| **Arbiter 272M** (LiteRT) | 0.18 or 0.31 GB, plus a 32 MB tokenizer | Not stated | 177 to 229 ms, CPU not named; no phone figure [S16] | Yes or no, choice and score questions, the sensor's format. 91.3% on 20-way intent in 14 languages, 66.7% on its own 60 mixed questions | Gemma terms |
| **d1-omni 600M** (LiteRT) | 0.9 GB for text | Not stated for text | S26: 96 ms per question, CPU [S17] | Same question types | LFM 1.0 |

BFCL, Tau2 and intent scores come from different tests and do not compare across rows.

**Wrong output on this chip family.** Open reports on the LiteRT-LM tracker, each from one reporter and not reproduced here:

| Report | Device | What happens |
|---|---|---|
| 4766, 2026-11-23 | Galaxy S23, NPU | Gemma 4 E2B copies digits wrongly at about 2500 tokens. The CPU is correct. |
| 3879, 2026-10-07 | Galaxy Z Flip5, GPU | Gemma 4 E2B mixes languages in short Korean replies. A higher precision setting worked around it. |
| 4749, 2026-11-23 | Adreno 750, GPU | Gemma 4 E4B drops and repeats digits. The CPU is exact. |
| 4315, 2026-10-30 | Galaxy S25 Ultra, GPU | Loading a model freezes the app's screen for about 0.6 s, even from a background thread. |

So the GPU and NPU speeds above cannot be assumed usable here, and the CPU is the safe path [I]. At the S26 Ultra's CPU prefill of 557 tokens per second, reading a 45k-token chat (the compaction point of a 128k window) would take about 80 s, and E2B in LiteRT-LM takes at most 32k [I, S3].

## 5. Desk check of the message check

A small test of whether a 165 MB model can do the job at all. Run on a desktop CPU and against the gateway, on 120 synthetic messages (60 private: money, passwords and codes, health, legal; 60 ordinary) in English, German, Spanish, French, Italian and Polish. 48 of them are deliberate near misses, such as "The court is booked for tennis at 7." The classifier learned from 60 other messages in English and German.

| Checker | Private caught | False alarms | Text leaves the phone |
|---|---|---|---|
| Word list (`Sniff`), now only the app's last fallback | 1 of 60 | 4 of 60 | No |
| EmbeddingGemma 2, description only, threshold 0.5 | 3 of 60 | 0 of 60 | No |
| **EmbeddingGemma 2 on LiteRT-LM plus a small classifier** | **53 of 60** | **6 of 60** | **No** |
| Gateway `decision-small` | 45 of 60 | 8 of 60 | Yes |
| Gateway `decision` | 52 of 60 | 5 of 60 | Yes |

Gateway round trip from the same desktop: median 49 ms for `decision-small` and 127 ms for `decision`. A phone on a mobile network will be slower.

What this does and does not show:

- The word list result is **not** its real hit rate. The messages were written after reading it and paraphrase around its words. It shows the gap: the list is almost all English and needs the exact word.
- One person wrote the training and test messages, and the sets share topics. Real results will be worse.
- On the near misses alone the classifier caught 18 of 24 with 6 of 24 false alarms. That is the number to improve.
- Speed on the phone is unknown.

## 6. The smallest useful slice

One switch: **Check messages on this phone first.** It adds one step to the [message flow](../architecture/messages.md), before the gateway is called.

```
notification -> allowlist -> rules -> ON-PHONE CHECK -> privacy check and draft on the gateway -> gate
                                          |
                                          +-> looks private, or could not check -> "Needs you", text stays here
```

| Property | Rule |
|---|---|
| It can only hold back | The check can stop a gateway call. It can never allow, send or skip a later check. The gateway's own `sensitive` answer and the gate stay as they are. |
| The user can override | The held message shows the existing "Needs you" notification with its existing action to draft anyway. |
| Not part of chat | No prompt, tool block or chat model is involved, so the stable prefix is untouched. |

### Where it plugs in

| Place | Change |
|---|---|
| New package `local/` | `LocalModel` (download, checksum, state, delete) and `LocalCheck` with one call, `suspend fun privateScore(text: String): Double?`, where null means it could not check. |
| `messages/Runtime.kt`, `work()` | Ask `LocalCheck` before `Drafter.ask`. One call site. "Draft anyway" does not ask. |
| `Caps` | A new flag `localCheck`. It is the first flag not decided by the server: true when `drafting` is true and the phone qualifies (arm64, enough memory, a supported Android version). `Caps.of` takes the phone's facts as a parameter so it stays a pure function. The [server rule](../usage/capabilities-follow-the-server.md) holds: the row is hidden when nothing could serve it. |
| Router | No change. The on-phone model is not a chat model and never appears among the chat models. |
| Sensor | No change now. `Sensor.plan` already takes the asking function as a parameter, so an on-phone answer could be used later without touching the turn loop. |

### Model and runtime

EmbeddingGemma 2 Text 270M on LiteRT-LM, CPU only, plus a classifier of 769 numbers shipped in the APK. Arbiter is the second candidate in the spike: it needs no classifier of ours, but has stricter terms and its own tokenizer.

### Download

Off by default. Turning the switch on opens a sheet, and nothing downloads before the tap.

| Place | Copy |
|---|---|
| Row | `Check messages on this phone first` |
| Row, off | `Off. Message text goes to your gateway for a draft.` |
| Sheet title | `Download the checker?` |
| Sheet body | `165 MB, from Hugging Face. It looks for messages about money, passwords, health and legal matters. Those stay on this phone and wait for you. It will miss some.` |
| Sheet buttons | `Download`, `Not now` |
| On mobile data | `Waiting for Wi-Fi.` with `Use mobile data` |
| Progress | `DOWNLOADING 62 of 165 MB` with `Cancel` |
| Ready | `On. 165 MB on this phone.` with `Delete` |
| Bad file | `The file did not match. Nothing was installed.` with `Try again` |
| No space | `Needs 400 MB free. You have 210 MB.` |
| Held message | `Looks private. It stayed on this phone.` |
| Could not check | `Could not check this one, so it stayed on this phone.` |

The file follows the pattern of [Python in code_run](../architecture/python-code-run.md): a pinned revision, size and SHA-256, and a file that does not match is deleted. Because it is far larger, it downloads as a background job that resumes after a lost connection. Only the file is requested; no account, key or message data is sent.

### Storage, memory and battery

| Item | Rule |
|---|---|
| Storage | The app's no-backup folder. Never in a backup. A restored phone shows the switch off. Turning it off keeps the file; `Delete` removes it. |
| Memory | Loaded on the first message, closed after 60 seconds without one and at once when Android reports low memory. One check at a time. |
| Battery | One pass per message from an allowed sender, never a loop or a schedule. CPU only, so no GPU load on the screen. Cost unknown [M]. |
| Log | The activity log gains the layer `phone` and the result. No text and no score. |

### When it fails

The switch promises that private messages stay, so a check that cannot run holds the message back.

| Failure | Result |
|---|---|
| Slower than 3 seconds, load error or low memory | "Could not check", no gateway call |
| Three failures in a row | The switch shows `FAULT` with `Try again` and `Turn off`. Messages keep waiting for the user until one is chosen. |
| File missing or changed | Same as a fault, with `Download again` |
| App updated with a new pinned model | The old file works until the new one is ready |
| A private message is missed | It goes to the gateway, as every message does today. The sheet says it will miss some. |

## 7. What would change the verdict on chat

| Trigger | Reopens |
|---|---|
| The test phone or its successor is on the AICore list | Offline answers with no download by the app |
| The wrong-output reports above are closed and a run on the phone is clean | Gemma-class models on the GPU |
| People still want an answer while offline, now that messages wait in a queue | A read-only offline chat, with no tools, labelled as the small model |
| A gateway without a decision model becomes common | Tool choice on the phone, sharing the message checker's runtime |
| A single 2B omni model (such as `LFM3-Omni-2B` on `llama.cpp`) passes tool, vision, and German/English speech checks on the user's server and fits the test phone's speed and memory limits | Offline voice, vision, and light chat in one model (possibly replacing Parakeet and system TTS), evaluated in [One omni model](omni-model.md). Still not a replacement for a server model on heavy tool or reasoning chats. |

## 8. Spike plan

A throwaway app, not a branch of Caboose. Thresholds are proposals for the owner, not measurements. Stop at the first failed step.

| Step | Where | Do | Pass | Fail |
|---|---|---|---|---|
| 1. Quality | Desktop | At least 400 messages in four or more languages, a third of them near misses, written by someone who has not seen the word list or the training set. Compare the EmbeddingGemma classifier, Arbiter and both gateway models. | Catches 90% or more with at most 10% false alarms overall, and 80% with at most 20% on near misses | Below either line with every on-phone candidate |
| 2. Build | Desktop | Upgrade Kotlin on a scratch copy, add LiteRT-LM for arm64 without the GPU part | Builds, all current tests pass, the APK grows by 20 MB or less | Needs a fork or a private build of the runtime |
| 3. Same answers | Phone | Run the step 1 messages on the phone's CPU | 99% of verdicts match the desktop | Below 97%. In between, find out why first. |
| 4. Speed | Phone | 200 messages of up to 128 tokens, warm, then 20 cold starts, screen on and screen off | Warm 95th percentile 300 ms or less; cold start to verdict 2 s or less, also with the screen off | Warm above 1 s or cold above 3 s, the timeout |
| 5. Memory | Phone | Peak memory of the app while checking, then 60 s after | 450 MB or less above the app's idle figure, back within 30 MB after closing | Above 600 MB, or it does not come back |
| 6. Battery and heat | Phone | 200 checks over one hour, unplugged, screen off, against an idle hour | 1 percentage point or less extra, no thermal warning | Above 2 points |
| 7. Staying alive | Phone | One day with the notification listener on and synthetic messages every 10 minutes | Every message gets a verdict or a "Could not check"; at most 2% of the latter; the listener is never stopped for memory | A message is lost, or the listener is stopped for memory |

A result between pass and fail goes to the owner. The spike also records two facts that cost nothing: what AICore reports on this phone, and its real memory size.

An optional half hour, no code: install Google's AI Edge Gallery, load Gemma 4 E2B on the CPU and then the GPU, and ask it to copy a list of numbers after a 3000-token text. That settles whether the bug reports in section 4 apply to this phone.

## 9. Open questions for the owner

| Question | Default if unanswered |
|---|---|
| Is keeping private messages off your own gateway worth 165 MB, about 17 to 20 MB of APK and a Kotlin upgrade? | Run step 1 only, then decide. It needs no phone. |
| When the check cannot run, hold the message or send it to the gateway? | Hold it. |
| Are the thresholds in section 8 right? | Yes. |
| Is Hugging Face acceptable as the download host? | Yes, with a pinned checksum. The host sees the phone's address. |

## Sources

| Mark | Source | Date of the source |
|---|---|---|
| S1 | [Sony Xperia 1 V](https://en.wikipedia.org/wiki/Sony_Xperia_1_V), model table, and a [retailer listing for XQ-DQ54](https://pricespy.co.uk/phones-gps/mobile-phones/sony-xperia-1-v-xq-dq54-5g-dual-sim-12gb-ram-256gb--p10537795). Secondary sources | undated |
| S2 | [ML Kit GenAI overview](https://developers.google.com/ml-kit/genai), device list, background use and quota; [Decisions API](https://developers.google.com/ml-kit/genai/decision/android) | undated |
| S3 | [LiteRT-LM overview](https://developers.google.com/edge/litert-lm/overview), [Android guide](https://developers.google.com/edge/litert-lm/android), [Gemma 4 E2B card](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm) | card 2026-12-10 |
| S4 | [Gemma 4 E2B base card](https://huggingface.co/google/gemma-4-E2B-it) | undated |
| S5 | [MediaPipe LLM Inference for Android](https://developers.google.com/edge/mediapipe/solutions/genai/llm_inference/android) | undated |
| S6 | [MediaPipe Tasks privacy notice](https://developers.google.com/edge/mediapipe/solutions/privacy) | 2026-06-05 |
| S7 | [MediaPipe issue 6291](https://github.com/google-ai-edge/mediapipe/issues/6291), maintainer reply | 2026-07-06 |
| S8 | [llama.cpp on Snapdragon](https://github.com/ggml-org/llama.cpp/blob/master/docs/backend/snapdragon/README.md) and [on Android](https://github.com/ggml-org/llama.cpp/blob/master/docs/android.md) | undated |
| S9 | LiteRT-LM issues [4766](https://github.com/google-ai-edge/LiteRT-LM/issues/4766), [3879](https://github.com/google-ai-edge/LiteRT-LM/issues/3879), [4749](https://github.com/google-ai-edge/LiteRT-LM/issues/4749), [4315](https://github.com/google-ai-edge/LiteRT-LM/issues/4315) | dates in section 4 |
| S10 | [Qwen3.5 0.8B for LiteRT-LM](https://huggingface.co/litert-community/Qwen3.5-0.8B) | 2026-12-09 |
| S11 | [LFM2.5 350M base card](https://huggingface.co/LiquidAI/LFM2.5-350M), vendor's own comparison | undated |
| S12 | [LFM2.5 350M for LiteRT-LM](https://huggingface.co/litert-community/LFM2.5-350M) | 2026-12-03 |
| S13 | [Bonsai 2 2B](https://huggingface.co/prism-ml/Ternary-Bonsai-2-2B-gguf) | 2026-11-04 |
| S14 | [Ternary Bonsai 1.7B](https://huggingface.co/prism-ml/Ternary-Bonsai-1.7B-gguf) | 2026-11-02 |
| S15 | [EmbeddingGemma 2 Text 270M](https://huggingface.co/litert-community/embeddinggemma-2-text-270m-litert-lm) | 2026-10-06 |
| S16 | [Arbiter 272M for LiteRT](https://huggingface.co/litert-community/arbiter-272m-litert) and its [base card](https://huggingface.co/spectral-ai-lab/arbiter-272m) | 2026-12-07 |
| S17 | [d1-omni 600M for LiteRT](https://huggingface.co/litert-community/d1-omni-600M-LiteRT) | 2026-11-28 |

Package versions, dates and library sizes come from the packages on Google's Maven repository and the llama.cpp release page.
