---
type: Log Entry
title: "An answer says what was not done"
description: "A written answer that says something was saved, or that tells of your own things without a look, is put right or gets a line that says so."
tags: [log, chat, tools, decision-model, android, ios]
kind: Fix
status: stable
---

| Repaired | What it was |
|---|---|
| [An answer that says it saved something](../../architecture/model-routing.md) | "I have saved your bike details" stood at the end of a long answer, and nothing was saved. The check looked at short answers only, and at none once the chat had done something |
| A question about your own things | In a long chat the calendar, the mail or a folder was not looked at, and the answer came from what was said before. The model looks now |
| An answer that was cut | A half answer was judged. It is judged once now, as a whole, after Go on |
| An answer that says it again | It stood there as if it were true. A last line says that it was not done, or not looked up |

Live checks a spoken answer as before.
