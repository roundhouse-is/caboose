---
type: Decision
title: The iPhone app is native SwiftUI
description: The iPhone app is written in Swift and SwiftUI and shares contracts, test vectors and docs with the Android app, not code.
status: stable
tags: [adr, ios]
---

# The iPhone app is native SwiftUI

## Decision

The iPhone app lives in `ios/` and is written in Swift and SwiftUI without third-party packages, apart from the [runtime of the speech model](../architecture/speech.md#the-iphone-listens), which iOS does not have. It shares no code with the Android app. Both apps keep to the same contracts: the request bytes, the stream rules, the approval rules and the words on screen. The test vectors for them are files in this repository that the tests of both apps read.

## Options

| Option | For | Against |
|---|---|---|
| Native SwiftUI, shared contracts | Bars, sheets, Dynamic Type, VoiceOver and the back gesture come for free. App Intents, widgets, Live Activities and AlarmKit are Swift only. The Android app does not change | Rules are written twice and can drift |
| Kotlin Multiplatform for the turn loop, SwiftUI on top | One turn loop | The Android code uses OkHttp, Room, `Context` and preferences inside the loop, so it has to be taken apart first. A second toolchain for every iOS build |
| Compose Multiplatform for everything | One interface | Text, selection, accessibility and sheets are drawn, not native. The system surfaces still need Swift |

## Why

- The part that could be shared is small: sizes, replay, the tail and the stream parser are a few hundred lines. What makes up the app is the interface, storage and the phone, and those differ.
- Drift is caught by vectors instead of shared code. A request body written by the Android app has to come out of the Swift code byte for byte.
- The iPhone cannot do a good part of what the Android loop is built around, such as screen control, notifications and the browser lane.

## Consequences

- A change to a contract changes the vector, and both test suites have to pass.
- The fonts and the vectors are read from the Android tree, so there is one copy.
- The lowest system is iOS 26.1. It brings AlarmKit and one look for the bars, so there is no second code path for older ones.
- A feature may reach one app first. Each usage page says which app it describes when they differ.
