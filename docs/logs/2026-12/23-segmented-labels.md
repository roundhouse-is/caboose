---
type: Log Entry
title: "Choices keep their words whole and their size"
description: "Issue 62 on Android: the segmented control no longer shrinks a label such as Acts without asking; words that do not fit side by side in their own size stand in a flow, one line under the other as far as they must."
tags: [log, settings, tools, large-text, android]
kind: Fix
status: stable
---

Issue 62 (owner report on Android, 20 Dec): in the settings of a tool group, the choice between **Acts without asking**, **Asks first** and **Off** set the longest word smaller and smaller until it was hard to read. It was still so on main: at normal text on a 320 dp and a 411 dp wide phone, and at 120% and 130%, the word was drawn at 5.5 to 9 sp instead of 12 sp, and at 130% on the narrow phone it was cut off.

## What changed

- **Android:** `Segmented` measures its words in their own size before it draws them. When every word fits in its share of the pill, the pill stays as it was, but a word is never set smaller. When one does not fit, all words become choices in a flow: side by side where they fit, else one under the other, and a single word wider than the screen wraps between words instead of being cut. Large text still takes the flow for many or long words. The words did not change.
- **Other places:** every use of the control gains this: look, backup, folder or Drive, key, mail ports, retention, SMS or WhatsApp, share, currency, whose turn, repeats, weekdays, speech speed, the side panel tabs and the screen rules. Short words keep the pill; long sets such as weekdays at a narrow width become a flow.
- **iPhone:** not affected. The level is chosen in a `ChoiceRow` that opens a list, with no segmented control and no shrinking label.

## Tests and shots

- **Android:** `SegmentedLabelTest` checks that every word is drawn at 12 sp or more, whole, on one line, at one size, inside its place, at 100%, 120%, 130%, 150% and the largest text, on 320 dp and 411 dp, light and dark. It was red on the old control (3 of 5 sizes) and passes with the fix; its other tests cover each other caller at three text sizes.
- **Shots:** in the shared `label-size-shots` folder, before and after.
