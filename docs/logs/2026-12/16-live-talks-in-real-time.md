---
type: Log Entry
title: "Live talks in real time"
description: "Where the server lists a model that hears and speaks by itself, Live talks to it over one session, with the chat's prompt, tools and approvals, and keeps the usual voice for every other server."
tags: [log, feature, android, ios, live, voice, privacy]
kind: Feature
status: stable
---

Live now talks to a realtime model when the list of the chat server states one, as Roundhouse does with `roundhouse.caps.realtime`. One WebSocket on OpenAI's GA events carries the sound both ways. The chat's frozen prompt and tools go once at the start, the time and memories go as a user item, and every tool call asks first as in a chat. A model that cannot use tools, or has no room for them, asks the chat model, which has them all. Speaking over an answer stops it at once, and the chat keeps the words that were heard. A phone without echo cancelling does not listen while it speaks, and a tap on the circle speaks over it. Each turn is saved as text, and the sound of the answers as one clip. The person's voice is not kept.

When the session does not open, Live goes on with the usual voice and says so. A server that refused is not asked again for a day, or until its key changes after a 401 or 403. Look hands over to the usual voice when the model is not known to see.

The [privacy policy](../../contribution/website.md#the-privacy-policy) gets a line: in this case the microphone goes to the server all the time Live is on and not muted. [Realtime voice](../../architecture/realtime-voice.md) says how it works and [Live](../../usage/chat.md#live) what you see.
