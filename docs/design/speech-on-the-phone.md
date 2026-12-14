---
type: Design
title: Speech on the phone
description: "Who hears and who speaks when the server cannot, what the phone's own speech can do by measurement, the words on each screen, and the order to build."
status: draft
tags: [design, voice, live, on-device, privacy]
---

# Speech on the phone

Slice 1, the voice of the phone, is built on Android and on iPhone: see [Who speaks](../architecture/speech.md#who-speaks). The rest of this page is not. It says how Live, dictation and read aloud work when the server has no model that hears or none that speaks.

Marks: **[M]** measured on 2026-12-13 and 14 on one Android 15 phone with a Snapdragon 8 Gen 2, **[S]** from a source listed at the end, **[I]** inferred, **[T]** still to be measured.

## Recommendation

1. **The server keeps both jobs when it can do them. What it cannot do, the phone does**, with the recogniser that Android or iOS runs on the device and a voice that needs no network. Live then opens on a server that only chats.
2. **Only speech that stays on the phone is used without asking.** Android's usual recogniser is not that: it sent the sound to Google [M].
3. **No speech model of our own now.** None found is at once small, quick on a phone and proven in German. The [measuring plan](#measuring-plan) says when that changes.
4. **Start with the voice.** It works on the test phone today and needs no download. Hearing waits: German was measured and [does not pass](#german-measured), and the recogniser hung once.

Mock: `design/mocks/speech-on-the-phone.html`.

## What was measured

A first look, before any language was loaded. Eleven made-up sentences in two synthetic voices, as 16 kHz files, through a throwaway app that has been removed. This shows what works, not how good it is: synthetic speech is easy, and the voice and one recogniser come from the same maker.

| Question | Result [M] |
|---|---|
| Recognisers on the phone | Three: the system's on-device one, Google's, which is the default, and one from the chip maker that refused us |
| Languages of the on-device one | 31 offered, German and English among them, **none installed** then. Every request ended with "language unavailable" |
| Does the default one send sound away? | **Yes.** About 60 s of speech sent 224 KB. The same run with `EXTRA_PREFER_OFFLINE`: 0 bytes, with only the English part understood |
| Default one, offline | English works. German: "language unavailable" |
| Quality in English, 61 words | Offline: 1 wrong word in quiet, 4 at 5 dB of noise, with full stops and capitals. Online: no marks, and "half past seven" became 7:00 |
| German, online only | All 6 sentences right, also "Meeting", "Link" and "Backlog". No commas |
| A recorded file | Works. Offline, a sentence of 8 s handed over all at once failed 8 times out of 8. At 1, 2, 4 and 8 times the speed of speech it worked |
| Wait after the last word | About 50 ms when the sound goes in while one speaks, 0.4 to 0.6 s for a short file afterwards |
| First word on the screen | 0.9 to 1.4 s after the start |
| The wrong language | German heard as English gives nonsense or nothing |
| The phone's voice | 5 German and 22 English voices without network. A sentence took 0.1 to 0.7 s |

**Quirks to build for:** the final result can be empty while the last partial one is right, unless `EXTRA_SEGMENTED_SESSION` is set. The support check can report an error and then the answer. Support can be asked before the microphone is allowed.

## German, measured

The [measuring plan](#measuring-plan) was begun on the same phone with German (Germany) and English (US) loaded for the on-device recogniser. It ended early, in the first of its sets, because the recogniser hung. The sound went in as files at the speed of speech.

### Measured [M]

| What | Result | Mark in the plan |
|---|---|---|
| German can be had | Yes. Each was installed within half a minute of confirming | Both installed |
| German, quiet: 93 of 100 read sentences from FLEURS, 20.6 minutes | **225 of 2,042 words wrong, 11.0%**. 10.7% when "km" and "Kilometer" count as the same | 8% to pass, above 15% to fail |
| The same 93 sentences through Whisper large-v3-turbo on a computer, to see whether they are fair | 4.0% | None. It is no candidate for a phone |
| Wait from the end of the sound, which has half a second of silence, to the last word | 76 ms in the middle, 105 ms at the 95th percentile | 500 ms |
| First word, after speech begins | 0.7 s in the middle, 1.4 s at the 95th percentile | None |
| Bytes sent by the recogniser, its download service and Google's speech app | 0 | 0 |
| Sentences with times and prices, synthetic | Three in German. Two were right. The third lost its minutes: 7:40 became "7 Uhr" and 11:05 became "11 Uhr". Whisper heard both in the same file | None |
| English | Four sentences only, which says nothing about its quality | 8% |

German cannot reach the mark any more: 8% of all 2,408 words in its quiet set, with the everyday requests, is 192. It has not failed either, so the owner decides.

**The hang.** In the 94th sentence the recogniser gave a few words and then nothing: no end and no error. After that it answered no request in either language, nor after a pause of some minutes or from a newly started app. Its process was still there, and the phone reported no heat when asked, more than an hour later. This was seen once.

### Guessed [I]

- Other features that use the same recogniser, such as Live Caption, may hang with it. Nobody looked.
- Ending the recogniser's process or starting the phone again should bring it back. Neither was tried.

### Open [T]

- Why it hung, and whether it does so again. Many sentences in a row, one after the other, is not how a person uses it.
- English, the noisy sets, the everyday requests, German with English words, names, long turns, change of language, and most of the sentences with times, dates and prices.
- The screen off, heat and battery.

Whoever builds on this recogniser needs a limit of its own for silence, since no error came: after it, the app says so and goes on without it.

## 1. Who hears, who speaks

Each job goes down its own list and stops at the first that works.

| Order | Hears | Speaks | Asked? |
|---|---|---|---|
| 1 | What the person chose in Settings | The same | No |
| 2 | The server | The server | No, connecting was consent |
| 3 | Android 13 and later: `createOnDeviceSpeechRecognizer`, language installed or on offer. iPhone: `SpeechTranscriber`, else `DictationTranscriber` [S5] | `TextToSpeech` with a voice where `isNetworkConnectionRequired` is false. iPhone: `AVSpeechSynthesizer` | No. A download on mobile data is asked |
| 4 | Another recogniser app, named | None | **Yes, once.** [For the owner](#for-the-owner) |
| 5 | Nobody: the button is hidden | Nobody: the same | |

| Question | Answer | Reason |
|---|---|---|
| Is the phone preferred when the server hears too? | No | The app cannot know which is better: without the true words there is nothing to compare. It can only measure the wait, and quick is not right. **Voice** in Settings has the choice when both can do it |
| When the server's hearing fails? | The phone hears the same recording, at four times the speed of speech. Said once | Nobody has to repeat a sentence. The next turn asks the server again |
| When the server's voice fails? | The phone's voice reads the rest of that answer | Silence is worse than another voice |
| Why not the default recogniser held offline? | "Depending on the implementation" the wish "may have no effect" [S1] | 0 bytes on one phone is no promise for others |
| Why Android 13? | Before it an app can neither hand over sound nor ask for languages | Otherwise the recogniser opens the microphone itself, with its own idea of a pause, and nothing can be checked beforehand |
| Could Caboose use Hex? | Not in this way | Hex offers itself as a recogniser, off by default in its Labs. It opens the microphone itself and gives one result at the end [S2]. It would need step 4 and a second way to listen |

The reference marks the on-device calls as deprecated in an Android version without a number yet [S1]. What replaces them was not found, so they stay behind one class.

**A recogniser counts as working only after a check.** The phone's voice says one sentence into a file, and the recogniser must return most of its words. That takes about a second, needs no person and proves that it reads the sound we give it. It runs once for each language and system version, after the microphone was allowed, because Android refuses before [M]. With no voice in that language the first real sentence is the check.

## 2. A model of our own

| Model | Download | Languages | Licence | Speed and memory |
|---|---|---|---|---|
| Whisper small Q5_1 | 190 MB [S3] | About 100 | MIT | 12.7 s of speech took 7.9 s on a Snapdragon 8 Gen 3 [S2]: too slow for Live. 344 MiB |
| Parakeet 110M Q8 | 135 MB [S3] | **English only** | CC BY 4.0 | 6.2 s took 0.4 s on that phone [S2]. 260 to 431 MiB |
| Parakeet 0.6B v3 | 485 to 740 MB [S3] | 25, with German | CC BY 4.0 | On an emulator 0.1 s for 3 s, but 1,387 MiB [S2]. Phone [T] |
| Canary 180M flash int8 | 207 MB [S3] | English, German, Spanish, French | CC BY 4.0 for the original, not stated with the int8 files | [T]. Has to be told the language |
| Nemotron 3.5 streaming 0.6B int8 | 612 MB or more [S3] | Many | NVIDIA Open Model License | [T]. Words while one speaks |
| Kroko streaming | 70 MB for each language [S3] | One each | Not stated in the repository, so not usable | [T] |

German in Hex's comparison was 33 words. A 9% or 21% error there is 3 or 7 words and decides nothing.

| Cost of a runtime | |
|---|---|
| sherpa-onnx 2.0.4, Apache 2.0, ready-made for Kotlin | 26.5 MB for arm64, 9.8 MB in a download. No NDK for us |
| whisper.cpp or transcribe.cpp, MIT | NDK, CMake, JNI and patches of our own, as Hex has |
| Both | arm64 only, native code to keep up with, licence texts in About |
| ML Kit speech recognition, beta | Its basic mode is like the recogniser of step 3 and its advanced mode is for listed phones [S4]. Adds a Google library and no reach |

If the measuring plan calls for a model, Canary and Parakeet 0.6B v3 are measured first. They are the two that state German and have a ready-made runtime and a licence, which for the int8 files of Canary has to be cleared. Neither is presumed better.

## 3. How it fits

| Place | Today | With the phone |
|---|---|---|
| Live, hearing | Record, find the pause, send the file | The same recorder and the same pause rule. The sound also goes to the recogniser while it is recorded, so **words appear while one speaks** and are there about 50 ms after the pause is found |
| Live, speaking | One sentence, one request, PCM | The phone's voice makes PCM too (`synthesizeToFile`). Player, speed, captions and Stop are unchanged |
| Interruption and echo | The microphone is shut while the voice speaks | The same, so the voice never hears itself. Talking over it is a subject of its own |
| Dictation | Words come after Stop | Words come into the text box at once. Stop ends it |
| Read aloud | Parts from the server | Parts from the phone. Numbers are left to its voice [T] |
| Clips | Server | Server only. The rights to share a file with a system voice were not checked |

Only the sound and the words stay on the phone. The words then go to the server as a message, like typed ones.

## 4. Download, memory, battery

| Item | Rule |
|---|---|
| Who loads | Android or iOS, into its own store. Other apps share it. Caboose holds no file, so there is no checksum, licence text or Delete of ours |
| When | At the first Live or dictation in a language. On Wi-Fi at once, on mobile data after a question |
| Size | Android says it in a window of its own: 58 MB for German and 62 MB for English [M]. The app is not told, so it shows no number |
| Who asks | Android, in that window, with **Cancel** and **Download** [M]. Our words come before it and do not promise a silent download. It cannot be answered while the phone is locked [M] |
| Progress | Android 14 and later. On 13 the bar has no end and the app asks for the state |
| Memory | The recogniser runs in another process, 193 MB in use [M]. Released when Live ends, after dictation and when memory is short |
| Heat and battery | [T]. When the phone reports severe heat, Live says so and ends |
| Backup | The choice of who listens and the language. Never a voice of the phone or the result of a check, since another phone has others |

A model of our own would follow the rules in [on-device models](on-device-models.md#download): a pinned file, SHA-256, Wi-Fi, no-backup folder, Delete, and its licence in About.

## 5. Language

A recogniser listens for one language, and the wrong one gives nonsense. So the language is always on the screen and one tap changes it.

1. The language picked last in this chat.
2. The language of what the person wrote in this chat, told by the text classifier that read aloud uses.
3. The language picked last anywhere, then the first language of the phone.

The button lists the phone's languages, then those the person has written in, then the rest. The second group matters: the test phone lists only English, with one region set to Germany.

| Case | What happens |
|---|---|
| German with English words | Listen in German. Right in the one sentence measured, online [M]. On the phone [T] |
| A change of language between turns | The button. Android 14 can detect and switch when both languages are installed [S1]: used only if it passes the plan |
| Names | Android 13 takes words to expect. The names in the open chat go in, on the phone only. [T]: "Katharina" came back as "Katarina" |

## 6. When it fails

| Case | What the person sees |
|---|---|
| Microphone not allowed | As today: "Microphone off" and **Allow** |
| Nobody can hear | No microphone button and no Live, as today |
| Language not there, Wi-Fi | "Getting German ready", and a language that is there can be used at once |
| Language not there, mobile data | "German needs a download", with **Use mobile data** and **Wait for Wi-Fi** |
| No network | "German comes when you are online." |
| Check failed twice | "No German on this phone", with the other language and **Try again**. Tried again by itself after a system update |
| Words come later than 2 s after the pause, three times in a row | "This phone is slow at listening. You can type." Live stays open |
| Nothing understood | "Nothing came through. Say it again." |
| Recogniser busy or gone | One quiet new start, then the line above |

## Screens and words

| Where | Words |
|---|---|
| Live, below the language button, first time | `This phone listens and speaks. Your server answers.` |
| When only one job is the phone's | `This phone listens. Your server answers and speaks.` or `Your server listens and answers. This phone speaks.` |
| First use | `Android loads it once. After that this phone writes down what you say, and your voice stays here.` |
| Server failed | `Your server did not hear this. This phone listens for now.` |
| Settings, Voice, both can | `Who listens`: `Your server`, `Your voice goes to Workshop` or `This phone`, `Your voice stays here. German, English` |
| Settings, only one can | `This phone` and `Workshop has no voice.` |
| Voices of the phone | `German 1`, `German 2`, with `On this phone`. The engine gives codes and no names |
| What works now, after setup | `Speaking and listening`: `This phone does it. Your server has no model for it.` |

No screen names a kind of model. The mock was rendered in light and dark, at normal and double text size. Lowest contrast: 4.65 for words, 3.65 for outlines.

## 7. Flavors

| | `play` and `full` |
|---|---|
| Manifest | Two `<queries>` entries: `android.speech.RecognitionService` and `android.intent.action.TTS_SERVICE`. `RECORD_AUDIO` is there already |
| Play Protect | Nothing it is known to stop: no notification access, accessibility or SMS, see [build flavors](../architecture/build-flavors.md). `PlainInstallTest` stays as it is [I] |
| Step 4 | Sound to another company has to be in the privacy policy and the store's data form |
| iPhone | The microphone text says "goes to your server", which would be wrong. New: "Live listens while it is open. Your server writes down what you say, or this iPhone does when your server cannot." Whether the newer calls also need the speech permission is open [T] |

## What changes where

| Android | Change |
|---|---|
| `speech/PhoneEar.kt`, new | Support, download, check, and `listen(sound, language)` as a flow of words |
| `speech/PhoneVoice.kt`, new | Voices without network, and `speech(text, voice)` as PCM and rate |
| `speech/WhoSpeaks.kt`, new | The table in section 1 as a pure function with tests |
| `agent/Caps.kt` | `of` also takes the facts of the phone. `stt` and `tts` are true when either can. Clips ask for the server's voice |
| `agent/Catalog.kt` | `Jobs.use` stays as it is. Null is what lets the phone step in |
| `data/ModelServers.kt`, `data/Backup.kt` | "This phone" as a choice for the two jobs |
| `audio/Audio.kt`, `audio/Capture.kt` | The recorder hands on each 50 ms piece as well |
| `net/Voices.kt` | `speech` asks `WhoSpeaks` first. Read aloud and Live go through it |
| `ui/Vms.kt` | `startDictation` and `LiveVm.runLoop` take words as they come |
| `ui/Live.kt`, `ui/Chat.kt`, `ui/VoiceUi.kt`, `ui/ServerLogic.kt`, `ui/CapsReport.kt`, `ui/Setup.kt` | The words above. `liveNeeds` asks only for servers that have a part in it |

| iPhone | Change |
|---|---|
| `Voice/PhoneEar.swift`, new | `SpeechAnalyzer` with `AssetInventory` for the download. The app needs iOS 26.1, so there is no older way to keep |
| `Voice/PhoneVoice.swift`, new | `AVSpeechSynthesizer.write` into PCM |
| `Voice/Sound.swift`, `Voice/LiveModel.swift` | The tap hands on its pieces, and words arrive while one speaks |
| `Net/Models.swift`, `App/AppModel.swift` | `Caps.hear` and `Caps.speak` with the facts of the phone |
| `UI/LiveView.swift`, `UI/SettingsView.swift`, `UI/PowerView.swift`, `project.yml` | The words above and the microphone text |

The iPhone has no dictation button. The keyboard has one.

## Measuring plan

Begun and not finished, see [German, measured](#german-measured). The numbers were fixed before. A word is wrong when it is changed, missing or added, without regard to capitals, marks or 15 for fifteen.

| What | How | Pass | Fail |
|---|---|---|---|
| German can be had | Let Android load German and English for the on-device recogniser, then look again | Both installed and the check passes | Not within 10 minutes on Wi-Fi |
| Stays here | Count the bytes of the recogniser's process over 100 sentences | 0 | Any that grow with the speech |
| Quiet | 100 read sentences each in German and English from FLEURS (open recordings, CC BY 4.0), 30 everyday requests each in synthetic voices | 8% wrong words or fewer in each language | Above 15% |
| Noisy | The same with voices and street noise at 10 dB | 15% or fewer | Above 25% |
| German with English words | 30 sentences, synthetic | 8 of 10 English words right | Fewer than 6 |
| Names | 30 sentences, with and without the names given | More right with them, and no more wrong words elsewhere | Otherwise leave it out |
| Wait | From the pause to the last word, 95th percentile | 500 ms | Above 2 s |
| Long turns | 20 of 60 s | None breaks off | One does |
| Screen off | 20 turns in Live with the screen off | All heard | One is not |
| Heat and battery | 15 minutes of Live, unplugged | 4 points or fewer, no severe heat | Above 8 points |
| Change of language | 40 turns that alternate | 38 right | Fewer than 34: only the button |
| Voice | 20 answers in each language with times, dates and prices | All values right | One is wrong: `SpokenNumbers` writes them first |

The same on an iPhone, apart from the first two rows. Between pass and fail the owner decides. **German failing in row 1, quiet or noisy is what opens section 2**, and a model must then pass the same table with at most 250 MB to load and 600 MB of memory.

## Build order

Each slice is useful alone.

| Slice | What | After it |
|---|---|---|
| 1, built | The phone's voice, Android | Read aloud on every server, and Live where the server only hears |
| 2, begun | Measuring plan on the test phone | We know whether German works |
| 3 | The phone hears, with download, check and language button: dictation first, then Live | Live on a server that only chats |
| 4 | Both on the iPhone | The same there |
| 5 | The phone steps in when the server fails, and the choice in Settings | No sentence is lost |
| 6 | Names, and the change of language if it passed | Fewer wrong words |

## For the owner

| | Question | Recommendation |
|---|---|---|
| 1 | German is between pass and fail, with 11% wrong words. Use this recogniser, or measure a model of our own? | Finish the other sets first. The noisy one may settle it, and a recogniser that hangs without an error is a reason against it by itself |
| 2 | On a phone without its own recogniser, may Caboose offer another app, after asking, which may send the voice to its maker? | Not now. Build it when somebody has such a phone. Screen 8 of the mock shows how it would ask |

## Sources

Read on 2026-12-13.

| Mark | Source |
|---|---|
| S1 | Android reference: [SpeechRecognizer](https://developer.android.com/reference/android/speech/SpeechRecognizer), [RecognizerIntent](https://developer.android.com/reference/android/speech/RecognizerIntent), [TextToSpeech](https://developer.android.com/reference/android/speech/tts/TextToSpeech) |
| S2 | Hex for Android, MIT: [readme](https://github.com/anomalyco/hex/blob/dev/android/README.md), [measurements](https://github.com/anomalyco/hex/blob/dev/android/benchmark/README.md), [its recogniser service](https://github.com/anomalyco/hex/blob/dev/android/app/src/main/java/ly/anoma/hex/SpeechRecognizerService.kt) |
| S3 | File lists on Hugging Face: [Whisper](https://huggingface.co/ggerganov/whisper.cpp), [Parakeet 110M](https://huggingface.co/handy-computer/parakeet-tdt_ctc-110m-gguf), [Parakeet 0.6B v3](https://huggingface.co/handy-computer/parakeet-tdt-0.6b-v3-gguf), [Canary](https://huggingface.co/nvidia/canary-180m-flash) and its [int8 files](https://huggingface.co/csukuangfj/sherpa-onnx-nemo-canary-180m-flash-en-es-de-fr-int8), [Nemotron](https://huggingface.co/GoodnotesIT/nemotron-3.5-asr-streaming-multilingual-0.6b-litert-dynamic-int8), [Kroko](https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-de-kroko-2025-08-06). Runtime: [sherpa-onnx 2.0.4](https://github.com/k2-fsa/sherpa-onnx/releases/tag/v2.0.4) |
| S4 | [ML Kit speech recognition](https://developers.google.com/ml-kit/genai/speech-recognition/android) |
| S5 | Apple: [SpeechTranscriber](https://developer.apple.com/documentation/speech/speechtranscriber), [DictationTranscriber](https://developer.apple.com/documentation/speech/dictationtranscriber), [AssetInventory](https://developer.apple.com/documentation/speech/assetinventory) |
