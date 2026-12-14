---
type: Guide
title: Build the iPhone app
description: What a Mac needs, the make targets, how to run the app on a simulator, and where things are in the code.
status: stable
tags: [contribution, ios, build]
---

# Build the iPhone app

The app is in `ios/`. [Caboose on iPhone](../design/iphone.md) says what it holds and why it looks as it does.

## What you need

- A Mac with Xcode 26.1 or newer and an iOS simulator runtime of 26.1 or newer. The app was built on iOS 27.2, and GitHub runs the tests on iOS 26.5.
- [XcodeGen](https://github.com/yonaskolb/XcodeGen). `ios/project.yml` is the project. `Caboose.xcodeproj` is made from it and is not in the repository.

There is one package with code of others, `ios/Hearing`, the speech runtime. Xcode loads its two files from GitHub at the first build, about 60 MB, and checks their sums. There is nothing to sign for a simulator. The fonts and the test vectors are read from `android/`, so the whole repository has to be there.

## Build and test

| Command | What it does |
|---|---|
| `make ios/generate` | Makes `ios/Caboose.xcodeproj`. Run it after adding a file |
| `make ios/build` | Builds the app for a simulator |
| `make ios/test` | Runs the unit tests and the interface tests |
| `make ios/install` | Installs the build on the booted simulator and starts it |
| `make ios/archive` | Builds the app for a real iPhone, see [TestFlight](testflight.md) |

`IOS_SIMULATOR` picks the simulator by name, `iPhone 17` when it is not set. When `xcode-select` points at the command line tools, put `DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer` in front.

The test against the real calendar runs only when the app may read it: `xcrun simctl privacy booted grant calendar is.roundhouse.caboose`.

When interface tests wait a minute at each step and log "App animations complete notification not received", something moved for longer than a minute. First look for something of ours that never rests, such as a lamp that blinks in a row nobody sees. A lamp may blink while the app really waits, such as behind a question of iOS, and the notice stays lost for the rest of the test even when the app is still. So run the tests with **Reduce Motion** on, which keeps the lamps still, and start the simulator again after the change:

```sh
xcrun simctl spawn booted defaults write com.apple.Accessibility ReduceMotionEnabled -bool true
```

`MCPTests.anAnswerInAStreamIsTakenWhileItIsStillOpen` failed once with "The server sent no reply." and passed in every run since, 60 of them in a row. The cause is not known. If it fails again, look for it and do not just run it again.

`make check` does not run these, because it has to pass on Linux. Run `make ios/test` when you change `ios/` or a file in `android/app/src/test/resources`.

A build without a signature has no Keychain. The make targets put `ios/Simulator.entitlements` into the program for this reason. Xcode does the same by itself when it signs a simulator build.

The app and its Share extension pass on what is shared through the App Group in `ios/Groups.entitlements`. A build for a real iPhone needs that group registered for both bundle ids, which Xcode does when it manages the signing. Without the group the share page says that it cannot take anything.

## Try it against a server

Debug builds take the address and the key from the launch environment and skip setup. See [debug launch flags](../reference/debug-flags.md).

On the iOS 27.2 simulator, alarms and timers always fail: the system refuses the permission without asking. Try them on a real iPhone. The same simulator takes a place alert and keeps it over a restart, but never has anybody arrive, also not on a simulated drive. Try the arrival on a real iPhone. The microphone of Live also needs one, or a recording through `CABOOSE_MIC_WAV`.

## Where things are

| Folder | Holds |
|---|---|
| `Core` | JSON with a fixed field order, which the prompt prefix depends on |
| `Net` | The server, the chat stream, the model list and what it makes possible, the MCP client and its sign-in |
| `Agent` | The prompt, the tools, approvals and the turn loop |
| `Data` | Chats and memory in SwiftData, keys and sign-ins in the Keychain |
| `Voice` | Microphone, speech detection, read aloud, Live, and [listening on the iPhone](../architecture/speech.md#the-iphone-listens) |
| `Timetable` | Scheduled runs: the rules, the notices and what iOS starts |
| `App` | What lives as long as the app or an open chat, and the actions for Siri and Shortcuts |
| `UI` | Theme, shared pieces and one file per screen |
| `Share` | The Share extension. It has only the theme and the inbox in common with the app, and no way to reach the server or the chats |
| `StandIn` | A small model server and an MCP server with a sign-in page. Both test targets start them on the loopback address |

## Rules that are easy to break

- Build every request from `JSON`, never from `JSONSerialization`. The second one does not keep the order of fields.
- SwiftUI calls colours, shapes and layouts from its render thread. Such a type is `nonisolated`, or the app crashes there.
- A tool is added at the end of `Tools.all`. The order is part of the prompt.
- `PromptTests` compares whole requests with the bytes the Android app sends. When a contract changes, change the vector and run the tests of both apps.
