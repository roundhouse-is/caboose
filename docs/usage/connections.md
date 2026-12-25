---
type: Guide
title: Connections
description: Add MCP servers, sign in, set tool permissions, and turn on Nowledge Mem as the memory source.
status: draft
tags: [mcp, memory, consent]
---

# Connections

Everything Caboose connects to lives on one list. On Android, the **Tools** tab opens on it (`Server`, `Web search`, `Memory`, `Mail`, `Other services`, `This phone`), with Skills and **What Caboose may do** below it; **Settings** keeps a **Tools** row at the top that opens the tab. On iPhone, the same groups (`Web search`, `Memory`, `Mail`, `Other services`, `This phone`) form one **Connections** section directly under **Models** in Settings. Design: [Connections](../design/connections.md). Sign-in protocol: [MCP sign-in](../architecture/mcp-auth.md).

## Rows and states

| State | Meaning |
|---|---|
| `On` | Connected and ready |
| `Off` | Switched off; tools or polling do not run |
| `Needs you` | Needs a key, a new sign-in, or an allowed permission |
| `Not working` | Unreachable online while a fallback still answers where one exists |
| `Set up` / `Not asked` | Not configured yet (shows a setup button) or a phone permission not yet asked |

On Android the **Tools** heading counts only rows in `Needs you` (`Tools · 2 need you`), and the Settings row shows the same count (`2 need you`); `Not working` and `Set up` do not raise the count, and the Tools tab shows no dot. In a chat, the **+** menu always keeps **Connections** as its fixed last row, and a missing search or mail connection is offered through the quiet suggestion ledger at most once per kind under the newest answer when the chat is idle (at most 1 suggestion a day and 2 a week, dropping to 1 a week after two **No thanks** in a row, never again for a kind after **No thanks**, never in a temporary chat, and off when **Suggestions** in Settings is turned off). When a suggestion is suppressed after a refused search, the plain fault line still appears without a button.

## Servers

| Action | Result |
|---|---|
| Add | Paste an address, with **Paste** next to the field. An open server ends READY with its tool count. A server that needs sign-in shows a sign-in step first, then opens a Custom Tab. A server with no automatic registration asks for a client id. Advanced takes a key for servers that want one, and the name of the header it goes in. With no name the key is sent as `Authorization: Bearer`. With a name it is sent in that header exactly as typed. |
| From a link | Send a page and ask to be set up from it. A card offers the service the page names, after Caboose has checked that it answers, see [Skills](skills.md#set-up-from-a-link). |
| Suggested | alphaXiv and Readwise, filled with their public addresses. No key or client id ships in the app. Search services such as Kagi are not servers here, see [web search](web-search.md). |
| Row | Lamp and state: `On`, `Off`, `Needs you`, `Not working` or `Set up`, with one line of reason and an action button (`Fix the key`, `Sign in`, `Sign in again`, `Add mail`, `Use Nowledge Mem`) when an action fixes it. A failed add stays in the list. |
| Detail | Switch, refresh, sign in or sign out, a level for all tools and, behind **More**, the list of tools with a level for each. Remove asks once and deletes the sign-in. |

A signed-out, failed or disabled server adds no tools to a request.

When a sign-in ends by itself, a line above the chat names the server and offers **Sign in again**. It stays until you sign in or close it. Signing out yourself shows no line.

## When a change reaches a chat

| Event | Effect |
|---|---|
| Look for new tools, sign in, sign out, or a changed address or key | Every chat, also one that is open, uses the result from its next message on. |
| A server has new tools and you did nothing | An open chat keeps the list it started with. A new chat has the same list until you refresh or the app restarts. |
| A server is slow or down | All servers are asked at the same time and a message waits at most 8 seconds for them. One that failed is not asked again for 2 minutes. |
| A server was down when a chat got its first answer | It joins that chat after **Look for new tools**. Being offline does not count as the server's fault. |
| A server lost the session | The app opens a new one and sends the call again, once. |
| You tap Stop during a call | The call ends at once. The server is not marked as failed. |

## Tool levels

| Level | Meaning |
|---|---|
| Runs by itself | The tool runs without asking. |
| Asks first | A gate appears each time. |
| Off | The tool is never offered. |

One level holds for a group of tools: all tools of a server, or a group of built-in ones such as "Do things on this phone". Single tools are behind **More**. When they differ the group reads Mixed, and each keeps its own level until you pick one for the group.

| Built-in group | At first |
|---|---|
| Search and read the web, Read files and calculate, About me and past chats, Look at this phone, Cards and parts, Draw an image | Runs by itself |
| Do things on this phone, Research a question | Asks first |
| Use web pages | Mixed: opening a site asks when it is not on your list, the rest works on the open page |

A tool of a server that nobody has changed asks first. Running by itself is always set by the user there. Tools the server marks as destructive show CHANGES DATA.

A tool is shown by the title its server gives it. Without one it is shown by its name in words: `read_wiki_structure` reads "Read wiki structure". The exact name stands below it on the server's page. The steps in a chat, the approval card, the notification, Live and the Timetable use the same words and add the server: "Read wiki structure on mcp.deepwiki.com". On an approval the values follow, one on each line.

## Nowledge Mem

Open Tools, **Memory** on Android (or Settings, **Connections**, **Memory** on iPhone). When Mem has no address yet, the row reads **On this phone** with **Use Nowledge Mem**. Once an address is set, it holds one global switch, the address and a write-only key sealed like the gateway key and excluded from backups.

When your Mem has more than one space, the row **Space** lists them. "Default" is chosen at first. Tap another one, and the card, searches and what is saved use that space from then on. A chat that is open keeps what it read from Mem at its start. Chats that are already in Mem stay in their space, and new ones go to the chosen one. If the space is deleted in Mem, Caboose goes back to the default space and says so. If Mem cannot list its spaces, you can type a name.

| Where | Behaviour |
|---|---|
| Switch off | Chats use [About me](about-me.md), and no call to Mem of any kind. |
| New chat | Working Memory is read once and written into the frozen system prompt. If Mem does not answer within 3 s the chat uses About me until it ends, and a grey chip under the header reads "Mem offline. Using About me." |
| Each message | Up to three matching memories ride at the tail of the newest user message. |
| Empty chat | A Working Memory card shows the headline of the first focus areas, one line each: three, or two with large text. Tap it for the whole text. A memory named there opens with a tap. A new chat has this text already, so there is nothing to copy over. "Hide today" hides the card until tomorrow. Nothing is drawn if Mem is off, down or empty. |
| Assistant message, More | "Save as decision" opens an editable sheet. Nothing is sent until "Save to Mem". Undo is offered for 10 seconds. |
| Tools | Search (Auto) and Save (Ask) are offered to the model while the switch is on. |
| Skills | Active Mem skills join the [Skills](skills.md) list, read only, while Search is Auto. |

### Sync chats to Mem

"Sync chats after they go quiet" sends each finished chat to Mem as a thread. It is off until you turn it on, and works only while Mem itself is on.

| Question | Answer |
|---|---|
| When | After 10 minutes with no new message. Later messages go in the next pass. |
| Which chats | Those with a message since Mem or this switch was last turned on. An older chat is sent in full if you continue it. |
| Never sent | Temporary chats, and scheduled runs from the Timetable. |
| What | The title and the words of both sides. Pictures, the text of attached files, tool steps and cards stay on the phone; a file is named only. |
| One chat | While the switch is on, a grey chip under the chat header shows "Synced to Mem" with the time, or "Not synced". Tap it for **Do not sync this chat**. What is already in Mem stays there. |
| Mem is down | Nothing waits for it. The chat is sent later, and Settings shows "Last sync failed" until a pass goes through. |
| Deleting | Sync is one way and only adds. Deleting or regenerating a message, or deleting a chat, does not change the copy in Mem. Deleting the thread in Mem does not stop sync: if the chat goes on it is sent again in full. |

## On iPhone

Settings shows one **Connections** section directly under **Models** listing Web search, Memory, Mail, Other services and This phone. What is above about states, levels and when a change reaches a chat holds here too, with these differences:

| Part | On iPhone |
|---|---|
| State | Same five states (`On`, `Off`, `Needs you`, `Not working`, `Set up` / `Not asked`), lamp and action pill (`Fix the key`, `Sign in`, `Sign in again`, `Add mail`, `Use Nowledge Mem`) |
| Sign-in | iOS asks whether Caboose may use the service to sign in, then shows its page in a sheet. The sheet closes by itself |
| Keys and sign-ins | In the Keychain, for this iPhone only. Removing the service deletes them |
| Levels | **Automatic**, **Asks first** and **Off**. "All tools" reads Mixed when they differ |
| Tools in a chat | A chat has the tools of all services from the start when they take no more than half of the room for tools. With more, the model is given the list of names and gets the ones it asks for |
| Two services with one name | The second gets a number, because the names of its tools start with it |
| Nowledge Mem | Opens from the **Memory** row under Settings, **Connections**, see below |

### Nowledge Mem on iPhone

Open Settings, **Connections**, **Memory**. Type the address of your Mem and paste its key, then tap **Save and check**. What is above about [Nowledge Mem](#nowledge-mem) and [sync](#sync-chats-to-mem) holds here too, with these differences:

| Part | On iPhone |
|---|---|
| Key | In the Keychain, for this iPhone only. **Remove Nowledge Mem** deletes it |
| Address in your own network | Write `http://` in front if it has no https |
| Mem does not answer when a chat begins | A line above the text box says that the chat uses [About me](about-me.md) |
| Working Memory card | The same. Memories named there do not open with a tap |
| Undo of a decision | Offered until you close the page |
| Sync | Goes on while Caboose is open. When it is closed iOS picks the time, so a chat can go later than after 10 minutes |
| One chat | In Chats, **More** beside the chat says when it went to Mem and has **Do not sync this chat** |
