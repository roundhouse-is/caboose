---
type: Log Entry
title: "Android builds with current tools"
description: "The Android build moves to Gradle 9.9, Android Gradle Plugin 9.5, Kotlin 2.5 and Compose 2026.12, and compiles against API 37.1."
tags: [log, update, android, build]
kind: Update
status: stable
---

The Android app builds with Gradle 9.9.3, Android Gradle Plugin 9.5.3, Kotlin 2.5.0 and KSP 2.3.15. It compiles against API 37.1, which Compose 1.13 asks for. The lowest Android version is still 10 and the target API is still 35. JDK 17 is still enough. See [build and run](../../usage/build-and-run.md).

| Library | Before | Now |
|---|---|---|
| Compose | 2024.12.01 | 2026.12.00 |
| OkHttp | 4.12.0 | 5.5.1 |
| Room | 2.6.1 | 2.8.5 |
| WorkManager | 2.10.0 | 2.12.0 |
| CameraX | 1.4.1 | 1.7.0 |
| Coroutines | 1.9.0 | 1.11.0 |
| Serialization | 1.7.3 | 1.13.0 |
| Rhino | 1.7.15 | 1.9.2 |

The database has the same schema, so chats and documents stay when the new app is installed over the old one. The main screens look the same.

The release APK grows from about 35 MB to about 49 MB. The code in it is not shrunk, so all of each library is in it. CameraX is 6 MB of the growth.
