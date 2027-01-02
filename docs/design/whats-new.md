---
type: Design
title: What's new
description: How a person hears what changed after an update, with one line on Chats and one page in Settings, from one file that also feeds the release on GitHub and TestFlight.
status: stable
tags: [design, update, settings, chats, release, android, ios]
---

# What's new

After an update somebody wonders what is different. Caboose says it where they are, once and quietly, and keeps it to be read later. The texts are in `WHATS-NEW.md`, see [What is new](../contribution/releases.md#what-is-new) for who writes them and the rules.

| Place | What it shows |
|---|---|
| **More settings**, above About | **What's new**, with the version of the app |
| Its page | Every version up to this one, newest first, starting with 0.17.0: **New** and **Fixed**, only the lines of this phone. After an update a thick rule, "You had 0.17.0 before", the first time the page is opened |
| Chats, above Today and Your turn on both phones (so Today items appearing do not push it down) | "Caboose was updated. **What's new**", with a cross |
| The foot of the side list on a wide Android screen | The same line |

## When the line shows

It shows when a version later than the last one seen has something under **New** for this phone. A version with repairs only gives no line. Once shown, it stays across navigation into chats and back. Only opening **What's new**, tapping the cross, or reaching expiry ends it until a later version has something new. It expires **7 days after first shown for that version**, using an absolute local timestamp kept with the ran and seen state. That timestamp is reset for a new version and cleared when seen. Going back to an older app and forward again does not bring it back.

The rule on the page names the version that ran before this one, also when its news was never opened. It is kept apart from the line, so the cross does not take it away. It goes when the page was opened once.

| The phone | What it counts as |
|---|---|
| Keeps a version | That version was the last one seen |
| Keeps none and has no server (on Android also: was never set up) | A first install. Nothing is news, and the line does not come |
| Keeps none and has a server | Updated from 0.18.1 or older, the last version that did not keep it. Nothing on the phone tells those apart, so the page has no rule and says nothing about it. The line on Chats comes as after any update |

The kept versions and expiry timestamp stay on this phone and are not in a backup.

## Choices

- **No sheet, no mark on the button of Settings, no request to a server.** The text comes with the app.
- **Nothing moves under a finger.** When the line goes, its room stays empty until Chats is opened again. Placing the line above Today means Today items appearing no longer push it down. In the side list it stands under the list, so the list keeps its place.
- **Expiry is local only.** The 7-day window uses a local timestamp on this phone, with no server call and no backup.
- **A file that cannot be read** gives no line and no row.

`News` on Android and `WhatsNew` on iPhone hold the rules, and `whats-new.json` holds the cases that both apps check.
