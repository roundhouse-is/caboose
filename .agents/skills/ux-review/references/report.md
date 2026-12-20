# Report format

Write one line per finding, grouped by screen:

```
SEVERITY | file(s) | what is wrong | the fix
```

| Severity | Meaning | Lands with it? |
|---|---|---|
| BUG | Broken, unreadable, unreachable, or wrong: clipped text, a covered button, a missing state, a sending action without its ask | No |
| POLISH | Works but looks wrong: odd wrap, uneven spacing, a faint checkbox, a mismatch between the phones | No |
| UX | Works and looks right but confuses: an unclear next step, jargon, missing feedback | Fixed, or answered with a reason |

## Hand-back after fixes

List every item again, one of:

```
FIXED | item | shot file(s) it was seen in, light and dark where both exist
UNSEEN | item | why no shot shows it yet
```

An item is never marked FIXED from the code alone. No shot, then UNSEEN.

End with a coverage line, which lists the missing shots, and a verdict: PASS (nothing open) or FIX (findings open).

Example:

```
POLISH | ios-dark-largest-3-moved.png | "Undo" and "Open" run together in the toast, which covers "Add a paper" | stack the actions with a gap at large sizes; keep the toast clear of buttons
BUG | android-pick-dark-largest.png | "Move to another folder" wraps to three lines inside a round pill | stack the two buttons full width at large sizes
Coverage: no iPhone shots of the error state.
Verdict: FIX
```
