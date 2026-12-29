---
type: Design
title: Report a problem or a wish
description: One page on both phones that takes a problem or a wish, shows all that goes with it and opens a finished mail, and the choices behind it.
status: stable
tags: [design, reports, settings, chat, privacy, android, ios]
---

# Report a problem or a wish

One page: one sentence, everything that goes with it, one button. What a person does with it is in [the guide](../usage/report-a-problem.md).

| Way in | Opens with |
|---|---|
| Settings, last row, **Report a problem or a wish** | The page the person was on before Settings |
| More under an answer or a picture, **Report this answer** | The answer attached |

## What goes with it

| Piece | Problem | Wish | Form |
|---|---|---|---|
| Words | Yes | Yes | Up to 10,000 characters. The field keeps up to 50,000 and the page and the mail say that the rest is left out |
| Version, phone, system | Yes | Yes | |
| Page | Yes | | A name from a fixed list, never a title |
| Kind of server, name of the model | Yes | | Never address, key or the name the person gave it. Of a model that is called by its file only the name of the file. A computer of the person is "Own computer" |
| Answer | From **Report this answer** | | The one answer, up to 20,000 characters on Android and 8,000 on iPhone, where the mail is one long link |

## Choices

- **The page shows the mail, line by line.** Nothing is in the mail that the page does not show.
- **The page is remembered as a place, not as a title.** The app keeps the last five in memory only, from a fixed list, so no name of a folder can reach a report. Settings itself does not count, a page in it does.
- **A key is taken out by the rules that blank [kept steps](../architecture/context-engine.md#what-is-not-kept)**, and by a few more forms in `Report`: other server keys, a bearer token, and a name and password in an address. The person sees where, and can put it back.
- **The words are marked only while nobody types.** Text that changes under a finger is worse than a key that goes a moment later.
- **The button stays at the foot**, also at the largest text. Beside the keyboard, and with the largest text on iPhone, the line about who gets it moves to the end of the page, and on a low screen the button too, to leave room for the words.
- **A pull does not close the page on iPhone once there are words**, because it is most often meant for the keyboard. Back and **Done** close it.
- **The page stays after the button.** The app cannot know whether the mail was sent, so it says where it is.
- **No mail app** opens the share sheet, and the line above the button names the address.

`Report`, `ReportPlace` and `LastPages` on both phones hold the rules, and `reports.json` holds the cases that both apps check.
