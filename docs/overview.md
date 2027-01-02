---
type: Overview
title: What Caboose is
description: Purpose, scope and non-goals.
status: stable
tags: [overview]
---

# What Caboose is

Caboose is a native app for Android, and in a first version for [iPhone](design/iphone.md): a chat assistant that uses tools, remembers, acts on the phone and speaks, draws and listens, backed by any OpenAI-compatible gateway. It is built to work well with Roundhouse and with small or local models, so it keeps prompts small and its prompt prefix stable for cache reuse.

## Scope

This is the scope of the Android app. [Caboose on iPhone](design/iphone.md) says what the iPhone app has of it.

| In scope | Detail |
|---|---|
| Chat with tools | Streaming chat, generative UI cards, web search, a local JavaScript sandbox |
| MCP | Connect to MCP servers by URL |
| Memory | Chats and memories stored on the device, with backup to the user's Google Drive or a folder they choose |
| Phone actions | Alarms, timers, new events, share, each behind an approval |
| Calendar | Reads the calendars the phone syncs and adds events you said yes to, once Android allows it |
| Location | Finds where the user is when a question needs it, follows a trip they started, and hands routes to the maps app |
| Modalities | Image generation, speech-to-text, text-to-speech and a hands-free Live mode |
| Automations | A timetable of scheduled and triggered tasks |

## Out of scope

- A server component. The gateway does model work; Caboose does not host MCP servers.
- A desktop client with chats. Connecting to Caboose on a computer as a helper for the phone is a separate project and is included in Android and iPhone releases, see [Your computer](design/your-computer.md).
- Platforms other than Android and iPhone.
