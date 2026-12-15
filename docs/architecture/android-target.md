---
type: Architecture
title: Android versions
description: Which Android versions the app runs on and is made for, what that means in the code, and what has to be done before it can target Android 17.
status: stable
tags: [android, permissions, platform]
---

# Android versions

| Value in `android/app/build.gradle.kts` | Now | Meaning |
|---|---|---|
| `minSdk` | 29 | Android 10, the oldest version the app runs on |
| `compileSdk` | 37 | The Android 17 API the code is checked against. It changes nothing at run time |
| `targetSdk` | 36 | The rules of Android 16 apply. Android 17 treats the app as one made for 16 |

## What Android 16 asks

| Rule | In the app |
|---|---|
| The app always draws behind the system bars | Every activity with a screen calls `enableEdgeToEdge`, and each screen adds the insets |
| On a screen of 600 dp and more the system ignores a fixed orientation, a fixed shape and "not resizable" | No activity asks for one. The layouts are in [Adaptive layouts](adaptive-layouts.md) |
| Back shows where it leads. `onBackPressed` and the back key no longer arrive | Compose `BackHandler` everywhere, nothing reads the key |

The opt-out for large screens is not used. It ends with Android 17.

## What Android 17 will ask

With `targetSdk` 37 the rules below apply on phones with Android 17. The first one decides when it can be done: without it no server at home can be reached.

### Local network permission

`ACCESS_LOCAL_NETWORK` is a runtime permission. Without it a connection to an address in the local network fails. That covers 10.x, 172.16 to 172.31, 192.168.x, 169.254.x, the 100.64 range that Tailscale and some providers use, and names that end in `.local`. WebView follows the permission of the app.

| Part of the app | What it needs |
|---|---|
| A model server at home | Ask when the person taps Connect on an address of that kind, with the reason on the page. Not at the first start, and never for a server on the internet |
| People who update | Their server is set up already, so no Connect is tapped. Ask in the chat where the server cannot be reached, and say why |
| `net/HomeBeacon.kt`, which listens for Lemonade | Listen only once the permission is there. The page offers typing an address as before |
| MCP servers, Nowledge Mem and a mail server at home | The same question where each is added, and again when it was refused |
| Scheduled runs, mail, backups and the widget | They cannot ask. The run fails with a reason that leads to the question |
| The app's browser and Live pictures from the local network | A page that cannot load says that the permission is missing |
| Refused for good | A row in Settings that opens the system page of the app, and a server state of its own in place of "not reachable" |

It can be tried today on Android 16. The rule counts only after a restart:

```
adb shell am compat enable RESTRICT_LOCAL_NETWORK is.roundhouse.caboose
adb reboot
```

Tried on 2026-12-13 in an Android 16 emulator: the message waits under "Cannot reach the server" and nothing says why. `am compat reset` with the same names and a restart end it. To try the app with the permission given, the test build needs `NEARBY_WIFI_DEVICES` in its manifest, which stands in for the new permission there.

### The rest

| Rule of Android 17 | Work |
|---|---|
| Sound from an app in the background needs a visible app or a foreground service that was started while it was visible | Clips and what is [read out](../design/read-to-me.md) play in `ListenService`, a media playback service started while the app is visible. Read aloud of an answer has no service of its own and would fall silent when the person leaves. Live has one: check that it goes on with the screen off |
| `MODE_BACKGROUND_ACTIVITY_START_ALLOWED` is replaced | `messages/OpenChat.kt`: use the mode that allows it while the app is visible. It opens from an activity, so that is enough |
| Certificates must be in a public log, unless a certificate authority was added by the user | Try a server with a private certificate authority, with one the user installed |
| One-time codes in SMS reach other apps three hours late | Check what the notification reader shows in `messages/` |
| A widget with pictures that are too large throws | The widget draws no bitmaps. Check once |
| A static final field can no longer be changed by reflection | Libraries only. Run all features once on Android 17 |
| The main thread has another message queue | Libraries and tests that look into the old one. Run the instrumented tests |
| Passwords typed on a real keyboard show no last letter | Nothing |

### Order

1. The local network permission, asked and explained, behind a check for Android 17. It can ship while the target is still 36.
2. A service for read aloud and clips.
3. `targetSdk = 37`, then every feature once on Android 17, on a phone and on a tablet, with the permission given and refused.

# Citations

- [Behavior changes: apps that target Android 16](https://developer.android.com/about/versions/16/behavior-changes-16)
- [Behavior changes: apps that target Android 17](https://developer.android.com/about/versions/17/behavior-changes-17)
- [Local network permission](https://developer.android.com/privacy-and-security/local-network-permission)
