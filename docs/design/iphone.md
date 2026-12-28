---
type: Design
title: Caboose on iPhone
description: What the iPhone app holds and what it does not yet, what iOS does not allow and what takes its place, the screens, and how the look meets iOS conventions.
status: draft
tags: [design, ios, ux]
---

# Caboose on iPhone

The same assistant on the same kind of server, in a native app of its own. [Design foundations](foundations.md) holds for both apps. This page says where the iPhone differs. The choice of SwiftUI is in [the decision record](../adr/0005-the-iphone-app-is-native-swiftui.md), and how to build it in [build the iPhone app](../contribution/iphone-app.md).

One rule settles most questions: **the frame is Apple's, the content is ours.** Bars, sheets, the back gesture and permission questions are the ones every iPhone app has. Inside them the thread, the track, the gate and the type are Caboose.

## What is built

| Part | Built | Not built |
|---|---|---|
| Setup | A first page that asks whether there is an AI server: OpenRouter for who has none, Roundhouse, a computer at home, an AI plan, an example, an address. A question for the chat model only when the server has several and no `auto` | |
| Chat | Streaming, Stop, markdown, a stable prompt prefix, Try again, Regenerate, Ask another model, Copy, Read aloud, four photos and four files per message, why a service said no, what an answer cost, a message that waits for the server, an answer that goes on after leaving, [cards and charts](../usage/rich-chat.md#cards), [documents with versions](../usage/documents.md#on-iphone), [attached files](../usage/chat.md#on-iphone), [a long chat that goes on](../usage/long-chats.md) | |
| History | On the phone, grouped by day, search in titles, messages and documents, pin, delete with Undo, [Files](../usage/library.md#on-iphone), [backups](../usage/backup-and-restore.md#on-iphone) by themselves to a folder or Google Drive, in a file that the Android app opens too |  |
| Models | One model per job from the server's list. A job without a model is not shown. Second opinion is empty until a person sets it. [More than one server](../usage/model-servers.md#on-iphone), and a server of its own for any job | Paths that are not the usual ones |
| Tools | Web search, page reading, memory, pictures, calendar event, reading the calendar, reading contacts, search in past chats, search services, MCP servers, [mail](../usage/email.md#on-iphone), reminder, alarm, timer, a way or a search in Apple Maps, [scripts that calculate](../architecture/code-on-iphone.md), [Nowledge Mem](../architecture/memory-source.md#on-iphone) | |
| Folders | [One page for a repair or a claim](../usage/folders.md) from the mails about it, with the next step, numbers and a timeline. It follows new mails, also in the background, keeps what you correct, reminds of what is due, writes the mail that asks for news, keeps the papers of its mails and those you add, becomes one PDF to share, and any chat can ask it or tell it something, also in Live. [Trips](../usage/folders.md#a-trip) by themselves, with the calendar. A line under an answer that read its mails offers one, and **Ask about this** begins a chat about it | Papers in your Drive |
| Approvals | Allow once, Always for this tool, Not now, Auto mode, [from a notification](../usage/chat.md#on-iphone) | |
| Temporary chat | A button in the bar of a chat that has not started | |
| Sharing to Caboose | Text, one link, up to four pictures and files, as a draft | |
| Timetable | [Scheduled runs](../usage/timetable.md#on-iphone) from a sentence, with the last runs, a notification at the time, a start by iOS and one by Shortcuts | Snooze, Preview |
| Siri and Shortcuts | Ask Caboose, New chat, Open the last chat, Start Live, New temporary chat, Run from the timetable | Running a Shortcut from a chat |
| Widget, Control Center and Lock Screen | [New chat, Live and the last chat](../usage/home-widget.md#on-iphone) | The next run |
| Live | Record, transcribe, answer, speak, with the turntable and captions. [Listening](../architecture/speech.md#the-iphone-listens) and speaking on the iPhone itself where the server cannot. [The camera](../usage/live-vision.md#on-iphone), and [going on with the screen off](../usage/chat.md#live-on-iphone) | Mute on the Lock Screen |

## Compared with Android

Read on 13 December 2026 from the log and the usage pages. What is not there yet stands in [Still missing](#still-missing).

| Android has | On iPhone | |
|---|---|---|
| A first page that asks whether there is an AI server, sign-in with OpenRouter, known plans, an example chat | The same, without a link to a page that sells credit | Built |
| A card that says why a service said no, and what an answer cost | The same. It never says where to buy credit | Built |
| A ChatGPT plan: **Continue with ChatGPT**, the page that says first that Plus or Pro is needed, **Using ChatGPT plan** with **Manage usage**, the cards for a plan that is used up, not covered, busy or signed out, several accounts | The same, in the sign-in sheet of iOS. **Manage usage** only opens the usage page of ChatGPT, and nothing links to buying a plan. An attempt is not kept when iOS ends the app. Live asks how Caboose should listen, because there is no microphone button | Built |
| Lemonade, Ollama and LM Studio by name, a question to Ollama before it cuts a long chat | The same | Built |
| Starting a model before the message | [The same](../architecture/own-computer.md#on-iphone), for the start of the model. The front of the prompt is not read early | Built |
| Photos turned upright, and a line when a server cannot edit photos | The same. Photos carry no place | Built |
| Changing a photo or a picture of the chat, by an edit or a new drawing | The same [rules](../architecture/queue-and-ladder.md#changing-an-image-on-iphone) | Built |
| More than one server, and a server of its own for a job | [The same](../usage/model-servers.md#on-iphone), without paths of one's own | Built |
| Ask another model, and a model set for second opinions | The same, also on another server. The list does not put the model asked last time first, and nothing offers to always ask it | Built |
| Documents that an answer writes, with changes, checklists, versions, Share, Save and Print | The same for text, tables, charts and [web pages](../architecture/locked-page.md#on-iphone), with pictures of the chat | Built |
| Documents, attached files and pictures in Library, with Open chat, Share and Delete, for one or several, and Turn | The same under Files | Built |
| Mail: search, read, draft and send, with several mailboxes | [The same](../usage/email.md#on-iphone) with an app password, where the mail servers are looked up. No Outlook and Microsoft 365, rules, reminders or codes | Built |
| Folders that gather the mails about one matter | The same [rules](../architecture/folders.md#on-iphone), over the chats instead of in Library | Built, without a paper from a bill and the Drive |
| A letter that says what it wants and by when | The same [rules](../architecture/letters.md#on-iphone), with notifications in the place of reminders in the Timetable | Built |
| Where am I, how far is it, and tell me when I am near | The same, with [a notification that iOS sends](location.md#tell-me-when-i-am-near-on-iphone) in the place of a notice that stays | Built |
| Attached files: PDF, Word, Excel, OpenDocument text, RTF, web pages and text | The same | Built |
| Pages that are pictures, read by a chat model that sees | Read by the iPhone itself, with any chat model. Up to three pages without words go as pictures to a model that sees | Built |
| Long pasted text as a card | The same | Built |
| What tools found stays in the chat for the next question, with a new paragraph after a tool | The same | Built |
| What was said in past chats is found by words, by meaning and by time, with the way to the chat | The same | Built |
| [Tap to copy](tap-to-copy.md): exact strings in an answer are chips that a tap copies, a hold opens a sheet with rows from the phone's detector | The same, with a note over the text box after a copy and rows from `NSDataDetector`. Add to calendar opens the event editor of iOS, which needs no calendar access | Built |
| A long web page in parts, with its headings and a search in it | The same. A page that its scripts draw is [loaded unseen](../architecture/browser-lane.md#on-iphone) and read too | Built |
| The browser that the agent uses with the user's sign-ins | [The same](../usage/browser.md) in WKWebView, with its own cookie jar kept out of backups, Settings Private tasks, signed-in site list with Sign out and Clear all sign-ins, private tasks with no saved sign-ins kept after, pages read in the source line under the answer, and several tasks side by side with their own pages, a switcher and Stop all | Built |
| Summary of a long chat, a window that is learned from a refusal | The same [rules](../architecture/context-engine.md#on-iphone) | Built |
| Messages that wait for the server | The same, see [my own computer on iPhone](iphone-home-computer.md#the-message-that-waits) | Built |
| Another server that stands in while one's own computer is away | [The same question](../usage/own-computer.md#on-iphone), asked once | Built |
| Tools that a message needs, found by a decision model | The same [questions](../architecture/context-engine.md#which-tools-a-chat-carries), only where a chat lacks a tool | Built |
| Cards, charts, a table as a chart, sharing a chart as a picture | The same, from the same [rules](../architecture/generative-ui.md). | Built |
| Several pictures from one request | [The same](../usage/rich-chat.md#several-images-at-once), without Retry for a single one | Built |
| A search or a picture that the model left out | The same [rules](no-modes.md#on-iphone) | Built |
| Codes and passwords are not saved with an answer, a dead link is its name, faults in plain words | The same | Built |
| Skills: saved from a chat, written, opened from a file, with versions | The same [files](../architecture/skills.md#on-iphone), without scripts, test runs and suggestions from use | Built |
| Backup and restore with a passphrase, every week by itself, to a folder or Google Drive | The same file and [rules](../architecture/drive-backup.md#on-iphone). Weekly only, at a time that iOS picks, and no key made by the app | Built |
| Research with a plan that a person starts, and a report with numbered sources | The same [rules](../architecture/research-and-subagents.md#on-iphone), with a pause when iOS ends it | Built |
| A job in parts (`delegate`), with the list, stop, folded line and shared cases | The same [rules](../architecture/research-and-subagents.md#on-iphone), read only and without the browser | Built |
| Read-only contacts lookup (`contacts_read`) | Same schema, relation matching, 10-entry cap and `contacts.json` cases, plus iOS 18 limited access | Built |
| Scheduled runs with a list, the last runs and the tools of each | The same [rules](../architecture/scheduling.md#on-iphone), with a notification at the time instead of an exact start | Built |
| The phone listens by itself when the server cannot, or when the person wants it | The same model and [rules](../architecture/speech.md#the-iphone-listens), in Live. The keyboard has the dictation key | Built |
| Nowledge Mem in the place of the memory of the phone, its skills, and chats that go there | The same [rules](../architecture/memory-source.md#on-iphone). A memory named in Working Memory is not opened with a tap | Built |
| Report a problem or a wish, Report this answer | The same [page](report-a-problem.md), from the last row of Settings and under More below an answer or a picture. A mail draft holds no picture, sharing does | Built |

| Android has | Why it makes no sense here |
|---|---|
| Screen control, the overlay with Stop | No iPhone app may use another app |
| Reply help in other chat apps, the private message check before a reply | No app reads the notifications of another. The share sheet is the way in |
| Calls: a card after a missed call, notes for a caller | No app sees calls |
| SMS that Caboose sends by itself | iOS sends only what the user sends from its own sheet |
| Widget with a text field, skill icons on the home screen | Widgets have no text field. Siri, Shortcuts and a button in a widget do this |
| A permanent notice while work goes on | iOS has no such service. A Live Activity is the nearest thing |
| Rail, sidebar, two panes, shortcuts for a keyboard | The app is for iPhone. They are for an iPad version |
| Two builds, one for the store and one with everything | There is one way to an iPhone, the App Store. What its rules do not allow is left out |
| The Python download | Apple forbids downloading code that changes what an app does. [JavaScript](../architecture/code-on-iphone.md) is in iOS and calculates without one |

## Still missing

Nothing that Android has, that the iPhone could have and that a person would miss. Smaller differences stand in the rows above.

What no iPhone app can have is in [What iOS does not allow](#what-ios-does-not-allow).

## What iOS does not allow

| On Android | On iPhone | What takes its place |
|---|---|---|
| Use other apps through accessibility | Not possible for any app | App Intents: Caboose offers its own actions to Siri and Shortcuts, and runs a Shortcut the user names |
| Read notifications, draft and send replies in other chat apps | Not possible | Share extension: share a message to Caboose, ask for a reply and copy it |
| Send an SMS, or reply by itself | Only a message sheet that the user sends | The message sheet with the draft filled in |
| A card after a missed call, a note while someone rings | No app sees calls or the call log | Nothing. The feature is not offered |
| Scheduled runs at a set time | Background time is short and the system picks the moment | A notification at the time, whose tap runs it. A Shortcuts automation starts it without a tap |
| Live with the screen off | Allowed only while sound plays or records | Audio background mode with a Live Activity that shows ON AIR |
| Home screen widget with text entry | Widgets have buttons but no text field | Widget and Control Center buttons that open a new chat or Live |
| Alarms and timers in the clock app | The clock app takes no orders | AlarmKit: Caboose sets its own alarm, which rings through Silent mode |
| Calendar editor of another app | EventKit | Caboose writes the event itself after the approval. Access that can only add is enough for it, and reading asks for full access |

## An answer after leaving

An answer goes on after Caboose is left, with longer work that iOS shows in a Live Activity, and half a minute where there is none. How it is built is in [answers without a screen](../architecture/background-answers.md#on-iphone).

The simulator has no longer work. This is not proven until a real iPhone has run it:

| Open | What we do until then |
|---|---|
| Whether iOS shows the Live Activity while Caboose is still open | Ask only for an answer that has run for some seconds |
| Whether turning off Background App Refresh also turns off longer work | Keep the half minute, which needs no setting |
| How long iOS lets it run, and how soon it ends work whose progress stands still, such as a model that thinks or an approval that waits | Keep the words so far and offer Go on |

## Small things

| | What it shows | Left out, and why |
|---|---|---|
| Widget and buttons | Small: **New chat** over the signs of Live and the last chat. Medium: **Ask Caboose** over **Live** and **Last chat**. The same three are buttons for Control Center, the Lock Screen and the Action button. Each opens the app | The next run, a grey Live and the name of the last chat. The widget would have to read the chats and the server for them, and its words can be read on a locked phone. Without models for Live the app says so after the tap |
| Several files | **Select** in the bar of Files, then a circle on every file, how many are chosen, **All**, and **Share** and **Delete** at the foot. **Select** is also in the menu of a file. Undo brings all of them back | The same in the search of Chats, whose rows are chats as well. Open chat for a choice of one, which its menu has |
| Turning a picture | **Turn** beside Delete and Share over an open picture. Each tap is a quarter to the right and stays | Undo, because three more taps are the way back. The left, for the same reason |
| An approval from its notification | "Caboose needs your OK", and once the iPhone is unlocked what it is about, with **Allow once** and **Not now**. The app stays closed and the answer goes on | Always for this tool, which Android leaves out too. The question itself where a locked iPhone would show it or nobody could read all of it. Opening the chat with the same tap when iOS has ended the app: a button either always opens the app or never, so a second notification does it |
| Several pictures from one request | Minus, "2 pictures" and plus under **Make a picture**, or a number in the request to the chat model. They stand two to a row under one line of words, each when it comes. A tap opens one with **Change this image**, Turn, Delete and Share | Retry for one that failed: a line says how many came and why, and **Draw again** draws all. Swiping from one to the next. A number on each, which VoiceOver says |
| Another server while the computer is away | Under the message that waits, once: "Ask Studio while your computer is away?", the model that would answer and that it may cost money, with **Wait for my computer** and **Ask Studio**. Then each answer says who gave it, the line over the chat says "Studio answers while your computer is away.", and Settings has a switch. A message with a photo waits when that model cannot see it, and says so | A first look at a server without a job, as Android has it: nothing goes there before a yes, so it is offered from the list it had when it was added. The model asked last time, which the iPhone does not keep. The model for second opinions takes its place when it is on that server. Live, pictures, research and scheduled runs, which stay with the server of the chats |
| Tools chosen by a decision model | Nothing new on the screen. A tool of a service that the chat does not carry is there from the first try more often, so "I cannot do that" comes less often. The server of the chats needs a decision model, and some tool has to be missing: more services than fit, or a small window | Asking when every tool is there, which is the usual case. Live, where nobody waits for it, and an answer of another model. The word lists that Android falls back on: without a decision model the chat model asks for the tool itself |
| An attachment of a mail | A question about it is enough. The step reads "Read an attachment, Lease.pdf" and the answer follows | A button for each attachment, saving one to Files, sending one, and opening them by itself. A drawing or photo without words |
| A camera in the chat | **Camera** between Photo and File. The document camera of iOS takes page after page, then one card says "All 2 pages read" | Keeping the photos, a camera of our own, and a photo of a thing as a photo: Photo takes that from the library |
| Several events with one OK | One card with every event, its weekday, its place and note, and what is there at that time. A weekday that does not fit its date is a question with the days to pick from. Each part is [put right on the card](../usage/calendar.md#put-it-right-first), and single events are ticked off. Then "2 events added to your calendar" with **Undo** | Choosing the calendar, and asking for full access only to show clashes |
| Pay a bill | A card that the app draws, a picture with a payment code for the share list, and a question afterwards, see [Pay a bill on iPhone](../usage/bills-on-iphone.md) | Picking the bank app for the person, because iOS does not allow it |
| What a letter wants | The card of Android with a head like that of a bill: **To do**, **Compare**, **Done** or **Nothing to do**. What is due first stands on top in large letters, and its sentence under it opens with a tap. **Scan a bill or letter** asks for a photo, photos or a PDF. See [What a letter wants](../usage/what-a-letter-wants.md#on-iphone) | Later on a notification, and a list of reminders: the day stands on the card, and **Done** ends it. Typing a date, because iOS has a calendar for it |
| Setup with a QR code | Nothing | All of it. Android has none either, and no server draws such a code. [The plan](hosted-providers.md#roundhouse-in-one-tap) is a connect link that the camera app of the phone reads, with a code that a Roundhouse trades for a key once. A Roundhouse has no such page yet, so a scanner could only fail |
| Nowledge Mem | A row in Services with one page: the switch, address and key, the space when there are several, Working Memory in new chats, and chats that go there. Then a card of two or three lines on an empty chat, **Save as decision** under More, and **Do not sync this chat** in Chats | A mark on each synced chat: the menu of the chat says when it went. Asking before each search in Mem: it only reads |

## Screens

```
Setup ── Welcome, Do you have an AI server?
  ├─ No, or I am not sure ── OpenRouter: cost, limit, sign-in page   pushed, then the sheet of iOS
  │    └─ I have a key ── paste it, what leaves the iPhone          pushed
  ├─ Yes, Roundhouse; Type an address ── address and key             pushed
  ├─ Yes, on my computer ── let the iPhone in, its address           pushed
  ├─ I have an AI plan already ── a plan, its key                    pushed
  ├─ Continue with ChatGPT ── what it uses, the account              pushed, then the sheet of iOS
  ├─ See an example ── a fixed chat                                  pushed
  └─ Ready ── what works with this server                            pushed
Chats ── search, Folders, Pinned / Today / This week / Earlier, Memory   root
  ├─ Folder ── next step, numbers, timeline, mails, More             pushed, also from the card in a chat
  │    └─ Mail ── its copy, at the sentence of an entry              pushed
  └─ Chat ── thread, approval, composer                              pushed, open at launch
       ├─ Live ── turntable, captions, camera, Mute, End                  full screen
       ├─ Picture ── zoom, Delete with Undo, Share                   sheet
       └─ Report this answer ── your words, what goes along, mail     sheet
Share sheet of iOS ── New draft: what is shared, Add               sheet
Settings ── server, models, tools, instructions, look, last answer   sheet
  ├─ Web search ── who answers, key and address, Save and check      pushed
  ├─ Services ── a lamp and a line for each service                  pushed
  │    ├─ Add mail ── address, app password, what Caboose may do     sheet
  │    ├─ A mailbox ── two switches, approvals, Remove               pushed
  │    ├─ Add a service ── suggestions, address, sign-in or key      sheet
  │    └─ A service ── sign-in, a level for each tool, Remove         pushed
  └─ What Caboose may do ── a level for each tool, Calendars         pushed
```

- **No tab bar.** A chat already has a composer at the thumb, and a second bar under it costs a line of text on a small phone. Chats is the root and the app opens on a new chat pushed over it, so the swipe back leads to the history, as in Messages.
- **The bar of a chat** holds Back, the title, Temporary chat while the chat is empty, and New chat.
- **The composer** holds plus, the text and one round button, and its label is `Message` at every text size and mode. The button is Live while the box is empty, Send while there is text and Stop while an answer is written. Behind the plus are **Photo**, **Camera**, **File**, **Scan a bill or letter**, **Search the web**, **Make a picture**, **Research a question** and **Connections**, at every text size, and only those that can work. **Auto mode** and **Read answers aloud** stand in the chat menu (three dots) in the bar. Nobody has to pick a search or a picture: Caboose [finds that in the words](no-modes.md#on-iphone). Nothing stands over the box until one of them is on. Then its button stands there and one tap turns it off. Auto mode is filled in amber and says `Auto on`, so nobody has to open anything to see that nothing asks first. Read answers aloud is green and says `Aloud on`.
- **Live is an arch**, the one shape in the app that is an entrance. Mute and End stand in the middle as a pair. A camera button makes it three when there is a camera.

## The look on iOS

| Caboose | On iPhone |
|---|---|
| Coal and paper | The grounds of Android, by the light or dark setting of the phone, or fixed in Settings. No pure black or white |
| Red `#E23A22` | The arch and lamps. Send and the main button are `#D6341D`, so that their words have 4.5 to 1. Links and destructive rows are `#FF6A54` on coal and `#B82914` on paper |
| Archivo, width 68, weight 900 | Screen titles and the Live state word, in capitals |
| Archivo, width 100 | Everything that is read, including Live answers |
| JetBrains Mono | Addresses, model names, code |
| 2px rules | In the content: under a title, around cards and fields. The bars get no rule |
| Track with ties | The steps of a turn. Closed it is one line, open it shows each stop |
| Lamps | Always beside a word |
| Own icons | SF Symbols, because they follow the text size and weight and VoiceOver knows them. The arch stays ours |
| Switches filled with the text colour | The system switch in lamp green. Its white knob would vanish on paper |

### Conventions that win over our own

- **Touch targets** are 44pt or larger, the size iOS uses.
- **Dynamic Type** scales every text, the display type too. At the accessibility sizes rows stack: the two answers of an approval stand under each other. A long approval folds to three lines with **Show more**, and its buttons stay above the composer. The New folder buttons scroll with its page so the first field stays clear, and the Chats list is inset by the search bar's height.
- **VoiceOver** reads a finished answer once and never token by token. An approval takes the focus when it appears. A step reads its name and its state.
- **Reduce Motion** stops the lamps, the turntable and the [wave](live-wave.md) in it. The level then shows as a bar below.
- **Sheets** are the system's, with the swipe down. Swiping an approval away in Live means Not now.
- **Nothing shows through.** Bars are paper or coal, not glass, so a title never stands on the words that scroll under it. What iOS would put into a menu or an alert is a small sheet of our own, as high as its rows: what can be done with an answer or a chat, a question before something is deleted, a choice in Settings. The search field is our own too, at the thumb, because the one of iOS has pale words that do not grow with the text.
- **Contrast**: every text has at least 4.5 to 1 on what is behind it, light and dark, the placeholder and the label of a button too. With Increase Contrast it is 7 to 1, and every line has 3 to 1. The edge round what can be tapped always has it. `InkTests` measures the colours.
- **Back to the end**: a round button over the thread at the bottom right, above the composer and a message that passes, while the end is out of sight. Its surface and edge keep it legible over words, the composer keeps its height, and the thread leaves room below its last line for it.
- **Wide tables and code**: they scroll sideways. An edge with more behind it fades, with an arrow beside the first line.
- **Keyboard**: the thread scrolls with it and a drag puts it away.

## What is saved with an answer

The steps under an answer are stored in the database of the app, which is in no backup of the iPhone. `Kept` is the only way in, and it follows the rules in [context engine](../architecture/context-engine.md#what-is-not-kept). What the model is sent again follows the same rules. Both apps run the cases in `kept.json` and `kept-asked.json`.

| From | Saved |
|---|---|
| Any tool of a connected server, what it was asked and what it said | Without codes, passwords, keys and the addresses of sign-in links. It may be a mailbox or a password store, and nothing says which |
| Mail: what was searched and read, drafted and sent | The same, because strangers write it |
| The tools of the app: web, memory, calendar, reminders, alarms, pictures | As it was, without private keys and the tokens of well-known services |
| Where the user is, the text of another app, the state of the phone | No tool on iPhone reads these. A test fails for a new tool until somebody decides what may stay of it |

The words of the chat are never changed. What earlier versions saved is gone over once, at the first start after an update whose rules find more. Rules find most secrets and not all: a password in plain words can stay.

## Approval

The card is the one from Android: an amber frame, a lamp, what will happen in one line, then Not now and Allow once side by side and Always for this tool below. A call whose arguments do not fit its tool is returned to the model as an error before the card, so it never asks. iOS adds its own question the first time a tool needs the calendar, reminders or alarms. It comes after the approval, so the user knows what it is for. Reading the calendar has no card of its own: it changes nothing, and the question of iOS is the consent. When iOS access was refused, the receipt says so and has **Open Settings**, which opens the page of Caboose there. It does not look like an answer. Only a no counts as a refusal, and a timer starts after the question is answered.

## Words

The same as on Android: "server", short sentences, no emoji. "This phone" becomes "this iPhone" only where the place of storage matters. The rules are in [plain words](plain-words.md), and these are kept in code:

| Rule | How |
|---|---|
| The words of an exception never reach a screen | `Told` marks the errors whose words were written for a person. Every other one gets the line of the screen it happens on |
| A server is quoted only with a sentence | `Reason` drops a page, JSON, the text of an exception and the names of fields. A refusal about credit is never quoted, because it often asks to buy more |
| A tool of a connected server that fails | The step says "It did not work." The model reads the reason and answers with it |
| Which model wrote an answer | The line under it has the name and the cost. When the server chose another model than the one asked for, **Who wrote this** under More says so. An added answer has the name of the model that was asked above it |
| A model name | Only one that a person chose or the server stated is sent. When there is none, the app asks for it and sends nothing |
| Tokens | Counted in one place, the last answer in Settings |
