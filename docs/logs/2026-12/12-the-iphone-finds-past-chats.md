---
type: Log Entry
title: "The iPhone app finds what was said in past chats"
description: "The model can search the saved chats by words and by time, and a tap opens what it found."
tags: [log, update]
kind: Update
status: stable
---

`chats_search` is on iPhone with the rules of Android. It looks through the saved chats, without temporary ones and without the chat that asks. The chats that it found stand under the answer, unless the answer has a link, and in the opened step. The cases are shared in `past-chats.json`. See [finding past chats](../../architecture/past-chats.md#on-iphone).
