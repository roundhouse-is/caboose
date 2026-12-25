# Checklist

Check every screenshot against each group. A finding names the file and what is wrong.

Accepted differences between the phones (see `SKILL.md`) are not findings.

## Buttons

- The full label shows, with no ellipsis and no clipping.
- No odd wrap: no text squeezed into a round pill, and no label broken one word per line while a wider layout is possible.
- Buttons side by side that do not fit stack full width, the main action first.
- A main or confirming button beside a dismissive one (Cancel, Not now, No, Back, Close, Later, Keep editing) puts the dismissive button on the left and the main one on the right; stacked full width at the largest text keeps the main action on top, and equal answers such as Same bill / Not the same or Belongs here / Not this keep their order.
- Touch targets are at least 44 by 44 pt (48 dp on Android).
- Buttons match their neighbours in style, size and spacing. One main action per area. A destructive or sending action looks like one and asks first.
- A button's words say what happens ("Send", "Keep 3 orders"), not "OK" or "Submit".

## Layout

- Nothing overlaps: no toast, bar, sheet or keyboard covers content or a button the person needs.
- Nothing is cut off at an edge or clipped inside its box, and text does not touch an edge.
- Words do not run together ("UndoOpen"): actions in a line keep a gap, and stack at large sizes.
- At the largest text the screen shows content, not mostly bars. The main content and its next step are reachable by scrolling, with nothing pinned that hides them.
- Spacing and alignment follow the neighbouring screens. Headings have room above them.

## Noise

- No system alerts (permissions, notifications), keyboards or test banners ("Cannot reach the server") unless the shot is about them.
- No debug text, placeholder text, raw IDs, ISO dates, codes or JSON a person should not see.

## Contrast and theme

- Text, icons, checkboxes and their ticked state are clear in light and dark. Nothing a person must read is faint or greyed out.
- A disabled control is still readable. Prefer hiding or a clear working state over a faded screen.
- Colours come from the theme. Text stands on a solid ground, not on a picture or a gradient.

## Parity

- The two phones show the same parts, in the same order, with the same words for the same state. Each platform's own controls are fine (a sheet, a menu); different content is not.

## Hierarchy

- One main thing per screen and per card; the eye lands on it first.
- Machinery (steps, reads, sources, costs) is never larger than the answer.
- Each fact appears once: no repeated text between a summary and the card below it, a title and the heading, or a card and the step list.

## Words

- A fault says what happened and what to do. A failure the app recovered from is not on a card.
- A choice is named by what the person gets; exact names stay where the person picks by them.
- Plain words, sentence case, no jargon, no typos, no emoji. Headings are styled like their neighbours, with no shouting caps where the rest are not.
- Numbers, dates and amounts read the way a person says them ("Wed 30 Dec", "189.90 EUR").

## Flow

- The next step is obvious: one clear action, and it is on screen.
- An action gives feedback at once: a working state ("Keeping 3 orders") where it happens, then the result, and Undo where the design gives one. A screen reader announces it.
- Empty, error and offline states say what happened and what the person can do.
- A way out of something half done comes back to it: back, the gesture, the arrow and **Done** all lead to the same step with everything kept (H6 in `.agents/rules/ux.md`), since a lost step reads as a broken app.
- Nothing is offered that cannot work: a feature with no model or no service behind it is hidden.
- A new setting, banner or question names what the app cannot know.
- A new guard, limit or confirmation names the real harm it stops and what it costs the person (L8 in `.agents/rules/ux.md`). One that serves nobody is a finding.
- A result in a chat with a form (choices, numbers, a date, a place, a plan) is something to use, and the next tap is on it. A card that only repeats the answer goes. See section 6 of `.agents/rules/ux.md`.

## Coverage

- Every changed screen and state has shots on both phones, in light and dark, at normal and the largest text.
- List any missing shot as a finding of its own.
- The delivered screens match the agreed mockups, or the difference was shown to the owner.
