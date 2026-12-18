---
type: Design
title: Reading list
description: A backlog idea, not a commitment. Links people send on WhatsApp, Slack, mail and elsewhere kept as pages that open without a connection, grouped by topic with the server's help and without trusting a model's judgement, a daily summary when asked, items that leave on their own after a warning, Readwise Reader as the archive when the person connects it, and "that link Sam sent about night trains" found again in a chat. How links arrive, what is a tap, what is kept, privacy, ideas ranked, the order to build and open questions.
status: draft
tags: [design, reading-list, links, readwise, offline, search, backlog]
---

# Reading list

A backlog idea for the owner to decide on later, not a build spec. The owner asked on 18 December 2026 for a place where the links people send end up: kept to read without a connection, or in Readwise Reader when the person chooses, sorted by topic by themselves, summarised once a day when asked, gone after a while so the list does not rot, and easy to find again ("that link about X"). Every person, chat, article title and address here is invented. Readwise's public API docs were read on 18 December 2026; the sources are at the end.

## Recommendation

**A Reading list in Library. A link reaches it by one tap in the share sheet, **Read later**, on both phones, or by asking in a chat. The phone reads the page at once with its own reader and keeps the text and its pictures, so it opens on a train with no signal. The server writes two lines about each page once, when it is saved, and its embedding model places the page under a topic; the app does the grouping itself, and a topic with a poor name is still a correct group. Nothing on the list depends on a model being clever. An unread link leaves after 30 days, with a row a week before that says so; a starred one never leaves. With Readwise connected, every saved link is also in Reader, and what leaves Caboose is moved to Reader's archive, so nothing is lost. "The link Sam sent about night trains" is one read tool over the list, the archive and who sent what.**

| Rank | Idea | Verdict |
|---|---|---|
| 1 | **Read later** in the share sheet, the page kept offline, the list in Library with who sent it | Build first. The owner's case, and the reader, the share sheet on both phones and the embedding model are already built |
| 2 | Find it again in a chat, by meaning, by sender and by where | Build with 1. A read tool, so it runs by itself |
| 3 | Topics, from the server's embeddings, named once by the chat model | Build with 1, shown once the list has 8 or more links |
| 4 | Leaving after 30 days, with a warning row, starred ones staying | Build with 1. Without it the list rots, which is the owner's point |
| 5 | Readwise Reader: save there, archive there, state back | Next. A pasted key, one switch |
| 6 | Daily summary, a Timetable run the person asks for | Next. Put together by the app from the two lines each page already has |
| 7 | Links seen in WhatsApp chats the person added, offered for a tap | After 5, Android only |
| 8 | Links in a folder and on a People page | After 6 |
| Not planned | Reading the clipboard, opening a link nobody tapped, a model deciding what is worth reading, a score per link, sending the list to Caboose's own servers (there are none) | See [What Caboose never does](#what-caboose-never-does) |

## Jobs to be done

| When | The person wants | Today |
|---|---|---|
| Sam sends a link in a family chat during a meeting | To keep it without reading it now, in two taps, and not lose it in the chat | Starred messages in WhatsApp, a tab left open, a note to self |
| On a train, in a plane, in a basement | To read what was kept, pictures included | The page does not load |
| Ten links later | To see what is there at a glance, by topic, not by date | One long list nobody opens |
| Every morning, or never | A short look at what came in, if the person asks for it | Nothing |
| Three weeks later | To forget about links never read, without guilt and without losing the good ones | The list grows until it is abandoned |
| Two months later | "The link Noor sent about heat pumps", found in one question | Scrolling up in WhatsApp, searching Slack |
| A Readwise person | Caboose's saves in Reader, where they read and highlight | Readwise's own share target, but no help with topics, offline on the other phone, or finding |

## What exists today

Checked in the code on 18 December 2026.

| Part | Where | Use here |
|---|---|---|
| Android share target | `ShareActivity` in the manifest takes `SEND` and `SEND_MULTIPLE` for text, pictures and papers, and hands them to a new chat as a prefill (`surfaces/Entry.kt`). Three `PROCESS_TEXT` aliases on selected text: **Ask Caboose**, **Summarise**, **Save to memory** | One more alias, **Read later**, the same way |
| iPhone share extension | `ios/Share/ShareController.swift`: text, a link, up to four pictures and files, put into the app's inbox with a `mode`, no network | One more button with mode `later` |
| The page reader | [Reading a web page](page-reading.md): the phone's reader first, the phone's browser for a page drawn by scripts, then Kagi or free readers only for a public address that refused. Pictures kept in place as markdown, with their words | The saved page is exactly what this reader makes |
| Pictures in words | The server's vision model describes the pictures that carry meaning ([page-reading](page-reading.md#part-2-pictures-in-a-page)) | Read aloud and search find them |
| Read aloud | [Read this to me](read-to-me.md) | **Read aloud** on a saved page |
| Finding by meaning | [Finding by meaning](find-by-meaning.md): the server's embedding model, one table of numbers in the chat database | One more kind of row: a saved page |
| Kept WhatsApp messages | [WhatsApp help, reviewed](whatsapp-review.md): only chats the person added, kept 7 days, Android only | Source of links seen in chats |
| Timetable runs and Your turn | [Your turn](actions.md), the Timetable | The daily summary is a run |
| People | [People](people.md): a page per person | "Links from Sam" |
| A reading list, Readwise | Not built. [Connections](connections.md#51-tools-other-services) lists Readwise as an MCP service with a sign-in, in the parked catalog | See [Readwise Reader](#readwise-reader) |

## How links arrive

| Way | Phone | Automatic or a tap | Consent |
|---|---|---|---|
| Share sheet, **Read later** | Both | One tap in the share sheet; the sheet closes at once with "Saved for later". No chat opens | The tap |
| A forwarded message with a link, shared from WhatsApp, Slack, Signal or Mail | Both | The same tap. The words around the link are kept as the note: "Sam: this is the one I meant about the sleeper to Vienna" | The tap |
| Selected text holding a link, **Read later** | Android | Same | The tap |
| In a chat: "save this for later", "keep the links from Ines's mail" | Both | The model calls `reading_list_save`. Caboose's own list on the phone, so it runs by itself, like a document. Reading the mail needs no second ask, as decided for connected sources | Connecting the mailbox; the request |
| A link in Caboose's own answer (a search result) | Both | Long press, **Read later** | The tap |
| A link seen in a WhatsApp or SMS chat the person added | Android | Never saved by itself. The Reading list shows "Seen in your chats: 3 links" with **Keep** per link and **Keep all**. The link is not opened until it is kept | Adding the chat covers reading it; keeping is a tap because opening a stranger's link is not a read |
| A link in Slack, Telegram, Teams | Android | Through the share sheet only. Listening to more apps belongs to [WhatsApp help](whatsapp-review.md), not here | |
| The clipboard | Neither | Not read. Android 12 and iPhone show a paste notice when an app reads it, and a link the person copied is not a link they asked to keep. A lone link pasted into the composer gets a chip **Read later** beside **Send** | The tap |

Why a link seen in a chat waits for a tap: opening an address is not only reading. A sign-in link, a password reset, an unsubscribe or a payment confirmation can act the moment it is opened. The phone cannot tell these apart without opening them, and a decision model guessing from the address is a guess. Once the person taps **Keep**, the page is read as any shared page.

### The share sheet

```
Saved for later
The quiet economics of night trains
railwaysreview.example  ·  from Sam, WhatsApp
                               [Undo]
```

Android: a toast-sized panel at the bottom for four seconds, over the app the person was in; it never opens Caboose. iPhone: the extension shows the same two lines and closes itself after the same time, or on **Undo**, which takes it out. Both read nothing from the network in the sheet: the app reads the page right after, in the background (Android WorkManager with a network constraint, iPhone a background task, and at the latest when Caboose opens).

**Who sent it** is known only when the share carries it. WhatsApp and Slack put the message in the shared text, but not always the sender. So: the chat app's name is known from the share (Android's referrer, iPhone's host app where iOS passes it); a sender name is taken only when the shared text names one, and the person can set it with one tap on the item, from People. Caboose never guesses a sender.

## Saving for reading without a connection

| Part | Kept | Rule |
|---|---|---|
| The page's words | Markdown from the reader, with headings, lists, tables, quotes and code | Up to 400,000 characters; a longer page keeps its start and says "The rest is on the page" with **Open the page** |
| Pictures | Those the reader kept in place, at most 1024 px wide, re-encoded on the phone | Up to 20 per page, 8 MB per page. Text is read on any network; pictures follow at once on an unmetered one, or when the page is first opened |
| Words for each picture | Alt text, caption, and the server's description where it gave one | Read aloud and search use them |
| A PDF | The file itself, up to 50 MB, shown in the phone's PDF viewer | Its text goes through the same reader as an attached file |
| A video or a podcast episode | Title, site, length, the description; the page's transcript when it has one in its words | Offline: the words only. **Watch** opens the app it belongs to |
| A post on a social site | What the reader gets without a sign-in | Often little. The item says "Only part of it could be read" |
| A page behind a sign-in or a paywall | What the phone's browser lane read with the person's own session, when they used it | Otherwise the item says "Needs a sign-in to read" with **Open the page**. Never sent to another reader |
| An address on a home network or tailnet | Read by the phone only, as page-reading rules | Never sent on |
| The original address | Kept as shared, and a clean copy without tracking parameters | The clean copy is what is opened and sent to Readwise |

Tracking parameters (`utm_*`, `fbclid`, `gclid`, `si` on known media hosts and the like) are a fixed list of address parts, not a judgement of text, so a list is fine here. A link whose page does not open without them keeps them.

### The page

The reader view of a saved page: title, site, "From Sam, WhatsApp, Tue 8 Dec", reading time in minutes, then the text at the person's own text size, pictures in place with their words under them, and at the end the note that came with it. The bar holds **Read aloud**, **Ask about this** (a chat with the page attached), **Star**, and a menu with **Open the page**, **Share**, **Add to a folder**, **Move to topic**, **Remove**. The place where reading stopped is kept, and the list shows it as "Half read".

| State | Shown |
|---|---|
| Saved, not read yet | The two lines and "Saved 2 min ago" |
| Read in full (scrolled to the end, or read aloud to the end) | "Read" in the row; it stays on the list, leaves as any item does |
| Reading failed | "Could not be read. Caboose tries again when you open it." **Open the page** |
| Offline, pictures not here yet | Text, and in each picture's place its words, with "The picture comes with a connection" |

## Topics without trusting a model

The owner's rules: decision models over word lists, and never assume model intelligence. So every step says who does it and what happens when the model is weak.

| Step | Who does it | When it fails or the model is weak |
|---|---|---|
| Two lines about the page (the gist) | The chat model, once, when the page is saved: "Say in two sentences what this page says, in its language." Stored with the page | A poor gist is still the page's own first lines, shown when the model gives nothing. The gist is never the source for a fact; the page is |
| Numbers for the page | The server's embedding model, as in [Finding by meaning](find-by-meaning.md), on title, gist and the start of the text | No embedding model: no topics, see the last row |
| Groups | The app on the phone: clusters by meaning, at most 7, each with 3 or more pages, recomputed when 5 new pages came or one was moved by hand. The rest is "Other" | Grouping does not need the model to understand anything. A weak embedding model gives looser groups, never a wrong claim |
| A new page joins a topic | The app, at once, by its nearest group, when that group is clearly nearer than the next. Otherwise the decision model gets a `choice` question with the topic names and "none of them" | No decision model: the chat model gets the same choice and answers with one of the names, or "none". Unsure: "Other", never a guess |
| A topic's name | The chat model, once per group, from the titles in it: "Name what these have in common in one to three words." Kept until the group changes by more than half | The name is a label, not a judgement. A weak model writes "Articles"; the person can rename it with one tap, and a renamed topic keeps its name for good |
| The person moves a page | The person. The page stays there, and the group's centre follows | Always wins |
| No embedding model, or the list not loaded yet | Nothing is hidden. The list is grouped by where the links came from ("WhatsApp", "Slack", "Mail", "Shared") and by week | Plain and correct |

Topics show once there are 8 links; below that a list by date says more. No model ranks links by importance, and nothing is said to be "worth reading".

## The list

In Library, beside Folders and People: **Reading list**, with a count of unread.

| Part | What |
|---|---|
| Top | A warning row when anything leaves within 7 days, see [Leaving](#leaving-the-list). Then "Seen in your chats: 3 links" on Android when there are any |
| Topics | Each a heading with its count, newest first inside. A topic opens and folds; the first three are open |
| One row | Title in two lines, site, who sent it and where ("Sam, WhatsApp"), a star, "Half read" or "Read", and the first line of the gist. No picture by default: text is legible at every size |
| Search | The Library search finds a saved page like a document, by its words and by meaning |
| Long press | **Star**, **Move to topic**, **Remove**, **Share** |
| Empty | "Nothing to read later. In any app, tap Share, then Read later." |

## Leaving the list

| Rule | How |
|---|---|
| When | 30 days after saving, or after the last time it was opened, whichever is later. One period for everything; no setting |
| Starred | Never leaves |
| Added to a folder | Belongs to the folder from then on and never leaves |
| Warning | From 7 days before, one row at the top of the list: "5 links leave on Sun 27 Dec" with **See them**, and on that screen **Keep** (stars it) per link and **Keep all**. The daily summary names them on the day before. No notice of its own and nothing in Your turn: reading is not a duty |
| Without Readwise | The saved page and pictures are deleted. A one-line trace stays for a year: title, address, who sent it, where, the day, and the gist, no page text. "That link about X" still finds it, and **Open the page** reads it again |
| With Readwise | The item is moved to Reader's archive (`location: archive`), and the trace stays the same way |
| Undo | The list's last screen, **Left recently**, holds what left in the last 7 days with **Bring back** |

## Daily summary

Only when the person asks: "Give me a summary of my reading list every morning", or **Daily summary** in the list's menu. It is a Timetable run like any other, at 07:30 by default, which the person can move or stop there.

| Question | Answer |
|---|---|
| Where | One notice at its time, with the quiet hours and the one-morning-notice rule of [Your turn](actions.md#notices). A tap opens the summary as a page, with every link opening the saved page. Not in Your turn |
| What | "4 new since yesterday", per topic one line per new link (its gist, from the save), then "Leaving tomorrow: 2", then "Half read: 1". No new model call is needed for this: the app puts it together, so it works offline and with any model |
| Overview on top | One paragraph by the chat model from the gists, only when there are 5 or more new links. It cites each link it names, and a sentence that cites nothing is dropped |
| Length | Fits on one phone screen at default size for up to 10 new links; above that, three per topic and "and 4 more" |
| Per topic | "Only cooking and trains" in the request is kept as the run's own setting, shown in the Timetable as its words |
| Nothing new | No notice. The run's line in the Timetable says "Nothing new" |

## Readwise Reader

### What Reader's API allows

| Call | What | Limit |
|---|---|---|
| `GET /api/v2/auth/` with `Authorization: Token ...` | Checks a key, 204 when good [1] | |
| `POST /api/v3/save/` | Saves a document: `url`, optional `html` with `should_clean_html`, `title`, `author`, `summary`, `published_date`, `image_url`, `location` (`new`, `later`, `archive`, `feed`), `category`, `saved_using`, `tags`, `notes`. 201 new, 200 when the address is there already. Without `html`, Reader fetches the address itself [2] | 50 a minute |
| `GET /api/v3/list/` | Documents with `updatedAfter`, `location`, `category`, `tag`, `pageCursor`; each with `source_url`, `location`, `tags`, `notes`, `summary`, `reading_progress`, `last_moved_at` and more. Highlights are documents with a `parent_id` [2] | 20 a minute |
| `PATCH /api/v3/update/{id}/` | `location`, `tags`, `notes`, `seen`, `reading_progress`, `title` and others [2] | 50 a minute |
| `DELETE /api/v3/delete/{id}/` | Deletes, with its highlights [2] | 20 a minute |
| `GET /api/v3/tags/` | Tags [2] | 20 a minute |
| Webhooks | Exist for document and highlight changes [2]. They need a server to receive them, which Caboose does not have, so not used | |

A 429 carries `Retry-After`, which Caboose waits for.

### Connecting

In [Connections](connections.md), **Readwise**. The person pastes the key from Readwise's access token page, which the row links to. Caboose checks it with the auth call, then keeps it as other keys: sealed with the Android Keystore, in the iPhone Keychain for this device only, never in a backup or a log (Invariant 3). The row then reads "Readwise. Your reading list is kept in Reader too."

One sheet, which is the consent (ADR 0003): after it, saves and moves go without asking, as Mem sync does.

```
Keep your reading list in Readwise Reader

Each link you save goes to your Reader too, with
its topic as a tag. Links that leave Caboose go to
Reader's archive, so nothing is lost. What you
archive or delete in Reader leaves Caboose.

Not sent: who sent a link, or the chat it came from.

             [Not now]      [Keep in Reader]
```

### What goes, both ways

| In Caboose | In Reader |
|---|---|
| A link saved | `save` with the clean address, `location: new`, `tags: ["caboose", topic]`, `saved_using: "Caboose"`. The page Caboose read goes as `html` only when Reader could not read it before (a page the phone read through its browser lane), so Reader has the same words |
| Saved once more | 200 from Reader, nothing changes |
| Starred | Tag `starred` |
| Moved to another topic, or a topic renamed | Tags changed |
| Leaves the list | `location: archive` |
| **Remove** | Asks once: **Remove here** or **Remove here and in Reader** |
| Read to the end | `reading_progress` 1 and `seen` |

| In Reader (read with `list`, `updatedAfter`, when Caboose opens and before the daily summary) | In Caboose |
|---|---|
| Archived or deleted | Leaves the list, with the same trace |
| Read further | "Half read" follows the farthest place |
| Highlights on a Caboose link | Shown in the saved page, searchable |
| A link saved in Reader elsewhere | Not pulled in. Caboose's list is what came to Caboose; Reader is the archive. Finding still reaches it, see below |

### Without Readwise

Everything above works without it, and nothing says Readwise is missing. The only difference: what leaves is gone except its trace.

### Who sent it, and Readwise

A sender's name from a private chat is the sender's business. By default it is not sent to Reader. See [Open questions](#open-questions).

## Finding a link later

One read tool, `reading_list_find`, offered when the list has anything. It runs by itself, as reads do.

| Asks with | Found by |
|---|---|
| Meaning: "about night trains", "the heat pump one" | The embedding of the question with its words, as [Finding by meaning](find-by-meaning.md) measured, over title, gist and text |
| Who: "the link Sam sent" | The sender on the item; a People page's name and nicknames |
| Where and when: "on Slack last week" | The source and the day |
| The archive: what left the list | Its trace, by the same three |
| Readwise | Reader's archive, by a local index of titles and summaries pulled with `list` (no text), embedded the same way. Its rows say "In your Readwise" |

Its answer is a card per link, at most three, with what the person can check:

```
The quiet economics of night trains
railwaysreview.example  ·  Sam, WhatsApp, Tue 8 Dec
Night trains pay for themselves on routes over
800 km, mostly from couchettes, the piece argues.
  [Open]   [Read aloud]   [Ask about this]
```

When nothing matched by its words, the answer says so before it shows the nearest, as Library does. The list never enters the system prompt: tool results stay in their turn and the prefix keeps its bytes (Invariant 1).

## Folders, People and Mem

| Part | How it fits |
|---|---|
| Folders | **Add to a folder** puts the link and its saved page under the folder's papers, for a trip ("the restaurant Ines sent") or a repair ("the guide to the boiler fault"). From then on it is the folder's and never leaves |
| People | A sender set on a link shows on that person's page, as "Links from Sam: 6", newest first. Nothing is added to the page's facts |
| Nowledge Mem | Nothing goes by default. A saved page is not a memory, and Readwise is the archive. The person can still **Save as decision** on a chat answer about it |
| Drive backup | The list, gists, notes and stars go with the app's backup; pages and pictures do not, and are read again after a restore |

## Privacy

| What | Where it goes |
|---|---|
| A link and its page | Read by the phone. Only a public address that refused the phone goes on to Kagi or a free reader, as [page-reading](page-reading.md#the-rule) rules, and the page says "Read through Kagi" |
| The page's words | To the person's own server for the gist, the embedding, the topic and the picture words. The server is the person's and trusted |
| Who sent it, the note, the chat | Stay on the phone, apart from a note the person asks about in a chat |
| Readwise | Only when connected, and only what the sheet says |
| Caboose's own servers | There are none. Nothing is processed by us |
| Logs | Hashes of addresses, never an address, a title or text (Invariant 3) |
| A temporary chat | Can find links, never saves one |

## Plain labels

| Label | What the person gets |
|---|---|
| **Read later** | The page kept, to read without a connection |
| **Reading list** | Everything kept |
| **Keep** | It stays past its 30 days (a star) |
| **Daily summary** | A morning page of what came in |
| **Keep in Reader** | Readwise Reader as the copy and the archive |
| **Seen in your chats** | Links from chats the person added, waiting for a tap |

## Screen reader, largest text, light and dark

| Case | Rule |
|---|---|
| A row | Read as one: "The quiet economics of night trains. From Sam, WhatsApp. Saved Tuesday. Unread." Star, move and remove as actions |
| Warning row | "5 links leave on Sunday 27 December. See them. Button" |
| Largest text | Rows grow, titles wrap to as many lines as they need, the gist line hides first. The share panel's text wraps and **Undo** stays 48 dp or 44 pt. Text on solid surfaces only, 4.5 to 1 measured |
| Saved page | The person's text size and the theme's colours; pictures never shrink the text column |
| Light and dark | Theme colours only. "Leaving" is said in words, never by colour alone |

## What is hidden when something is missing

| Missing | What shows |
|---|---|
| The model list not loaded | Everything shows; nothing waits for a model to appear |
| No embedding model | Grouped by where and by week; finding by words only |
| No chat model that answers | Pages saved and grouped; no gists (the first lines instead), no overview in the summary |
| No vision model | Pictures with their alt text and captions only |
| No WhatsApp access, iPhone | No "Seen in your chats" |
| Readwise key refused | The Connections row says "Readwise did not take the key", nothing is sent, saves queue for 7 days |

## What Caboose never does

| Never | Why |
|---|---|
| Opens a link nobody tapped | An address can act when opened |
| Reads the clipboard | The person did not hand it over |
| Ranks links by importance or says one is worth reading | A model's taste is not the person's |
| Deletes a starred link or one in a folder | The person said keep |
| Sends a sender's name or a chat to Readwise without a yes | Not Readwise's business by default |
| Puts the list in the system prompt | Invariant 1 |

## Ideas beyond the ask, ranked

| Rank | Idea | Why |
|---|---|---|
| 1 | **Ask about this** on a saved page, offline-ready: the page is attached to a chat | The page is already read; one tap to a question |
| 2 | Read the list aloud on a walk: "read my unread trains links" plays them in order with [Read this to me](read-to-me.md) | Turns the list into a podcast without a new feature |
| 3 | "Send Sam what I thought": after reading, **Reply to Sam** drafts a short answer in the chat it came from, asking first | Closes the loop with the person who sent it |
| 4 | Highlights in Caboose's reader, sent to Reader with the link | Reader's create call takes highlights with `parent_id` |
| 5 | A topic made into a folder: "make my heat pump links a folder" | When a matter grows from reading into doing |
| 6 | Links that came twice, from two people, shown once with both names | Common in groups; a fact, not a guess |

## Order to build

| Slice | What | Both apps |
|---|---|---|
| 1 | **Read later** in the share sheet, the page kept offline with pictures, the list in Library by date, star, remove, the 30 days with the warning row and **Left recently**, `reading_list_find` by words and meaning | Yes, together |
| 2 | Gists and topics, the trace after leaving, Library search | Yes |
| 3 | Readwise Reader: key, save, archive, state back, archive index for finding | Yes |
| 4 | Daily summary as a Timetable run | Yes |
| 5 | Seen in your chats | Android |
| 6 | Folders and People | Yes |

Each slice has shared test vectors: invented pages with pictures, a stand-in Readwise that answers as the docs say, and a clock moved forward for leaving.

## Open questions

1. **30 days for an unread link, no setting?** Recommended: yes. One rule, said in the warning row; a star keeps anything.
2. **Keep a one-line trace for a year after a link leaves, without Readwise?** Recommended: yes. It costs a few hundred bytes and answers "that link about X" months later.
3. **Readwise by a pasted key, or by the Readwise MCP sign-in already in the parked catalog?** Recommended: the key for the list, because it needs no model in the loop and the calls are documented. The MCP can follow for chats about one's whole Readwise library.
4. **Send who sent a link to Reader, as a note?** Recommended: no by default; a second line on the connect sheet, **Add who sent it**, off.
5. **Pull links saved in Reader elsewhere into Caboose's list?** Recommended: no. Reader is the archive and finding reaches it; the list stays what came to Caboose.
6. **Links seen in WhatsApp: offered for a tap, never saved by themselves?** Recommended: yes, because an address can act when opened.
7. **Daily summary: a notice at 07:30 by default, not in Your turn?** Recommended: yes. Reading is not something the person owes anyone.
8. **Pictures on an unmetered network only, text on any?** Recommended: yes, and at once when the page is opened.
9. **Topics shown from 8 links, at most 7 topics?** Recommended: yes, both fixed.
10. **Readwise or nothing as the archive, or Nowledge Mem's Library too?** Recommended: Readwise only for now; Mem is for what the person knows, not what they meant to read.
11. **Where in the app: Library, or a tab of its own?** Recommended: Library, beside Folders and People. No new tab.

## Sources

| # | Source | Read |
|---|---|---|
| 1 | [Readwise API, authentication and highlights](https://readwise.io/api_deets) | 18 December 2026 |
| 2 | [Readwise Reader API](https://readwise.io/reader_api) | 18 December 2026 |
