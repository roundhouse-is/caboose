---
type: Design
title: Room for the words in Live
description: Where the turntable, the words, the cards and the buttons of Live stand in each state, by one rule on both phones, so that nothing jumps and nothing is cut.
status: stable
tags: [design, live, voice, layout, accessibility, android, ios]
---

# Room for the words in Live

Live had four things that wanted the same height: the turntable, the answer, a card and the buttons. Each new word pushed the others around. Now each has a place of its own. The mockups are in `design/live-room/index.html`.

## Where things stand

| Part | Place |
|---|---|
| Head | On air with the time, and the chat it goes to. The camera is told beside the place, so its line moves nothing |
| Turntable | Large before the first word. With it the turntable goes to the top left in 0.3 s, once, and stays there |
| State and what you said | Beside the small turntable |
| Answer | Starts at the top, under the turntable, in bold body letters |
| Cards | Stand on the buttons. The newest is the lowest |
| Buttons | At the foot, solid. They never move while you talk |

"Say something" and "Goes on with the screen off." stand under the large turntable, and go with the first word.

## The rule

`LiveRoom` takes the heights and gives each part its share. It knows no screen. Both phones have it, and `live-room.json` holds them to the same numbers.

1. A card that asks gets its height first, up to where two lines of the answer are left. It gets 250 even when less than that is left, and in the largest text all of the room, so that the day and the time are seen before the yes. Its buttons are always whole. When its words have no room, they scroll inside the card, and an arrow over the buttons says that there is more. A tap goes on by three quarters of what is seen, so nothing is jumped over, and at the end the arrow leads back to the top.
2. Three lines of the answer stay in sight, or two in a window under 700 high.
3. The other cards get what is left, and scroll when that is too little.
4. Of the words of an answer there is a whole line or nothing over a card that asks. In the largest text, and in half a screen, the bar of that card says what the yes is for and scrolls with the rest: the title, or the day and the start of an event, as in "Add Tue 2 Mar, 14:30?".
5. When a card that asks leaves less than two lines, the turntable gives way. The state and what you said stay. This is the one case in which the first line of the answer moves.

Only what scrolls fades out, at the edge where there is more. The head and the buttons have no fade.

## The answer

It is 28 high, 22 when it starts with more than 110 letters, and 24 in a small window. The first words set the size, so an answer that grows does not shrink while you read it. A short answer is never cut to its last words.

A growing answer is followed to its end. When you scroll back, it stays where you are until the next answer.

## Other windows

| Window | What is different |
|---|---|
| Landscape phone | Head, turntable and buttons stand on the left, the words and cards on the right. **Speak over the answer** stands under the words, also with the camera on |
| Small phone | The turntable beside the words is 72 across instead of 96. The picture of the camera is 96 high, so turning it on moves the words down once |
| Half a screen | **Always for this tool** scrolls with the words of a card that asks, so the question and the day have its room |
| Camera on | The picture of the camera takes the place of the small turntable |
| Largest text | No turntable beside the words. The words, the cards and the switch of the camera scroll as one. A card that asks still stands on the buttons, with **Allow once** above **Not now**. While it asks, **Look** and the switch of the camera are not there |

With reduced motion the turntable is small at once. A screen reader goes from the head over the state, the words and the card to the buttons, and hears nothing of the turntable. In landscape the left side comes first. [The wave](live-wave.md) in it is a page of its own.

## Pictures, result rows and the working row

One open card stands in the existing card area at a time, newest on the buttons; older pictures and done cards fold to compact rows above it. In largest text it sits inside the single scroll under the answer and before the camera switch and Live way chip. In landscape or a short window it stands in the right column's card area. The words keep their top and line reservation, and the head, buttons and camera switch stay still. Only the card stack fades where it scrolls. With the camera on, cards stay on the buttons and do not cover the camera preview or bar.

Ask cards stay pinned on the buttons with priority and height first (rule 1 above), so the picture, working and result stack sits above them. If an ask card leaves less room than the room-rule minimum (48 dp, unless the stack itself is shorter), the stack above it is not shown; an open large viewer closes when an ask card arrives. Weather keeps its existing card unchanged, done cards with Undo stay in the same stack, and plain read-only steps stay track lines (up to 3 calls, newest nearest the buttons).

| Content | In Live | Rule |
|---|---|---|
| Generated image (1, or 2 to 4 takes) | Picture card, open in the card area | Replaces its step line; newest open, older ones fold to 56 dp rows |
| Chart, native visual card with a large view, locked-page visual, document, bill, letter | At most one open result row | Green done lamp, bold title, one small summary line, 56 dp min; older ones fold to title-only compact rows. Tap opens the same large view over Live; closing returns to Live unchanged (talk continues except for the full-screen document page). Replaces its step line; failure leaves the failed step line |
| Lists, text cards, tables, forms, interactive controls, attached photos, audio clips | Not shown | Stay step lines (or in the chat only). No interactive controls run in Live |
| Weather, ask card, done card with Undo | Existing card | Unchanged |

### Picture card

- **Frame and fit:** Full stage width (window width minus 40 dp, or the right column in landscape), 14 dp radius, 2 dp neutral border (not green), dark card ground and near-black picture ground. The whole picture is fitted without cropping and centred; letterbox bars use the picture ground.
- **Fixed height:** `min(cap, available rest height - caption - card padding)`, independent of the picture's aspect ratio. Cap is 196 dp normal, 140 dp under 700 high or in landscape, and 168 dp at largest text. Below 120 dp, or in a very short window or half a screen where it would be cut, it becomes the compact picture row.
- **Caption and labels:** One line below the picture from the message text (ellipsis at normal text, up to 2 lines at largest text), omitted if empty, never drawn over the picture. Technical model or route labels never appear in Live.
- **Several takes:** One card at the same height showing the first ready take, with a dark pill count badge (for example "1 of 4") inset 6 dp from the top-right corner counting ready takes. Updates fill in place without changing height or the shown picture; the caption stays the shared prompt.
- **Compact picture row:** 56 dp high, 14 dp radius, 2 dp neutral border, 40 x 40 rounded thumbnail on the left, bold "Picture" (or "4 pictures" for a set) and small caption below. Used for older pictures and when the frame cannot fit 120 dp.
- **Viewer:** Tapping the card or compact row opens the existing full-screen viewer at the shown picture (whole picture, black ground, Close, Share, Save, swipe paging for several). Close or Back returns to Live unchanged. Talk continues underneath; an ask card closes the viewer.
- **Replacement:** A new request for another picture or change folds the previous picture to a compact row without blanking it while the working row runs.
- **When there is no picture:** Failure shows a compact row with a red accent dot, **"No image was made."**, and **"Ask again to try."** (no button, stays until the next turn, replaces the step line). A missing or deleted file shows a compact row with a neutral dot and **"The picture is no longer on this phone."** (replaces the step line). Refused permission, skipped tool, no image model or blank image show no card and leave the words and existing step line. No empty or fake frame is shown.

### Working row

One compact row (56 dp, growing upward to 72 dp with a second small line; 14 dp radius, 2 dp neutral border, dark card ground) stands in the card area while long work runs. It has no skeleton, shimmer, empty frame or progress bar.

- **Timing:** Appears once a visible tool step has run for 1 s (after any permission card), so quick lookups never flash. Replaces the running step line (never both). The wait line keeps "Thinking", server loading and silence; tool progress text moves into the working row.
- **Image wording:** Main line **"Drawing an image…"** (or real progress such as **"Drawing 4 images"**). Second small line **"Still drawing."** at 10 s, changing to **"Still drawing. This is taking longer than usual."** at 45 s.
- **Other work wording:** `document.write` -> "Writing the document…", `research` -> "Researching…", `web.search` -> "Searching the web…", `web.fetch` or reading pages, files, bills and letters -> "Reading…", `code.run` -> "Running code…", `computer.*` or `screen` -> "Using your computer…". Anything else shows **"Working…"** with the tool's plain name in the small line. Parts lists show progress such as "2 of 4 parts done" in the small line.
- **Stop:** Text/outline button on the right, at least 48 x 48 dp, labelled **"Stop"**, offered only for work safe to abandon (drawing, writing, research, reading, searching, code, computer jobs; not tools that send, add or change something outside the phone). Tapping cancels the current turn's work, not Live: **"Stopping…"** (button disabled), then **"Stopped"** with a hollow neutral dot for 1.5 s, then clears. Live keeps listening; the red X still ends the talk. Late results after Stop or after new speech supersedes the turn stay in the chat only and do not open in Live.
- **Transitions:** When an image arrives, the working row turns into the picture card in place on the bottom anchor (about 120 ms cross-fade, no "done" flash, no step line), even if answer words are still coming or arrive later. Other tools finish into their result row, done/undo card or done step line. Failure replaces the row in place and stops timers.

### Shared numbers (`rich` in `live-room.json`)

Card geometry stays 14 dp radius, 2 dp neutral border, and at least 48 dp tap targets.

| Name | Value | Meaning |
|---|---|---|
| `cardGap` | 8 dp | Gap between cards in the stack |
| `row` | 56 dp | Compact picture row, result row, working row (1 line), failed row |
| `rowTwo` | 72 dp | Working or failed row with a second small line |
| `rowThumb` | 40 dp | Thumbnail in a compact picture row |
| `pictureMax` | 196 dp | Preview frame cap, normal window |
| `pictureLow` | 140 dp | Preview frame cap, window under 700 high or landscape |
| `pictureBig` | 168 dp | Preview frame cap, largest text |
| `pictureMin` | 120 dp | Below this the compact picture row is used |
| `pictureBadgeInset` | 6 dp | Count badge inset from the picture frame corner |
| `workWaitMs` | 1000 ms | Wait before a running tool shows the working row |
| `workStillMs` | 10000 ms | Second line "Still drawing." appears |
| `workLongMs` | 45000 ms | Second line changes to "Still drawing. This is taking longer than usual." |
| `stoppedShowMs` | 1500 ms | "Stopped" stays before the row clears |

### Accessibility, motion and privacy

| Topic | Rule |
|---|---|
| Screen reader order | Head, state, words, cards (working row, picture card, result row, compact rows), buttons. Left column first in landscape. In largest text, cards sit right after words and before the camera switch and Live way chip |
| Picture card | One button node: "Generated image. {caption}." (or "Generated images, 1 of 4. {caption}.", or "Generated image" if empty), hint "Opens large". Full caption is read even when truncated; never repeated as a separate node |
| Working row | One polite live region ("Drawing an image. Stop, button." on first show; second line announced once on change). Stop is its own button ("Stop drawing" or "Stop {work}"). No focus steal. When the picture arrives, announce "Image ready." once |
| Failed row and voice | One node: "No image was made. Ask again to try." (lamp is decorative). Live's voice never reads cards aloud. Viewer keeps its focus trap, Close label and reachable pages; Back closes the viewer first |
| Largest text | When the working row first appears or turns into the picture card, bring its top into view once if off screen (not again after the person scrolls away) |
| Motion and contrast | Amber dot pulses slowly while running; static under reduced motion, with no entrance animation or cross-fade (instant hand-off). Dark ground only: paper text on Coal, soft text on card surface, amber lamp beside its word, accent only on failed text, dark pill with paper text for the badge |
| Locked and temporary chats | Same lock rules as chat: locked health folders or locked chats keep the picture card and viewer behind the lock or show the existing locked line, and never show a locked folder's picture as a thumbnail. Temporary chats keep pictures in memory only |
