---
type: Design
title: Design foundations
description: Concept, principles, information architecture, flows, generative UI catalogue and visual system.
status: stable
tags: [design, ux]
---

# Design foundations

The reference for the look, the screens and the flows. Where the app differs from this page, the code is authoritative.

Caboose is the mobile front end to Roundhouse: an assistant chat that runs tools, remembers, automates the phone, and speaks, draws and listens. This document defines how it looks, moves and behaves. Tokens live in `design/tokens.css` and `design/tokens.json`. A clickable prototype is at `design/prototype/index.html`.

## 1. Concept

Rail infrastructure supplies the metaphors. Each one maps to a real function, so the theme does practical work.

| Rail idea | Product meaning | Visual device |
|---|---|---|
| **Roundhouse** (circular shed, turntable) | Roundhouse is the hub that routes to every model and modality | Radial forms: the Live turntable, the mode picker |
| **Headhouse** (station front, arched entrance, big signage) | Entry points and wayfinding | Arch shape (avatar, Live button, empty states), heavy stencil type, hard top rule on the tab bar |
| **Caboose** (the last car, where the crew works and watches) | The assistant is the crew car at the end of your day: it watches, keeps the log, and acts | Caboose red as the single brand colour |
| **Track** | A sequence of steps | Rail-and-ties vertical line for tool calls and timelines |
| **Signals** | State and consent | Red / amber / green lamps. Permission requests are signals. |
| **Departure board** | Scheduled things | Monospace board for automations |

**Voice:** plain, short and operational, like a station announcement. No emoji and no "I'd be happy to". Say what happened, what is next, and what needs a decision.

## 2. Principles

1. **Answer first, machinery second.** Tool activity shows as a compact track above the answer. Tap a stop for the raw call.
2. **Consent is a signal, never a surprise.** Anything that changes something on the phone or in a connected service, or sends a message, uses an amber gate by default. Choices are *Allow once*, *Always for this tool* and *Not now*. Reads can be auto-approved per server.
3. **One accent.** Red marks the primary action and "live". Green, amber and red lamps carry state only. Everything else is warm black and paper.
4. **Thumb-first.** Primary controls sit in the bottom 40% of the screen. Touch targets are 48px or larger. No gestures without a visible equivalent.
5. **Bold, then quiet.** Display type is loud, and long-form content is calm. Chrome stays thin, with 2px rules and no shadows.
6. **Every modality is a first-class message.** Text, image, audio and live are all rendered in the same thread with the same affordances (copy, regenerate, pin to memory).

## 3. Information architecture

**Different in the app:** there is no model chip in the chat header. The chat model is set in Settings. The composer also has a Research mode, and the Settings gear is in the header of Chat, Library, Timetable and Tools.

Five destinations in a bottom bar. The centre one is **Live**, an arched button that rises above the bar.

```
Chat ─ thread, composer, mode chips (Text · Image · Audio · Search · Phone)
Library ─ History · Memory · Files           (search spans all three)
Live ─ full-screen voice/vision session ("turntable")
Timetable ─ automations: scheduled, triggered, phone actions
Tools ─ built-ins · MCP servers · permissions
Settings ─ reached from Tools header or the profile in Library (account, models, data, theme)
```

- **Chat** is the home screen. The conversation list is reached from the header menu or from Library.
- **Memory** is user-visible and editable. Each entry shows its source (learned or user-added) and can be pinned or deleted. A memory written during a chat appears inline as a small "Remembered" chip with undo.
- **Models:** one chat model for all chats, set in Settings, `auto` by default. **Who wrote this** in the menu of an answer names its model, and the line under an answer does when it was not the usual one. A chat that keeps nothing is a [temporary chat](../usage/temporary-chat.md), not a model choice.

## 4. Core flows

**Not built:** screen share in Live. Live has the camera only.

**Ask → act → approve → done** (prototype Chat screen)
1. The user sends a request. The assistant shows a track with live stops (amber pulsing → green).
2. A generative-UI card carries the result, for example selectable departures.
3. A gate asks for permission for the phone action. After approval the gate collapses to a green receipt line.
4. A receipt stays in the thread, with deep links into Timetable or Library where relevant.

**Go Live**
- Tap Live. The turntable spins up, and the [wave](live-wave.md) in it shows who is heard. An ON AIR lamp and a timer sit at the top.
- The words are always on, large and in the body face. They start at one place, see [room for the words in Live](live-room.md). The full transcript is saved to the thread afterwards.
- Controls: mute, end (large, red, centre), camera or screen share. Tool calls made during Live appear as a slim track, and approvals as a card. Both stand on the controls.

**Create an automation**
- The user says it in plain words. Caboose drafts a row on the board with *trigger*, *action*, *permissions* and *next run*, and shows a dry-run preview. Nothing runs until the user confirms. A fault row shows its error and a *Retry* or *Edit* action.

**Connect a tool**
- Add an MCP server by URL or from a catalogue. Show its tools, then set a permission level per tool: **Auto**, **Ask each time**, **Off**. Failures are always visible with a red lamp and a one-line reason.

## 5. Generative UI (AG-UI)

**Not built:** `form`, `media` for video, `map`, `calendar`, a `card` inside a card, the skeleton state and undo on a `receipt`. **Different in the app:** no AG-UI events are used. The model calls one tool, `ui_show`, and the app draws the card. See [generative UI](../architecture/generative-ui.md).

The agent streams UI as typed components over AG-UI events. The client owns the rendering, so styling stays consistent and the agent cannot ship arbitrary markup.

**Catalogue v1** (each has a schema, a skeleton state, an error state and an accessible fallback text):

| Component | Use | Notes |
|---|---|---|
| `text` | Markdown message | Streams token by token |
| `track` | Tool-call sequence | Stops: pending / active / done / failed. Expand shows args and result. A recovered failed page read stays quiet in the track with its host, reason, Open in browser and Copy link instead of showing a failure card. |
| `departures` | Selectable list of options | Rows hold time, label, meta, value. Returns a selection event. |
| `card` | Titled container with a stencil header | Can nest other components |
| `table`, `chart` | Data | Chart colours: red plus neutrals first. Add lamp colours only for meaning. |
| `form` | Structured input | Native pickers. Submit returns values to the agent. |
| `gate` | Permission or confirmation | Always comes from the client and cannot be restyled by the agent. Shows tool, target and consequence. |
| `media` | Image, audio, video | Image shows prompt and model. Audio has a scrubber and a transcript toggle. |
| `code` | Output of the local sandbox | Mono, copyable, shows exit status |
| `map`, `calendar` | Phone-aware cards | Optional |
| `receipt` | Result of an action | Green lamp, one line, undo if possible |

**Preference:** a result with a form, such as choices, numbers, a date or a plan, is designed first as an interactive card, and stays text where a card would not be better. The rules are in section 6 of `.agents/rules/ux.md`.

**Rules:** the agent proposes, the client disposes. Unknown component types fall back to `text`. Components must not be needed to understand the message, so the text alone must carry meaning. The `gate` component is not agent-skinnable, to prevent spoofed consent.

## 6. Visual foundations

**Colour.** Dark is the default (the roundhouse at night) and light is the paper-ticket variant. Both use warm neutrals, never pure black or white.
- Brand: Caboose red `#E23A22` for marks, and `#D6341D` under words. Red text is `#FF6A54` on dark and `#B82914` on paper.
- Lamps: amber `#F5B21B` (working, attention), green `#3DBE7F` (done, connected). On paper they are `#A66C00` and `#166E47`. The fault state reuses red.
- Contrast: text is at least 4.5:1 and a mark or an outline that means something at least 3:1, on every ground and in both themes. The grounds are solid colours, so nothing shines through. The one place where a page goes on behind something is [the box at the foot](#the-box-at-the-foot). These are the least values on Android, each on the ground where it is weakest:

| Colour | Use | Dark | Least | Light | Least |
|---|---|---|---|---|---|
| `text` | Text | `#F6F3EA` | 12.2 | `#141412` | 13.7 |
| `text2` | Second line | `#D6D3C4` | 9.0 | `#57574E` | 5.4 |
| `text3` | Labels, hints, what is off | `#9C9C90` | 4.9 | `#606056` | 4.7 |
| `accentText` | Red text | `#FF6A54` | 4.8 | `#B82914` | 4.6 |
| `amberText` | Amber text | `#F5B21B` | 7.3 | `#805300` | 4.9 |
| `onAccent` on `accentFill` | Main button | `#FFFBF2` on `#D6341D` | 4.7 | the same | 4.7 |
| `accent` | Arch, lamp, rule | `#E23A22` | 3.1 | `#E23A22` | 3.2 |
| `amber` | Lamp, border of a question | `#F5B21B` | 7.3 | `#A66C00` | 3.3 |
| `green` | Lamp, receipt | `#3DBE7F` | 5.7 | `#166E47` | 4.7 |
| `edge` | Outline of a field, button or chip, lamp that is off | `#7C7C71` | 3.2 | `#7F7F73` | 3.0 |
| `line` | Only parts things, means nothing | `#36362F` | none | `#DEDACB` | none |

The grounds are `bg`, `surface`, `surface2` and the tints of a notice, a fault and a receipt: `amberBg`, `redBg` and `greenBg`. `ContrastTest` measures every pair and fails when one drops below.

**Type.** One family, Archivo, in two voices, plus a mono face.
- Display: width 68%, weight 900, uppercase, line-height .92. Used for the titles of main pages and "Say something" in Live. The answer in Live uses the body face, and the title of a chat is not set in it, see [The bar of a chat](#the-bar-of-a-chat).
- Body: width 100%, 16px/1.45.
- Stencil labels: 12px, weight 800, uppercase, +0.12em tracking.
- Mono (JetBrains Mono): exact tool names, times, prices, code.
- Fallback: Arial Narrow (display), system-ui (body). Self-host the fonts in the app build.

**Shape & line.** 2px rules are a core part of the look: a heavy rule under headers and above the tab bar, thin rules between rows. Cards use a 14px radius, controls are pills, and the arch (`999 999 6 6`) is reserved for brand and entry moments. There are no drop shadows. Depth comes from surface tone and rules.

**Space.** 4pt grid. Screen gutter 16px. Rows are at least 48px tall.

**Iconography.** 2px stroke, square caps, 24px grid, drawn from straight lines and circles. Avoid filled icons except the lamp.

**Switches.** One component. On is a track filled with the text colour and a knob at the end, like the picked part of the segmented control. Off is an outline with a smaller knob at the start. The red stays with the main action of a screen, so a page of switches is calm, and the two states differ by fill, place and size, not by colour. The whole row is the target.

**Motion.** Purposeful and mechanical, never bouncy.
- Base 220ms with `cubic-bezier(.2,.8,.2,1)`.
- Signature moves: *turntable* (600ms rotation when switching mode or entering Live), *lamp pulse* (active tool), *gate settle* (the gate collapses to a receipt).
- `prefers-reduced-motion` removes all loops and rotations, and state changes become instant.

## 7. Components (prototype status)

Built in `design/prototype`: tab bar with arch Live button, header bar, user and assistant messages, avatar, track, departures card, gate, composer with mode chips, segmented control, memory card, departure board, tool row with switch and permission tag, empty state, and the Live turntable.


## 8. Accessibility

- Touch targets are 48px or larger. Visible focus uses a 3px amber outline.
- State never relies on colour alone. Lamps always appear with a text label or tag (ON, NEXT, FAILED).
- The thread is a live region. Streaming text is announced on completion, not per token. Gates take focus when they appear.
- Dynamic Type and font scaling to 200% must not clip, and it must be easy to read. See below.
- Live: captions on by default, with haptic cues for listening, thinking and speaking.
- Prefer a reduced-motion variant of the turntable (a static ring plus a level bar).

### The bar of a chat

The title of a chat is in the words of the user, so it is set like them: 16 px, bold, in normal case, in the letters of the text. It has one line at every text size. Capitals stay on main pages, whose names are short and the same every day: Library, Timetable, Tools and Settings.

| Bar | Title |
|---|---|
| A chat | Its title |
| A new chat | "New chat", in the same form, so the bar does not change its shape with the first message. The large "What are we working on?" below is the heading of the page |
| A temporary chat | "Temporary", one word so that it is never cut, with the filled bubble beside it |
| A document | "Document", and its name once the heading is scrolled away |

### Large text

A screen change is not done until it is easy to read at the largest text size, in light and dark, on a small phone, with pictures to show it. On Android large text is a system size above 130%, `bigText()` in code.

| What | With large text |
|---|---|
| Room | In a chat the answer gets about half of a small phone. What is not needed all the time moves into the **+** menu or the chat menu, and the keyboard covers the title before the words |
| Headings | Stop growing at 130%, but are never smaller than the text below them |
| Titles in a bar | One line, set smaller before they end in "…". The whole title is in the list the chat or page was opened from |
| Tab bar | Hidden inside a chat and on pushed pages, so the answer keeps the room |
| Words in a list or card | As many lines as they take |
| Answers | Start at the edge, without the mark and its indent |
| Tables | As a table while no cell needs more than two lines, else [a list](tables.md) with the names of the columns above the values. Never sideways |
| Bars of a chart | Down the side, each name above its bar |
| Icons beside words | Grow with them, to one and a half times the size |
| Names in the bar at the foot | Normal case without extra space, all in one size from 18 down to 12 dp. A long name uses the room of a short one beside it, and no tab moves. Where five do not fit at 12 dp, only the open page shows its name. A screen reader always has all of them |
| Choices in one line | Normal case without extra space. More than three, or long ones, are chips on as many lines as they take |
| The hint in the text box | "Message", at every size and on every screen. The line or card above says why a message waits |
| Dialogs | Title and text scroll above the buttons. Use the `AlertDialog` of `app.caboose.ui` |
| Smallest letters | 12 sp at 100%. A sentence is never below 14 sp |

### Screen reader

| Rule | Why |
|---|---|
| Titles use `ScreenBar` or `Display`, the label over a part of a page uses `Section` | They are headings, to jump by. A `Stencil` is only a label |
| What moves all the time is drawn in `drawBehind`, like `Lamp` | A layer or a new composition with every frame counts as a change, and a live region around it is spoken again without end |
| Words that are only to be heard use `announceForAccessibility` | An invisible box with a live region is a stop with nothing on the screen |
| An announcement at the end of work waits `SETTLED_MS` | The reader first says what the button it stands on is now, and cuts off what came before that |
| A button that turns into another, like Send into Stop, stays one node | When the node goes, the reader loses its place and starts again at the top of the page |
| Where a press takes its own button away, as on a permission card, the input focus goes to what comes next | A reader that lost its place goes to what has the focus |
| What is done by holding and dragging is an action too: `askable` for a part of a text | A reader has no way to select words |
| A word that is clear only beside the thing it is about gets a `spoken` name in `TextAction` | "Table" on a chart is "Show as a table", and "Retry" names the run |
| A text with a link in it merges its descendants | Without that it is no stop, and the reader leaves it out where it stands |
| A whole row with words of its own uses `clearAndSetSemantics` | With a merged description, a row that is no button is spoken twice |
| `Field` gets a `label` when its hint is an example | The label is its name: "Port for incoming mail" and not "993" |
| Where a question opens a window, as in the browser, the bar above it is hidden from the reader while it waits | The reader takes the first thing it can stand on, before the question is measured. That was Close |
| Parts side by side use `pane` | Without it the reader goes line by line across a sidebar and the page beside it |
| What comes by itself uses `Told`, and work that goes on uses `TaskLine` | The button that began it is gone, and a fault would come in silence |
| A longer text is written in a `WriteDialog` | The reader comes back from a window to where it stood. From a box in the row it does not |
| An offer to undo uses `offerUndo` | It leaves time to find the button |

`SpokenUiTest` holds the headings, the lamp, the links, the rows and the action for a part of an answer on a device. To hear the app, turn on TalkBack in an emulator: it writes each spoken line to the log when its own log level is verbose. What only a person can judge is in [First try with TalkBack](../contribution/first-try-with-talkback.md).

## The box at the foot

The message box of a chat, of a folder page and of a document lies over the page, on both phones.

| Part | Rule |
|---|---|
| The box | Solid, with its edge, at every height. What belongs to the next message stands in it: the folder, the part, files, mails, a fault, the picture to change |
| A line over it | Has a solid ground and edge of its own, such as the plan in use or a message that waits |
| Beside and over it | The page shows, and a finger there moves the page. A finger on the edge of the box types |
| Behind it | The page goes out within 16 dp or pt behind the first piece at the foot, the box or a line over it. No cut line of words stands between two pieces or under the box |
| The end of the page | Leaves room for the box, so the last row and its buttons can always be scrolled above it |
| The way to the end, a passing message | Over the box, and clear of each other |
| More contrast, Reduce Transparency, TalkBack | The whole ground stays, with its line on top |
| A web page as a document | Ends above the box, as it scrolls by itself |

## 9. Platform and data decisions

- **Native Android first.** Edge to edge, a foreground service for Live, and WorkManager for automations.
- **Memory stays on the device.** Conversations, memories, files and automations live on the phone, and the gateway key is sealed with the Android Keystore. Roundhouse receives the context each turn needs and keeps no history. Memory is visible and editable in Library.
- **Backup to a place the user owns.** A backup file goes to the user's [Google Drive](drive-backup.md) or to a folder chosen in the system picker, on a schedule (off, daily, weekly or monthly) while charging. The file is encrypted with a passphrase unless the user turns that off.
- **Independent project.** Caboose has its own look and does not use another design system.

## 10. Build notes

- Source of truth: `design/tokens.json`. Generate CSS, Compose and SwiftUI from it. `tokens.css` is hand-kept in sync for the prototype.
- The prototype is a static file. Open it directly in a browser. At 600px or wider it renders inside a device frame.
- The prototype loads Archivo and JetBrains Mono from Google Fonts. Self-host them in the app.
- `design/canvas/project/` holds the source of the published design canvas (Design Component files). `design/prototype/` is the earlier single-file web prototype.
