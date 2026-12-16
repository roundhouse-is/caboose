---
type: Log Entry
title: "OpenCode Go, and any server by its address"
description: "OpenCode Go is a plan under I have an AI plan already, lists in the shape of models.dev are read, and a typed server is found with or without /v1."
tags: [log, update, android, ios, servers]
kind: Update
status: stable
---

**OpenCode Go** is now under **I have an AI plan already**, after Mammouth, on both phones. Paste a personal key from the OpenCode Console; Caboose checks it on Go's usage page and tells a bad key from a key without Go. The page says what leaves the phone: messages go to OpenCode and on to the company that runs the model, in Europe or the US, kept from 0 to 55 days by model. Only chat is offered, since Go has no models for pictures or voice.

Every request to Go carries the id of the chat in `x-opencode-session` and Caboose's own user agent. Go refuses a request without them with a 400 before it reads the key, which a library's user agent also causes. The id is a header, never a part of the prompt, and the same bytes for every request of a chat. Both apps now send `Caboose/<version>` as their user agent to every server.

A model that Go serves only in the Responses format is asked there, with the tools one by one. One served only in Anthropic's or Google's format is not offered, by what the list states. A free model that Go keeps for its own app answers 403: Caboose says so in plain words and does not offer it for a day.

Lists in the shape of [models.dev](https://models.dev) are read for any server: tools, photos, the window, the price and the format of each model. What a row does not say stays unknown.

**Type an address** takes any server that speaks like OpenAI, with or without a key. When its model list is not under `/v1`, Caboose asks once more without it and then leaves `/v1` out of every path of that server. No extra field was needed.

[Capability-aware model selection](../../architecture/model-routing.md#formats) has the formats, [service sign-in](../../architecture/service-sign-in.md#requests-that-differ) the headers, and [model servers](../../usage/model-servers.md#what-a-service-costs) what you see.
