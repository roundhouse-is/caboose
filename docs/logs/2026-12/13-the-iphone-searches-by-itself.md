---
type: Log Entry
title: "The iPhone searches by itself"
description: "The iPhone finds in the words of a message that it needs the web or a picture, as Android does."
tags: [log, update]
kind: Update
status: stable
---

A message that asks for a search, for facts that change or for a picture gets it on iPhone also when the model leaves it out. The decision model of the server is asked while the model starts to answer, and the first word waits for it at most 1.5 seconds. Without a decision model the app knows only a wish said in so many words. See [no modes](../../design/no-modes.md#on-iphone).

The decision model also judges now whether an answer speaks of a [chart](../../architecture/generative-ui.md) that is not there.
