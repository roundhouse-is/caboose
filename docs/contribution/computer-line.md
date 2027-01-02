---
type: Guide
title: The line to a computer
description: What a build needs for the part in Rust, what is copied from the desktop project and how a new version of it is taken over.
status: stable
tags: [rust, tendril, desktop, build, contribution]
---

# The line to a computer

The line between a phone and [a computer](../design/your-computer.md) is written in Rust and is the same code in both apps. Release and debug builds on Android and iPhone both include it and its licence text (`line/LICENCES.txt`). Nothing starts the line until a person connects a computer: it asks for no permission, opens no port and calls nobody.

On Android, release builds include the four-ABI `lineRelease` libraries (`arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64` with 16 KB page alignment), the JNA runtime, and `line/LICENCES.txt` in assets. Debug builds compile only `arm64-v8a` and `x86_64` and add the debug door for pretend computers and `PlainLine`, which stay out of release builds. On the iPhone, both Debug and Release builds link `ComputerLine` and the matching Rust static library (`libComputerLineFFI-iphoneos.a` for device/release builds, `libComputerLineFFI-iphonesimulator.a` with `loopback` for simulator builds) and include `LICENCES.txt`; `RealLines`, `LineRules` and `LineLicences` ship in release builds as well as debug builds. Release workflows therefore include the Rust toolchain (pinned in `line/rust-toolchain.toml`) and, for Android, the NDK.

| Part | Where | Whose |
|---|---|---|
| [Tendril](https://github.com/agync/tendril), the encrypted link | Fetched from Git at the revision in `line/Cargo.toml` | Others, Apache 2.0 |
| The layer: several requests in one link, its limits, the three words | `line/layer` | The desktop project. Copied with checksums, never edited here |
| What the phones call: pairing, the line that is kept open, one request | `line/phone` | Ours |
| The calls for Kotlin and Swift | `android/app/src/main/java/app/caboose/computer/line`, `ios/ComputerLine` | Generated |
| The licences that the apps show | `line/LICENCES.txt` | Generated |

## What you need

- [rustup](https://rustup.rs). It fetches the version in `line/rust-toolchain.toml` and the targets by itself.
- For Android the NDK that `android/app/build.gradle.kts` names: `sdkmanager "ndk;28.2.13676358"`.
- For the iPhone app nothing more than [Xcode and XcodeGen](iphone-app.md#what-you-need).

Every Android or iPhone build that makes an app (debug or release) compiles the Rust part. Unit tests and lint of the Android app do not need it.

| Command | What it does |
|---|---|
| `make line/check` | Compares the copied files with their checksums, then lints and tests |
| `make line/android` | Builds the four ABIs of a release (`arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`), with pages of 16 KB. A debug build takes only `arm64-v8a` and `x86_64` |
| `make line/ios` | Builds for a real iPhone (used by release archives too) and for a simulator, where it also calls `127.0.0.1`. `make ios/generate` does it by itself |
| `make line/bindings` | Writes the calls for Kotlin and Swift anew, after a change in `line/phone/src` |
| `make line/licences` | Writes the licences anew, after a change of `line/Cargo.lock`. Needs `cargo install --locked cargo-about@0.8.4` |

## Talk to a computer

Release builds use the real line with no launch flag. A debug build also has the door (`computer_door` / `CABOOSE_COMPUTER_DOOR`), a testing convenience for pretend computers, a local `PlainLine` test computer, or `line` (real computers with optional `computer_code` / `CABOOSE_COMPUTER_CODE`), see [Debug flags](../reference/debug-flags.md#computer). The pretend program of the desktop project plays such a computer:

```sh
caboose-pretend --port 0 --line 0 --say 10.0.2.2
```

`--say` is the address of this computer as the phone sees it: `10.0.2.2` from an emulator, `127.0.0.1` from a simulator. The program prints the address of its window and the port of its line. Both apps have a talk that goes through pairing, folders, files, pauses, lost lines and removal with two such computers. CI has none, so the talks are skipped there.

| Phone | Test | What it needs |
|---|---|---|
| Android | `RealLineTalkTest` | `-e pretend_lines <window>,<window>` and `adb reverse` for both windows |
| iPhone | `RealLineTalkTests` | `.scratch/pretend-computer.json` with `line` and `line2`, each with `window` and `door` |

`theNewFilesOfAJob` goes through the tools of a chat, so the app itself has to look for real computers. The Android test sets that. The simulator needs it before the start: `xcrun simctl spawn <id> launchctl setenv CABOOSE_COMPUTER_DOOR line`, and `unsetenv` afterwards.

A release takes out what nothing calls. To see that the line survives that, build a debug build the same way:

```sh
cd android && ./gradlew :app:assembleFullDebug -Pshrunk
```

## Take over a new version of the layer

```sh
make line/take DESKTOP=../caboose-desktop AT=<commit>
make line/check
```

The first command copies the files that `line/layer/SHA256SUMS` lists out of that commit and writes their new checksums. The second checks and tests them. Then look at the difference and commit it. The calls for Kotlin and Swift stay as they are, unless `line/phone` has to follow. When the desktop project moved to another revision of Tendril, change `rev` in `line/Cargo.toml` too, then run `make line/licences`.

### Upgrading to Tendril 0.11.0

This build pins Tendril `0.11.0` (`5c80fe7f8143e8e0a5394a23545feb2653353c33`), a maintenance upgrade from `0.8.0`. Releases `0.9.0`, `0.10.0` and `0.11.0` have no breaking changes.

- Both ends stay wire-compatible with `0.8.0` peers while `include_exp` stays off.
- The upgrade brings the Wire v2 `msg3` pairing lock fix, the CRL check on explicit relay drop, and the runtime close, `p2p` and relay drain fixes.
- No new relay, `p2p` option or Tendril feature is enabled on the phones.
- Both phones and the desktop pin move together.
- `line/layer`, `line/phone/src` and the Kotlin and Swift binding signatures are unchanged.

### Upgrading to Tendril 0.8.0

Previously, the build pinned Tendril `0.8.0` (`1f5d20fb76e55b71a5fe2ecc66cc2d1a0d270262`), up from `0.7.1`. Both ends must upgrade together: version `0.8.0` requires `HostHello.key_proof` and `RotationRecord.new_sig`, and raises the minimum Wire v2 `msg2` envelope from 4096 to 8192 bytes (buckets `[4096, 8192, 16384, 32768, 63488]`). A `0.8.0` phone rejects a `0.7.x` computer, and a `0.7.x` phone rejects a `0.8.0` computer.

- Existing unrotated pairings keep working after both sides upgrade.
- A persisted identity with pre-`0.8.0` entries in `rotation_chain` lacks `new_sig`, fails to load (`Known::read` returns `None`, so `PhoneLine::new` returns `PairingFault::Failed`), and needs a fresh pairing.
- Single-frame `HostHello.rotation` chains cap at 3 rotations on both Wire v1 and Wire v2.
- Version `0.8.0` adds a `dns_fallback` switch for `iroh` public DNS fallback. The phones do not enable `p2p-iroh` or relays, so that switch does not apply here.
- Kotlin and Swift binding signatures were unchanged.

## Rules

- A key never goes into a log, an error or a text that an object prints of itself. That is why what a pairing gives is an object and not a record: Kotlin prints every field of a record.
- The phone calls only addresses of private networks, and those from `100.64.0.0/10` only while the app says that a tunnel is on (`hasTunnel`, asked before each try), because mobile providers give out the same. It never calls itself: at `127.0.0.1` any app of the phone may listen. The tests and the simulator need that address, so they are built with the feature `loopback`. The desktop project has a way over a relay outside, and the phones do not use it, because nobody has decided who runs it.
- The app pairs, asks and keeps lines in one file on each phone, `RealLines`. What it decides without a line stands in `LineRules`, and both phones test it with the cases in `android/app/src/test/resources/computer/line.json`.
- A phone says which model it is with the first question of each line, and not again: it cannot change while the app runs.
- A key of the line goes only into the line. `PlainLine`, which has no lock, takes the keys of the pretend program and no other.
- A computer that has not caught up says `tooMany` with one or two seconds. `RealLines` waits and sends the same call with the same id again, five times at most. Everything else is said to the person.
- Each question has its own limit for the answer: a greeting and a call that names one thing 64 KB, the state 4 MB, a list 8 MB. A file ends at the first byte beyond the size that the computer named.
- A fault in the library ends one try or one open line. The line then waits and tries again.
- The phone listens on no port. A request goes straight into the line.
- Whoever cancels in the app calls `stop()` on the `Stop` that the call was given. Swift does not tell Rust that a task was cancelled, so a chat that was stopped would go on at the computer.
