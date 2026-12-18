---
type: Design
title: Moving between chats
description: What back does inside a chat on Android, where the list of chats lives, how to switch chats quickly, what happens to an empty or temporary chat on back, how folder chats and Live fit, and what the iPhone keeps. One recommendation, two alternatives, sources, tests and accessibility.
status: draft
tags: [design, ux, navigation, chat, history, android, ios, accessibility]
---

# Moving between chats

**Recommendation: option A, the list under the chat.** On Android the Chat tab becomes two levels deep: a list of chats at the bottom, and the open chat above it. The app still opens on a new chat, but back from any chat leads to the list, with the predictive back preview showing the list, and only back from the list leaves Caboose. The chat bar's menu icon becomes an arrow to **Chats**. The list moves out of Library into the Chat tab, and Library keeps Memory and Files. This is what the iPhone app already does, so both apps end up with one model.

A mock of the recommended flow, light and dark, at the normal and the largest text size, was made for review and is not in the repository yet.

## The question

The owner, on Android: "When I am in a chat I keep using the back gesture expecting to get a list of chats, but end up exiting the app entirely. Does Caboose try to force people into a single conversation, or feel like it?"

**Short answer.** Caboose does not keep people in one chat: every chat is kept, listed, pinned, searchable and reachable from folders. But on an Android phone it feels like it does, for four reasons:

1. The app opens on a chat, and back from any chat leaves the app. No path ever shows a list on the way out.
2. The list is called **History** and is the first tab of a screen called **Library**, next to Memory and Files. Nothing on the Chat tab says "your chats".
3. The menu icon in the chat bar looks like it opens a drawer, but it switches to the Library tab, which comes back on whichever of its tabs was open last.
4. Opening a chat from Library, Timetable, a folder or a notice pops everything under it, so back from that chat also leaves the app.

On iPhone none of this holds: Chats is the root, a chat is pushed over it, and the swipe back leads to the list.

## What exists today

### Android, phone (navigation bar)

| Step | What happens | Where |
|---|---|---|
| Start | `NavHost` starts at `chat`. It is the bottom of the stack | `MainActivity.kt:407` |
| First screen | A new, unsaved chat, unless Android restored the last one or a message still waits to be sent | `ui/Vms.kt:684-690` |
| Chat bar | Menu icon "Conversations", the title, Temporary, details, New chat, Settings | `ui/Chat.kt:805-809` |
| Menu icon | `goDest(Dest.Library)`, a tab switch, only with the bar | `MainActivity.kt:408`, `:282-287` |
| Library | Tabs History, Memory, Files. The picked tab is saved and restored | `ui/Library.kt:113-114` |
| History | Folders shelf, then Pinned, Today, This week, Earlier | `ui/Library.kt:228-238` |
| Tap a chat | `chat.open(id)` then `goChat()`, which pops back to `chat` | `ui/Library.kt:190`, `MainActivity.kt:280`, `:418` |
| Back in a chat | No handler, nothing under `chat`: the system takes it, with the back-to-home animation | `AndroidManifest.xml:57` |
| Back on Library, Timetable, Tools | Pops to `chat` | `MainActivity.kt:285` |
| Chat from Timetable, a folder's Ask, a notice | `goChat()`: the stack is `chat` only, back leaves | `MainActivity.kt:321`, `:426-430`, `:434` |
| Live | Back ends the talk and returns to the chat it came from | `ui/Live.kt:207`, `MainActivity.kt:252` |
| Bottom bar | Chat, Library, Live (arch), Timetable, Tools | `ui/NavBar.kt:29-31` |

```
today, phone
  [launcher] ── open ──> Chat (new chat)
                           │ back
                           v
                        [launcher]
  Chat ── menu icon ──> Library: History ── tap a chat ──> Chat ── back ──> [launcher]
```

On a wide screen the sidebar already lists the chats beside the open one (`ui/Sidebar.kt:34`), and Ctrl K opens a palette that finds chats (`ui/Shortcuts.kt:22`). Neither is on a phone.

### iPhone

| Step | What happens | Where |
|---|---|---|
| Root | `NavigationStack` with `ChatsView` as root | `App/CabooseApp.swift:376-377` |
| Start | A new chat pushed over Chats, or the chat whose message waits | `App/CabooseApp.swift:188-190` |
| Chats | Title, Your turn, Memory, Files, Timetable, folders, Pinned, Today, This week, Earlier, search, New chat | `UI/ChatsView.swift:47-106` |
| Open a chat | Other chats leave the path, a folder stays under it | `App/CabooseApp.swift:194-201` |
| Back | The standard back button and the edge swipe lead to Chats | system |
| Leaving a temporary chat | It closes and is gone | `App/CabooseApp.swift:183-187` |

The plan of record is in [Caboose on iPhone](iphone.md#screens): "Chats is the root and the app opens on a new chat pushed over it, so the swipe back leads to the history, as in Messages."

## What people expect

### The platforms

| Source | What it says | For Caboose |
|---|---|---|
| [Android, principles of navigation](https://developer.android.com/guide/navigation/principles) | Every app has a fixed start destination: "the first screen the user sees when they launch your app" and "the last screen the user sees when they return to the launcher after pressing the Back button". Up never leaves the app; Back from the start destination does | The screen before leaving should be the list, not a chat |
| Same page, deep links | A deep link builds a "synthetic back stack" of the start destination and the target, and "must be realistic" | A chat opened from a notice gets the list under it |
| [Android, list-detail](https://developer.android.com/develop/ui/compose/layouts/adaptive/list-detail) | On a single pane, back from the detail "will return you directly to the email list pane". With both panes in view back may leave | Phone: back to the list. Wide screen with the sidebar: back may leave, as now |
| [Android, predictive back](https://developer.android.com/guide/navigation/custom-back/predictive-back-gesture) | Navigation Compose pops destinations itself; when the stack is at its root the system plays back-to-home. Do not hold back callbacks for logic or logging | Put the list in the back stack and let `NavHost` preview it. No custom handler, no "press back again to exit" |
| [Android, predictive back design](https://developer.android.com/design/ui/mobile/guides/patterns/predictive-back) | The preview shows where back leads before the person lets go, so the person can cancel | With option A the person sees the list come; today they see the home screen |
| [Apple HIG, toolbars](https://developer.apple.com/design/human-interface-guidelines/toolbars) | "Use the standard Back and Close buttons. People know that the standard Back button lets them retrace their steps through a hierarchy" | The iPhone keeps the standard back to Chats |
| [Apple HIG, gestures](https://developer.apple.com/design/human-interface-guidelines/gestures) | Apps offer the side swipe as a shortcut "while continuing to provide the Back button". "Avoid using a familiar gesture like tap or swipe to perform an action that's unique to your app" | No swipe between chats, which would fight the back swipe |
| [Apple HIG, tab bars](https://developer.apple.com/design/human-interface-guidelines/tab-bars) | Tabs switch sections "while preserving the current navigation state within each section" | The Chat tab keeps list or chat when another tab is visited |

### Comparable apps

| App | Back or swipe back inside a chat | Source |
|---|---|---|
| ChatGPT, Android | Leaves the app. A feature request of 9 February 2025 asks for "First Back swipe: return to the chat list"; another user confirms in June 2025, with no answer from OpenAI | [OpenAI community](https://community.openai.com/t/improving-navigation-in-the-chatgpt-mobile-app-android/1116321) |
| ChatGPT, both | Recent chats are in a sidebar opened by the menu icon; the newer design reaches it from **Home** in a tab bar | [OpenAI help](https://help.openai.com/en/articles/20001723) |
| Claude, Android | November 2026 redesign: a bottom bar in place of the side menu; past chats from a button in the top corner. The review notes predictive back plays an animation but "doesn't show a preview of the previous screen". What back leads to is not stated | [Android Headlines](https://www.androidheadlines.com/?p=1326194) |
| Gemini, Android | Back from the overlay ends it, and the next call starts fresh; back in a temporary chat loses it. Back in the full app: not confirmed | Search results summarising Android Authority, not read in full |
| Telegram, Android | Back leaves the chat for the chat list; the first back hides the keyboard. A case where back could not leave a chat was filed and fixed as a bug | [Telegram bug tracker](https://bugs.telegram.org/c/61492) |
| WhatsApp | Not confirmed from a source read for this page | none |
| Perplexity | Not confirmed from a source read for this page | none |

The pattern: messaging apps put the list at the start and back goes to it. AI chat apps open on a new chat and hide the list behind a menu, and people complain about exactly what the owner hit. That is the gap to close.

## Options

| | A. The list under the chat (recommended) | B. Back opens a drawer of chats | C. The Chat tab opens on the list |
|---|---|---|---|
| App opens on | A new chat, as now | A new chat | The list of chats |
| Back in a chat | The list, with its preview | Opens a drawer; back again leaves | The list |
| Back on the list | Leaves Caboose | (drawer open) closes it, then leaves | Leaves Caboose |
| Type at once after opening | Yes | Yes | One tap on New chat first |
| Matches Android guidance | Yes: start destination is the list, the chat is pushed, like a deep link | No: back opens something that was never there, and the preview shows nothing useful | Yes |
| Matches the iPhone app | Yes, already built there | No | No: the iPhone opens on a chat |
| Cost | Move History into the Chat tab, one more route, change `goChat` | A drawer, a custom back handler, the preview lost | As A, plus a slower start |

**Why A.** It puts the list exactly where back leads, uses Navigation Compose's own back stack so predictive back previews the list with no code of ours, keeps the quick start on a new chat that AI apps rely on, and is the iPhone's model already. B makes back do something it did not undo, which both platforms advise against. C is simple but adds a tap before the first message every time.

## The recommended behaviour

### Back

| Where | Back leads to | Preview |
|---|---|---|
| A chat | Chats | The list slides in behind the chat |
| A chat opened from a folder (Ask about this) | That folder | The folder page |
| A chat opened from Timetable or Your turn | Chats | The list |
| A chat opened from a notice, a widget, a shortcut or Share | Chats, built under it | The list |
| Chats | Leaves Caboose | Back to home, by the system |
| Library, Timetable, Tools | Chat tab, as it was left (list or chat) | That screen |
| A sheet, a menu, the keyboard, a picked file | Closes that first | As now |
| Live | Ends the talk, as now, and returns where it came from | As now |

The Chat tab keeps its own state: leaving it on a chat and coming back from Tools shows that chat. Tapping **Chat** while already on the Chat tab goes to the list, the same as back.

### Names and the bar

- The tab stays **Chat**. Its root screen is titled **Chats**.
- The chat bar's leading icon becomes an arrow. Its name for a screen reader is "Back to chats". Up and back do the same thing.
- **Library** keeps Memory and Files and loses History, as it already does beside the sidebar (`history = false`).

### The list of chats

What History shows today, moved: search at the top, folders, Pinned, Today, This week, Earlier, with Pin and Delete with Undo on each row. A **New chat** button stands at the top right, where the chat has its own. The row of the chat just left is marked for a moment, and focus lands on it.

### Switching quickly

| Way | Verdict |
|---|---|
| Back, then tap a row | The main way, two steps |
| Tap Chat again in a chat | Same list, for one hand without the edge swipe |
| Search at the top of the list | Kept, finds titles, messages and documents |
| Pin | Kept, pinned chats stay on top |
| Ctrl K palette, sidebar on wide screens | Kept as they are |
| A swipe sideways between recent chats | No: it fights the back swipe and tables and code that scroll sideways, and it is a gesture only Caboose has |
| A long press on the Chat tab with recent chats | Not now. It is hidden, and a screen reader needs a custom action. Look again once option A is used |

### An empty new chat

Nothing is stored until the first message, so back from an empty new chat goes to the list and no row appears for it. Text typed but not sent is kept as the draft of the next new chat, as now ([chat](../usage/chat.md)). The app opening on a new chat makes no row either.

### A temporary chat

Today a temporary chat ends when another chat starts or the app closes, and on iPhone as soon as it is left. With back leading to the list, one stray swipe would lose it. Proposed: a temporary chat with messages stays in memory while the person looks at the list, shown as one dashed row on top, "Temporary chat, not saved". It ends, as now, when another chat or a new chat opens or the app is closed. Nothing is written to the database.

### Folders and Live

- A folder's **Ask about this** pushes the chat over the folder page, and back returns to the folder, as the iPhone does.
- The list keeps the folders shelf on top, as History does now.
- Live is not a chat in the list. It is a full screen over wherever it was opened, and its End and back behave as now.

### Wide screens

With the sidebar beside the chat (Expanded) the list is already in view, so back from a chat leaves the app, as the list-detail guidance allows. With the rail (Medium) the Chat tab works as on a phone.

### iPhone

The iPhone already does A. To match:

- Keep a temporary chat with messages while Chats is shown, with the same dashed row.
- Mark the row of the chat just left, and give it focus.
- Nothing else: the standard back button and the edge swipe stay as they are.

## Edge cases

| Case | Behaviour |
|---|---|
| An answer is still being written | Back goes to the list, the answer goes on, and its row shows it is writing. As now when a chat is left |
| A message waits to be sent at start | The app opens on that chat, with the list under it |
| Offline, or no server | Same navigation. The list is on the phone |
| Nothing set up | Setup has no list under it, as now |
| No chats yet | The list says "No chats yet" with New chat |
| A deleted chat from an old notice | The list, with "That chat was deleted." |
| Back while the keyboard is up | Closes the keyboard first, as Android does |
| Three-button navigation | The back button does the same, without a preview |

## Accessibility and text size

| Need | How |
|---|---|
| TalkBack back | The global back action and the arrow both go to the list. The arrow says "Back to chats" |
| Focus on return | Lands on the row of the chat just left, not on the top of the list |
| VoiceOver | The standard back button reads "Chats, Back button". The two-finger scrub goes back |
| Largest text | The arrow keeps 48 dp. Titles in the list wrap to two lines. The marked row uses a solid surface and a 4 dp bar at its start, never colour alone |
| Light and dark | The marked row uses `surface-2` and the text colour, contrast measured in both |
| Reduce motion | The preview still works, it is the system's |

## Tests

| App | Test |
|---|---|
| Android | Navigation test with a test controller: start gives `chats` then `chat`; back from `chat` gives `chats`; back from `chats` empties the stack |
| Android | A notice, a widget and Share each build `chats` under `chat` |
| Android | A folder's Ask leaves the folder under the chat; back returns to it |
| Android | Back from an empty new chat adds no row; a typed draft comes back in the next new chat |
| Android | A temporary chat survives back to the list and ends when another chat opens |
| Android | Tapping Chat in a chat goes to the list; the Chat tab keeps its state across other tabs |
| Android | `SpokenUiTest`: the arrow's name and focus on the row just left |
| iPhone | `Router` test: a temporary chat stays until another chat opens; a folder stays under its chat |
| iPhone | UI test: swipe back and the back button lead to Chats, with focus on the row |
| Both | Screenshots of chat, preview and list, light and dark, normal and largest text |

## Open questions

| Question | Recommended answer |
|---|---|
| Should the app open on the list instead of a new chat (option C)? | No. A new chat with the list under it keeps the fast start, and one back shows the list |
| Should the tab be renamed **Chats**? | No. The tab is still where one chats; the list's title says Chats |
| Should back on the list ask "Press back again to exit"? | No. Both platforms treat leaving from the start as normal, and it costs everyone a second press |
| Keep a temporary chat while the list is shown? | Yes, in memory only, with one dashed row, until another chat opens |
| A long press on the Chat tab with recent chats? | Not now. Look again after A is in use |
| Should an empty new chat list the last few chats? | No. The list is one back away, and the empty chat keeps its starters |
| Should back in Live leave the talk going instead of ending it? | Not in this change. Live has its own page |
