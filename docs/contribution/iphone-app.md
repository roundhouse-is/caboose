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
- [rustup](https://rustup.rs), for [the line to a computer](computer-line.md). `make ios/generate`, `make ios/build/release` and `make ios/archive` need the built line libraries (`make line/ios`), which take some minutes the first time.

There is one package with code of others, `ios/Hearing`, the speech runtime. Xcode loads its two files from GitHub at the first build, about 60 MB, and checks their sums. There is nothing to sign for a simulator. The fonts and the test vectors are read from `android/`, so the whole repository has to be there.

## Build and test

| Command | What it does |
|---|---|
| `make ios/generate` | Makes `ios/Caboose.xcodeproj`. Run it after adding a file |
| `make ios/build` | Builds the app for a simulator |
| `make ios/build/tests` | Builds the app and its tests and runs nothing. `make ios/test IOS_BUILT=1` and `make ios/shots IOS_BUILT=1` then run on that build |
| `make ios/build/release` | Compiles the app as a release for a real iPhone, unsigned. The tests build Debug alone, so only this and `make ios/archive` find a release that needs something from inside `#if DEBUG` |
| `make ios/test` | Runs the unit tests and the interface tests of the `Caboose` test plan, without the screenshot classes. |
| `make ios/shots` | Runs the `*Shots*` classes of the `Shots` test plan; the pictures are attachments in `ios/build/Shots.xcresult`. `IOS_WORKERS=2` runs them on two clones of the simulator at once |
| `make ios/install` | Installs the build on the booted simulator and starts it |
| `make ios/archive` | Builds the app for a real iPhone, see [TestFlight](testflight.md) |

`IOS_SIMULATOR` picks the simulator by name, `iPhone 17` when it is not set. When `xcode-select` points at the command line tools, put `DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer` in front.

The tests against the real calendar and reminders run only when the app may read them: `xcrun simctl privacy booted grant calendar is.roundhouse.caboose`, and the same with `reminders`.

When interface tests wait a minute at each step and log "App animations complete notification not received", something moved for longer than a minute. First look for something of ours that never rests, such as a lamp that blinks in a row nobody sees. A lamp may blink while the app really waits, such as behind a question of iOS, and the notice stays lost for the rest of the test even when the app is still. So run the tests with **Reduce Motion** on, which keeps the lamps still, and start the simulator again after the change:

```sh
xcrun simctl spawn booted defaults write com.apple.Accessibility ReduceMotionEnabled -bool true
```

`MCPTests.anAnswerInAStreamIsTakenWhileItIsStillOpen` failed once with "The server sent no reply." and passed in every run since, 60 of them in a row. The cause is not known. If it fails again, look for it and do not just run it again.

`make check` does not run these, because it has to pass on Linux. Run the full `CabooseTests` target (`make ios/test`) on a Mac before landing a change to `ios/` or a file in `android/app/src/test/resources`; that covers `PhoneEngineTests` and the live WebKit suites (`WebKitPageTests`, `ApprovalWordsWebKitTests`, `BrowserWebKitTests`, `BrowserPrivateAndReadCardWebKitTests` and `BrowserTasksWebKitTests`) that GitHub skips on push.

Three tests of bills (`BillThreeTests`, `BillLeftTests`, `BillMonthsTests`) make thousands of rows, each of which costs much more in a debug build for the iPhone than on Android. Their ordinary run does a fixed spread of the rows, set by `every` in `bills-pairs.json`, while Android always does all of them. Run all rows with `TEST_RUNNER_CABOOSE_ALL_ROWS=1` in the environment of `xcodebuild test` after a change to `BillJoin`, `BillCases` or `FolderState`.

An iPhone gives the main thread 1 MB of stack, the simulator 8 MB. A page whose view is one long chain, such as one with forty sheets, can need more than 1 MB: it works in the simulator and ends the app of a person. So the debug build of the app for the simulator asks the linker for 1 MB (`-stack_size` in `ios/project.yml`), and a page that needs more ends the app in the interface tests too. The log then says that the app crashed, and the debugger shows `EXC_BAD_ACCESS` in thread 1 with a deep stack. Draw the parts of the page in `Rows`, or close the type of a view with `AnyView` where many modifiers follow each other, as `sheetUnderLock` does. The setting is for the simulator only, and it says nothing about work on other threads, which have 512 KB.

A build without a signature has no Keychain. The make targets put `ios/Simulator.entitlements` into the program for this reason. Xcode does the same by itself when it signs a simulator build.

The app and its Share extension pass on what is shared through the App Group in `ios/Groups.entitlements`. A build for a real iPhone needs that group registered for both bundle ids, which Xcode does when it manages the signing. Without the group the share page says that it cannot take anything.

## Try it against a server

Debug builds take the address and the key from the launch environment and skip setup. See [debug launch flags](../reference/debug-flags.md).

On the iOS 27.2 simulator, alarms and timers always fail: the system refuses the permission without asking. Try them on a real iPhone. The same simulator takes a place alert and keeps it over a restart, but never has anybody arrive, also not on a simulated drive. Try the arrival on a real iPhone. The microphone of Live also needs one, or a recording through `CABOOSE_MIC_WAV`. So do its camera, or a picture through `CABOOSE_CAMERA`, a locked screen and a call.

## Google Drive

Without a Google client id a build does not show Google Drive. Backups to a folder work without one.

```sh
make ios/build CABOOSE_GOOGLE_CLIENT=<id>.apps.googleusercontent.com   # or in the environment
```

The owner of the project makes the client once:

1. In the [Google Cloud project](../architecture/drive-backup.md#google-cloud-project) of the Android client, under Clients, create a client of the type iOS with the bundle id of `ios/project.yml`. [Team ID and App Store ID are optional](https://support.google.com/cloud/answer/15549257). Leave App Check off, because it needs Firebase in the app. There is no secret.
2. Check that the Drive API is on and that `drive.file` is under Data Access. Both are there for Android.
3. Do not change the name, the logo or the home page, so that the branding stays verified.
4. Put the client id into the repository variable `GOOGLE_CLIENT_ID_IOS`. The release gives it to the build. It is never in the sources.
5. Create the client shortly before the release. Google deletes one that was not used for six months.
6. Once, with one account on both kinds of phone: look whether the iPhone lists a backup from Android. [Google's page](https://developers.google.com/workspace/drive/api/guides/api-specific-auth) speaks of files of "an app" and does not say whether two clients of one project are one app. The app works either way, and the empty list says what to do.

To try Drive without Google, start a debug build with `CABOOSE_DRIVE`, see [debug launch flags](../reference/debug-flags.md#iphone).

The simulator starts nothing in the background. Before a release try on a real iPhone: the weekly backup while the phone is locked and charging, one to a folder of iCloud Drive, a large one by hand after leaving the app, and a restart of the phone before it is unlocked.

## Where things are

| Folder | Holds |
|---|---|
| `Core` | JSON with a fixed field order, which the prompt prefix depends on |
| `Net` | The server, the chat stream, the model list and what it makes possible, the MCP client and its sign-in |
| `Agent` | The prompt, the tools, approvals and the turn loop |
| `Data` | Chats and memory in SwiftData, keys and sign-ins in the Keychain |
| `Voice` | Microphone, speech detection, read aloud, Live, and [listening on the iPhone](../architecture/speech.md#the-iphone-listens) |
| `Timetable` | Scheduled runs: the rules, the notices and what iOS starts |
| `Backup`, `Drive` | The backup file, when one is made and where it goes, and Google Drive |
| `App` | What lives as long as the app or an open chat, and the actions for Siri and Shortcuts |
| `UI` | Theme, shared pieces and one file per screen |
| `Share` | The Share extension. It has only the theme and the inbox in common with the app, and no way to reach the server or the chats |
| `Widgets` | What iOS shows of Live on the Lock Screen, the widget and the buttons for Control Center. It has the theme, `App/LiveActivity.swift` and `App/Openers.swift` in common with the app. iOS runs their actions in the app, so it needs no App Group |
| `StandIn` | A small model server and an MCP server with a sign-in page. Both test targets start them on 127.0.0.1 |

## Rules that are easy to break

- Build every request from `JSON`, never from `JSONSerialization`. The second one does not keep the order of fields.
- SwiftUI calls colours, shapes and layouts from its render thread. Such a type is `nonisolated`, or the app crashes there.
- A tool is added at the end of `Tools.all`. The order is part of the prompt.
- `PromptTests` compares whole requests with the bytes the Android app sends. When a contract changes, change the vector and run the tests of both apps.
