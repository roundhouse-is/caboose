---
type: Design
title: Live vision, home widget and adaptive layouts
description: Camera frames in Live, a plan for screen share, the 4x2 home-screen widget, and layouts for medium and expanded windows.
status: draft
tags: [design, ux, live, vision, widget, adaptive]
---

# Live vision, home widget and adaptive layouts

Three areas the [design foundations](foundations.md) leave open. Voice, tokens, copy rules and the accessibility baseline come from that page. A static mock is at `design/mocks/adaptive.html`. Most of it is built. Each section says what is not.

## 1. Live with vision

**Not built:** screen share (1.4). The camera part is built, see [Look in Live](../usage/live-vision.md).

### 1.1 Model of the feature

Live is a voice-activity loop: record, transcribe, chat, streamed speech. It is not a realtime socket, so there is no video stream. Vision is a **still image attached to a turn**, the same way a photo is attached to a chat message. The router already handles that case (see [model routing](../architecture/model-routing.md)): the chat model if it reads images or is unknown, otherwise the `vision` alias, for that turn only.

| Question | Decision |
|---|---|
| Single still or periodic frames | Single still on demand is v1. A periodic mode is an opt-in toggle, **Every turn**, off by default. No timed background sampling. |
| What starts a capture | The **Look** button, or **Every turn** when the user turned it on. Camera on by itself sends nothing. |
| When the frame is taken | At the moment of the tap for Look. For Every turn, at the end of speech (voice activity stop), so the image matches what was said. |
| When it is sent | With the next user turn, in the same request as the transcript. One frame per turn at most. |
| Unused frame | A Look frame not yet sent expires after 60 seconds and is dropped. The chip says so. |
| Size | JPEG, long edge 1024 px, quality 80, about 100 to 250 KB. Location and other metadata are stripped. |
| Stored | Nothing. The sent frame lives in memory for the request only. The thread keeps the text marker `[Looked at 1 frame]`, with no thumbnail and no file. Built: see [Look in Live](../usage/live-vision.md). |
| Sent to | The gateway only, in the model request. Nothing goes to a third party from the app. |
| History | Later turns carry a text marker for the frame, not the image, so the prompt prefix stays byte-stable and context stays small. Open question 1. |
| Model | Router rule unchanged. If the Live model (`fast` or the chat model) cannot read images, that one turn goes to the `vision` alias and the caption shows the model name once. |
| No vision model | `Caps.vision` is false: the camera button and the screen-share entry are hidden, and Settings shows nothing for them. A saved "Every turn" preference is ignored. |

### 1.2 UI

**Not built:** dragging the preview to a corner and the camera sheet for Every turn. The preview stays at the top right and the switch is above the Look button.

The Live screen keeps its turntable, captions and controls. Vision adds one control and one preview. The preview and the Look row take height, so the turntable gets what the captions leave over and is left out when that is too little, as in the largest text. In a short window the preview stands where the turntable was, and the switch and Look share a line.

```
compact (phone portrait), camera on
+--------------------------------------+
| (o) ON AIR 02:14   [CAMERA ON]  [x]  |  top: lamp, timer, camera indicator
|--------------------------------------|
|                  +--------+          |
|                  |preview |  flip    |  96x128 dp, draggable to 4 corners
|                  +--------+          |
|                                      |
|            ( turntable )             |
|                                      |
|  caption, display type               |
|  [track: Looked at 1 frame  done]    |
|--------------------------------------|
| [mute] [camera] [ LOOK ] (END) [..]  |  thumb zone
+--------------------------------------+
```

| Element | Behaviour |
|---|---|
| Camera toggle | Control row, 48 dp. Off by default every session. First tap asks for the camera permission, then starts the preview. Label: `Camera`. State is text plus icon, never colour alone. |
| Preview | Small live view, corner-snapped, tap to enlarge to a half-height view, tap again to shrink. Never covers the captions or the End button. Rear camera by default. |
| Flip | A 48 dp button on the preview. Front and rear. Remembered for the session only. |
| Look | A large pill in the control row, enabled only while the camera is on. Tap: shutter flash, a thumbnail chip `Frame ready, sent with your next words` for up to 60 s. Tapping Look again replaces the frame. Haptic tick. |
| Every turn | A switch in the camera sheet (long press the camera toggle, or the menu on the preview). Label: `Send a frame with every turn`. When on, the indicator reads `CAMERA SENDING`. |
| Sent receipt | After the turn is sent, a slim track stop: `Looked at 1 frame`. Text only, no thumbnail. Same track device as tool calls. |
| Indicator | A red lamp pill `CAMERA ON` beside ON AIR, always visible while the camera is open, in the top rule so it is never hidden by captions. It is `CAMERA SENDING` (amber pulse, static in reduced motion) from capture until the request is sent. Android also shows its own camera dot. |
| Ending | Any of: camera toggle off, End, leaving Live, the app leaving the foreground, five minutes with no Look in manual mode (a toast `Camera off. Nothing was sent.` and the toggle switches off). The camera is never held in the background. |

Consent flow: the first time, a sheet before the system prompt. Copy in section 1.5. Declining leaves Live voice-only and does not ask again in the session. A denied system permission shows `Camera is blocked. Open settings` as a row action, not a modal.

### 1.3 States

**Not built:** the chip `Waiting for connection`. A frame that is not sent expires after 60 seconds.

| State | Indicator | Preview | Look | Sent |
|---|---|---|---|---|
| Off | none | hidden | hidden | nothing |
| Permission needed | none | hidden | hidden | nothing |
| Previewing | `CAMERA ON` red lamp | live | enabled | nothing |
| Frame ready | `CAMERA ON` plus chip | live | `Replace` | nothing yet |
| Sending | `CAMERA SENDING` amber | live | disabled | 1 frame with this turn |
| Sent | `CAMERA ON` | live | enabled | receipt stop in the track |
| Frame expired | chip fades, caption note `Frame dropped, not sent` | live | enabled | nothing |
| Camera busy or failed | `Camera unavailable` row, lamp off | placeholder | hidden | nothing |
| Model cannot read images | none | n/a | n/a | camera control hidden |
| Offline | `CAMERA ON`, chip `Waiting for connection` | live | enabled | held, then dropped at 60 s |
| Backgrounded | camera released | n/a | n/a | any unsent frame dropped |

### 1.4 Screen share (stretch)

**Not built:** this whole section is a plan.

**Recommendation: later, not v1.** Reasons:

- Consent is heavier. MediaProjection asks every session, and on Android 14 and up the user can pick one app or the whole screen. Whole-screen capture can include notifications, one-time codes and other apps' private content, which the camera case does not.
- It needs a foreground service of type media projection, a second persistent notification, and keeping Live alive while the user is in another app. Live today is a microphone service only.
- Battery and heat: capture plus the Live loop in the background is a continuous cost. A still on demand is not.
- The user value in v1 is mostly covered by a cheaper path: a **Share to Caboose** target and a screenshot attach in the composer, which send one still with explicit user action and need no projection.

When it is built, it follows the camera rules: off by default, one still per Look, a red `SCREEN SHARED` pill that stays on the top rule and in the notification, a `Stop sharing` action in the notification, and automatic stop at End, at screen off and at five minutes without a Look. Frames from other apps are never stored beyond the sent thumbnail. The consent copy must say that notifications are visible.

### 1.5 Copy

| Where | Text |
|---|---|
| Camera sheet title | `Show Caboose what you see` |
| Camera sheet body | `The camera shows a preview on this phone. A frame is sent to your gateway only when you tap Look, or with each turn if you turn that on. Frames are not sent in the background. You can turn the camera off at any time.` |
| Camera sheet actions | `Turn on camera`, `Not now` |
| Every turn switch | `Send a frame with every turn` |
| Every turn helper | `Each time you finish speaking, one frame goes with it.` |
| Frame chip | `Frame ready. Sent with your next words.` |
| Receipt | `Looked at 1 frame` |
| Auto off | `Camera off. Nothing was sent.` |
| Blocked | `Camera is blocked. Open settings.` |
| Screen share (later) | `Caboose can see everything on your screen while this is on, including notifications. Stop sharing from the notification at any time.` |

### 1.6 Accessibility

**Not built:** the long press menu that moves the preview.

- The indicator is text plus a lamp. Screen readers announce `Camera on` and `Camera sending` as polite live regions, and `Camera off` on stop.
- Look has a content description of `Look. Send a frame with your next words`. It is reachable without the preview.
- The preview has the description `Camera preview` and is not required for any step. A blind user can use Look and hear the answer.
- Captions stay on and sit above the control row at 200% font scale. The preview shrinks or hides first when space is short.
- Reduced motion: the amber pulse becomes a static amber lamp, the shutter flash becomes a 120 ms fade.
- The preview corner is changed with a long press menu, not only by dragging.

### 1.7 Acceptance

- [ ] Camera and screen-share controls are absent when `Caps.vision` is false.
- [ ] Camera is off at the start of every Live session.
- [ ] No frame is sent without a Look tap or an enabled Every turn.
- [ ] The `CAMERA ON` indicator is visible at every moment the camera is open, at compact width and 200% font.
- [ ] Backgrounding the app releases the camera and drops unsent frames.
- [ ] A sent frame appears as a receipt in the thread and in the saved transcript.
- [ ] One frame per turn at most, JPEG long edge 1024, metadata stripped.
- [ ] If the Live model cannot read images, that turn uses the vision alias and still answers.
- [ ] Denied permission leaves voice Live fully working.
- [ ] Not verified on a device in this design pass.

## 2. Home-screen widget (4x2)

**Not built:** the states Run in progress and Data stale. The rest is built, see [Home-screen widget](../usage/home-widget.md).

### 2.1 Layout

```
4x2 (about 320 x 128 dp)
+----------------------------------------------+
| NEXT RUN                          FRI 07:30  |  stencil label, mono time
| Morning briefing                             |  head, one line
| in 14 h  .  Notify me                        |  small, text-2
|----------------------------------------------|
| [ Ask Caboose ...                  ]  ( MIC ) |  text entry, arch voice button
+----------------------------------------------+
```

| Element | Behaviour |
|---|---|
| Next run | The soonest enabled automation by next-run time, read from the local database. Tap opens Timetable on that row. |
| Entry field | Looks like a field, is a button. Tap opens the app on a new chat with the composer focused and the keyboard up. Label `Ask Caboose`. |
| Voice | An arch-shaped red button, 48 dp. Tap opens Live and starts listening. |
| Resize | 4x2 default. At 4x1 only the entry row shows. At 3x2 the voice button stays and the run line truncates. |
| Theme | Follows the system. Dark uses `--surface` on `--bg`, light uses paper. 2 px rule on top. Fixed Caboose tokens, not Material You colours. |
| Data | Local only. The widget makes no network call. It refreshes when an automation changes and once an hour. |

### 2.2 Entry recommendation

Two entries, two jobs. **Text tap opens a new chat with the keyboard**, because that is the common, quiet, fast path and works in any place. **Voice tap opens Live and starts listening**, because a single tap that records is the point of a voice widget. Do not make one control do both. Rules:

- Live never records before the app is open and ON AIR is visible. Android also blocks starting the microphone service from the background, so the widget always opens the activity first.
- If the microphone permission is missing, Live opens with its normal permission prompt and does not start until granted.
- If the server has no Live model, the voice button is not drawn and the entry field takes the full width. The app writes that fact into widget state when capabilities change.
- If the app is not signed in, both taps open setup.

### 2.3 States

| State | Top area | Bottom area |
|---|---|---|
| Next run | `NEXT RUN`, name, time, relative | entry and voice |
| Run in progress | amber lamp, `RUNNING`, name | entry and voice |
| Last run failed | red lamp, `FAILED`, name, `Open to retry` | entry and voice |
| Empty | `No runs scheduled` and a text button `Add one` that opens a new automation | entry and voice |
| Automations paused | `Automations are off` | entry and voice |
| Signed out or not set up | `Set up Caboose` | one button `Open Caboose`, no entry |
| Data stale (over 6 h) | previous content with `Updated 6 h ago` | entry and voice |
| No Live model | as above | entry full width |

Run names come from the user's own titles. On the lock screen the run line shows `Scheduled run` and hides the title, since lock-screen widgets are visible to anyone holding the phone. Chat content never appears in the widget.

### 2.4 Copy

| Key | Text |
|---|---|
| Entry | `Ask Caboose` |
| Voice description | `Talk to Caboose` |
| Empty | `No runs scheduled` / `Add one` |
| Failed | `FAILED` / `Open to retry` |
| Signed out | `Set up Caboose` / `Open Caboose` |

### 2.5 Accessibility and acceptance

Both entry points are separate, labelled buttons at 48 dp or larger. State is text plus lamp. Text scales to 200% by dropping the relative-time line first.

- [ ] Text tap lands in a new chat with the keyboard open.
- [ ] Voice tap opens Live and never records before ON AIR shows.
- [ ] Empty, fault, paused, signed-out and stale states render in light and dark.
- [ ] Hidden voice button when Live is unavailable.
- [ ] Lock-screen variant hides run titles.
- [ ] No network access from the widget.

## 3. Adaptive layouts

**Not built:** the side areas of Live in 3.3. Live is one column at every size. The rest is built, see [Layouts on tablets, foldables and large text](../usage/adaptive-layouts.md).

### 3.1 Breakpoints

Use the window size class, not the device type. Width classes are Compact under 600 dp, Medium 600 to 839 dp and Expanded 840 dp and over. Landscape phones are wide but short, so when the height class is Compact the effective width class is capped at Medium. The layout reacts to fold and resize at runtime. State (selected thread, scroll, open panel tab, draft) survives rotation, folding and resizing.

| Class | Typical windows | Navigation | Panes |
|---|---|---|---|
| Compact | phones in portrait, split-screen halves | bottom bar with the arch Live button | one |
| Medium | unfolded foldables, small tablets, landscape phones | navigation rail, 80 dp, Live arch in the rail | thread plus side panel |
| Expanded | large tablets, desktop mode, freeform windows | sidebar, 264 dp, with the conversation list | sidebar, thread, panel (352 dp) |

The thread column stays at 560 to 720 dp and is centred if there is spare width. Panels are 320 dp (Medium) and 352 dp (Expanded). The panel can be closed. Below 720 dp of window width at Medium, the panel opens over the thread as a sheet instead of beside it.

### 3.2 Panel

The side panel is for context that the thread shows only in summary. It has three tabs, `Steps`, `Memory` and `Files`.

| Tab | Content |
|---|---|
| Steps | The track for the selected turn, with tool, target, duration and result. Tapping a stop in the thread selects it here. Raw call and result expand in place. |
| Memory | Memories used in this turn and those written, each with source, pin and forget. Same actions as Library. |
| Files | Files attached to or produced by this chat, with open and share. |

Gates are never in the panel. Approvals stay inline in the thread at every size, so consent has one place and is always in view.

### 3.3 Screens by class

| Screen | Compact | Medium | Expanded |
|---|---|---|---|
| Chat | Thread and composer. Steps, memory and files are reached by tapping a track stop or chip. | Rail, thread, optional panel on the right (default open). Panel toggle in the header. | Sidebar with conversations, thread, panel. New chat is at the top of the sidebar. |
| Library | Tabs History, Memory, Files as full-screen lists. Detail opens as a pushed screen. | List and detail side by side (list 320 dp). Search spans all three. | Sidebar, list, detail. The conversation list moves into the sidebar, so History shows as the list. |
| Timetable | Departure board list. Tap a row for the detail screen. | Board on the left, selected run detail and history on the right. | Sidebar, board, detail with run history and next five runs. |
| Tools | List of built-ins and servers. A tool opens its permissions screen. | List and detail, permission levels edited in the detail pane. | Sidebar, list, detail. Server health and permission audit show side by side. |
| Live | Full screen, the layout in 1.2. Nav hidden. | Full screen. Turntable and captions left, camera preview and track right. Nav hidden. | Turntable centred, a transcript and track panel on the right, camera preview at the top of that panel. Nav hidden, sidebar collapsed. |
| Settings | Full-screen sections | Two panes: sections and content | Two panes inside the sidebar layout |

The camera preview in Live at Medium and Expanded sits in the side area, so it never covers captions. The indicator rules in 1.2 are unchanged.

### 3.4 Keyboard

Shortcuts apply when a hardware keyboard is attached, at any size class. The palette is a desktop idea that **does apply** here: Expanded windows with a keyboard match the Desk boards, and the palette gives one place for destinations, chats and actions. Compact windows keep it available but do not advertise it. The `kbd` hints show only when a hardware keyboard is present.

| Keys | Action |
|---|---|
| Ctrl+K | Command palette: destinations, recent chats, actions |
| Ctrl+N | New chat |
| Ctrl+L | Focus the composer |
| Enter, Shift+Enter | Send, new line (hardware keyboard only; the on-screen keyboard keeps Enter as new line) |
| Ctrl+/ | Show or hide the side panel |
| Ctrl+1 to Ctrl+5 | Chat, Library, Live, Timetable, Tools |
| Ctrl+M | Mute or unmute in Live |
| Esc | Close the sheet, palette or panel, or leave a field |
| Ctrl+Shift+L | Look in Live, when the camera is on |

Every shortcut has a visible control. Focus order is rail or sidebar, thread, composer, panel. Focus is shown with the 3 px amber outline.

### 3.5 What must not change

- Every flow works in a single pane. Nothing is reachable only in the panel, the sidebar or by keyboard.
- Gates and consent sheets stay modal in the thread at every size.
- Live stays full screen with the same controls and the same camera indicator.
- Touch targets stay 48 dp, text scales to 200%, and the bottom controls stay in the thumb zone at Compact.
- Rotating, folding or resizing never loses a draft, a selection or a running turn.
- Features hidden by capabilities are hidden in every layout.
- Dark and light both work. Tokens are the same, and no layout adds a new colour.

### 3.6 Accessibility and acceptance

Panes are landmarks with names (`Conversations`, `Thread`, `Details`). Panel open and close is announced. The panel is the last stop in focus order and never traps focus.

- [ ] Compact layout is unchanged from today.
- [ ] Medium shows rail plus thread plus panel; below 720 dp the panel is a sheet.
- [ ] Expanded shows sidebar, thread and panel with the widths above.
- [ ] A landscape phone resolves to Medium, not Expanded.
- [ ] Resize and fold keep draft, selection and scroll.
- [ ] Ctrl+K opens the palette with a hardware keyboard and the full shortcut table works.
- [ ] No feature is panel-only.

## Open questions for the owner

1. Frame history: the marker approach changes the stored tail of one earlier turn once. Confirm it is acceptable against the [context engine](../architecture/context-engine.md) prefix rule, or keep the frame in every later request.
2. Should Every turn exist in v1, or ship Look only?
3. Is the Share to Caboose target an acceptable stand-in for screen share until MediaProjection is built?
4. Should a landscape phone get the panel by default, or hide it behind the header toggle?
