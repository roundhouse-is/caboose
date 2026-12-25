---
type: Guide
title: Screen control
description: "Let Caboose use other apps in the full build: setup, the app list, what it asks, and how to pause or stop it."
status: draft
tags: [automation, consent]
---

# Screen control

Caboose can use another app for you by reading its screen and using its controls. It is only in the `full` build, it is off until you turn it on, and it is slower than a direct tool or Caboose's own browser.

Android does not let Caboose control Chrome or Firefox directly. For most web tasks it uses its own browser. Use screen control when you need your own tabs or sign-ins there.

## Turn it on

Open Settings, **Screen control** and follow the four steps. The last one is in Android:

1. Tap **Open App info**, then the menu, then **Allow restricted settings**. Android 13 and later needs this for an app installed outside a store. The menu entry may appear only after you have tried the switch once.
2. Tap **Open Accessibility settings**, choose **Caboose screen control** and switch it on.
3. Come back and tap **Finish**.

A chat that was already open does not gain the tool. Start a new chat.

## Choose the apps

| Mode | Meaning |
|---|---|
| Ask first | Every task shows a card before it uses the app. New apps start here. |
| Allowed | Tasks start without that card. Submit, buy, post, send and delete still ask. |
| Off | Caboose behaves as if the app were not there. |

If a task names an app that is not on the list, a card asks. **Allow for this task** lasts for that reply; **Always allow this app** adds it as *Allowed*. With auto mode on there is no card, and the app is used for that reply only.

Settings, Caboose itself, password managers, code apps, banking and wallet apps cannot be added. Banking apps are found by name, so one with an unusual name may appear in the list: set it to **Off**, or a task in auto mode may open it. A screen with an IBAN, in any app, asks before a button that sends or pays, also in auto mode.

## While it works

Ask in chat, for example "open Maps and find the next bakery". When another app offers a direct link or Android action (such as opening a place in Maps, opening a URL, dialing, composing a mail or message, setting an alarm or timer, adding a calendar event, or sharing text), Caboose tries that direct route first using what your phone has installed, and falls back to driving the app on screen if no direct route fits or works.

- **Direct views** (a place in Maps, a web address, or an app link) open without an approval card.
- **Direct actions** (dialing, composing mail or messages, sharing text, setting an alarm or timer, or adding a calendar event) show an approval card first, with **Not now**, **Always in this app**, and **Allow once**. Auto mode grants them when turned on.
- **Trace**: the task card and saved step say which route ran, such as **Opened Maps at 12 Harbour Road** for a direct route or **Used the screen** when Caboose drove the app on screen.

When screen control drives an app on screen, a red **STOP** button sits over the other app from the first step to the last.

| You do | It does |
|---|---|
| Tap **STOP**, or Stop in the notification or the chat | Ends the task at once and says what was and was not done. A question that waits in the chat is answered with "stopped", so the step it asked about is not done. |
| Touch the screen anywhere else | Pauses. Tap **PAUSED, tap to resume** to hand back. |
| Drag the button | Moves it along the side of the screen. The place is remembered. |
| Hold the button | Offers Pause, Stop and Open Caboose. |
| Switch the service off in Android | Ends the task and explains. |

When it is finished, **Done. See the answer** takes the place of the button for about ten seconds. Tap it to go to the chat. If the chat needs an answer from you meanwhile, **NEEDS YOU, tap to answer** stands next to the button.

Before it submits, buys, posts, sends or deletes, a card shows the button and the values on the screen. Caboose asks your gateway's decision model what a button does, in any language. When the model is unsure or cannot be reached, the card says **Unclear control** and asks. **Always in this app** stops those questions for that app; **Ask before sending again** on the app's row brings them back. [Auto mode](chat.md#approvals) answers both kinds of card, except for an app that is not on your list.

Passwords, one-time codes and card details are yours. Caboose does not read or type them. It stops and waits while you sign in, enter a code or solve a captcha, and you hand back.

## What is sent

The text and control names of the app's screen go to your gateway as part of the chat. A saved chat keeps its steps and what was typed, not what the screen showed. In a [temporary chat](temporary-chat.md) nothing is kept, and only the Stop and "Caboose needs you" notifications appear. They carry no text from the app or the chat.
