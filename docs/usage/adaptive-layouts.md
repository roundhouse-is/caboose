---
type: Guide
title: Layouts on tablets, foldables and large text
description: How the app lays out on phones, foldables, tablets and landscape, the details panel, keyboard shortcuts and large font sizes.
status: stable
tags: [layout, accessibility, tablet]
---

# Layouts on tablets, foldables and large text

The layout follows the window, not the device. It changes when you rotate, fold, unfold or resize the window. Your draft, its attachments and the open chat stay put.

| Window width | Navigation | What you see |
|---|---|---|
| Under 600 dp (phone upright, split-screen half) | Bottom bar with the Live arch | One screen at a time |
| 600 to 839 dp (unfolded foldable, small tablet, landscape phone) | Rail on the left | One screen, or a list with its detail beside it from 640 dp |
| 840 dp and wider | Sidebar on the left with New chat, Search, the five destinations and your chats | A list with its detail beside it |

A landscape phone is wide but short, so it gets the rail, never the sidebar. Live is full screen with no navigation at every size. Settings is full screen too, except beside the sidebar, which stays.

## Two panes

| Screen | List | Beside it |
|---|---|---|
| Library | About me and files | The image or file you pick. Picking does not leave Library; a document opens beside its chat |
| Timetable | The board | The run you pick: its next five times, prompt, last 20 runs and actions. Until you pick one, the run that fires next |
| Tools | Connections (`Server`, `Web search`, `Memory`, `Mail`, `Other services`, `This phone`), Skills and tool groups | The connection or tool group you pick |
| Settings | The sections, starting with the Tools row that opens the Tools tab | The section you pick |

On a phone Settings opens on that list, with the state of each section on its row, such as `Connected` or `Off`. A red lamp marks a section that needs you. Tap one to open it and use Back to return. About, the last one, holds the version, what your server offers and the figures of the last answer.

With the sidebar your chats are listed beside the chat, so back from a chat leaves the app and the **Recent chats** sheet is not offered. Library keeps About me and Files at every width; the phone **Chat** tab has the chat list above the chat. Each chat in the sidebar has a menu to pin or delete it. A deleted chat leaves the list at once, and **Undo** brings it back for a few seconds. Search in Chats finds chats and documents.

At a font size over 130% two panes need half as much room again. Below that the app shows one screen at a time so text is not squeezed.

## Details panel

The panel shows what the chat only sums up:

| Tab | Shows |
|---|---|
| Steps | Every tool call of a turn: what was sent, what came back, how long it took and how it was approved |
| Memory | What this chat kept in [About me](about-me.md) and what it looked up. Tap a thing to say how much it counts, to change it or to delete it |
| Files | Photos, text files, images and clips of this chat |

It opens beside the chat by itself when the window is at least 720 dp wide with the rail, or 936 dp with the sidebar. A landscape phone starts with it closed. In a smaller window it opens over the chat as a sheet. Use the panel button at the top of the chat to show or hide it. On an upright phone there is no button: tap a step in the chat.

Approvals are never in the panel. They stay in the chat.

## Keyboard

These work with a hardware keyboard at any size. Press Meta and / to see them on the device.

| Keys | Action |
|---|---|
| Ctrl K | Search or jump to: destinations, chats and actions in one list |
| Ctrl N | New chat |
| Ctrl L | Write a message |
| Ctrl / | Show or hide details |
| Ctrl 1 to Ctrl 5 | Chat, Library, Live, Timetable, Tools |
| Enter | Send. Shift and Enter makes a new line |
| Ctrl M | Mute or unmute in Live |
| Ctrl Shift L | Look in Live, when the camera is on |
| Esc | Close the list or panel, leave a field, or go back from Settings |

In Live only its own two shortcuts work, so a key press cannot end the call. Enter on the on-screen keyboard is still a new line.

## Large text and TalkBack

- Text in screens follows the system font size, up to 200%. Rows grow in height, and names and notes take as many lines as they need. Headings stop growing at 130%. A bar title has one line at every size and ends in dots when that is not enough. The whole title is in Chats, and beside the sidebar on the row of the open chat.
- At the largest text the tab bar is hidden inside a chat and on pushed pages, so the words keep the room. The chat bar keeps New chat and Settings in its menu there.
- The status bar icons follow the look chosen in Settings, also on a phone with the other look.
- An approval card scrolls inside itself at the largest text, so Not now, Allow once and Always for this tool stay in view above the composer. The composer hint reads **Message** everywhere, and the offline line stacks above the Your turn chip on a new chat.
- The answer gets about half of a small phone, and a little less while **Auto on** stands above the text box. Answers start at the edge, and with the keyboard open a small phone hides the title.
- With large text and the keyboard open there is one row above the text box, so that the answer keeps three lines or more: **Auto on**, and **Offline** when the server cannot be reached. A tap on **Offline** tries again. **Aloud on** and the whole notice are back when the keyboard closes. On a small phone the card of an attached file shows only its name.
- A passing message, such as "Deleted" with **Undo**, stands above the text box and the switches that are on, and above the keyboard. With large text its button is below the words. A very long one can be scrolled.
- A table that no longer fits becomes a list, with the name of each column above its value. Nothing scrolls sideways. A bar chart goes down the side.
- The colours keep their contrast in light and dark: at least 4.5 to 1 for text and 3 to 1 for lamps and outlines.
- The names in the bar at the foot are in normal case, so all five can be read. On a window too narrow for that only the open page shows its name. Each has a full text label for TalkBack and is announced as a tab, selected or not.
- The rail, the sidebar, both panes and the panel have names for TalkBack, such as Navigation, Conversations, Thread and Details. Each is read to its end before the next one.

How the rules work in code is in [Adaptive layouts](../architecture/adaptive-layouts.md).
