---
type: Log Entry
title: "Live lets you choose how it talks"
description: "Where a server can talk in real time and Live can also run its usual loop, a chip lets the person pick Talk anytime or One at a time. The choice is kept per server and moves the same chat at once. The chip names the way, not the model, on both apps."
tags: [log, feature, android, ios, live, voice]
kind: Feature
status: stable
---

The owner decided on 17 December 2026 that the person chooses how Live talks, and that the app does not switch by itself for echo, because automatic switching is error-prone. The chip at the top of Live used to show the model's name, such as "LFM3 Audio 2B", which says nothing to most people.

Now the chip says **Talk anytime** (answers at once, and you can speak over it) or **One at a time** (waits until you finish, and works with every model and on the loudspeaker). A tap opens a small sheet with both ways, and the model's name is only in its small print and in what a screen reader says. The choice is kept for each server until it is changed, and Talk anytime stays where Live starts. A change during Live moves the same chat to the other way at once, with the line "Now one at a time." The switches on real failure stay, and they leave the choice as it was. Where only one way can run, the chip is not there. See [Live](../../usage/chat.md#live) and [realtime voice](../../design/realtime-voice.md#7-falling-back-and-mixing).
