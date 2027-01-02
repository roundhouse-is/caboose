---
type: Guide
title: Build and run
description: Build the debug app, install it and connect it to a gateway.
status: stable
tags: [build, android]
---

# Build and run

| Need | Detail |
|---|---|
| JDK | 21 or newer (the unit tests run Android 36 under Robolectric, which needs 21) |
| Android SDK | platform 37.1 and build tools 36.0.0; set `sdk.dir` in `android/local.properties` |
| Rust, for app builds | [rustup](https://rustup.rs) and the Android NDK 28.2.13676358, see [The line to a computer](../contribution/computer-line.md) (unit tests and lint do not need them) |
| Device | Android 10 (API 29) or newer |

```sh
cd android
echo "sdk.dir=$ANDROID_HOME" > local.properties
./gradlew :app:assembleFullDebug
adb install -r app/build/outputs/apk/full/debug/app-full-debug.apk   # or: make android/install
```

There are two flavors, `play` and `full`; see [Build flavors](../architecture/build-flavors.md). `make android/install FLAVOR=play` installs the other one, which can also be opened as a file on the phone. Play Protect stops the `full` APK there unless its app scanning is off; see [Build flavors](../architecture/build-flavors.md#installing-on-a-phone).

First launch asks for a Roundhouse URL and key. Another OpenAI-compatible server works too, also without a key; see [model servers](model-servers.md). The key is sealed with the Android Keystore and is never written to a backup. The phone must be able to reach the gateway, for example over a VPN.

The app allows cleartext `http://` so a gateway on a private network works without a certificate. Over `http` the key travels unencrypted, so use it only on a network you trust, or put the gateway behind HTTPS.

## Address for reports

[Report a problem or a wish](report-a-problem.md) and Report this answer open a finished mail to the makers of Caboose, `hello@caboose.roundhouse.is`. An Android build of your own can name another address:

```sh
./gradlew :app:assemblePlayDebug -Pcaboose.reportTo=reports@example.org   # or CABOOSE_REPORT_TO in the environment
```

The page then names that address. Set it empty and the button is **Share**. A value that is not a mail address stops the build.

## Google Drive

A build has no backup to Google Drive until you give it an OAuth client, and then does not show it. Backups to a folder work without one. Make a client of type Android in a [Google Cloud project](../architecture/drive-backup.md#google-cloud-project), with the package `is.roundhouse.caboose` and the fingerprint of the key that signs your build:

```sh
./gradlew :app:assemblePlayDebug -Pcaboose.googleClient=<id>.apps.googleusercontent.com   # or CABOOSE_GOOGLE_CLIENT in the environment
```

A value that is not a Google client id stops the build.

## Known limits

- Backup writes to a folder chosen in the system picker, which can be a cloud drive folder. There is no cloud API sign-in.
- Timetable runs use WorkManager, so they can land minutes late.
- Live is a voice-activity loop (record, transcribe, chat, streamed speech), not the realtime WebSocket.
- Speech-to-text accepts WAV, MP3 and FLAC; Caboose records 16 kHz WAV.
