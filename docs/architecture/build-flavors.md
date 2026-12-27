---
type: Architecture
title: Build flavors
description: "The play and full flavors, what differs between them, where the screen lane lives, and how to check that play has no automation code."
status: draft
tags: [build, flavors, automation]
---

# Build flavors

| Flavor | Application id | Screen lane | Reply help | Missed calls | Meant for |
|---|---|---|---|---|---|
| `play` | `is.roundhouse.caboose` | None. No service, activity, string, settings row or automation code. | None. The notification listener is not declared and the Settings row is hidden. | None. No code, screen, receiver or row. | A download to the phone, or a store build |
| `full` | `is.roundhouse.caboose` | The [screen lane](screen-lane.md), off until the user switches its service on in Android | [Message replies](messages.md) for WhatsApp and SMS senders the user allows, off by default | [Follow-up](missed-calls.md), off by default | Installing from a computer with `adb` |

Both flavors share `src/main`, including the [browser lane](browser-lane.md). Flavor code sits in `src/play` and `src/full`, behind objects that each flavor defines. Tests for one flavor sit in `src/testPlay` and `src/testFull`.

| Object | `play` | `full` |
|---|---|---|
| `app.caboose.automation.ScreenLane` | Returns nothing | The [screen lane](screen-lane.md) |
| `app.caboose.messages.SmsApps` | An empty set | The SMS apps [message replies](messages.md) may read |
| `app.caboose.calls.CallLane` | Returns nothing | The notification hook and the Calls row |
| `app.caboose.net.ServicePages` | Key pages that sell nothing. Other places are said in words | Also the limit and credit pages of a [service](service-sign-in.md) |

## Installing on a phone

Play Protect stops an app that was downloaded to the phone (from a browser, a chat app or a file manager) and declares notification access, accessibility access or SMS permissions. Its dialog offers no way to go on. The `full` flavor declares the first two and was stopped this way on a real phone. It installs on the phone itself once **Scan apps with Play Protect** is off in the Play Store's Play Protect settings, or from a computer with `adb`. [Obtainium](https://obtainium.imranr.dev/) can follow the GitHub releases and install `Caboose-full.apk` with each new version. The `play` flavor declares none of them, and `PlainInstallTest` keeps it so. Both have the same id and signing key, so one can replace the other and the data stays.

## Where the line is

Shared code asks `ScreenLane` five things: the tool for a chat, its intent words, what **Do something on this phone** adds, how many rounds a turn may take, and what to draw in Settings and above the chat. `play` answers each with nothing. Everything else, including the words that bring the tool into a chat, is in `src/full`. The `full` manifest adds the service, its setup screen, the receiver behind the notification's Stop, and a query for apps with a launcher icon.

## Build and test

```sh
make build/play        # app-play-debug.apk
make build/full        # app-full-debug.apk
make test              # all unit tests for full, its own for play
make test EVERY=1      # all unit tests for both
make android/install FLAVOR=play
```

## Check that `play` has no automation code

This is a manual check, run on the built APK before a store build. It uses stock tools only.

```sh
cd android
./gradlew :app:assemblePlayDebug
# 1. The merged manifest names no accessibility service, screen-control activity or receiver. Expect 0.
grep -ci 'accessib\|ScreenService\|ScreenConsent\|ScreenStop' \
  app/build/intermediates/merged_manifests/playDebug/processPlayDebugManifest/AndroidManifest.xml
# 2. The dex has no class of the lane and does not extend AccessibilityService. Expect 0.
mkdir -p /tmp/dexcheck && unzip -q -o app/build/outputs/apk/play/debug/app-play-debug.apk 'classes*.dex' -d /tmp/dexcheck
cat /tmp/dexcheck/classes*.dex | strings | grep -c 'ScreenService\|ScreenConsentActivity\|ScreenEngine\|ScreenTool\|ScreenOverlay\|Landroid/accessibilityservice/AccessibilityService;'
# 3. The only class in the automation package is the empty object. Expect ScreenLane alone.
cat /tmp/dexcheck/classes*.dex | strings | grep -o 'Lapp/caboose/automation/[A-Za-z]*' | sort -u
```

The same two files show that `play` has no call code. Expect 0 for each.

```sh
grep -ci 'caboose.calls\|SEND_SMS\|CALL_LOG' \
  app/build/intermediates/merged_manifests/playDebug/processPlayDebugManifest/AndroidManifest.xml
cat /tmp/dexcheck/classes*.dex | strings | grep -c 'MissedCalls\|CallSheetActivity\|CallReceiver'
```

Repeat with `assembleFullDebug` and `full` paths to see the opposite result: the manifest names the service, and the dex holds `ScreenService`. The play dex still holds `ScreenLane` and `CallLane`, the empty objects that `play` defines, and library references to `AccessibilityServiceInfo` from AndroidX; neither is a service.
