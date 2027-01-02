---
type: Design
title: One omni model
description: "Whether Caboose can run on a single small omni model (text, pictures, audio in, speech out, tools) such as LFM3-Omni-2B on the phone or on the user's own server, with runtimes, servers, app gaps, and a pass-or-fail spike plan."
status: draft
tags: [design, omni, on-device, models, voice, servers, routing]
---

# One omni model

Nothing on this page is built. It asks whether Caboose can run on one small omni model (text, pictures, audio in, speech out, tools), such as Liquid AI's `LFM3-Omni-2B`, either on the phone itself or on the user's own server, with every modality reached the right way. Ollama is out of scope by owner decision.

Claims are marked **[S]** sourced (numbered `[S1]` to `[S33]` in [Sources](#sources)), **[I]** inferred, or **[M]** must be measured. All sources were read on **2026-12-20**.

## 1. Verdict

**Start on the user's own server with `llama.cpp` (`llama-server`), not on the phone. `llama-server` serves text, photos and audio input for `LFM3-Omni-2B`, and speech through `/v1/audio/speech` for models its TTS guide lists, which names `LFM3-Audio` but not `LFM3-Omni` (speech output from the Omni model through `llama-server` must be measured [M]), while Caboose only lacks multi-job capability parsing and direct audio-in/audio-out chat support. On the phone, keep the 12 December "not yet for full agentic chat" verdict in [on-device models](on-device-models.md), revised to open one narrow conditional spike: `LFM3-Omni-2B` on `llama.cpp` as an offline voice, vision, and light-chat fallback (potentially replacing Parakeet and system TTS) only if the server spike proves acceptable tool-calling, German/English speech, and voice quality.**

| Path | Verdict | Deciding reason |
|---|---|---|
| User's own server (`llama-server`) | **Spike first** | `llama-server` reaches text, photos and audio in today; `/v1/audio/speech` and `/v1/realtime` exist, with `LFM3-Audio` listed for speech and `LFM3-Omni` not listed [S7, S27, S28, M]. Small Caboose changes needed; no phone RAM, thermal, APK, or store risk. |
| Phone (Android and iPhone, `llama.cpp` + `libmtmd`) | **Conditional second spike** | Only runtime covering all modalities on both phones [S20]. 1.39 to 1.61 GB download [S8], about 2.2 to 2.8 GB peak RAM [I, M], adds Android NDK, iOS background Metal limit [S33], and LFM 1.0 commercial cap [S12, S13]. Run only if server quality passes. |
| Replacing a larger server chat model for heavy agentic/tool work | **No** | Vendor benchmarks show `LFM3-Omni-2B` trails `LFM3-1.7B` by 31.2 points on BFCL V4 and 25.4 on MMLU-Pro, and it is non-reasoning [S1, S2]. Real Caboose tool quality must still be measured [M]. |
| Replacing the server decision model (`/v1/systemone`) | **No** | `LFM3-Omni-2B` does not serve `/v1/systemone`. `d1-Omni-2B` is a separate 2.17B checkpoint [S3]. |

Never assume model intelligence or fit from a name or parameter count. Every quality and speed number below is vendor-reported or inferred until measured on Caboose's own sets and hardware [M].

## 2. The model (`LFM3-Omni-2B`, siblings, and comparisons)

### `LFM3-Omni-2B` specifications

| Property | Value | Mark |
|---|---|---|
| Total parameters | **2.17B**: 1.73B LFM3 tri-hybrid backbone (24 layers: 13 gated short convolutions, 5 sliding-window=256 attention, 6 global attention), 164M Liquid vision encoder + 25M projector, causal 16 kHz audio encoder, 3-layer MaskGIT parallel depth decoder, 74M LiquidCodec | [S1, S2, S5] |
| KV cache growth | Only 6 of 24 layers keep a growing KV cache (1.6 GB at 128K in 16-bit precision) | [S2] |
| Inputs | Text (128,000 vocab, 16 text languages including English and German), images at native resolution (2x2 patch merge becomes 1 token), video (2 fps, 4 to 384 frames default, with or without soundtrack), 16 kHz mono audio (about 12.5 audio tokens/s) | [S1, S4, S6] |
| Outputs | Text, 24 kHz speech (12 codebooks, 80 ms/frame, `female` and `male` voices across 19 speech languages/locales including German, American English, and British English), or interleaved text and speech (6 text : 12 audio) | [S1, S4, S5, S7] |
| Reasoning | **Non-reasoning.** `enable_thinking=True` is not supported; every assistant turn opens with an empty `<think></think>` (`--reasoning off` in `llama-server`) | [S1, S8] |
| Codec speed | LiquidCodec encodes at 361x and decodes at 87x real time on one desktop CPU thread | [S2] |
| Sampling defaults | Text: greedy (temperature 0). Speech: `audio_temperature=0.4`, `audio_repetition_penalty=1.2`, `audio_repetition_window=64` | [S1, S4] |

### Context length settled: 32K vs 128K

Sources disagree between 32K and 128K. Reading both the documentation and the checkpoint metadata settles why:

| Source | Reported length | Why |
|---|---|---|
| Hugging Face model card [S1], Liquid docs [S4], Liquid API table [S6], LFM3 Technical Report Table 1 [S2] | **32K tokens** (input + output) | Official post-trained omni window. |
| `config.json` (`text_config` and `audio_encoder_config.text_config`) [S5] | `max_position_embeddings: 128000` | Inherited from the shared LFM3 backbone, which was pre-trained to 256K [S2]. |
| `LFM3-Omni-2B-Q4_K_M.gguf` header [S8] | `lfm3.context_length = 128000` | `convert_hf_to_gguf.py` copies `max_position_embeddings` into the GGUF header [I]. |

**Rule for Caboose:** Treat **32K** as the supported window [I]. Pass `-c 32768` on `llama-server` and cap local phone sessions at 32K so quality does not degrade past the post-trained length and phone RAM is not spent on an oversized KV cache.

### Tool calling format

`LFM3-Omni-2B` uses a superset of `qwen3_coder` [S5, S9]:

- Definitions go in the system prompt between `<tools>` and `</tools>`. The Jinja template also supports `defer_loading` and `tool_reference` [S5].
- Calls are emitted as XML:
  ```xml
  <tool_call>
  <function=NAME>
  <parameter=ARG>VALUE</parameter>
  </function>
  </tool_call>
  ```
  Non-string parameter values are JSON-encoded [S4, S9].
- `llama-server` parses this format natively into OpenAI `tool_calls` [S27]. vLLM and SGLang use `--tool-call-parser qwen3_coder` [S10, S11].

### Licence (`LFM Open License v1.0`)

Based on Apache 2.0, with one commercial restriction [S12, S13]:

| Term | Effect for Caboose |
|---|---|
| Core rights | Free to use, modify, redistribute, bundle in an app, or download into an app, with no copyleft requirement [S12, S13]. |
| Notice duties | Recipients must receive a copy of the LFM Open License v1.0 text and retain attribution notices [S12]. Show before download and in About. |
| Commercial threshold | **Commercial use is allowed only for Legal Entities under $10M USD annual revenue** (combined across controlling and controlled entities). At or above $10M, a separate commercial licence from Liquid AI is required [S12, S13]. |
| Exemption & breach | Qualified non-profits are exempt for non-commercial or research use. Breach triggers automatic termination [S12]. |

This is stricter than pure Apache 2.0: Caboose itself is Apache 2.0, so any company at or above $10M revenue cannot ship or commercially run Caboose with LFM3 weights without a Liquid AI licence [I].

### Sizes per quantization

All sizes are taken from Hugging Face file listings on 2026-12-20 [S8, S14, S15]. In GGUF, `mmproj` holds the vision encoder, the audio encoder, the depth decoder, and LiquidCodec [S2].

| Format / quant | Backbone | Projector / extra | Total download | Notes |
|---|---|---|---|---|
| GGUF `Q4_0` + `Q4_0` mmproj | 1.05 GB | 0.27 GB | **1.32 GB** | Smallest GGUF pair [S8] |
| GGUF `Q4_K_M` + `Q4_K_M` mmproj | 1.10 GB | 0.29 GB | **1.39 GB** | Compact balanced option [S8] |
| GGUF `Q4_K_M` + `Q8_0` mmproj | 1.10 GB | 0.51 GB | **1.61 GB** | Matches Liquid's `llama-tts` example [S8] |
| GGUF `Q8_0` + `Q8_0` mmproj | 1.85 GB | 0.51 GB | **2.35 GB** | Higher quality for servers [S8] |
| GGUF `F16` / `BF16` + `F16` mmproj | 3.47 GB | 0.95 GB | **4.42 GB** | Near-lossless server reference [S8] |
| MLX 4-bit | 1.96 GB | + tokenizer (18 MB) | **1.98 GB** | Apple Silicon (`mlx-vlm`) [S14] |
| MLX 8-bit | 2.71 GB | + tokenizer (18 MB) | **2.73 GB** | Apple Silicon (`mlx-vlm`) [S14] |
| ONNX minimum quantized set | 1.41 GB (`decoder_q4f16`) | 0.20 GB vision q8 + 0.26 GB audio fp16 + 0.34 GB depth + 0.09 GB codec fp16 | **~2.30 GB** | 5 separate ONNX graphs [S15] |

### LFM3 family siblings

| Model | Params | Inputs | Outputs | Context | Notes |
|---|---|---|---|---|---|
| `LFM3-1.7B` | 1.73B | Text | Text, tools | 256K | Reasoning supported [S2] |
| `LFM3-VL-2B` | 1.92B | Text, image, video | Text, tools | 128K | Reasoning supported [S2] |
| `LFM3-Audio-2B` | 2.0B | Text, audio (16 kHz) | Text, speech (24 kHz), tools | 32K | Audio specialist [S2, S3] |
| **`LFM3-Omni-2B`** | **2.17B** | **Text, image, video, audio** | **Text, speech (24 kHz), tools** | **32K** | **Non-reasoning omni [S1, S2]** |
| `d1-2B` | 1.92B | Text/JSON, image, video | Typed decisions | 128K | Not a chat model [S2] |
| `d1-Omni-2B` | 2.17B | Text/JSON, image, video, audio | Typed decisions | 128K | Not a chat model [S2, S3] |

### Omni versus specialist tax (vendor scores)

From Table 50 of the LFM3 Technical Report (`arXiv:2612.00514`) [S2]. Vendor scores are not Caboose measurements [M], but they show where folding every modality into 2.17B costs the most:

| Group | Benchmark | Specialist model | Specialist | `LFM3-Omni-2B` | Gap |
|---|---|---|---|---|---|
| Audio | English ASR (normalized) | `LFM3-Audio-2B` | 93.8 | 93.6 | -0.2 |
| Audio | Multilingual ASR (normalized) | `LFM3-Audio-2B` | 94.0 | 93.3 | -0.7 |
| Audio | TTS quality (normalized) | `LFM3-Audio-2B` | 76.6 | 76.0 | -0.6 |
| Audio | MMAR (audio understanding) | `LFM3-Audio-2B` | 50.6 | 51.4 | +0.8 |
| Audio | Spoken tool calling | `LFM3-Audio-2B` | 58.5 | 52.2 | -6.3 |
| Audio | VoiceBench | `LFM3-Audio-2B` | 73.1 | 64.7 | -8.4 |
| Vision | Video | `LFM3-VL-2B` | 61.2 | 54.0 | -7.2 |
| Vision | Documents | `LFM3-VL-2B` | 83.9 | 69.6 | -14.3 |
| Vision | Math & reasoning | `LFM3-VL-2B` | 68.8 | 37.6 | -31.2 |
| Text | IFEval | `LFM3-1.7B` | 96.7 | 82.1 | -14.6 |
| Text | GSM8K | `LFM3-1.7B` | 93.9 | 78.5 | -15.4 |
| Text | MMLU-Pro | `LFM3-1.7B` | 67.3 | 41.9 | -25.4 |
| Text | **BFCL V4 (tool calling)** | **`LFM3-1.7B`** | **71.4** | **40.2** | **-31.2** |

`RULER` is omitted above because the table evaluates different context lengths (128K for `LFM3-1.7B` vs 32K for `LFM3-Omni-2B`) [S2].

### Comparison with other small omni models

Vendor-reported benchmarks from the `LFM3-Omni-2B` model card [S1] and LFM3 Technical Report [S2], checked against each model's own card and config [S16, S17, S18].

| Model | Params (total) | Context | Inputs / Outputs | Licence | Tool calling (spoken eval) | EN ASR WER (lower better) | TTS UTMOSv2 (higher better) | DocVQA | Phone CPU RAM [S2] |
|---|---|---|---|---|---|---|---|---|---|
| **`LFM3-Omni-2B`** | **2.17B** | **32K** | Text, image, video, audio / **Text, 24 kHz speech** | LFM 1.0 ($10M cap) | 52.20 | 6.36% | **3.80** | 92.47 | ~2.2 GB est. (Audio-2B: 2.22 GB) [I, M] |
| **Gemma 4 E2B** [S16] | ~5B (~2B eff. PLE) | 128K | Text, image, video, audio / **Text only** | Apache 2.0 | **55.60** | 8.26% | none | 73.49 | 4.63 GB (E2B VL, S26 Ultra) |
| **Qwen2.5-Omni-3B** [S17] | ~6B (incl. Talker) | 32K | Text, image, video, audio / **Text, speech** | **Qwen Research (non-commercial)** | 44.30 | 6.30% | 3.42 | 92.71 | 4.91 GB (S26 Ultra) |
| **MiniCPM-o 4.5** [S18] | 9B | 40K | Text, image, video, audio / **Text, speech (full duplex)** | Apache 2.0 | not in table | not in table | not in table | not in table | **6.12 GB, 8.7 tok/s** (S26 Ultra) |

Other models checked briefly and ruled out for phone use: `Qwen3-Omni-30B-A3B` (Apache 2.0, strong on servers, too large for phones) and `Phi-4-multimodal` (5.6B, no speech output) [S1]. `LFM3-Omni-2B` is the only ~2B commercially usable (under $10M) model with **both** native audio/vision input **and** native speech output.

## 3. On the phone

### Runtime matrix (Android and iPhone, all modalities)

| Runtime | Audio in | Speech out | Vision | Tool calls | Streaming | Android | iPhone | Licence | Fit |
|---|---|---|---|---|---|---|---|---|---|
| **Liquid LEAP SDK** | Frozen | Frozen | Frozen | Frozen | Frozen | Deprecated | Deprecated | Proprietary / SDK | **No.** Liquid officially deprecated and froze LEAP SDK; no LFM3 updates. New apps are directed to `llama.cpp` [S19]. |
| **`llama.cpp` (`libllama` + `libmtmd`)** | **Yes** | **Yes** (depthformer + LiquidCodec in `mmproj`) | **Yes** | **Yes** (chat templates) | **Yes** | C++/CMake/NDK; CPU + experimental OpenCL/Hexagon | Official prebuilt `llama.xcframework` (Metal + `mtmd`, iOS 16.4+) | MIT | **Only full-omni runtime today.** Adds NDK/JNI upkeep on Android; `libmtmd` warns of breaking API changes [S7, S20]. |
| **ExecuTorch** | No | No | No | No | Text only | Text only | Text only | BSD | **No.** `examples/models/lfm3` covers the `LFM3-1.7B` text backbone only [S21]. |
| **MLX Swift (`mlx-swift-lm`)** | No | No | LFM3-VL only | LFM3-VL only | Text only | **No** | Metal only (no `LFM3Omni`) | MIT | **No.** Has `LFM3VL.swift` and `Gemma4.swift`, no `LFM3Omni` and no speech-out codec (only Python `mlx-vlm` runs it on macOS) [S14, S22]. |
| **ONNX Runtime** | Split graph | Split graph | Split graph | App code | App code | Possible | Possible | MIT | **No.** `LFM3-Omni-2B-ONNX` uses plain ONNX Runtime across 5 graphs (~2.30 GB) with Python-only orchestration (`lfm3-omni-infer`) [S15]. Would require porting the full pipeline twice. |
| **MediaPipe / LiteRT-LM** | Gemma 4 only | **No** | Gemma 4 only | Yes (Gemma 4) | Yes | Kotlin stable | Swift early preview | Apache 2.0 | **No for omni.** MediaPipe LLM Inference is maintenance-only; LiteRT-LM 0.20.1 has no `LFM3-Omni` and no speech output [S23], plus open Snapdragon 8 Gen 2 Adreno/NPU bugs (see [on-device models](on-device-models.md)). |

### Speed, memory, app size, background limits, battery, and heat

Published numbers from `arXiv:2612.00514` (`llama.cpp`, Q4_0 weights, batch size 1) [S2], compared with estimates for the test phone [I, M]:

| Device | Model (run setup) | Prefill (tok/s) | Decode (tok/s) | Peak RAM | Mark |
|---|---|---|---|---|---|
| iPhone 17 Pro (A19 Pro, Metal) | `LFM3-1.7B` (Q4_0, 32K ctx) | 1,054 | 43.7 | 1.90 GB | [S2] |
| iPhone 17 Pro (A19 Pro, Metal) | `LFM3-1.7B` (Q4_0, 262K ctx) | not printed here | slowed with len | 5.24 GB (baselines jetsam-killed at 128K) | [S2] |
| iPhone 17 Pro (A19 Pro, Metal) | `LFM3-Omni-2B` (Q4_K_M + Q8_0 mmproj, 32K) | ~600 to 900 | ~30 to 40 | **2.4 to 2.8 GB** | [I, M] |
| Galaxy S26 Ultra (CPU, 4 thr, no FA) | `LFM3-Audio-2B` (29.9 s audio + 1,024 text, F16 mmproj) | 216 | 43.8 | 2.22 GB | [S2] |
| Galaxy S26 Ultra (CPU, 4 thr, no FA) | `LFM3-VL-2B` (512x512 photo + 1,024 text, F16 mmproj) | 169 | 46.7 | 1.94 GB | [S2] |
| **Sony test phone (Snapdragon 8 Gen 2, 12 GB, CPU)** | **`LFM3-Omni-2B` (Q4_K_M + Q8_0 mmproj, 16K to 32K)** | **~70 to 110** | **~15 to 25** | **~2.2 to 2.6 GB** | **[I, M]** |

No published benchmark exists for `LFM3-Omni-2B` on Snapdragon 8 Gen 2 (three generations older than S26 Ultra). Adreno 740 OpenCL and Hexagon NPU backends exist in `llama.cpp` as experimental paths and must be checked for output corruption before relying on them [M].

| Constraint | Android | iPhone |
|---|---|---|
| **App size impact** | `libllama` + `libmtmd` arm64 adds about **10 to 25 MB** to the APK [I, M]. Weights stay external (1.39 to 1.61 GB). | Prebuilt `llama.xcframework` arm64 adds about **10 to 25 MB** to the IPA [I, M]. Weights stay external. |
| **RAM headroom** | Fits inside 12 GB on the Sony test phone in an isolated `:local` process. Tight on 6 to 8 GB phones (Android may kill cached apps). | Fits 8 GB+ iPhones with `increased-memory-limit`. Risky on 6 GB iPhones (4 GB iPhones jetsam-killed at 2.1 GB [S24]). |
| **Background limits** | Separate `:local` foreground service process (same pattern as `:ear` for Parakeet). Killable at any time; RAM returns whole. | No separate process, and **iOS forbids Metal GPU work while backgrounded** (OS aborts command buffers with a background-execution error) [S33]. Screen-off Live must fall back to CPU or pause [I, M]. |
| **Battery and heat** | Multi-watt sustained load during Live voice or long prefills; thermal throttling expected after a few minutes [I, M]. Watch `PowerManager.thermalStatus`; end Live cleanly on severe heat. | Same sustained load; watch `ProcessInfo.thermalState`. |
| **Speech RTF** | LiquidCodec decodes at 87x RT on one desktop CPU thread [S2]. Full phone RTF (depthformer + codec) must be < 1.0 for streaming speech [M]. | Same [M]. |

### Store rules on downloading model weights after install

| Store / flavor | Rule | What Caboose must do |
|---|---|---|
| **Apple App Store** | **Guideline 2.5.2** forbids downloading executable code, not static data [S25]. Compiled `llama.xcframework` ships statically inside the reviewed binary; `.gguf` weights are static data. | Show file size, consent prompt, progress, and Delete. Exclude weights from iCloud backup. Optional Background Assets framework. Display LFM Open License v1.0 before download and in About. |
| **Google Play (`play` flavor)** | **Device and Network Abuse** policy forbids downloading executable code (`.dex`, `.so`, `.jar`) outside Google Play [S26]. Static `.gguf` weights are data, but automated scanners can false-positive on multi-GB external binary downloads. | Safest path for `play` is **Play Asset Delivery (PAD) / Play for On-Device AI (`ai-delivery` AI Packs)** [S26]. Avoid silent downloads. |
| **Sideload (`full` flavor / Obtainium)** | Not subject to Play review. | Reuse the `EarFiles` pattern: pinned revision, size, SHA-256 check, Wi-Fi default, no-backup folder, Delete, LFM 1.0 notice. |

Privacy policy and store Data Safety answers remain clean because no user audio, photo, or text leaves the phone when running locally [I].

### How it would plug into Caboose

```mermaid
flowchart LR
  A["Agent / Turn loop"] --> B["ChatBackend"]
  B --> R["Remote Server (HTTP/SSE)"]
  B --> L["Local Omni Backend (This phone)"]
  L --> P["Android :local process / iOS in-process"]
  P --> C["libllama + libmtmd + LFM3-Omni-2B GGUF"]
  C --> H["WhoHears (STT)"]
  C --> S["WhoSpeaks (24 kHz TTS)"]
  C --> V["RtSession (in-process Live)"]
```

- **Shared backend contract:** iOS already defines `protocol ChatBackend` in `ios/Caboose/Net/Server.swift`. Android would extract an equivalent `interface ChatBackend` from `Rh.chat` so `Agent` does not care whether a turn runs remotely or in-process.
- **Local `"This phone"` server entry:** Represented as a local-scheme `ModelServer` with no API key, no network calls, and excluded from remote-server backups.
- **Live reuse:** Reuses `EchoGuard` and `RtTalk` with an in-process adapter in place of a WebSocket.

| Job | On the phone (`LFM3-Omni-2B`) | Stays on the user's server |
|---|---|---|
| Chat (`ModelJob.Chat`) | Offline or light chat only, capped at 32K, non-reasoning, clearly labelled | Heavy multi-tool turns, >32K chats, coding, deep research |
| Photos / Vision | Offline OCR and describe (subject to Spike 2 accuracy) | Complex visual reasoning and document math |
| Hear (`ModelJob.Stt`) | Could replace 672 MB Parakeet if WER matches or beats it [M] | Server STT when configured and online |
| Speak (`ModelJob.Tts`) | 24 kHz speech; **reopens** the 15 December "no on-device TTS" decision in [speech on the phone](speech-on-the-phone.md) only if naturalness and LFM 1.0 pass | Server TTS when configured and online |
| Live voice | Offline Live (turn-based or streaming, CPU-only on locked iPhone) | Full-quality remote realtime / loop |
| Decisions (`ModelJob.Decisions`) | **No** (`LFM3-Omni-2B` is not a decision model) | `/v1/systemone` (`d1-Omni-2B` or gateway decision model) |
| Images (`ModelJob.Images`) | **No** | Server image generation |

## 4. On the user's own server

Ollama is out of scope by owner decision. Verified from primary docs and server source code on 2026-12-20:

| Server | Chat + `image_url` | Chat + `input_audio` | Chat audio output | `/v1/audio/transcriptions` | `/v1/audio/speech` | `WS /v1/realtime` | How `/v1/models` states it | Verdict |
|---|---|---|---|---|---|---|---|---|
| **`llama.cpp` (`llama-server`, current build)** [S7, S8, S27, S28] | **Yes** (`--jinja`, native LFM3 parser) | **Yes** (`wav`/`mp3`/`flac`) | **No** (text only in chat) | **Yes** (routes to audio chat) | **Yes** (`/tts`, 24 kHz `wav`/`pcm`; `female`/`male` only, rejects `alloy`) | **Yes** (OpenAI GA, PCM16 in/out, tools, `--reasoning off`) | `architecture.input_modalities` + `output_modalities`, `meta.n_ctx` (reports 128K unless `-c 32768`). No `realtime`, `tools`, or `voices` (`voices` in `GET /props`). | **Only self-hosted server covering every modality today.** |
| **`vLLM` (0.34.0+)** [S10] | Text + image (`LFM3-VL-2B`), tools `qwen3_coder` | No omni speech out | No | No | No | No | Bare OpenAI + `max_model_len` | No for full omni. |
| **`vLLM-Omni`** [S29] | Separate text profile (`lfm3_omni_text.yaml`) | In text profile only | No (split profiles) | No | Separate speech profile (`lfm3_omni.yaml`, voice in `instructions`, 4K default ctx, **prefix caching disabled**) | **No for LFM3-Omni** (targets Qwen3-Omni, MiniCPM-o 4.5) | Bare OpenAI + `max_model_len` | **No.** Split profiles and disabled prefix caching hurt Invariant 1. |
| **`SGLang`** (`v0.5.23-cu130` + PR #46858) [S1, S2, S11] | Text output only | Unverified | **No** | No | No | No | Bare OpenAI | **No** for speech out. |
| **`Lemonade`** [S30] | Via `llama.cpp` | No single-model omni | Composite `collection.omni` embeds `<audio>data:...</audio>` in text | Whisper/Moonshine/FFL only | Kokoro/OpenMOSS only | Transcription only | `labels` (`chat`, `vision`, `tool-calling`, `transcription`, `tts`, `systemone`) | **No** for native single-model omni. |
| **`LocalAI`** [S31] | Routes exist | Unverified for LFM3-Omni | Unverified | Route exists | Route exists | Route exists | `/v1/models` is bare `{id, object}`; enriched metadata is on non-standard `/v1/models/capabilities` | **Unverified.** Needs custom YAML and testing [M]. |
| **`LM Studio`** (engine 2.65.1+) [S8, S32] | **Yes** (text + image) | **No** | **No** | **No** | **No** | **No** | `capabilities.vision`, `trained_for_tool_use` | **No** for audio/speech. |
| **Liquid API (`api.liquid.ai`, hosted)** [S6] | **Yes** | **Yes** (base64 WAV, <= 16 MB) | **Yes** (`modalities: ["text","audio"]`, 24 kHz `pcm16`, voice in system prompt) | **No** | **No** | **No** | Bare `{id, object, created, owned_by}` (Names state) | Reference for chat audio-out only; not self-hosted. |

**Note on Roundhouse:** Existing docs ([realtime voice](realtime-voice.md)) confirm Roundhouse wraps `llama.cpp`, already ran `lfm3-audio-2b` over `WS /v1/realtime`, and exposes `roundhouse.caps.{tools, realtime, audio_in, audio_out}` in `/v1/models`. Once Roundhouse adds an `LFM3-Omni-2B` recipe, it gives Caboose the cleanest `/v1/models` contract of any server.

## 5. What Caboose itself lacks for an omni model

### Summary of gaps

| Gap | Where in Caboose | Today | Needed for omni |
|---|---|---|---|
| **One model filling several jobs** | `ModelRow` (`android/.../net/ModelList.kt`, `ios/.../Net/ModelList.swift`), `Jobs.use` (`agent/Catalog.kt`) | Single `modality: String` per row; `"text"` beats `"audio"` and `"speech"`. A `llama-server` omni row becomes `"text"` and is hidden from STT and TTS. | Split `RhModel.audio` into `audioIn: Boolean?` and `audioOut: Boolean?`. Allow one row to be eligible for multiple jobs from stated facts only (Invariant 2). |
| **`llama-server` voice list & `alloy` rejection** | `Voices.kt`, `Speech.swift`, `ModelList.kt`, `Catalog.kt`, `RealtimeProbe.kt`, `Rh.kt` | Closed for TTS and streaming (#557): `owned_by == "llamacpp"` rows are probed via `GET /props?model=` independently of realtime (bounded to 6 candidates), listed voices replace `/v1/audio/voices` and stream (`stream`, `stream_format: audio`), and `voice` is omitted when none are listed so the server default speaks. | Closed for TTS and streaming (#557); see [Speech](../architecture/speech.md#a-model-that-talks-and-reads-aloud). |
| **Direct audio input in chat** | `Rh.chat`, `Server.swift`, `Replay.kt`, `Prompt.swift` | Dictation transcribes first; no `input_audio` part exists. | Add `{"type": "input_audio", "input_audio": {"data": base64Wav, "format": "wav"}}` (16 kHz mono WAV), gated on `audioIn == true`, with 24-hour `AudioRefusal` matching `PhotoRefusal`. |
| **Audio output inside `/v1/chat/completions`** | `Rh.chat`, `Server.swift`, `ChatEvent` | Neither sends `modalities: ["text","audio"]` nor parses `delta.audio.{data, transcript}`. | Needed only for Liquid API / OpenRouter, **not** for `llama-server` (which uses `WS /v1/realtime` and `/v1/audio/speech`). |
| **XML tool-call parsing & `StrictTools`** | `TextCalls`, `StrictTools` | Needs test coverage for LFM3's nested XML format. | Confirm `TextCalls` parses `<tool_call><function=NAME><parameter=ARG>VALUE</parameter></function></tool_call>` when a server skips server-side parsing, and test `StrictTools` with `llama-server`. |
| **Live `ask` mix with one model** | `realtime-voice.md` section 7 | Every realtime session gets one `ask` tool calling the chat model. | With one 2B omni model, `ask` calls the same brain twice (double latency). Measure `ask` vs direct tool calling with a filler-call guard [M]. |

### Changes to `model-servers.md` rules

- **`ModelRow` audio split:** Replace boolean `audio` with `audioIn: Boolean?` (`input_modalities` contains `"audio"`, or `roundhouse.caps.audio_in`) and `audioOut: Boolean?` (`output_modalities` contains `"audio"`, or `roundhouse.caps.audio_out`).
- **Multi-job eligibility (no guessing from names, Invariant 2):**
  - A row with `modality == "text"` and `audioOut == true` is eligible for **both** `ModelJob.Chat` and `ModelJob.Tts`.
  - A row with `audioIn == true` on a server that serves `/v1/audio/transcriptions` (stated, probed, or `llama-server`) is eligible for `ModelJob.Stt`.
  - `vision == true` covers photos; `realtime == true` (stated or probed) covers Live.
- **Prefix-cache rule for `input_audio` (Invariant 1):** Replaying saved 16 kHz mono WAV bytes keeps the KV prefix byte-identical like saved photos, but costs about 32 KB/s (43 KB/s base64, 2.6 MB/min) and 12.5 audio tokens/s on every turn until compaction [S6]. Reserve `input_audio` for explicit voice notes/sound attachments with a duration cap; keep ordinary dictation as transcribe-at-send.
- **Prefix-cache rule for audio output (Invariant 1):** Never switch a chat between text and speech by rewriting the system prompt (for example adding `Respond with interleaved text and audio.`). Toggle speech only via the request-level `modalities` field (or inside a `/v1/realtime` session).

### Tests without live servers

| Test layer | Fixtures / stand-in | What it proves |
|---|---|---|
| `KnownServersTest` (Android) and `KnownServerTests` (iOS) | `servers/llamacpp-omni/models.json`, `servers/liquid-api/models.json`, `servers/vllm-omni/models.json` | Correct `audioIn`/`audioOut`, multi-job eligibility, 32K/128K handling, no guessing from bare names. |
| Shared JSON vectors | `omni-models.json`, `audio-chat.json`, `text-calls-lfm3.json` | Single row filling chat + vision + stt + tts + realtime; `voice` omission on `llama-server`; `input_audio` wire body; byte-stable replay; `AudioRefusal`; `delta.audio` SSE parsing; LFM3 XML tool-call parsing. |
| `MockWebServer` (Android) and `StandIn` (iOS) | Scripted HTTP + WebSocket responses | `/v1/audio/speech` voice rejection fallback, `/v1/chat/completions` `input_audio` 400 fallback, and `WS /v1/realtime` LFM3-Omni event stream. |

## 6. Recommendation, spike plans, and kill criteria

### Order of work

1. **Phase 1: Server path (`llama-server` + `LFM3-Omni-2B`).** Run Spike 1 with zero app code. Only if it passes, ship the small `ModelRow` multi-job split, `GET /props` voice lookup/omission, and `input_audio` chat support.
2. **Phase 2 (conditional): Phone path (`llama.cpp` + `libmtmd`).** Run Spike 2 **only if Spike 1 passes quality AND the owner accepts LFM Open License v1.0** ($10M commercial cap). Target offline fallback and possible consolidation of Parakeet + TTS, not heavy agentic chat.

### Spike 1: User's own server (`llama-server`, 1 to 2 days, no app code)

| Step | Do | Pass | Fail |
|---|---|---|---|
| 1. Setup & `/v1/models` capture | Run `llama-server` (a current build, version recorded) with `LFM3-Omni-2B-Q4_K_M.gguf` + `mmproj-LFM3-Omni-2B-Q8_0.gguf`, `--reasoning off`, `-c 32768`, `--jinja`. Save exact `/v1/models` and `/props` payloads as fixtures. | All endpoints answer; payloads match Section 4. | Missing audio/speech/realtime route or crash on load. |
| 2. Tool calling (written + spoken) | Run Caboose Set B (44 tool messages + 12 plain chat at 32K, from [small windows](small-windows.md)), plus 20 spoken requests over `WS /v1/realtime`. Compare `ask` mix vs direct tool calls. | >= 35 of 44 right, <= 2 false calls on plain chat/fillers. | < 30 of 44 right, or repeated filler/hallucinated tool calls. |
| 3. Hearing (ASR) | Run `/v1/audio/transcriptions` on the German and English FLEURS quiet and 10 dB noise sets from [speech on the phone](speech-on-the-phone.md). | <= 6% quiet WER and <= 12% noisy WER in both languages. | > 8% quiet WER in either language. |
| 4. Speaking (TTS) | Generate 20 German and 20 English replies (times, dates, prices via `SpokenNumbers`) over `/v1/audio/speech`; owner listens. | Voice acceptable for Live/Read aloud, digits intact, RTF < 0.5 on server. | Voice rejected as robotic, or words/digits dropped. |
| 5. Photos (OCR & visual QA) | Run 20 receipts, bills, menus, and everyday photos via `/v1/chat/completions`. | >= 18 of 20 accurate amounts, dates, and answers. | < 15 of 20, or frequent digit swaps. |
| 6. Live realtime | 10-minute session over `WS /v1/realtime` with Caboose's Live screen and `EchoGuard`. | Time to first audio < 1.5 s, stable barge-in, no echo loops. | > 3 s first audio, or broken session state. |

### Spike 2: On the phone (conditional on Spike 1 passing; throwaway build)

| Step | Where | Do | Pass | Fail |
|---|---|---|---|---|
| 1. Android CLI bench | Sony test phone (Snapdragon 8 Gen 2, 12 GB), over USB `adb` | Push prebuilt `llama-cli`, `llama-bench`, `llama-tts`, `llama-server` (`bin-android-arm64`). Test Q4_K_M + Q8_0 mmproj at 8K and 32K on CPU (and OpenCL separately): prefill/decode tok/s, peak RSS, 24 kHz TTS RTF, 10 s ASR time, and the 3,000-token digit-copy test from [on-device models](on-device-models.md). | CPU decode >= 15 tok/s, 8K prefill <= 15 s, TTS RTF < 0.8, peak RSS <= 2.8 GB, 100% clean digit copy. | Decode < 12 tok/s, TTS RTF >= 1.0, peak RSS > 3.2 GB, or corrupted digits. |
| 2. Android thermal & battery | Sony test phone, unplugged | 15-minute continuous voice/chat loop against an idle baseline. | <= 5 percentage points extra, no severe thermal warning. | > 8 points or severe throttle/shutdown. |
| 3. iPhone build, RAM & lock screen | Throwaway Swift app (`llama.xcframework`) on simulator + real iPhone | Measure IPA growth, `os_proc_available_memory` peak at 8K and 32K, Metal decode tok/s, and screen-off Live (verifying CPU fallback when Metal is blocked in background). | IPA growth <= 25 MB, fits 8 GB iPhone at 16K without jetsam, screen-off Live runs without GPU background kill. | > 35 MB growth, jetsam kill at 16K, or screen-off Live dies. |

### What would make it a NO (kill criteria)

| Condition | Stops |
|---|---|
| Tool calling fails Spike 1 (< 30 of 44 right or frequent filler calls) | Using `LFM3-Omni-2B` as the sole chat model on server or phone (confirms BFCL V4 40.2 is too weak for Caboose's agent loop). |
| German or English ASR > 8% quiet WER, or owner rejects the TTS voice | Replacing Parakeet or reopening on-device TTS. |
| Owner rejects LFM Open License v1.0 ($10M commercial revenue cap) | Bundling or downloading LFM3 weights into Caboose (user's own server remains unaffected). |
| Sony test phone CPU decode < 12 tok/s, TTS RTF >= 1.0, or peak RAM > 3.0 GB | Phone path (Spike 2). |
| iPhone jetsam kill at 16K or screen-off Live dies without Metal | Phone path on iPhone. |
| APK/IPA grows > 25 MB, or Play review blocks external 1.6 GB GGUF download without PAD | Phone path for `play` flavor (`full` sideload could still proceed if hardware passes). |

### Open questions for the owner

| Question | Default if unanswered |
|---|---|
| Is LFM Open License v1.0 ($10M commercial revenue cap) acceptable for a user-downloaded on-device model in Caboose? | Clear before Spike 2; no issue for the user's own server. |
| On a single-omni-model server with no larger chat model, should Live keep the `ask` loop or let the omni model call tools directly if Spike 1 shows low false calls? | Measure both in Spike 1. |
| If Spike 2 passes, is Play Asset Delivery (AI Packs) worth adding for `play`, or should on-device omni stay `full`-only? | Decide after Spike 2. |

## Sources

Read on **2026-12-20**.

| Mark | Source |
|---|---|
| S1 | [LiquidAI/LFM3-Omni-2B model card](https://huggingface.co/LiquidAI/LFM3-Omni-2B) (specs, benchmarks, non-reasoning note) |
| S2 | [LFM3 Technical Report (`arXiv:2612.00514`)](https://arxiv.org/abs/2612.00514) (Tables 1, 4, 15, 17, 27, and 50) |
| S3 | [LiquidAI/d1-Omni-2B](https://huggingface.co/LiquidAI/d1-Omni-2B), [LFM3-Audio-2B](https://huggingface.co/LiquidAI/LFM3-Audio-2B), [LFM3-1.7B](https://huggingface.co/LiquidAI/LFM3-1.7B), [LFM3-VL-2B](https://huggingface.co/LiquidAI/LFM3-VL-2B) |
| S4 | [Liquid AI Docs: LFM3-Omni-2B](https://docs.liquid.ai/lfm/models/lfm3-omni-2b.md) |
| S5 | [LFM3-Omni-2B `config.json`](https://huggingface.co/LiquidAI/LFM3-Omni-2B/blob/main/config.json) and [`chat_template.jinja`](https://huggingface.co/LiquidAI/LFM3-Omni-2B/blob/main/chat_template.jinja) |
| S6 | Liquid API docs: [Models](https://docs.liquid.ai/api/models.md), [Audio and speech](https://docs.liquid.ai/api/guides/audio.md), [List models](https://docs.liquid.ai/api/reference/models/list-models.md) |
| S7 | [llama.cpp multimodal TTS guide (`docs/multimodal/tts.md`)](https://github.com/ggml-org/llama.cpp/blob/master/docs/multimodal/tts.md) |
| S8 | [LiquidAI/LFM3-Omni-2B-GGUF](https://huggingface.co/LiquidAI/LFM3-Omni-2B-GGUF) (file sizes and `LFM3-Omni-2B-Q4_K_M.gguf` header `lfm3.context_length = 128000`) |
| S9 | [Liquid AI Docs: Tool Use](https://docs.liquid.ai/lfm/key-concepts/tool-use.md) |
| S10 | [Liquid AI Docs: vLLM](https://docs.liquid.ai/deployment/gpu-inference/vllm.md) |
| S11 | [Liquid AI Docs: SGLang](https://docs.liquid.ai/deployment/gpu-inference/sglang.md) |
| S12 | [LFM Open License v1.0 (`LICENSE`)](https://huggingface.co/LiquidAI/LFM3-Omni-2B/blob/main/LICENSE) |
| S13 | [Liquid AI Docs: LFM Open License User Guide](https://docs.liquid.ai/lfm/help/model-license.md) |
| S14 | [LFM3-Omni-2B-MLX-4bit](https://huggingface.co/LiquidAI/LFM3-Omni-2B-MLX-4bit), [MLX-8bit](https://huggingface.co/LiquidAI/LFM3-Omni-2B-MLX-8bit), [Liquid AI MLX guide](https://docs.liquid.ai/deployment/on-device/mlx.md) |
| S15 | [LFM3-Omni-2B-ONNX](https://huggingface.co/LiquidAI/LFM3-Omni-2B-ONNX) and [Liquid AI ONNX guide](https://docs.liquid.ai/deployment/on-device/onnx.md) |
| S16 | [google/gemma-4-E2B-it](https://huggingface.co/google/gemma-4-E2B-it) (model card and `config.json`) |
| S17 | [Qwen/Qwen2.5-Omni-3B](https://huggingface.co/Qwen/Qwen2.5-Omni-3B) (model card and `config.json`) |
| S18 | [openbmb/MiniCPM-o-4_5](https://huggingface.co/openbmb/MiniCPM-o-4_5) (model card and `config.json`) |
| S19 | [Liquid AI Docs: Deprecations (LEAP SDK)](https://docs.liquid.ai/lfm/help/deprecations.md) |
| S20 | [Liquid AI Docs: iOS & Android with llama.cpp](https://docs.liquid.ai/deployment/on-device/llama-cpp/mobile.md) and [llama.cpp `tools/mtmd/README.md`](https://github.com/ggml-org/llama.cpp/blob/master/tools/mtmd/README.md) |
| S21 | [ExecuTorch `examples/models/lfm3/README.md`](https://github.com/pytorch/executorch/blob/main/examples/models/lfm3/README.md) |
| S22 | [mlx-swift-lm `Libraries/MLXVLM/Models`](https://github.com/ml-explore/mlx-swift-lm/tree/main/Libraries/MLXVLM/Models) |
| S23 | [google-ai-edge/LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM) |
| S24 | [Apple Developer Forums 688973](https://developer.apple.com/forums/thread/688973) (iOS jetsam limit on 4 GB devices, also cited in [speech](../architecture/speech.md)) |
| S25 | [Apple App Store Review Guidelines, Section 2.5.2](https://developer.apple.com/app-store/review/guidelines/#software-requirements) |
| S26 | [Android Developers: Play Asset Delivery](https://developer.android.com/guide/playcore/asset-delivery) (Play for On-Device AI / AI Packs and Device and Network Abuse policy) |
| S27 | [llama.cpp `tools/server/README.md`](https://github.com/ggml-org/llama.cpp/blob/master/tools/server/README.md) |
| S28 | [llama.cpp `tools/server/server.cpp`](https://github.com/ggml-org/llama.cpp/blob/master/tools/server/server.cpp) and [`server-common.cpp`](https://github.com/ggml-org/llama.cpp/blob/master/tools/server/server-common.cpp) |
| S29 | [vLLM-Omni `LFM3-Omni-2B.md` recipe](https://github.com/vllm-project/vllm-omni/blob/main/recipes/LiquidAI/LFM3-Omni-2B.md) and [supported models](https://github.com/vllm-project/vllm-omni/blob/main/docs/models/supported_models.md) |
| S30 | [Lemonade `docs/api/openai.md`](https://github.com/lemonade-sdk/lemonade/blob/main/docs/api/openai.md) |
| S31 | [LocalAI `core/http/routes/openai.go`](https://github.com/mudler/LocalAI/blob/master/core/http/routes/openai.go) and [`list.go`](https://github.com/mudler/LocalAI/blob/master/core/http/endpoints/openai/list.go) |
| S32 | [Liquid AI Docs: LM Studio](https://docs.liquid.ai/deployment/on-device/lm-studio.md) |
| S33 | [Apple Developer: Preparing your Metal app to run in the background](https://developer.apple.com/documentation/metal/preparing-your-metal-app-to-run-in-the-background) |
