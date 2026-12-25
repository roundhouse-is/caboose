---
type: Design
title: Speech on the phone
description: "Who hears and who speaks when the server cannot, what the phone's own speech can do by measurement, the words on each screen, and the order to build."
status: draft
tags: [design, voice, live, on-device, privacy]
---

# Speech on the phone

The voice of the phone and its hearing, with a model of our own, are built on Android and on iPhone: see [Who speaks](../architecture/speech.md#who-speaks), [Who listens](../architecture/speech.md#who-listens) and [what was built](#hearing-as-built). What differs on the iPhone is in [the iPhone listens](../architecture/speech.md#the-iphone-listens). The page says how Live, dictation and read aloud work when the server has no model that hears or none that speaks.

Marks: **[M]** measured on 2026-12-13 and 14 on one Android 15 phone with a Snapdragon 8 Gen 2, **[S]** from a source listed at the end, **[I]** inferred, **[T]** still to be measured.

## Recommendation

1. **The server keeps both jobs when it can do them. What it cannot do, the phone does.** Live then opens on a server that only chats.
2. **Where Parakeet fits, only speech that stays on the phone is used.** On phones that cannot run Parakeet, the phone's own recognizer hears instead; sending sound to Google or Apple is acceptable (owner decision, 19 December 2026). Keeping speech on the phone was not an owner rule: Android's usual recognizer sent the sound to Google [M], and the owner chose Parakeet for its quality and because Android's own recognizer could hang, not for where its speech is handled.
3. **Parakeet TDT 0.6B v3 in int8 hears wherever it fits.** Android's own recognizer does not replace it there: it was [measured](#hearing-measured) below Parakeet in German and English, and some recordings stop it for every app on the phone until its process is ended, which no app can do. Where `EarFit` fails, that recognizer is the fallback and every recognition is bounded, so a hang is cancelled and destroyed and told.
4. **A speech model of our own hears**, Parakeet TDT 0.6B v3 in int8. The owner set aside the older limits of 250 MB to load and 600 MB of memory, and the plan to measure it before building: others have published its numbers.

Mock: `design/mocks/speech-on-the-phone.html`.

## Hearing, as built

| | Parakeet TDT 0.6B v3 int8, **built** | Whisper small int8 | Whisper base int8 |
|---|---|---|---|
| Download | 672 MB | 376 MB | 161 MB |
| Wrong words in FLEURS, German and English | 5.0%, 4.9% [S7] | 10.2%, 6.1% [S8] | 17.9%, 8.9% [S8] |
| Time for about 3 s of speech, two threads of one emulator [S2] | 0.16 s | 1.36 s, or 5.4 s without a short window | 1.26 s |
| Memory, same source | 1,387 MiB | 344 to 382 MiB | 224 MiB |
| Languages | 25 of Europe, found by itself | About 100 | About 100 |
| Licence | CC BY 4.0, also stated with the int8 files | MIT | MIT |

The figures for wrong words are from the makers and for the full models, not for the int8 files. Whisper in the table is in another format where time and memory are given.

**There is no second, smaller model.** It would be for phones with less memory, which are also the slow ones: the source expects 3 to 7 s for a short sentence with Whisper small on such a phone [S2]. Whisper base is as slow there without its short window and gets every sixth German word wrong. Neither clearly helps, and a choice between models is a lever nobody asked for.

| Seen on the test phone [M] | |
|---|---|
| The model starts and hears German and English without being told which | Works |
| Memory of its process | 1.3 GB, and all of it back when the process ends |
| Its process ended from outside | The next sentence is heard by a new one |
| Silence | It wrote "Uh". A hesitation alone counts as nothing said |

| Decision | Why |
|---|---|
| A process of its own | Native code that hangs cannot be stopped inside the app. A process can, at any time, and its memory comes back whole |
| 19 December 2026: where `EarFit` fails, the phone's own speech recognizer hears | Live and dictation still work below 6 GB of memory. Google or Apple may receive the sound. The measured hang is bounded by the recording plus a timeout; on timeout the recognizer is cancelled and destroyed and the person is told to try again |
| 6 GB of memory | 1.3 GB beside the system and the other apps. Guessed [I], a phone with 6 GB was not at hand |
| sherpa-onnx 2.0.4 with ONNX Runtime inside, arm64 only, compressed in the APK | 10 MB more to download, 27 MB as it is. Its library is ready for pages of 16 KB |
| Words after the pause, not while one speaks | The model takes whole recordings |
| No language button | The model finds the language itself |
| Hugging Face as the host | A fixed version and SHA-256. It sees the address of the phone and which file was asked for |

Not checked: wrong words with our recordings, the recordings that hung the other recogniser, the screen off, heat and battery, a phone with less memory.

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

## Hearing, measured

The [measuring plan](#measuring-plan) was run on the same phone with Android's on-device recogniser, German (Germany) and English (US) loaded. The sound went in as files at the speed of speech, close to two hours of it.

### Measured [M]

Share of wrong words. Whisper large-v3-turbo heard the same files on a computer, to see whether they are fair. It is no candidate for a phone.

| Set | German | English | Pass | Fail | Whisper, German and English |
|---|---|---|---|---|---|
| **Quiet, all** | **10.1%** (240 of 2,383) | **10.4%** (256 of 2,467) | 8% | Above 15% | 3.6%, 5.1% |
| Quiet, 100 read sentences | 11.0% | 11.2% | | | |
| Quiet, 30 everyday requests, synthetic | 0.9% | 2.1% | | | |
| **Noise at 10 dB, all** | **19.3%** (450 of 2,330) | **15.4%** (380 of 2,467) | 15% | Above 25% | 8.0%, 6.0% |
| Noise, 100 read sentences | 20.9% | 16.6% | | | |
| Noise, 30 everyday requests, synthetic | 4.5% | 3.8% | | | |

Every total lies between pass and fail. In German, "km" and "Kilometer" count as the same. The sentences that hung the recogniser are not counted: one in quiet, two in noise. They cannot change the outcome, whether all their words were right or all wrong.

| What | Result | Mark | |
|---|---|---|---|
| German can be had | Each language was installed within half a minute of confirming | Both installed | Pass |
| Stays here | 0 bytes from the recogniser and its download service in every set. Google's speech app sent 64 KB in the two hours, only around the runs in which the recogniser was ended and none in the other sets, so not the speech [I] | 0 | Pass |
| Wait for the last word, 95th percentile | 0.13 s in German, 0.10 s in English, after half a second of silence | 0.5 s | Pass |
| First word, after speech begins | 0.7 s in the middle. 95th percentile 1.5 s in German, 1.8 s in English | None | |
| German with English words | 32 of 33 English words right | 8 of 10 | Pass |
| Names given beforehand | No effect: the same text in all 30 sentences, with 12 of 34 names right | More names right | Fail |
| Long turns, 20 of 60 to 88 s | None broke off, but one lost its last two words. 11.0% wrong in German, 12.2% in English | None breaks off | Pass |
| Change of language, told by the app | 39 of 40 | 38 | Pass |
| Change of language, found by Android, each turn begun in the wrong one | 39 of 40, with a wait of 0.42 s | 38 | Pass |
| Times, dates and prices, 43 synthetic sentences | Three of 22 in German lost a value: 7:40 became "7 Uhr", 15:30 "15 Uhr", version 2.0.4 "2.04". In 21 English ones every digit was right, but four lost "$" or "%", and times came as "7 40" or "1105". Whisper had every value right | None for hearing | |

**The hang.** Three of the 260 German recordings of the quiet and noisy sets stopped the recogniser: one read sentence in quiet and with noise, another only with noise. None of the 260 English ones did.

| What was tried | Result |
|---|---|
| The same recording again, with the recogniser freshly started | Hung every time, seven hangs in all. So it depends on the recording and not on long use |
| Waiting | Still hung after ten hours |
| A new recogniser in the same app, at once and after 5 and 30 s, in both languages | No answer, in any of the six hangs where it was tried |
| Without Android's formatting of the text, once | Hung as well |
| Ending the process of Android System Intelligence from a computer | The recogniser worked again at once, every time, and the languages stayed installed |

There is no error and no end, only silence. **An app cannot bring the recogniser back**: since Android 14 it can end only its own processes [S6], so the person would have to find that system app in the settings or start the phone again. What an app can do is notice: the last words are normally there after 0.15 s, so 2 s without an end is a hang. It can then send the recording to the server, if the server hears, or say that this phone cannot listen now. Where this recognizer is the fallback, Caboose instead bounds the turn by the recording plus 10 s, cancels and destroys the recognizer, says that it did not hear and to try again, and stays ready for the next turn.

### Guessed [I]

- Other apps that use the same recogniser, such as Live Caption, hang with it. Nobody looked.
- A person would meet the hang less often than one in a hundred sentences. The recordings that did it are long read sentences, and no everyday request did.
- Starting the phone again cures it too.

### Open [T]

- What in those recordings causes it, and whether other phones and versions have it.
- Real voices through the microphone. The everyday requests are synthetic, from the maker of the recogniser, so their good numbers prove little.
- The screen off, heat and battery. Not run, since a good result would not change the decision.
- The iPhone: nothing of its recogniser was measured.

## Speaking, compared

Nothing here is built. The phone's own voice speaks when no server does, and it sounds less natural than a server's. Compared: what the phone offers beside it, and voices that run on the sherpa-onnx 2.0.4 that is in both apps already. Both packages hold the code for speaking, so a model adds its download and nothing to the app.

**Without a download**

| What is left out today | What it could bring | Privacy |
|---|---|---|
| **Built since:** `Voice.getQuality` on Android and `quality` on iOS, for the usual voice | The best voice there is as the usual one, above all on an iPhone with an enhanced or premium voice. Google's engine on Android gave all nine English voices of an emulator the same value, so nothing changes there | The same |
| Voices that are offered but not installed | A way to the phone's own page for them | The same |
| Other speech engines, `TextToSpeech.getEngines` | Whatever the person has installed | The text goes to that app, which may send it on |
| Voices where `isNetworkConnectionRequired` is true | Perhaps better sound [T] | The text of every answer goes to the maker of the engine, so only after asking |

**Models**

| | Supertonic 3 int8 [S9] | Pocket TTS int8 [S10] | Kokoro 1.0 int8 [S11] | Piper [S12] |
|---|---|---|---|---|
| Languages | 31 with German: all that Parakeet hears but Maltese | English in the release. German, French, Italian, Portuguese and Spanish need a file changed by hand | English and Chinese without espeak-ng | About 35, one file for each voice |
| Download | 129 MB for all languages, 145 MB unpacked | 98 MB for each language | 132 MB | 13 to 131 MB for each voice |
| Licence of the weights | OpenRAIL-M, with limits on use. The MIT text beside the int8 files is for the code only | CC BY 4.0, voices apart: some are not for commercial use | Apache 2.0 | MIT for the collection, each voice by its own card |
| Turns text into sounds with | Itself | Itself | A word list, Apache 2.0 | espeak-ng, GPL 3.0 |
| Sound before a sentence is done | No | Yes | No | No |
| Sample rate | 44.1 kHz | 24 kHz | 24 kHz | 22.05 kHz for the good ones |
| Memory of the process [M] | 350 MB | 610 MB, German 1,070 MB | 560 MB | Not run |
| Time for 1 s of speech [M] | 0.25 to 0.32 s, for 1.5 s of speech 0.45 s | 0.6 to 0.7 s, German 0.6 to 1.1 s | 1.6 to 1.9 s | Not run |
| First sound of "Yes, that works." [M] | 0.7 s | 0.5 s, German 1.1 s | Not run | Not run |
| Words, heard back by Parakeet [M] | All right in both languages when numbers are words. Digits go wrong: 2027 was heard as 2020 | English right, but the phone number was unclear. German lost the start of short sentences | **Leaves out every word it does not know**, without an error: names, "Grafana", all digits | Not run |

Measured on 2026-12-15 on two threads of a server processor from 2019 that had other work, with sherpa-onnx 2.0.4 for Python. That is no phone: the speed on a phone is open [T]. Others report 2.1 s for one Finnish sentence and 0.7 s for a single word on an Android 15 phone they do not name, with four threads and half the steps used here [S13]. Parakeet shows whether the words are there, not whether a voice sounds natural. It heard foreign names wrong from all of them. `SpokenNumbers` already writes numbers as words, which Supertonic needs.

| Ruled out | Why |
|---|---|
| Piper, and everything else that needs espeak-ng | sherpa-onnx left espeak-ng out in 2.0.0 because of its licence [S14], and has word lists for English, Chinese and Vietnamese only. With espeak-ng inside, the app as a whole would have to be given out under GPL 3.0. Our Apache 2.0 code allows that and the Play Store can carry it, but the terms of the App Store conflict with the GPL [S15] |
| Kokoro, and Kitten 0.8 in English | A voice that skips names is worse than a plain one. Kokoro is also the slowest, and neither speaks German |
| Kitten 2 | Apache 2.0 with German, but espeak-ng for all but English and Japanese, and not in sherpa-onnx 2.0.4 |
| MMS | CC BY-NC 4.0 |

**Decided on 15 December 2026: none of them.** The owner heard samples and found Supertonic 3 good enough but still like a machine, and its licence would bind everybody who uses Caboose to its limits. A server's voice comes first, and without one the best voice that is installed on the phone reads. Asked again when a natural voice with a free licence speaks German.

What spoke for Supertonic 3: it is the only one whose German came back whole, and one file has all languages. Pocket TTS in English is second.

| The licence of Supertonic 3 asks | What that means |
|---|---|
| Users are bound to its limits on use, and get its text | Shown before the download, and in About |
| No medical advice, and no text passed on without saying that a machine made it | An assistant reads out whatever was asked, so the first limit is hard to promise. **To be cleared before it is shipped** |
| Reasonable efforts to use the newest version | Against a pinned file only if a new one is never taken over |

| In the app | |
|---|---|
| Choice | One entry in the list of voices, next to those of the phone: `Natural voice`, `129 MB, stays on this phone`. It has ten voices |
| Download | As for hearing: a pinned version and SHA-256, Wi-Fi or a question, Delete |
| A language it does not have, or the model fails | The phone's voice reads, as today |
| Where it runs | The process that hears. With Parakeet's 1.3 GB beside it, whether both fit in 6 GB is open [T] |
| Sound | One sentence at a time. About 0.5 s of silence on both ends of each has to be cut |

## 1. Who hears, who speaks

Each job goes down its own list and stops at the first that works.

| Order | Hears | Speaks | Asked? |
|---|---|---|---|
| 1 | What the person chose in Settings | The same | No |
| 2 | The server | The server | No, connecting was consent |
| 3 | Android: [a model of our own](#hearing-as-built). Not `createOnDeviceSpeechRecognizer`, see [the hang](#hearing-measured). iPhone: the same model | `TextToSpeech` with a voice where `isNetworkConnectionRequired` is false. iPhone: `AVSpeechSynthesizer` | No. A download on mobile data is asked |
| 4 | Where `EarFit` fails: the phone's own speech recognizer, `Your phone's speech recognition (Google)` or `(Apple)`. Android uses `createOnDeviceSpeechRecognizer` when available, else the default; iPhone uses SpeechAnalyzer/SpeechTranscriber where available, else SFSpeechRecognizer | Same as row 3 | No. Android needs no extra permission; iPhone asks speech recognition the first time it is needed |
| 5 | Another recogniser app, named | None | **Yes, once.** [For the owner](#for-the-owner) |
| 6 | Nobody: the button is hidden | Nobody: the same | |

| Question | Answer | Reason |
|---|---|---|
| Is the phone preferred when the server hears too? | No | The app cannot know which is better: without the true words there is nothing to compare. It can only measure the wait, and quick is not right. **Voice** in Settings has the choice when both can do it |
| When the server's hearing fails? | The phone hears the same recording, at four times the speed of speech. Said once | Nobody has to repeat a sentence. The next turn asks the server again |
| When the server's voice fails? | The phone's voice reads the rest of that answer | Silence is worse than another voice |
| Why not the default recogniser held offline? | "Depending on the implementation" the wish "may have no effect" [S1] | 0 bytes on one phone is no promise for others |
| Why not the on-device recogniser with a time limit, and the server behind it? | It would be a help only where the server does not hear, and there nothing is behind it | After one hang the phone is deaf until somebody ends the process |
| Could Caboose use Hex? | Not in this way | Hex offers itself as a recogniser, off by default in its Labs. It opens the microphone itself and gives one result at the end [S2]. It would need step 4 and a second way to listen |

The reference also marks Android's on-device calls as deprecated in a version without a number yet [S1].

**A recogniser counts as working only after a check.** The phone's voice says one sentence into a file, and the recogniser must return most of its words. That takes about a second, needs no person and proves that it reads the sound we give it. It runs once for each language and system version. With no voice in that language the first real sentence is the check.

## 2. A model of our own

What was known when the choice was open. [Hearing, as built](#hearing-as-built) has the outcome.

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
| ML Kit speech recognition, beta | Its basic mode is like Android's on-device recogniser and its advanced mode is for listed phones [S4]. Adds a Google library and no reach |

Canary and Parakeet 0.6B v3 are the two to measure. They state German and have a ready-made runtime and a licence, which for the int8 files of Canary has to be cleared. Neither is presumed better. With the limits in the [plan](#measuring-plan), 250 MB to load and 600 MB of memory, only Canary can pass: Parakeet is larger in both [S2] [S3], so the owner would have to raise them first.

## 3. How it fits

| Place | Today | With the phone |
|---|---|---|
| Live, hearing | Record, find the pause, send the file | The same recorder and the same pause rule. The model takes whole recordings, so the words are there after the pause |
| Live, speaking | One sentence, one request, PCM | The phone's voice makes PCM too (`synthesizeToFile`). Player, speed, captions and Stop are unchanged |
| Interruption and echo | The microphone is shut while the voice speaks | The same, so the voice never hears itself. Talking over it is a subject of its own |
| Dictation | Words come after Stop | The same |
| Read aloud | Parts from the server | Parts from the phone. Numbers are left to its voice [T] |
| Clips | Server | Server only. The rights to share a file with a system voice were not checked |

Only the sound and the words stay on the phone. The words then go to the server as a message, like typed ones.

## 4. Download, memory, battery

| Item | With the recogniser of the system |
|---|---|
| Who loads | Android or iOS, into its own store. Caboose holds no file, so there is no checksum, licence text or Delete of ours |
| Size | Android says it in a window of its own: 58 MB for German and 62 MB for English [M]. The app is not told |
| Memory | Another process, 226 to 305 MB in use [M] |

| Item | Rule for both |
|---|---|
| When | At the first Live or dictation in a language. On Wi-Fi at once, on mobile data after a question |
| Memory | Released when Live ends, after dictation and when memory is short |
| Heat and battery | [T]. When the phone reports severe heat, Live says so and ends |
| Backup | The choice of who listens and the language. Never a voice of the phone or the result of a check, since another phone has others |

A model of our own follows the rules in [on-device models](on-device-models.md#download): a pinned file, SHA-256, Wi-Fi, no-backup folder, Delete, and its licence in About.

## 5. Language

A recogniser listens for one language, and the wrong one gives nonsense. So the language is always on the screen and one tap changes it.

1. The language picked last in this chat.
2. The language of what the person wrote in this chat, told by the text classifier that read aloud uses.
3. The language picked last anywhere, then the first language of the phone.

The button lists the phone's languages, then those the person has written in, then the rest. The second group matters: the test phone lists only English, with one region set to Germany.

| Case | What happens |
|---|---|
| German with English words | Listen in German. Android's recogniser had 32 of 33 English words right [M] |
| A change of language between turns | The button. Android's recogniser found the language itself in 39 of 40 turns [M]. A model of our own has to show it too |
| Names | Left out. Android takes words to expect, but they changed nothing in 30 sentences [M] |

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
| Recogniser busy, gone, or silent 2 s after the sound ended | Parakeet: the server hears the same recording, if it can. Else one quiet new start, then "This phone cannot listen now. You can type." |
| The phone's own recognizer does not answer within the recording plus 10 s | It is cancelled and destroyed, and one line says "Your phone's speech recognition did not hear that. Try again." Live stays open for the next turn |

## Screens and words

| Where | Words |
|---|---|
| Live, below the language button, first time | `This phone listens and speaks. Your server answers.` |
| When only one job is the phone's | `This phone listens. Your server answers and speaks.` or `Your server listens and answers. This phone speaks.` |
| First use | `Android loads it once. After that this phone writes down what you say, and your voice stays here.` |
| Server failed | `Your server did not hear this. This phone listens for now.` |
| Settings, Voice, both can | `Who listens`: `Your server`, `Your voice goes to Workshop` or `This phone`, `Your voice stays here. German, English` |
| Settings, only one can | `This phone` and `Reads your answers aloud. Workshop has no voice for that.`, with several servers `None of your servers has a voice for that.` |
| Voices of the phone | `German 1`, `German 2`, with `On this phone`. The engine gives codes and no names |
| What works now, after setup | `Speaking and listening`: `This phone does it. Your server has no model for it.` |

The words about loading are for a recogniser of the system. For a model of our own, Caboose loads it and not Android.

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
| `speech/PhoneEar.kt`, `EarFiles.kt`, `EarService.kt`, built | Download, check, and the words of a recording |
| `speech/PhoneVoice.kt`, new | Voices without network, and `speech(text, voice)` as PCM and rate |
| `speech/WhoSpeaks.kt`, `speech/WhoHears.kt`, built | The table in section 1 as pure functions with tests |
| `speech/SystemEar.kt`, built | The phone's own recognizer where `EarFit` fails: Android 13+ `EXTRA_AUDIO_SOURCE`, older versions live for the turn, bounded timeout and cancel/destroy |
| `agent/Caps.kt` | `of` also takes the facts of the phone. `stt` and `tts` are true when either can. Clips ask for the server's voice |
| `agent/Catalog.kt` | `Jobs.use` stays as it is. Null is what lets the phone step in |
| `data/ModelServers.kt`, `data/Backup.kt` | "This phone" as a choice for the two jobs |
| `audio/Audio.kt`, `audio/Capture.kt` | The recorder hands on each 50 ms piece as well |
| `net/Voices.kt` | `speech` asks `WhoSpeaks` first. Read aloud and Live go through it |
| `ui/Vms.kt` | `startDictation` and `LiveVm.runLoop` take words as they come |
| `ui/Live.kt`, `ui/Chat.kt`, `ui/VoiceUi.kt`, `ui/ServerLogic.kt`, `ui/CapsReport.kt`, `ui/Setup.kt` | The words above. `liveNeeds` asks only for servers that have a part in it |

| iPhone | Change |
|---|---|
| `Voice/PhoneEar.swift`, `EarFiles.swift`, `WhoHears.swift`, built | The model of Android, its download and who listens. Not `SpeechAnalyzer` where Parakeet fits |
| `Voice/SystemEar.swift`, built | The phone's own recognizer where `EarFit` fails: SpeechAnalyzer/SpeechTranscriber else SFSpeechRecognizer, buffers, permission on first need, bounded timeout |
| `Voice/PhoneVoice.swift`, built | `AVSpeechSynthesizer.write` into PCM |
| `Net/Models.swift`, `App/AppModel.swift` | `Caps.hear` and `Caps.speak` with the facts of the phone |
| `UI/LiveView.swift`, `UI/SettingsView.swift`, `UI/PowerView.swift`, `project.yml` | The words above and the microphone text |

The iPhone has no dictation button. The keyboard has one.

## Measuring plan

Run with Android's recogniser, apart from the screen off, heat and battery and the voice, see [Hearing, measured](#hearing-measured). The numbers were fixed before. A word is wrong when it is changed, missing or added, without regard to capitals, marks or 15 for fifteen.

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

The same on an iPhone, apart from the first two rows. Between pass and fail the owner decides. Android's recogniser is there in quiet and in noise, and the hang, which the table did not foresee, is the reason to open section 2. A model of our own was to pass the same table with at most 250 MB to load and 600 MB of memory. The owner set that aside, see [Hearing, as built](#hearing-as-built).

## Build order

Each slice is useful alone.

| Slice | What | After it |
|---|---|---|
| 1, built | The phone's voice, Android | Read aloud on every server, and Live where the server only hears |
| 2, done | Measuring plan with Android's recogniser | It is not good enough to build on |
| 3, built | The phone hears with a model of our own, in dictation and Live, and steps in when the server fails | Live on a server that only chats |
| 4, built | Both on the iPhone | The same there, without dictation |
| 5, built | The phone steps in when the server fails, and the choice in Settings | No sentence is lost |
| 6 | The change of language without the button, if it passed | One tap less |

## For the owner

| | Question | Recommendation |
|---|---|---|
| 1 | Android's recogniser is between pass and fail in both languages, and it can hang until its process is ended. Use it, or a model of our own? | Decided: a model of our own, Parakeet, without measuring it first. On 19 December 2026 the owner added it as the fallback where `EarFit` fails, with a timeout |
| 2 | On a phone without its own recogniser, may Caboose offer another app, after asking, which may send the voice to its maker? | Not now. Build it when somebody has such a phone. Screen 8 of the mock shows how it would ask |
| 3 | A natural voice as a download, see [Speaking, compared](#speaking-compared)? | Decided on 15 December 2026: no, because of the licence. The best installed voice reads |

## Sources

Read on 2026-12-13, S6 to S8 on 2026-12-14, S9 to S15 on 2026-12-15.

| Mark | Source |
|---|---|
| S1 | Android reference: [SpeechRecognizer](https://developer.android.com/reference/android/speech/SpeechRecognizer), [RecognizerIntent](https://developer.android.com/reference/android/speech/RecognizerIntent), [TextToSpeech](https://developer.android.com/reference/android/speech/tts/TextToSpeech) |
| S2 | Hex for Android, MIT: [readme](https://github.com/anomalyco/hex/blob/dev/android/README.md), [measurements](https://github.com/anomalyco/hex/blob/dev/android/benchmark/README.md), [its recogniser service](https://github.com/anomalyco/hex/blob/dev/android/app/src/main/java/ly/anoma/hex/SpeechRecognizerService.kt) |
| S3 | File lists on Hugging Face: [Whisper](https://huggingface.co/ggerganov/whisper.cpp), [Parakeet 110M](https://huggingface.co/handy-computer/parakeet-tdt_ctc-110m-gguf), [Parakeet 0.6B v3](https://huggingface.co/handy-computer/parakeet-tdt-0.6b-v3-gguf), [Canary](https://huggingface.co/nvidia/canary-180m-flash) and its [int8 files](https://huggingface.co/csukuangfj/sherpa-onnx-nemo-canary-180m-flash-en-es-de-fr-int8), [Nemotron](https://huggingface.co/GoodnotesIT/nemotron-3.5-asr-streaming-multilingual-0.6b-litert-dynamic-int8), [Kroko](https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-de-kroko-2025-08-06). Runtime: [sherpa-onnx 2.0.4](https://github.com/k2-fsa/sherpa-onnx/releases/tag/v2.0.4) |
| S4 | [ML Kit speech recognition](https://developers.google.com/ml-kit/genai/speech-recognition/android) |
| S5 | Apple: [SpeechTranscriber](https://developer.apple.com/documentation/speech/speechtranscriber), [DictationTranscriber](https://developer.apple.com/documentation/speech/dictationtranscriber), [AssetInventory](https://developer.apple.com/documentation/speech/assetinventory) |
| S6 | [Android 14: apps can kill only their own background processes](https://developer.android.com/about/versions/14/behavior-changes-all) |
| S7 | [Parakeet TDT 0.6B v3](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3), NVIDIA, and its [int8 files](https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8) |
| S8 | Radford and others, [Robust Speech Recognition via Large-Scale Weak Supervision](https://arxiv.org/abs/2212.04356), the table for FLEURS |
| S9 | Supertonic 3: [card](https://huggingface.co/Supertone/supertonic-3), [licence](https://huggingface.co/Supertone/supertonic-3/blob/main/LICENSE), [int8 files](https://github.com/k2-fsa/sherpa-onnx/releases/tag/tts-models) |
| S10 | Pocket TTS: [card](https://huggingface.co/kyutai/pocket-tts-without-voice-cloning), [licences of the voices](https://huggingface.co/kyutai/tts-voices), [German files](https://huggingface.co/KevinAHM/pocket-tts-onnx), [the change they need](https://github.com/k2-fsa/sherpa-onnx/pull/4148) |
| S11 | Kokoro: [card](https://huggingface.co/hexgrad/Kokoro-82M), [its word list](https://github.com/hexgrad/misaki). Kitten: [0.8](https://huggingface.co/KittenML/kitten-tts-mini-0.8), [2](https://github.com/KittenML/KittenTTS/blob/main/docs/kitten-tts-2-tiny.md). [MMS](https://huggingface.co/facebook/mms-tts-deu) |
| S12 | Piper: [voices](https://huggingface.co/rhasspy/piper-voices), [espeak-ng](https://github.com/espeak-ng/espeak-ng) |
| S13 | [Supertonic 3 on Android, sherpa-onnx 3813](https://github.com/k2-fsa/sherpa-onnx/issues/3813) |
| S14 | [espeak-ng removed, sherpa-onnx 4055](https://github.com/k2-fsa/sherpa-onnx/pull/4055) |
| S15 | FSF, [the App Store and the GPL](https://www.fsf.org/blogs/licensing/more-about-the-app-store-gpl-enforcement). Apache, [GPL compatibility](https://www.apache.org/licenses/GPL-compatibility.html) |
