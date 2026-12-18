---
type: Design
title: Moving between chats
description: What back does inside a chat on Android, where the list of chats lives, how to switch chats quickly, a swipe up for recent chats, what happens to an empty or temporary chat on back, what back does in Live, why chats need no sub-chats or new groups, and what the iPhone keeps. The owner's decisions, sources, tests and accessibility.
status: draft
tags: [design, ux, navigation, chat, history, android, ios, accessibility]
---

# Moving between chats

**Recommendation: option A, the list under the chat.** On Android the Chat tab becomes two levels deep: a list of chats at the bottom, and the open chat above it. The app still opens on a new chat, but back from any chat leads to the list, with the predictive back preview showing the list, and only back from the list leaves Caboose. The chat bar's menu icon becomes an arrow to **Chats**. The list moves out of Library into the Chat tab, and Library keeps Memory and Files. This is what the iPhone app already does, so both apps end up with one model.

**Decided by the owner on 18 December 2026:** the app keeps opening on a new chat, the tab keeps its name, back on the list leaves without a second press, a temporary chat stays as a row in the list, and an empty new chat shows no recent chats. See [decisions](#decisions). Also decided that day, all as recommended: a swipe up or a long press on the Chat tab for recent chats on Android, one rule for back in Live, a dot on a row for an answer not yet seen, no sub-chats, and folders and pins as the only groups. See [open questions](#open-questions).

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
| A swipe up from the Chat tab, or a long press on it, for recent chats | Yes on Android, after A, as a shortcut over the visible ways. See [a swipe up for recent chats](#a-swipe-up-for-recent-chats) |

### An empty new chat

Nothing is stored until the first message, so back from an empty new chat goes to the list and no row appears for it. Text typed but not sent is kept as the draft of the next new chat, as now ([chat](../usage/chat.md)). The app opening on a new chat makes no row either.

### A temporary chat

Today a temporary chat ends when another chat starts or the app closes, and on iPhone as soon as it is left. With back leading to the list, one stray swipe would lose it. Decided on 18 December 2026: a temporary chat with messages stays in memory while the person looks at the list, shown as one dashed row on top, "Temporary chat, not saved". It ends, as now, when another chat or a new chat opens or the app is closed. Nothing is written to the database.

### Folders and Live

- A folder's **Ask about this** pushes the chat over the folder page, and back returns to the folder, as the iPhone does.
- The list keeps the folders shelf on top, as History does now.
- Live is not a chat in the list. It is a full screen over wherever it was opened. What back does there is in [back in Live](#back-in-live).

### Wide screens

With the sidebar beside the chat (Expanded) the list is already in view, so back from a chat leaves the app, as the list-detail guidance allows. With the rail (Medium) the Chat tab works as on a phone.

### iPhone

The iPhone already does A. To match:

- Keep a temporary chat with messages while Chats is shown, with the same dashed row.
- Mark the row of the chat just left, and give it focus.
- Nothing else: the standard back button and the edge swipe stay as they are.

## Back in Live

The owner asked whether back in Live depends on its mode. Live has two ways, **Talk anytime** (a realtime model that can be spoken over) and **One at a time** (hear, think, speak in turns), chosen by a chip in Live ([realtime voice](realtime-voice.md#7-falling-back-and-mixing)). It can also have the camera on, a question that waits for an OK, and it starts either in an open chat or from the Live tab, the icon menu or the widget.

Today back runs the same `finish()` as End in every case: the talk ends, a talk from the tab is saved as a chat with "Transcript saved", and the screen returns to the chat or to the Chat tab (`ui/Live.kt:200-207`, `MainActivity.kt:252`). Home and the screen turning off keep the talk going under the ON AIR notice with Mute and End (`MainActivity.kt:113-124`).

**Recommended: one rule for both ways.** What back does depends on what is on top and on where Live came from, not on the way. A person should not have to know which way runs to know what back does, and the way can change during a talk after a failure.

| In Live | Back does |
|---|---|
| The sheet of ways is open | Closes it. The talk goes on |
| A question waits for an OK | Closes the sheet. The question still waits, and back never counts as a yes or a no |
| Talking, either way, camera on or off | Ends the talk like End. The camera goes off. What was said so far is kept |
| An answer is being spoken (Talk anytime) or thought (One at a time) | The same. The words up to that moment are kept, as End keeps them |
| Live was opened in a chat | Back to that chat, where the words already are |
| Live was opened from the tab, the icon menu or the widget | Back to Chats, with the saved talk's row marked on top, in place of "Transcript saved" |
| Home, or the screen off | Not back: the talk goes on with the ON AIR notice, as now |

Why back ends the talk and does not leave it running: Live is one full screen whose whole job is the talk, so leaving it means being done. A microphone left open behind a screen that no longer shows ON AIR would surprise people, and Home already keeps the talk going for those who want that. The predictive back preview shows the chat or the list under Live, so a back that was not meant can still be cancelled. The iPhone shows Live as a full screen cover with no back gesture, and End and the Live Activity stay as they are.

## A swipe up for recent chats

The owner asked whether a swipe up could help with switching chats.

**The system owns the bottom edge.** On Android the home and quick-switch gestures are swipes at the bottom of the screen, and "apps can't opt out of these gestures as they can with the back gesture" ([Android, gesture navigation](https://developer.android.com/develop/ui/views/touch-and-input/gestures/gesturenav)). On iPhone a swipe up on the home indicator goes home, and Apple asks apps to "avoid conflicting with gestures that access system UI" ([Apple HIG, gestures](https://developer.apple.com/design/human-interface-guidelines/gestures)). ChatGPT's Android app added a swipe up for a new chat, and a community thread titled "Android: Swipe up for New Chat is breaking scrolling screenshots" followed (seen in search results; the page refused to load).

| Where it could start | Verdict |
|---|---|
| The bottom edge | No. It belongs to the system on both phones |
| The composer, or the thread | No. The thread scrolls up and down, the composer grows and holds the keyboard, and a scrolling screenshot drags there too |
| The Chat tab in the bottom bar (Android) | Yes. The bar sits above the gesture area, a tab has no drag of its own, and the gesture starts on the very thing it is about |
| The iPhone | Nothing new. There is no tab bar, and the swipe back to Chats is the iPhone's own way. A long press on the back button shows the way back that iOS keeps |

**Recommended, Android only, after option A:**

- A drag up that starts on the Chat tab opens **Recent chats**, a sheet that follows the finger. A long press on the tab opens the same sheet, for three-button navigation and for those who do not drag.
- The sheet holds the six chats used last, newest first, with the one open now marked, and under them **Search chats** and **All chats**. A tap opens a chat. Back, a swipe down or a tap outside closes it.
- It counts only a drag that starts inside the tab and moves up at least 32 dp. A drag from the gesture area under the bar stays the system's.
- It is a shortcut, so nobody needs it: the arrow, back and a tap on Chat all reach the full list. No hint and no setting.
- TalkBack: the Chat tab gets the custom action **Recent chats**. Switch Access and a keyboard reach it the same way.
- Largest text: the sheet opens to full height and scrolls. Each row keeps 48 dp and wraps its title to two lines.
- On a rail or beside the sidebar there is no sheet, because the list is already in view or one tap away.

## Other ways to find a chat

| Idea | Verdict |
|---|---|
| Ask for it: "Open the chat about the boiler" | Yes, mostly built. **Look in past chats** already finds it and puts the title under the answer, and a tap opens it ([chat](../usage/chat.md)). With option A one chat stands over the list at a time, so back from it leads to Chats |
| A row says what happens in it: writing, an answer ready, waiting for your OK | Yes. A lamp for writing, a dot for an answer not yet seen, the count of Your turn. The person sees where to go without opening each chat |
| Search by meaning at the top of the list | Already built where the server has such a model ([finding by meaning](find-by-meaning.md)) |
| The folder's name on the row of a chat about it | Yes. One small label, and searching the folder's name finds its chats |
| A recent chat in the menu of the app icon | No. The menu already holds New chat, Temporary, Talk and Search (`surfaces/IconMenu.kt:26-30`), and a chat would push one out |
| A swipe sideways between chats | No, as above: it fights the back swipe and wide tables |

## Sub-chats and groups

**Sub-chats: no.** The parts of a job (`delegate`) are steps of one answer: they only read, they show as a short list that ticks itself off in the chat, and nobody talks to a part ([a job in parts](subtasks.md)). Making them chats would put each step in the list and give the person a second place to look. A side question is a new chat, a long chat goes on by itself ([long chats](../usage/long-chats.md)), and another view of one answer is **Ask another model**.

**Groups: folders and pins are enough.** A folder already gathers a matter, such as a repair, a claim or a trip, with its mails, papers and the chats that ask about it, and stands at the top of the list ([folders that keep themselves](dossiers.md)). Pins keep a few chats on top. Something lighter would be a lever, tags or projects to file chats into, or a model that sorts chats by topic, which would move rows by a guess and change as chats grow. Neither fits few levers or a tap, not a guess. What helps instead is the folder's name on the rows of its chats, above, so the grouping that exists is visible in the list.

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
| Android | A drag up from the Chat tab and a long press open Recent chats; a drag from the gesture area does not; the custom action **Recent chats** is on the tab |
| Android | Back in Live: a sheet closes first; a waiting question stays unanswered; a talk from the tab lands on Chats with its row marked |
| iPhone | `Router` test: a temporary chat stays until another chat opens; a folder stays under its chat |
| iPhone | UI test: swipe back and the back button lead to Chats, with focus on the row |
| Both | Screenshots of chat, preview and list, light and dark, normal and largest text |

## Decisions

Taken by the owner on 18 December 2026, from the mock.

| Question | Decision |
|---|---|
| Should the app open on the list instead of a new chat (option C)? | No. It keeps opening on a new chat, with the list under it |
| Should the tab be renamed **Chats**? | No. The tab stays **Chat**; the list's title says Chats |
| Should back on the list ask "Press back again to exit"? | No |
| Keep a temporary chat while the list is shown? | Yes, as one dashed row. Dropping it at once would be annoying |
| Should an empty new chat list the last few chats? | No |

## Open questions

Decided by the owner on 18 December 2026, all as recommended.

| Question | Decision |
|---|---|
| A swipe up or a long press on the Chat tab for recent chats? | Yes, on Android, after option A, as in [a swipe up for recent chats](#a-swipe-up-for-recent-chats). Nothing new on iPhone |
| What should back do in Live? | One rule for both ways: a sheet closes first, a waiting question is never answered, otherwise back ends the talk like End, as in [back in Live](#back-in-live) |
| A dot on a row for an answer not yet seen? | Yes. No setting |
| Sub-chats for the parts of a job? | No |
| A lighter way to group chats than folders and pins? | No. Show the folder's name on the rows of its chats instead |
