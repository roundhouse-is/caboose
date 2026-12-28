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
