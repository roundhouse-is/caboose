---
type: Architecture
title: Speech
description: "How speech becomes words and an answer becomes sound: who listens, the model on the phone or the phone's own recognizer where it cannot fit, who speaks, the words a voice says, parts a speech model can take, and what happens when it refuses one."
status: stable
tags: [architecture, voice]
---

# Speech

Read aloud, clips and Live send their text through the same code in `audio/`, to `/v1/audio/speech` or to the speech engine of the phone.

## Who speaks

`WhoSpeaks` gives the order, and `WhoSpeaks.maker` builds the `SpeechMaker` of one answer from it.

| Case | First | Then |
|---|---|---|
| The server has a voice | Server | Phone |
| **This phone** is chosen, or the server of that job is known to be down | Phone | Server |
| Only one can | That one | Nobody |

The second one steps in at the first failure of any kind: no connection, an error, a voice that is missing or a text that stays refused. It reads that text and all that follow in the answer, because one change of voice is easier to hear than several. When both fail, the first fault is told.

`PhoneVoice` is the engine behind Android's `TextToSpeech`:

| Part | What it does |
|---|---|
| Voices | Only those where `isNetworkConnectionRequired` is false and that are installed. The list is saved, so Live opens from a shortcut before the engine has started. It is read again when the app starts and when the Voice settings open. |
| Choice | The chosen voice of the language, else the one the engine takes for it, or one of the same region that the engine calls better (`Voice.getQuality`), else the first. A text in a language without a voice is not read in another one |
| Language | Told by the text classifier: from the whole answer for Read aloud, and in Live from the answer so far. When that is too short to tell, the question is added |
| Sound | `synthesizeToFile` into the cache folder. The file is deleted once it is read, and the player gets the same PCM and rate as from a server, so speed, captions and Stop are one code |
| Engine | Started for the first text and let go after a minute without one. When the system ended it meanwhile, it is started once more. Its speed is set to normal, because the player has the speed |

On the test phone a sentence took 0.15 to 0.3 seconds to make, and the engine 0.25 seconds to start. `PhoneVoiceTest` runs on a device.

### Voice in Settings

`Caps.voicePage` shows **Voice** on both phones when the server or the phone itself can speak or listen, and always while the lists of the servers for the two jobs have not loaded. The shared cases are in `voice-page.json`.

| Part | Shown |
|---|---|
| Live | What it talks with: the model of Talk anytime and its server. The row opens the choice of **Live voice** in Models, which is the one place that keeps it. Where there is no such model, or **One at a time** was chosen, it says that Live uses the chat model and what is chosen below, or, while nobody listens, that Live cannot hear yet |
| Speed, who speaks, the voice | When somebody can speak. A server without a voice is not asked for the name of one. Where the server of that job has none and another one has, that one is offered beside the phone. A [model that talks in Live](#a-model-that-talks-and-reads-aloud) is offered on the server of the job too. That no server has a voice is said only when none that is set up has one, and it is about reading aloud |
| Who listens | Always. That no server writes down speech is said under the same rule. Where nobody can, it says why and what helps, and offers nothing |
| Delete of the download | Whenever the download works, whatever the server can do |

### A model that talks and reads aloud

llama.cpp serves `/v1/audio/speech` with a model whose row in the list says only that it chats, and its `GET /props?model=` names the `voices`. For rows with `owned_by == "llamacpp"`, Caboose asks `/props?model=` in the background whether or not the model opens a realtime session (bounded to 6 candidates, independent of `/v1/realtime`, see [Realtime voice](realtime-voice.md)). A model found with voices (realtime-probed or TTS-only such as Kokoro) stays a chat row and is offered for **Text to speech** and under **Who speaks**, also on the server that has that job already. It reads aloud only when the person picked it: finding one never takes over from the voice of the phone, or from a speech model that the server has (`SavedList.offered`, `ModelList.offered`). Its listed voices are used instead of `/v1/audio/voices`, and the speech request sends `stream` and `stream_format: audio`: without them the server makes the whole sound first (1.7 seconds for 9 seconds of speech), with them the first bytes come after 0.05 seconds. For a `llamacpp` model with no listed voices, the `voice` field is omitted so the server speaks with its default instead of rejecting `alloy`.

Measured with LFM3-Audio 2B in Q4_K_M in December 2026: of 16 sentences in English and German, a speech recognition model wrote 11 down right. Four of the 5 others had digits in them, which `SpokenNumbers` writes as words first; with words, 7 of 8 were right.

## Who listens

`WhoHears` gives the order, and `WhoHears.hear` the words of one recording. A recording is sound of 16 kHz that ends with a pause in Live or with a tap in dictation.

| Case | First | Then |
|---|---|---|
| The server has a model for it | Server | Phone, with the same recording |
| **This phone** is chosen, or the server of that job is known to be down | Phone | Nobody. Whoever chose the phone did it for a voice that stays there |
| Only one can | That one | Nobody |

`WhoHears.now` walks the same list at each turn: the server model first when there is one; else Parakeet when `EarFit` passes, as above; else the phone's own speech recognizer when the phone has one. Where Parakeet fits, nothing changes and the system recognizer is never added. Where `EarFit` fails, below about 6 GB of memory or without a 64-bit ARM chip, the system recognizer steps in and `Caps.stt` is true, so dictation and Live show without a download. The owner decided this on 19 December 2026: sound may go to Google or Apple, and the measured quality and hang of Android's recognizer are accepted on phones that cannot run Parakeet.

| Part | What it does |
|---|---|
| Android | `SpeechRecognizer.isRecognitionAvailable`, with `createOnDeviceSpeechRecognizer` where it is available and the default recognizer otherwise. Android 13 and later gets the same 16 kHz recording through `EXTRA_AUDIO_SOURCE`, fed at four times the speed of speech because a long recording at once can fail; before 13 the recognizer listens live for the turn. It is named `Your phone's speech recognition (Google)` |
| iPhone | `SpeechAnalyzer` with `SpeechTranscriber` where supported, else `SFSpeechRecognizer`, on-device not required. It takes the 16 kHz recording as buffers. `NSSpeechRecognitionUsageDescription` is asked the first time the recognizer is needed, not at launch. It is named `Your phone's speech recognition (Apple)` |
| Bound | Every recognition is bounded by the recording plus `EarLimits.hear` (10 s more) as a failure bound, not a wait. The limit starts before the recognizer is asked to start and the start call leaves from a queue of its own, so a `SFSpeechRecognizer` that hangs at its start is bounded and holds neither the main thread nor a Swift concurrency thread; `SpeechAnalyzer` runs in a task and can hold one. On timeout the recognizer is cancelled and destroyed, and the person sees one line that it did not hear and to try again. Live goes on to the next turn |
| No new setting | Where the phone's own recognizer hears, the hearing settings and Live's first line name it plainly. The choice between server and phone stays as before |

A phone that has not loaded the model yet counts for `Caps.stt` too, with `Caps.earToLoad`: the microphone and Live are there and offer the download.

```mermaid
flowchart LR
  R[Recorder] -->|WAV in memory| H[PhoneEar, in the app]
  H -->|shared memory| S[EarService, process :ear]
  S -->|parts of 30 s at most| M[sherpa-onnx with Parakeet]
  M -->|words| H
  W[EarWorker] -->|download, checked| F[(no-backup folder)]
  F --> S
```

| Part | What it does |
|---|---|
| `EarModel` | The four files of Parakeet TDT 0.6B v3 in int8: a fixed version on Hugging Face, sizes and SHA-256 |
| `EarFiles` | Loads them one after the other, goes on where it stopped, and gives a file its name only when the sum is right. A wrong one is deleted |
| `EarWorker` | Runs the download as background work, on Wi-Fi unless mobile data was allowed. It counts as loaded once the model has started on this phone |
| `EarService` | Holds the model in a process of its own, which the app can end in the middle of its work. `CabooseApp` starts nothing there |
| `PhoneEar` | Starts the process when recording begins, so that loading happens while one speaks. Ends it with Live, a minute after dictation and when memory is short |
| Limits | 60 s to start, and 10 s more than the recording lasts to hear it. After that the process is ended and the person is told. When Android ended the process, it is started once more |
| `EarCut` | Cuts a recording of more than 30 s in the quietest moment, because the memory grows with the length |
| `EarFit` | arm64 and 6 GB of memory, which phones report as about 5.5. Where it fails, `SystemEar` is used when the phone has a recognizer |

The runtime is in both flavors, for arm64 only and compressed. Its package comes from the release page of sherpa-onnx, and `android/gradle/verification-metadata.xml` holds its sum.

## From text to parts

| Step | Code | What it does |
|---|---|---|
| Words | `Speakable` | Uses the parser that draws the answer. A heading, list item, table row or line ends like a sentence. A link is read by its words and a bare address by its host. Code blocks and inline code are named once with "A code example is shown on the page." instead of being read symbol by symbol. Tables read as rows in words. Emoji, source numbers and the source list are left out. |
| Numbers | `SpokenNumbers`, `IcuNumbers` | Writes numbers as words in the language of the text. See below. |
| Parts | `ReadAloud.parts` | Cuts at a line, sentence, clause or word. The first part is short so that sound starts soon, and each next one is up to three times larger. |
| Places to breathe | `ReadAloud.breaths` | Puts a comma in a stretch that is too long, at a dash, bracket or word near its middle. It changes marks, never words. |
| Refusals | `SpeechMaker` | Asks again with more places to breathe, then in smaller pieces, at most eight refusals for a part. What worked is kept until the reading ends. A part that is still refused goes to the second voice, or is skipped when there is none. |

## Why a stretch has a limit

Some speech models split a text at punctuation and refuse it when one piece is too long. One engine was measured by looking for the longest text that it takes without a mark:

| Text | Longest that worked |
|---|---|
| English words | 215 characters |
| German words | 80 |
| Arabic words | 65 |
| Digits | 42 |
| Malayalam, Chinese, emoji | under 20 |

This fits a limit of about 50 tokens. Only `, . ; : ! ?` started a new piece. A line break, a dash, a bracket, the single character for three dots and Arabic or Chinese marks did not. So lengths are counted as a cost, where a digit or a letter of another script counts for more than an English letter. The start value suits English. Other languages meet at most a few quick refusals, once for each reading.

## Numbers

A model can also go wrong without an error. The engine measured above stopped at "1.6 million", read 1962 as 1990, left out the rest of the sentence after 7:40 and even after 42, while the same values in words were right. The app cannot see that, so `SpokenNumbers` writes numbers as words first. The chat and the Live caption keep them as they were written.

| Form | Read as |
|---|---|
| 1.6, 694,000, 12.5%, 42 km, $2.50 | The value, with the sign or unit as a word |
| 1962, 1980s, 21st | A year, a decade, an ordinal |
| 7:40, 2026-12-05 | The time and the date. In German the day has the ending that goes with the word before it: "am fünften Mai", "der fünfte Mai" |
| 3:58:07 | Hours, minutes and seconds |
| 1 km, $1.50 | The one stays a digit. "Eins Euro" is no German, and a voice reads "1 Euro" as it should |
| 12/05/2026 | Its numbers in their order, because the month may be the first or the second |
| 10-15 | Both numbers with "to" or "bis" between them. With a pause in other languages, and when the second is smaller, as in a score |
| 0042, phone numbers, 7 digits or more | Digit by digit |
| 1.2.3 | Each number, with the word for the point |
| A single digit, B12, 24/7, addresses, file names | Unchanged |

Read by the voice of the phone, 21 sentences in English and 22 in German with times, dates and prices were written down by a speech recogniser and compared. All values were right.

The words come from the phone's own language data through `android.icu.text.MessageFormat`. The language is told by the phone's text classifier from the whole answer, with the question when the answer is too short, or in Live from the question and all that was said so far. The phone's own languages count only when the classifier leans the same way. It also decides the marks: 1.600 is sixteen hundred in German. When the language is not known, or the phone has no words for it, only a run of four digits or more changes, to digits with a space between.

## What is not tried again

Only the answers 400, 413 and 422 can change with a shorter text. A wrong key, a voice the server does not have and a server that cannot be reached end the reading at once, or hand it to the second voice. When the first three parts are refused in every form, the reading stops. The message is always in the app's own words, never the engine's.

## iPhone

The iPhone app has the same rules and tests for cutting the text. `Speakable.swift` holds the words, `Speech.swift` the rest. Read aloud and Live use them, and it makes no clips.

Numbers follow the same rules, in `SpokenNumbers.swift`. Both apps run the cases of `spoken-numbers.json`. `NumberWords.swift` gets the words from `NumberFormatter`, `MeasurementFormatter` and the currency names of iOS. Their interface has no years, ordinals and percent sign, so those are built from its numbers for English and German. In other languages a year is said like any other number, and the voice reads the sign itself.

The speed is that of `AVAudioPlayer`, which keeps the pitch. A backup takes it along.

### The iPhone listens

`WhoHears.swift` has the order of [Who listens](#who-listens), including the phone's own recognizer where `EarFit` fails, and the rules for cutting, hesitations, time and memory, with the tests of Android. Only Live uses it, because the keyboard of iOS has the dictation key. Model, version, sizes and sums are those of `EarModel` on Android.

Where `EarFit` fails and the iPhone has a speech recognizer, `SystemEar.swift` listens instead: `SpeechAnalyzer` with `SpeechTranscriber` where supported, else `SFSpeechRecognizer`, on-device not required. It takes the 16 kHz recording as buffers, asks for speech recognition permission the first time it is needed, names itself `Your phone's speech recognition (Apple)`, and is bounded by the recording plus `EarLimits.hear`. The limit runs while the recognizer starts too, and the start call runs on a queue of its own. On timeout it cancels and destroys the recognition and says that it did not hear and to try again.

iOS gives an app no process of its own for the model, and it ends an app that takes too much. So this part is built another way:

| Part | What it does |
|---|---|
| `EarLine` | A background `URLSession`. Files come in parts of 8 MB with a task each, three at a time, so that Stop loses little. When Caboose is left it asks for all the rest, and iOS goes on by itself. Without leave for mobile data the tasks refuse it themselves |
| `EarFiles` | Puts the parts together, checks the sum and only then gives the file its name. The folder is left out of the iCloud backup |
| `EarRun` | One model on a queue of its own. When a limit is over, whoever waits is let go and told, and the next recording gets a new model. The one that hangs gives its memory back if it ever ends |
| `PhoneEar` | Starts the model when Live begins. Holds it until Live ends, also with the screen off. Without Live it goes when Caboose is left. When iOS says that memory is short it goes after the sentence that is being made out, and the next one starts it again |
| First start | Noted before and after. When iOS ended Caboose in between, the model is not started again without a tap |
| `EarFit` | 6 GB of memory, which iPhones report as a little less. iOS was [seen to end an app](https://developer.apple.com/forums/thread/688973) on an iPhone with 4 GB at 2.1 GB, and the model takes 1.3 |
| Before each start | iOS has to leave the app 1.6 GB more, see `os_proc_available_memory`. Else the person is told |

The runtime is the package `ios/Hearing`: the static XCFrameworks of sherpa-onnx 2.0.4 and ONNX Runtime 1.28.2 from the release pages of their makers, with the sums that the package of sherpa-onnx names.

### Live on iPhone

`LiveModel.swift` is the loop. iOS lets an app run with the screen off while it plays or records, which `audio` in `UIBackgroundModes` declares. This decides how the parts work:

| Part | What it does |
|---|---|
| `Microphone` | One `AVAudioEngine` from the start of Live to its end. Between two sentences there would be neither sound nor recording while the server thinks, and iOS could stop the app |
| `Gate` | Hands the sound to whoever listens. While nobody does, such as during an answer or a mute, it is dropped on the audio thread and kept nowhere |
| A headset comes or goes | The engine is opened again with the new form of the sound. Who listens goes on |
| A call | `interruptionNotification` closes the microphone, mutes and ends the voice of that answer. Its end is not promised by iOS, so a tap goes on |
| `Quiet` | Ends Live after five minutes without a word while Caboose is not on the screen. They count from the last word or from leaving, whichever was later. An answer on its way counts as words, a question that waits for an OK does not |
| `LiveSign`, `LiveActivity.swift` | The Live Activity, drawn by the target `Widgets`. It holds the start and whether Live is muted. It is told again each minute and says "Open Caboose" after three without news, so that it does not claim ON AIR when iOS has ended the app |
| `Stay` | Asks iOS for no time while Live is on. See [answers without a screen](background-answers.md#on-iphone) |

The simulator has no locked microphone, no calls and no camera. `LiveTests` covers the rules with a clock of its own. Half an hour with a locked iPhone, a call, a headset and the Lock Screen need a real one.

### The iPhone speaks

Who speaks follows the same table, in `WhoSpeaks.swift`. `PhoneVoice.swift` is the voice of the iPhone:

| Part | What it does |
|---|---|
| Voices | What `AVSpeechSynthesisVoice` lists. Those are on the iPhone, so nothing that is read leaves it. Novelty voices are left out. An enhanced or premium voice that the person has loaded reads in place of the plain one of its region. The list is read again each time the app opens. Until it was read, nothing is hidden |
| Language | Told by `NLLanguageRecognizer`, with the same limits and the same help from the question |
| Sound | `AVSpeechSynthesizer.write` gives pieces of PCM, which are joined and played like those of a server |
| Stalls | The engine can stall: on a busy GitHub Mac its list of voices took minutes. Its calls leave from a queue of their own. The list counts as not there after 20 s, and speech after a silence of 20 s or 0.05 s per character of the text, whichever is longer, counted from the last piece. Then the server's voice reads, or the fault is told. See `EnginePatience` |
| Sound | The audio session of iOS starts on a queue of its own, `AudioSession` in `Voice/Remote.swift`, and never on the main thread: on a busy iPhone it can take seconds. Read aloud, the microphone and Live wait 10 s, then "The sound of this iPhone did not start in time. Try again." A tap on a kept clip plays at once and waits for nothing |

## The three users

| User | Difference |
|---|---|
| Read aloud | Makes the next part while one plays, into a WAV that is not kept, and plays it through `Listen` like a reading, so it goes on in the background. Stop cancels both. |
| Clips | Joins all parts into one clip, and says so when a part is missing. |
| [Read this to me](../design/read-to-me.md) | Writes each part to one WAV file that grows, whose header is written again after each part, plays it as it grows through `Listen`, and turns it into AAC in an m4a at the end, in a `mediaPlayback` service with a media session. The next part is made while one is written. A part from the phone takes the rate of the first one. |
| Live | Speaks each sentence as it arrives. Words that turn out to be [thinking](context-engine.md#thinking-that-comes-as-text) end the speech, and the answer is spoken instead. A code block is named once at its first line of content and the rest is left out, and so is a card that the model wrote as text: the voice waits until an open object is whole. |

## Voice and speed

`Voices` holds the one voice of the server for all three. The server is asked which voices it has before it speaks the first time, so it never gets a name that is not there. Where it says which languages each speaks, words in another language than those of the chosen voice are read by the first voice that speaks theirs. It keeps a voice that the server lists, and reads the list once more when the server refuses the voice. Most servers have one list for all models. A [known service](service-sign-in.md) names the voices with each model, so a change of model can change the voice there. The speed is the player's: one server refused every `speed` but 1 with a 400, and `AudioTrack` can play faster without a higher pitch. See [Voice](../usage/voice.md).
