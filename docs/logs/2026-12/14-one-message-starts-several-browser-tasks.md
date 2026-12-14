---
type: Log Entry
title: "One message starts several browser tasks"
description: "On Android, a message about two or three web sites is done side by side, each with its own page, question and Stop."
tags: [log, update]
kind: Update
status: stable
---

"Compare the price of this kettle in these three shops" now opens three pages at once on Android. One card shows them as rows, what needs the person is first, and the answer comes once. Each purchase, message or deletion asks for its own site. A page that is lost opens again by itself if nothing had been done there. If something had, the answer says that the last step is not known.

It uses [jobs in parts](../../design/subtasks.md): the parts got the browser tools, so the text of `delegate` changed once, and each open chat is read again once after the update. A server that takes one request at a time gets them in turn.

It was tried with invented shops and a stand-in model. How often a real model splits such a message is not measured.

[Chat](../../usage/chat.md#several-sites-in-one-message) says how it works for the user and [In-app browser lane](../../architecture/browser-lane.md#one-message-several-tasks) how it is built.
