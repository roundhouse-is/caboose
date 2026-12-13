---
type: Log Entry
title: "A server without auto is no fault on iPhone"
description: "Where nobody chose a chat model, the iPhone uses the only one there is or asks for one."
tags: [log, update]
kind: Update
status: stable
---

The iPhone app now does what the Android app does when you chose no chat model and the server has no `auto`. With one chat model it uses that one and does not keep it as your choice. With several it says "Choose a chat model for" your server, and **Choose** opens the list. Nothing is sent before that. A model you chose and that is gone is still named. See [When a model is gone](../../usage/model-servers.md#when-a-model-is-gone).

A backup says whether you typed `auto` yourself, so that a guess does not come back as a choice.
