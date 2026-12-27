---
type: Log Entry
title: "A run that is stopped goes on where it was"
description: "A run of the timetable that Android or iOS stops in the middle goes on in the same chat and does nothing twice. A step that may have been done already is shown with Do it again."
tags: [log, timetable, android, ios]
kind: Fix
status: stable
---

| Repaired | What it was |
|---|---|
| [A run that Android stops](../../architecture/scheduling.md#a-run-that-android-stops) | Android ends a long job, or the whole app, and starts the run again. It began from the top in a new chat, so a reminder or a calendar entry could be made twice. Now it goes on in the same chat from what was said and done |
| A step that was cut | One that only reads is done again. One that changes something, such as a mail, is not: the chat says "This may have been done already." with **Do it again** |
| A server that went away in the middle | The run ended as "did not run". Now it waits and goes on from its steps. A refused key ends it at once |
| A run that never ends | It was started again without a limit. After three starts Caboose gives it up and says so |
| [A run that iOS stops](../../architecture/scheduling.md#a-run-that-ios-stops) | One that ran when the app was closed counted as failed, and one that ran out of time waited until its chat was opened. Now both get their next try by themselves, up to three times |
| An answer on iPhone that was cut when the app was closed | Only its words were kept. Now its steps are too, so **Go on** does none of them twice |
| [A research that is cut](../../architecture/research-and-subagents.md) | Android stopped it two minutes after the screen went off and began it again at its first page, so a long one never ended. The iPhone began it again as well when it was paused. Now it goes on where it was on both phones, Android lets it run on with the screen off, and its report names each question that was not searched to its end. A server that is off, also behind a proxy, is waited for up to 3 days on Android and for as long as it takes on iPhone |
| A run that another one takes the place of | Run now, the next day or an edit could end a stopped run without a word. Now its chat says how far it came and shows "Needs a look" when a step may have been done, and a restart of the phone leaves it alone |
| Stop while a mail is on its way | The step said "Stopped." or stayed "running". Now it says that it may have been done already. The same after the app was closed in the middle of an answer on Android. The card below then offers only **Go on**, because **Try again** would do the step once more |
