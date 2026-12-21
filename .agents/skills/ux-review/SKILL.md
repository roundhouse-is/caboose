---
name: ux-review
description: Review the screens of a Caboose change before it lands, on both phones, in light and dark, at normal and the largest text. Use it when a change touches what a person sees, when a worker hands back screenshots, or when you are asked to check the UI, its buttons, defects or UX. It works in any agent harness. A reviewer can run it alone from a folder of screenshots.
---

# UX review

A screen change is done when a person can read it, act on it and trust it. That has to hold on both phones, in light and dark, and at normal and the largest text. This skill is the check before a change lands. It does not replace the design docs; it checks that the screens meet them.

## When

| Moment | Who | What |
|---|---|---|
| Before handing back a slice | The one who built it | Run the checklist on every screenshot of every changed screen |
| Before code | The designer, a reviewer when in doubt, then the owner | The mockups, by sections 4 and 5 of `.agents/rules/ux.md` |
| Before landing | The lead, or a reviewer agent it starts | Review every screenshot again, fully, never a sample |
| After a release | Anyone | Run it on the screens a person reported |

A slice with screenshots of one phone only, or without dark mode or the largest text, is not ready to review. Ask for the missing ones first.

## How

1. Collect the screenshots: each changed screen, each state (empty, working, done, error), on both phones, light and dark, normal and largest text. Name the files by phone, state, theme and size.
2. Open every image. Skipping is not allowed: the defect is often in the one not opened.
3. Put the two phones side by side for the same state, to compare their parts and words.
4. Check each shot against [the checklist](references/checklist.md).
5. Write one line per finding in [the report format](references/report.md), with a severity and a fix.
6. Send the findings back to whoever built the change. Land only once every BUG and POLISH finding is fixed and the shots are taken again. A UX finding is fixed or answered with a reason.

To hand the review to another agent, give it [the reviewer brief](references/reviewer-brief.md) with the folder and an output file. A smaller, cheaper model can do the pass; the lead then looks at every flagged shot itself.

## Accepted differences between the phones

Each phone follows its own platform. A reviewer does not flag these:

- Each phone's own navigation: the Android bottom bar, the iPhone rows or tab bar, and where Timetable sits.
- List rows on the iPhone against cards on Android.
- Platform icons.
- The length of a More menu.
- Platform row actions: swipe on one phone, buttons on the other.
- A title cut with an ellipsis.
- A row cut at the scroll edge in a mid-scroll shot.

Wording, colours, states, missing actions and anything clipped at rest are still flagged.

## Hand-back rule

When findings come back fixed, list every item as FIXED with the shot file it was seen in, light and dark both where both exist, or as UNSEEN. An item is never marked FIXED from the code alone. See [the report format](references/report.md).

## Tests while building

An agent runs only the tests it touched, plus lint. The full Android suite runs once, at landing.

## What it rests on

| Topic | Where |
|---|---|
| Largest text, contrast, solid grounds | "Large text" and "Accessibility" in `docs/design/foundations.md`, and the rule in `.agents/rules/code.md` |
| Colours and their measured contrast | `ui/Theme.kt` and `ContrastTest` on Android; the theme on the iPhone |
| Voice of the words | `.agents/rules/code.md`: plain, short, operational, no emoji |
| Consent | `docs/adr/0003-approvals-are-the-users-to-set.md`: an action that changes something or sends asks first, and its button cannot be restyled away |
| The iPhone | `docs/design/iphone.md` |
| Hierarchy, levers, words, design review, proposals | `.agents/rules/ux.md` |

When this review misses a defect, or flags what is right, improve it, see "Improving the rules" in `AGENTS.md`.
