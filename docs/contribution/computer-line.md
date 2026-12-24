---
type: Guide
title: The line to a computer
description: What a build needs for the part in Rust, what is copied from the desktop project and how a new version of it is taken over.
status: stable
tags: [rust, tendril, desktop, build, contribution]
---

# The line to a computer

The line between a phone and [a computer](../design/your-computer.md) is written in Rust and is the same code in both apps. It is in the app, but nothing starts it as long as the feature is switched off: it asks for no permission, opens no port and calls nobody.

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

Only a build that makes an app compiles the Rust part. Unit tests and lint of the Android app do not need it.

| Command | What it does |
|---|---|
| `make line/check` | Compares the copied files with their checksums, then lints and tests |
| `make line/android` | Builds for the four processors of the release, with pages of 16 KB. A debug build takes only `arm64-v8a` and `x86_64` |
| `make line/ios` | Builds for a real iPhone and for a simulator. `make ios/generate` does it by itself |
| `make line/bindings` | Writes the calls for Kotlin and Swift anew, after a change in `line/phone/src` |
| `make line/licences` | Writes the licences anew, after a change of `line/Cargo.lock`. Needs `cargo install --locked cargo-about@0.8.4` |

## Take over a new version of the layer

```sh
make line/take DESKTOP=../caboose-desktop AT=<commit>
make line/check
```

The first command copies the files that `line/layer/SHA256SUMS` lists out of that commit and writes their new checksums. The second checks and tests them. Then look at the difference and commit it. The calls for Kotlin and Swift stay as they are, unless `line/phone` has to follow. When the desktop project moved to another revision of Tendril, change `rev` in `line/Cargo.toml` too, then run `make line/licences`.

## Rules

- A key never goes into a log, an error or a text that an object prints of itself. That is why what a pairing gives is an object and not a record: Kotlin prints every field of a record.
- The phone calls only addresses of the home network. The desktop project has a way over a relay outside, and the phones do not use it, because nobody has decided who runs it.
- The phone listens on no port. A request goes straight into the line.
- Whoever cancels in the app calls `stop()` on the `Stop` that the call was given. Swift does not tell Rust that a task was cancelled, so a chat that was stopped would go on at the computer.
