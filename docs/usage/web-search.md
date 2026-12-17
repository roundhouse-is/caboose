---
type: Guide
title: Web search
description: Choose who answers web searches. The built-in search needs no account; Kagi, Tavily, Staan and SearXNG can take its place.
status: stable
tags: [search, settings, usage]
---

# Web search

Caboose searches the web in chats, in Live, in scheduled runs and in [research](rich-chat.md). The **Web search** row under Tools, **Connections** on Android (or Settings, **Connections** on iPhone) says who answers. One choice holds for all of them.

When the built-in search is turned away and falls back to Wikipedia-only results in a chat, an inline card under that answer offers **Set up a search service** (at most once per chat, never in a temporary chat, and stops after three **Not now** taps).

| Service | Needs | Cost |
|---|---|---|
| Built in | Nothing | Free. DuckDuckGo, and Wikipedia when DuckDuckGo turns the phone away or gives no answer. It is then left alone for five minutes |
| Kagi | An API key | Kagi bills each search |
| Tavily | An API key | Tavily bills each search |
| Staan | An API key | Staan bills each search |
| SearXNG | The address of an instance with `json` under `search.formats` in its `settings.yml`. A key only when a proxy in front of it asks for one | Free |

## Set it up

1. Pick the service.
2. Paste the key. Change the address only when you use another one, such as a regional endpoint or your own instance.
3. **Save and check** makes one search. The service is in use only when that works.

Going back to **Built in** takes effect at once and keeps the key for later. **Remove** deletes the address and the key.

## What to know

- Choosing a service that bills you allows its searches without a question each time. To be asked, set **Search and read the web** to **Asks first** in Tools.
- A research plan says how many paid searches it makes before you start it.
- The words searched for go from the phone to that service, not through your server. A search is cut at 400 characters.
- When the service fails, the built-in search answers and Caboose says why.
- Keys are sealed on the phone. A [backup](backup-and-restore.md) holds the choice and the address, never the key.

## On iPhone

The choice, the check and the fallback are the same. Keys are in the Keychain, for this iPhone only. Signing out of your server keeps them, and **Remove** deletes them. To be asked before each search, set **Search the web** to Asks first in Settings, **What Caboose may do**.

On Android, say that you want the web searched, or press **+** and pick [**Search the web**](rich-chat.md#just-write-it). On iPhone, say it too, or press **+** and pick **Search the web**. Then Caboose always searches. When the model leaves the search out, the app makes it. An answer that no search stands behind says so.
