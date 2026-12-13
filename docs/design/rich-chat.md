---
type: Design
title: Rich chat content
description: Components, composer modes, image and audio messages, which model answers and offline behaviour.
status: draft
tags: [design, chat, generative-ui, audio, routing, offline]
---

# Rich chat content

Detail for the parts of the chat that [design foundations](foundations.md) names but does not specify. The wire format and validation rules are in [generative UI wire format](../architecture/generative-ui.md). Where the app differs, the code is authoritative. What is built is described in [cards, composer modes and research jobs](../usage/rich-chat.md) and [queue, second answers and image takes](../architecture/queue-and-ladder.md); the rest is draft.

Voice for all copy: plain, short, operational. No emoji, no exclamation marks.

## 1. Generative UI

### Principles for any model

| Principle | Consequence |
|---|---|
| A window can be small | One tool, one flat object, short field names, about 120 tokens of tool text. |
| The text carries the meaning | A card is never required to understand the reply. If it fails, the text stands. |
| The client owns the look | The model sends data. It cannot send colour, layout, markup or links that open themselves. |
| Consent is not skinnable | `gate` is client-built only. See the trust rules in the contract. |

### v1 scope

**Not built:** the rows under Next (v1.1) and Deferred, except audio from Audio mode. The six types under v1 are built.

| Ships in v1 | Why |
|---|---|
| `receipt` | Closes every action flow. Cheap to render and to validate. |
| `departures` | The only selection type. Covers choices, times and pickers. |
| `table` | The most common structured answer. |
| `code` | Output of the local sandbox and shell-like tools. |
| `card` | Flat summary with facts and up to three actions. |
| `chart` | Bars, lines, shares, points and ranges, up to three series, always with a table view. |

| Next (v1.1) | Needs |
|---|---|
| `form` | Native pickers, field validation, secret-field rules. The return format is already defined. |
| Nested `card` | A depth rule and a height budget. |
| `media` for audio and video | Audio ships as a client message kind in section 4. |

| Deferred | Reason |
|---|---|
| `map` | Needs a tile source, which would be a network fetch from rendering. Conflicts with the no-fetch rule. |
| `calendar` | Needs calendar permission and a consent story. Better as a tool result in a `table` or `card` first. |

The foundations catalogue also lists `text`, `track`, `gate` and `image`. These stay client-produced and are not part of `ui.show`.

### Component states

**Not built:** the skeleton. A card arrives complete and is drawn after the reply text.

Every component has the same five states. Heights are stable so the thread does not jump when the skeleton is replaced.

| State | Look | Copy |
|---|---|---|
| Skeleton | Card outline, 2px rule, grey bars in the shape of the component. Amber lamp pulses in the header. Static under reduced motion. | `PREPARING` stencil label, no other text |
| Ready | The component. Header stencil: `FROM THE ASSISTANT`, then the title. | |
| Locked | After a pick. Chosen row has a check and the word `PICKED`. Others dim to 50%. | `Picked` |
| Fallback | Plain assistant text, then a muted line. | `Shown as text.` |
| Error in tool turn | The standard error card for a failed turn. A bad component alone is never an error card. | |

### Component specs

**Not built:** Undo on a `receipt`, `Wrap` on `code` and the skeletons.

Each card: 14px radius, 2px rule, surface background, 16px padding. Rows at least 48px. No shadows. Lamps follow the foundations palette and always sit beside a word.

| Component | Layout | Interaction | Skeleton | Spoken summary |
|---|---|---|---|---|
| `receipt` | One row. Lamp, bold title, detail below in grey. Link and Undo on the right when present. | Undo only when the client generated the receipt from an undoable tool. | One bar at 60% width | `Done: Reminder set. 18:00 today.` |
| `departures` | Board: time in mono left, label, meta below. Hairline between rows. Max 12 rows. | Tap a row to pick (single). In multi, tap toggles and a `Send 2` bar appears at the foot. | Four rows of bars | `Options. 3 choices.` then each row |
| `table` | Header row in stencil, rows below, first column pinned. Numbers right-aligned in mono. | Scroll sideways. Long press a cell to copy. | Header and three rows | Reads each cell with its column name |
| `code` | Mono block, wraps off, scrolls sideways. Header: title or language, lamp and `EXIT 0` or `EXIT 1`. Footer: Copy, Wrap. | Copy puts the text on the clipboard. Collapsed past 12 lines with `Show all 48 lines`. | Five mono bars | `Code. 48 lines. Exit 1.` |
| `card` | Stencil title, body text, label and value list, up to three action buttons (pill, 48px), one link line. | Actions send their value as your next message. | Title bar and three lines | Title, text, facts, `3 actions` |
| `chart` | See [charts](#charts). | Tap or drag to read a value, sort, hide a series, open it large, share it. | Axis frame with a faint line | `Bar chart, 2 series, 12 points. Highest Mar 340, lowest Aug 90.` |

### Charts

| Part | Rule |
|---|---|
| Names | They go down the side, each with its value beside it and its bar below, so a long shop name is readable. Only labels in time go from left to right |
| Axis | Bars start at 0. A line or points may start higher, and a line under the chart then says where |
| Reading a value | On bars with names the value is always there. A tap adds how much more it is than the lowest. On a plot, tap or drag sideways; a finger that goes up scrolls the thread. The place for the value is there from the start, so nothing moves |
| Sort | **By value** and **By name**. A second tap turns the order round |
| Several series | Red, black and an outline for bars; solid, dashed and dotted for lines. A tap on the name of a series hides it. The last one stays |
| Shares | Bars on the length of the whole, with percent. No pie: thin slices cannot be compared, and they would need many colours |
| **Table** | The same numbers as a table |
| **Large** | The whole screen, where **Share** sends what is seen as a picture |
| Table in an answer | One with names and numbers has **Show as a chart** under it |
| Wide table | The edge it goes on behind fades, and a bar below shows how much there is |
| Screen reader | A spoken summary, one sentence for each bar with a name, and a plot that steps through its values like a slider |

### Return path in the thread

```
assistant: Three trains leave before 19:00.        [text]
  [DEPARTURES card: 18:12 / 18:42 / 18:55]
you:       Picked: 18:42 Platform 3                  [your turn, sent on tap]
assistant: Booked on the 18:42. ...
```

The pick shows as a normal message from you, so the thread reads the same after a restart. The card above it shows the lock. Copy on the confirm line: `Sending your pick.` while queued or in flight, then nothing.

### Copy

**Not built:** `PREPARING`, `Sending your pick.` and `+9 more rows`. A long table has `Show all 20 rows`.

| Place | Text |
|---|---|
| Card label | `FROM THE ASSISTANT` |
| Skeleton label | `PREPARING` |
| Fallback line | `Shown as text.` |
| Locked row | `PICKED` |
| Multi bar | `Send 2` |
| Link confirm title | `Open example.com in your browser?` |
| Link confirm body | `https://example.com/path` (the full URL, selectable) |
| Link confirm buttons | `Open` and `Cancel` |
| Reported receipt label | `REPORTED` |
| Table truncation | `+9 more rows` |
| Code collapsed | `Show all 48 lines` |

### Accessibility

| Area | Rule |
|---|---|
| Focus | A new card does not take focus. Gates do. The thread live region announces `Card: <spoken summary>` once, on completion. |
| Selection | Rows are buttons with a role and `Option 2 of 4`. Lock state is announced: `18:42 picked`. |
| Colour | Lamp plus word, never lamp alone. Chart series differ by position and by pattern (solid, dashed, dotted), not hue alone. |
| Charts | Always a table view. The summary names the highest and lowest value. |
| Targets | 48px minimum, including chart points (the whole column is the target). |
| Scale | At 200% font, tables scroll sideways, rows grow, stencil labels wrap. |
| Motion | Skeleton lamp and cross-fade removed under reduced motion. |

## 2. Composer modes

**Different in the app:** Android has no chip row. The app finds most of it by itself, and the rest is picked in the **+** menu, see [No modes](no-modes.md). There is also a pick for research. Reading answers aloud is a switch in the same menu, not a speaker icon.

The chip row is Text, Image, Audio, Search, Phone. A chip appears only when the server and the app can serve it, as in [features follow the server](../usage/capabilities-follow-the-server.md). Nothing hides while the model list has not loaded.

| Mode | Shown when (Caps) | Behaviour | Hidden state |
|---|---|---|---|
| Text | Always | The default chat turn. | |
| Image | `image` | Direct image generation. See section 3. | Hidden, and the Draw suggestion with it. |
| Audio | `tts` | Direct text to speech. See below. | Hidden. Read-aloud on replies is hidden too. |
| Search | A web search tool is registered and the chat model takes tools or is unknown | Hint to search first (see below). | Hidden. |
| Phone | Phone tools exist on this build | Hint to use phone tools (see below). | Hidden on a build with none. |

All modes are one-shot: after a send the chip returns to Text. The placeholder text names the mode: `Message Caboose`, `Describe an image`, `Text to speak`, `Ask the web`, `What should the phone do`. The Voice on and Voice off toggle becomes a small speaker icon at the end of the row, with a text label for screen readers, so Audio is a mode and speaking replies is a setting.

### Audio mode

**Not built:** the `Sound` segment for sound and music.

Audio mode turns what you type into sound. No chat model is called, so it costs no tokens and does not touch the cached prompt.

| Part | Decision |
|---|---|
| Speech | The text is prepared as for Read aloud, see [Speech](../architecture/speech.md), and goes to the gateway's speech model with the voice chosen in Settings. The result is an audio message with the text as its transcript (section 4). |
| Sound and music | A second segment, `Sound`, appears in the mode panel only if the gateway lists a model that generates sound or music. Today none is assumed. It needs a new `Caps` flag, hidden by default, so the segment is absent until the server has a model. |
| Length | Up to 2000 characters per send. Past that the field says `Too long for one clip. Split it.` and Send is disabled. |
| Where text comes from | Typed text, or the last assistant reply via `Read aloud` on a message. Both create the same audio message kind. |
| Placeholder | `Text to speak` |
| Result | An audio message from you, so the thread keeps the record. Replays are free until the cache evicts the file. |

Why not route Audio through the chat model: the user asked for sound, not an answer. A direct call is cheaper, faster and has no prompt-cache cost.

### Search and Phone: hints, not forced tools

**Not built:** the `Search now` action. The line under the answer reads `No web search was run for this answer.`

Recommendation: both are prompt hints at the tail of the newest user message, with a client check afterwards.

| Option | Verdict |
|---|---|
| Forced tool (`tool_choice`) | Rejected. Support varies by backend and small or local models mishandle it. A forced call can also break the tool-less retry. It sits near the cached prefix. |
| Hint at the tail | Chosen. Works on every model, is cache-safe because it rides in the newest user message with the other tail facts, and the model can still decline when the question needs no search. |
| Client runs the search itself | Rejected for v1. It hides the query from the model and duplicates the tool path. |

| Mode | Tail hint (fixed text) | Tool plan | Client check |
|---|---|---|---|
| Search | `[Mode: search. Look it up with the search tool before answering and name your sources.]` | Adds the intent word `search` for this message so search tools join the set. The set only grows. | If the turn ends with no search call, a muted line under the answer: `No search was run.` with a `Search now` action that resends with the hint made firmer. |
| Phone | `[Mode: phone. The user wants something done on this phone. Use a phone tool if one fits. Ask before acting.]` | Adds the intent word `phone`. | No change to consent: every phone action still shows a gate. The hint cannot skip one. |

### Option rows

The pick, its options, its limits and the attachments open **above** the text box. The text box keeps its place under the thumb and the chat gives up the height. Options stay on one line of their own, which slides up with the pick, or appears at once when animations are off. The row wraps only at large text.

A setting is not a pick. **Auto mode** and **Read answers aloud** are switches in the **+** menu, and show above the text box only while they are on, see [No modes](no-modes.md#the-composer).

The hint is never put in the system prompt or the tool block, so the prefix stays byte-stable.

## 3. Image results

An image result is one message with one or more tiles, a caption block and an action row. It is produced by a direct call in Image mode, so a regenerate also costs no chat tokens.

| Part | Spec |
|---|---|
| Caption block | Prompt, two lines, tap to expand. Model name and size in mono beneath: `flux 1024x1024`. The model shown is the one that served the call. |
| Single image | Up to 60% of the width today, tap to open the viewer. Keep this. |
| Variants (n above 1) | A 2 by 2 grid for 2 to 4 images, each tile square with a stencil index `1` to `4` at the corner. Max 4 per request. Tile tap opens the viewer on that tile with swipe between them. |
| Request size | A stepper in the option row of Image mode: minus, the number, plus. 1 to 4, default 1, with the end button disabled. Screen readers hear `3 images` and can adjust it. |
| Per-tile states | Skeleton (amber lamp, `MAKING 2 OF 4`), ready, failed (red lamp, `FAULT`, `Retry` for that tile only). Tiles arrive as they finish. |
| Whole failure | The standard error card with the gateway's one-line reason, and `Try again`. |

### Actions

| Action | Where | What it does |
|---|---|---|
| Save | Viewer and long press | Writes to the device gallery, as today. |
| Share | Viewer | System share sheet, as today. |
| Regenerate | Action row | Same prompt and model, new random seed. Appends a new image message. The earlier message stays. Shown on every image result. |
| Vary | On a selected tile, in the viewer | Makes new takes close to the selected image. Uses the model's image-to-image or edit path. Hidden unless the server lists a model that accepts an input image. |
| Change | Action row and viewer | Puts the image in a chip above the text box in Image mode, with an x. The next message changes it. Shown on every image result, because without an edit path the image is drawn again from a rewritten prompt and the result says so. |
| Edit the description | Action row | Puts the description back into the composer in Image mode, unsent. |
| Copy prompt | Caption block menu | Copies the text. |

Regenerate and Vary append, never replace. History is append-only. A short link line reads `Edited from image 2` or `Drawn again from the new description` on the child message.

What the chat model sees: the `image_generate` call that drew the image, with its prompt, and a fixed result. This lets the model talk about the image without receiving pixels, and shows it how to change the image.

### Image copy

| Place | Text |
|---|---|
| Panel stepper | `Images` |
| Progress | `MAKING 2 OF 4` |
| Tile failure | `FAULT` and `Retry` |
| Vary hidden reason (in Settings help only) | `Vary needs a model that takes an input image.` |

## 4. Audio as a message

**Not built:** dictated voice notes. Dictation gives text only and the recording is not kept. Audio mode clips and their player are built.

A new message kind, `audio`, for two cases.

| Case | Who | Transcript | Default view |
|---|---|---|---|
| TTS reply or Audio mode result | Assistant, or you in Audio mode | The text it was made from | Text visible, compact player below it |
| Dictated voice note | You | What the speech model heard, which is also what the chat model received | Bubble with transcript visible, player on the first line |

### Player

**Not built:** sentence ticks on the scrubber, the transcript toggle, a remembered speed, audio focus and automatic playing.

| Part | Spec |
|---|---|
| Layout | Play and pause button (48px, red fill when playing), a scrubber, elapsed and total time in mono, a speed button, a transcript toggle. |
| Scrubber | A 48px-tall hit area around a 4px rail. Drag, and also left and right arrows and TalkBack's adjust gestures in 5 second steps. Shows a position tick for each sentence when the transcript has timings. |
| Speed | `1x`, `1.25x`, `1.5x`, `2x`, cycling. Remembered per device. |
| Transcript toggle | Text button `Transcript` and `Hide`. Hidden transcript collapses the text but keeps the first line. |
| Behaviour | Playing one clip pauses another. Audio focus is requested and respected. A phone call pauses it. It does not play in the background after the app leaves the screen unless the user started it with Voice on. |
| Auto-play | Replies auto-play only when Voice on is set. A voice note never auto-plays. |
| Missing file | The player shows `Audio no longer stored.` and a `Make it again` action for a reply. For a voice note only the transcript remains. |

### States

| State | Look | Copy |
|---|---|---|
| Making | Amber lamp, indeterminate rail | `MAKING AUDIO` |
| Ready | Player | duration, for example `0:42` |
| Playing | Red play button with pause glyph, rail fills | |
| Failed | Red lamp, one-line reason, `Try again` | `Could not make audio` |
| Evicted | Disabled player | `Audio no longer stored.` |

### Retention and size

**Not built:** `Keep voice notes`, clips made in parts, `Read the first 5 minutes` and `Clear audio cache`. The limits of 200 MB and 14 days are built.

Recommendation, with the numbers an owner may tune.

| Item | Policy | Reason |
|---|---|---|
| Dictated audio (your voice) | Not kept. Deleted when the transcript is accepted by the send. Held in the cache until then so a failed transcription can retry. | Voice is personal data, files are large and the transcript is what the agent used. |
| `Keep voice notes` setting | Off by default. On: keep dictated audio for 14 days, then delete the audio and keep the transcript. | Users who want to replay can opt in. |
| TTS and Audio mode output | Cached on device in a bounded folder, not backed up. Evicted oldest first when the folder passes 200 MB or a file is 14 days old. | The gateway can make it again from the text. |
| One clip | At most 5 minutes. Longer replies are made in parts and played as one queue, or the player offers `Read the first 5 minutes`. | Bounds time and cost. |
| Format | Compressed (Opus or AAC at about 24 kbps mono, roughly 180 KB per minute). | Small files. |
| Backup | Audio cache and kept voice notes are excluded from the backup file by default. | Backups stay small and private. |
| Delete | A message delete removes its audio. `Clear audio cache` in Settings shows the size. | User control. |

## 5. Which model answers

**Not built:** the reasons line and `Details` below.

The owner decided that the chat model is one setting for all chats, so there is no model in the chat header and no sheet to pick one in a chat. **Who wrote this** in the menu of an answer names its model.

### Reasons line

One sentence in the details of an answer, built by rules from the router. No model call. It answers "why this model" in operational words.

| Situation | Line |
|---|---|
| Auto | `auto chose qwen-35b for this chat: it needs tools and 38k of context.` |
| Photo in the message, chat model cannot read images | `This reply used vision: the chat model cannot read images.` |
| Tool retry | `Tried without tools: the model rejected them.` |
| Housekeeping | `Summaries use fast, the alias your server has for short jobs.` |

Placement: a long press on any assistant message, `Details`, shows the line for that message and the token and cache figures already in Settings.

### Private chats

There is no local-models-only mode. Private means not stored: that is the [temporary chat](../usage/temporary-chat.md), which any model can serve.

### Another answer

An answer of another model to the same message, added below the first. It never moves the chat to that model, so the next turn goes back to the chat model at no cache cost. Who is asked is the choice of the person, see [Ask another model](../usage/rich-chat.md#ask-another-model): the app makes no claim that a model is stronger, dearer or slower.

## 6. Offline behaviour

This section is built. The exact rules are in [Without a gateway](../usage/rich-chat.md#without-a-gateway).

Recommendation: queue sends. Do not disable the composer.

| Option | Verdict |
|---|---|
| Disabled composer | Rejected. A thought typed on a train is the main use of a mobile agent, and a disabled field loses it. |
| Queued sends | Chosen, with limits. |

| Rule | Detail |
|---|---|
| Detection | No network, or the gateway does not answer within the connect timeout. Both read the same: `Cannot reach the server.` |
| What queues | Text messages and photo attachments, up to 5 queued. A pick on a card queues too. |
| What does not queue | Live, Image mode, Audio mode, Ask another model, and anything that needs an approval. These show `Needs the server.` and stay disabled. They cost money or need you present. |
| Queued message look | Normal bubble, an amber lamp and the tag `QUEUED`, with `Edit` and `Cancel`. A queued message is the only thing in the thread you can edit. |
| Order | Sent one at a time in order. The next starts when the previous reply ends. |
| When it sends | When the app is in the foreground and the gateway answers. Never in the background, because a tool call could need a gate and nobody would be there. |
| Time words | The time added at the tail is taken when the message actually sends, not when it was typed. A queued `in an hour` is resolved against the send time. The bubble keeps the time you typed it. |
| Stale | A queued message older than 24 hours is shown as `Old. Send anyway?` and does not send on its own. |
| Banner | A single slim banner above the composer, amber lamp: `OFFLINE. 2 queued.` with `Retry now`. It clears when reachable. |
| Reading | History, Library, Memory and the Timetable list stay usable offline. Tools that need the network show a lamp and `OFFLINE`. |
| Failure after send | A send that fails mid-turn is the existing error card with `Try again`. It is not requeued by itself. |

### Offline copy

| Place | Text |
|---|---|
| Banner | `OFFLINE. 2 queued.` |
| Banner action | `Retry now` |
| Empty composer hint | `Sends when you are online`, or `Sends when Studio answers` when one of several servers is away |
| Disabled mode | `Needs the server.` |
| Queued tag | `QUEUED` |
| Stale | `Old. Send anyway?` |
| Over the cap | `5 messages are waiting. Send or cancel one first.` |

## Acceptance checklist

Components
- [ ] The six v1 components render skeleton, ready, locked (where it applies) and fallback states.
- [ ] A component alone never changes what the message means: removing it leaves a complete answer.
- [ ] A pick adds one user message and locks the card, and the lock survives restart.
- [ ] Links ask before opening and show the full URL.

Modes
- [ ] Each chip is hidden when its Caps flag is false and nothing hides before the model list loads.
- [ ] Audio mode makes no chat model call.
- [ ] Search and Phone add their hint only at the tail of the newest user message. A byte comparison of the prompt prefix before and after a mode send is equal.
- [ ] A pick for the phone never skips a gate.

Images
- [ ] The prompt and model are shown. Variants show as a grid with per-tile state.
- [ ] Regenerate and Vary append and never edit the earlier message.

Audio
- [ ] The scrubber works with touch, arrows and TalkBack adjust.
- [ ] Dictated audio is deleted after send when Keep voice notes is off.
- [ ] The audio cache stays under its cap and an evicted clip shows the evicted state.

Which model answers
- [ ] The reason line comes from rules and matches the model that served the turn.
- [ ] Ask another model leaves the chat model alone and appends a labelled answer.

Offline
- [ ] The composer stays enabled. Five messages queue, in order, one at a time, only in the foreground.
- [ ] Image, Audio, Live and Ask another model are disabled offline with a reason.

Accessibility and copy
- [ ] Every state has a text label beside any lamp. Touch targets are 48px or more. 200% font does not clip.
- [ ] No emoji, no exclamation marks, no dashes used as punctuation in copy.

## Open questions for the owner

| Question | Default if unanswered |
|---|---|
| Keep dictated voice audio at all? | No. Off, with an opt-in for 14 days. |
| Does the gateway report model prices? | Assume not. Show relative cost only. |
| Is a sound or music model planned on the gateway? | Assume not. The Sound segment stays hidden. |
