---
type: Log Entry
title: "The phone's own recognizer where Parakeet cannot run"
description: "Where EarFit fails, Android and iPhone use their own speech recognition for Live and dictation, with a bounded timeout, plain naming, tests, screenshots and docs."
tags: [log, voice, speech, android, ios]
kind: Feature
status: stable
---

Added the phone's own speech recognizer as the hearing fallback where Parakeet cannot run, as decided by the owner on 19 December 2026.

- **Order and capabilities**: `WhoHears` now chooses the server model first, then Parakeet where `EarFit` passes, then the phone's own recognizer where `EarFit` fails and the phone has one. `Caps.stt` is true in that case, so Live and the microphone show without a download. Where Parakeet fits, nothing changes.
- **Recognizers**: Android uses `SpeechRecognizer.isRecognitionAvailable`, preferring `createOnDeviceSpeechRecognizer` where available and the default otherwise. Android 13 and later feeds the same 16 kHz recording through `EXTRA_AUDIO_SOURCE`, paced at four times speech; older versions let it listen live for the turn. iPhone uses `SpeechAnalyzer` with `SpeechTranscriber` where available, else `SFSpeechRecognizer`, with buffers. Permission `NSSpeechRecognitionUsageDescription` is asked the first time it is needed.
- **Timeout**: Every recognition is bounded by the recording plus 10 seconds. On timeout the recognizer is cancelled and destroyed, the person is told in one line that it did not hear and to try again, and Live continues.
- **Words**: Live and the hearing settings name the fallback plainly as `Your phone's speech recognition (Google)` or `(Apple)`. There is no new setting.
- **Tests and shots**: Unit tests on both phones cover the order, `Caps.stt`, the timeout path and the two names. Android has an emulator test on a chat-only fake server with `ear_unfit` and `system_ear_words`, and iPhone UI tests cover Live and the settings. Screenshots in light and dark, normal and largest text, are in `ear-fallback-shots`.
- **Docs**: Updated [Speech](../../architecture/speech.md), [Speech on the phone](../../design/speech-on-the-phone.md), [Voice](../../usage/voice.md) and [Debug launch flags](../../reference/debug-flags.md).
