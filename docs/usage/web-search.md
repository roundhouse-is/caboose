---
type: Guide
title: Web search
description: Who answers web searches, the free chain, rests, your own keyed service, the source line, faults and what leaves the phone.
status: stable
tags: [search, settings, usage]
---

# Web search

Caboose searches the web in chats, in Live, in scheduled runs and in research. **Your bills** also uses the same chain once per unknown merchant to find its category after checking local notes first, sending only the bare merchant name and country code (never delicate or medical bills; switch off **Resolve new merchants automatically** in Settings to stop it). The **Web search** row under Tools on Android (or Settings, **Connections** on iPhone) opens one list that says who answers, in the order of use.

The model keeps one `web_search` tool. Which service answered is never put in the system prompt or the tool block.

## The free chain

With nothing set up, the free services answer in a fixed order set by a measured check: Parallel, Tavily, Firecrawl and Exa on their own keyless offers, then DuckDuckGo for now, then Wikipedia last. DuckDuckGo stays in the chain only until the free services pass the owner's real check, as the design says.

- An answer with no results is an answer. The next service is not asked, so one question costs one search.
- An answer that cannot be read is a fault of that service, not "nothing found".
- Wikipedia is always there, so the tool is never hidden. Wikipedia is searched in the person's language.
- Free services that may train on search words say so on their row, with **Do not use** beside it. The same **Do not use** also turns off reading a page after the phone was turned away.

## Rests

A free service that refuses or fails rests, and the next one answers. The rest is kept on the phone with its end time, across a restart, and shared by chats, Live, runs and research.

| Answer | Rest | Said on its row |
|---|---|---|
| 429 with `Retry-After` | That long, at most an hour | "Too many searches. Rests until 14:20." |
| 429 without it, or Tavily's keyless limit words | 60 seconds | The same |
| 402, 432, 433, or a quota or plan message | 15 minutes | "Took no more searches. Rests until 14:35." |
| 5xx, an unreadable answer, or a timeout once the connection works | 15 minutes | "Had a fault. Rests until 14:35." |
| 403 to a keyless call | 15 minutes | "Turned the phone away. Rests until 14:35." |
| 401 with your key | No rest: the key is wrong | "Did not accept the key" with **Paste key** |
| 403 with your key | 15 minutes | "Had a fault. Rests until 14:35." |
| No connection at all | No rest, the chain stops | "No connection. Nothing was searched." |

**Try again now** on the fault card clears the rests.

## Your own service

One service with your own key, such as Brave, Kagi, Mojeek, Staan or your own SearXNG, can go first. A key added on a free row (Parallel, Tavily, Firecrawl or Exa) makes that service your own too.

On the iPhone, **SearXNG** takes the address of your instance under **Add your address**, with a key only if your instance asks for one.

- It is used first for every web search in chats, Live, runs and research.
- When it fails, the free services answer that search unless you turn **When your service fails, use the free ones** off. Off, the search stops and says why.
- It never fails over to another paid service.
- Your service is never rested away. Its fault is said and the free services answer that search.

## Set it up

Open the **Web search** list. Tap a free service to see what leaves the phone, add your key for more searches, or choose **Do not use**. Tap **With your own account** to open a service page with **What it costs**, **What leaves the phone**, **Open the key page** and **Paste key**.

On **Kagi**, **What it costs** shows **$12 for 1,000 searches** (about 1.2 cents each), billed apart from your Kagi plan (`Settings, API, Billing` at Kagi), and research plans estimate the extra cost before starting. The guided key flow (**Open the key page**, **Paste key**, **Check this key**, which sends zero searches) supports Kagi keys directly, including Family and Team member keys supplied by the account owner. In debug spike builds, **Agree and sign in with Kagi** also offers OAuth PKCE sign-in against Kagi's MCP server with **Sign out** and **When Kagi fails, use the free ones**.

**Save and check** makes one search; the service is in use only when that works. Keys and tokens are sealed on the phone, like the other keys, and never logged. A [backup](backup-and-restore.md) holds the choice and the **Do not use** choices, never a key or token.

## Under an answer

One line under an answer names the service that searched: "Searched with Parallel · 6 results". Tap it to open each source with its title, site and date, or "no date". A fallback says so in plain words: "Brave had no credit left, so Parallel answered." Brave's sources show **Powered by Brave**. When only Wikipedia answered, the line says: "Only Wikipedia answered. The web searches are resting."

## Faults

| Case | Words | Action |
|---|---|---|
| Every service resting, Wikipedia empty | "Parallel, Tavily, Firecrawl and Exa took too many searches and rest until 14:20. Wikipedia had nothing on it. Pages can still be opened by their address." | **Try again now** |
| Your key refused | "Brave did not accept the key. The free ones answer meanwhile. Copy the key again at Brave." | **Paste key** |
| Your service out of credit | "Brave took no more searches. Your credit at Brave may be used up." | **Open Brave** |
| Offline | "This phone cannot reach the web. Nothing was searched." | None |
| Free ones off and your service fails | "Brave could not be used: it did not answer in time. Nothing else was asked, as you set." | **Try again** |

`app_status` reads the same words for self-help.

## What leaves the phone

The words searched for go from the phone to the one service that answers, and to the next only when the first fails. Never through a server of ours. Each request names Caboose with its version and project page, and never borrows another app's name, key or headers. The query is cut at 400 characters. No account and no other text of the chat is sent, and the search itself never sends coordinates.

What goes along with the words, so that results come from the right country:

| Goes along | Which one | Where it goes |
|---|---|---|
| A country | The region of the phone, or the country of a place that the person named | Every service that takes one. Parallel, Exa and Kagi through MCP get none, and neither does Wikipedia |
| A language | The one under **Language** in Settings, else that of the phone | Every service that takes one. Parallel, Exa, Firecrawl and Kagi get none |
| A town | That of a place or postcode that the person named. For something nearby, the town the phone is in, if [the location](location.md) may be used. It stands in the search words | The service that answers |

The page of each service says which of them it gets.

## On iPhone

The list, the free chain, the rests, the service pages and the fallback are the same. Keys are in the Keychain, for this iPhone only. Signing out of your server keeps them, and **Remove** deletes them. To be asked before each search, set **Search the web** to Asks first in Settings, **What Caboose may do**.

On Android, say that you want the web searched, or press **+** and pick [**Search the web**](rich-chat.md#just-write-it). On iPhone, say it too, or press **+** and pick **Search the web**. Then Caboose always searches. When the model leaves the search out, the app makes it. An answer that no search stands behind says so.
