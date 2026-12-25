---
type: Guide
title: System surfaces
description: Share target, text selection, Quick Settings tiles and links that open Caboose from outside the app.
status: stable
tags: [android, share, tiles]
---

# System surfaces

| Surface | Entry | Result |
|---|---|---|
| Share sheet | "Caboose" for text, links, images and [documents](chat.md#documents) | A new chat with the shared content as a draft. A link brings the title of its page |
| Text selection | "Ask Caboose", "Summarise", "Keep in About me" | A new chat whose draft is the selection, with "Summarise this:" or "Remember this:" in front for the last two |
| Quick Settings tile | Ask Caboose | A new chat with the keyboard up |
| Quick Settings tile | Live | The Live screen. The tile is grey when the server has no models for it |
| Home-screen widget | See [Home-screen widget](home-widget.md) | Next run, new chat, Live |
| Holding the icon of Caboose | New chat | A new chat with the keyboard up |
| | New temporary chat | A [temporary chat](temporary-chat.md) with the keyboard up |
| | Talk to Caboose | The Live screen. Not there when the server has no models for it, and grey if you dragged it to the home screen |
| | Search my chats | The search in Library, or over the list of chats on a wide screen |
| Icon of a skill | See [Skills](skills.md#put-one-on-the-home-screen) | A new chat with the skill loaded |
| Links | `is.roundhouse.caboose://timetable`, `is.roundhouse.caboose://live`, `is.roundhouse.caboose://temporary`, `is.roundhouse.caboose://search`, `app://library` | The matching screen |

The draft is never sent for you. You read it, edit it and press send. What you share opens in a new chat. A message that already waits there stays, and what you share comes after it. What was written in a [temporary chat](temporary-chat.md) ends with that chat.

A file picker or the camera that was still open in Caboose closes, so that you see the place you asked for.

A very long text goes as a [card](chat.md#long-pasted-text), with the request beside it in the text box. Several files can be shared at once. Up to four go into the message, and Caboose says when some were left out. A shared image or file is copied into the app's private cache so the chat can read it after the sharing app lets go of it. The copy of a document is deleted once it is read. When a file cannot be opened, Caboose says so and the chat starts without it.

## Notifications

A tap on a notification opens what it is about.

| Notification | Opens |
|---|---|
| Scheduled run | The chat the run wrote. A run that failed opens the Timetable, which says why |
| Answer ready, Answer cut off | The chat, see [Leaving while an answer is written](chat.md#leaving-while-an-answer-is-written) |
| Writing your answer | The chat, or Caboose when there are several. **Stop** ends what is being written |
| Approval | The whole request, with Allow once and Not now |
| Caboose needs your OK | A temporary chat with a question. Caboose as you left it |
| Research | The chat that holds the plan and the report |
| Mail that matched a rule, reply reminder | That mail, read from the server when you open it |
| Mail fault | The page of that mail account, under Tools |
| Screen control | Caboose, with the chat that is doing the task |
| Caboose is browsing | Caboose. **Stop** on the notification ends the browsing |
| Caboose needs you | Caboose, to finish a step that is yours, such as a sign-in |
| Tap to finish a phone action | The app that does it, for example your calendar. Nothing is done before the tap |

A chat that was deleted since says so.

Back follows the system back gesture with its preview animation.

## On iPhone

A notification about a tool that needs your OK has [Allow once and Not now](chat.md#on-iphone).

Caboose has six actions, and [a widget and buttons for Control Center and the Lock Screen](home-widget.md#on-iphone). The actions are in the Shortcuts app under Caboose, in Spotlight and for Siri, and can be put on the Action button or into an automation.

| Action | Say | Result |
|---|---|---|
| Ask Caboose | "Ask Caboose" | Asks for the question, opens a new chat and sends it. You gave the question to the action yourself, so it does not wait as a draft |
| New chat | Nothing | Opens a new chat with the keyboard up |
| Open the last chat | Nothing | Opens the chat you used last |
| Start Live | "Start Live in Caboose" or "Talk to Caboose" | Opens Live in a new chat. On a server without the models for it the action says so |
| New temporary chat | "New temporary chat in Caboose" | Opens a [temporary chat](temporary-chat.md) |
| Run from the timetable | Nothing, it is for an automation | Starts a [scheduled run](timetable.md#on-iphone) without opening the app. The result comes as a notification, and so does the word that it needs your OK |

All but the last open the app, so every approval is on the screen as usual. Before the app is connected to a server the actions say that this comes first. Text that you selected in another app comes in through **Share** in its menu.

### Share to Caboose

Caboose is in the share sheet for text, one link, or up to four pictures and files together. Its page shows what you share. Tap the tick to keep it, then open Caboose: it is in the message box of a new chat. For shared text alone, **Summarise** or **Draft a reply** asks Caboose on your server when you open it. There is no per-sender Shortcuts automation for messages. iOS does not let a share page open the app for you.

- **Add** is never sent for you, and the share page itself does not contact your server. **Summarise** and **Draft a reply** are explicit taps that ask the server for that request.
- Share again before you open Caboose and the text is added to the same draft. Pictures are added too. A message takes four, and when there are more, Caboose says that the others were left out.
- A draft that you had started in a new chat stays, and what you shared comes after it. A temporary chat is never used for it.
- If your chat model cannot read pictures, the picture is left out and the chat says so.
- What waits is kept on this iPhone, in no backup, and is gone once the chat has it. Text over 40,000 characters is cut.
