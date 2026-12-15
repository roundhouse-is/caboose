---
type: Log Entry
title: "Realtime voice in Live, a design"
description: "Why Live does not use a server's own live voice yet, what OpenAI, Gemini, OpenRouter, Roundhouse and home servers offer, and how Live would use it where the server says so."
tags: [log, update, voice, live]
kind: Update
status: stable
---

Live hears, thinks and speaks in three requests that every server understands. A model that hears and speaks in one open session needs another protocol, and a ChatGPT plan does not allow it at all. [Realtime voice in Live](../../design/realtime-voice.md) compares what each service offers, finds such a model from what the server's list says and a short check, keeps the tools, approvals and prompt of the loop, and keeps the loop for every other server. Nothing of it is built.
