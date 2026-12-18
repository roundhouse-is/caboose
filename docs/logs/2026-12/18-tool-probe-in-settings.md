---
type: Log Entry
title: "Manual tool-probe check in Settings"
description: "A one-tap check of the chat model measures tools, JSON answers and photos with small fixed requests, stores the measurement and lets Caps and app_status use it."
tags: [log, models, tools, settings, vision, android, ios]
kind: Feature
status: stable
---

Built the manual **Check what this model can do** row on both apps (backlog #7):

- **The check**: Under the chat model row, one line says it sends a few small requests to the server for this model and costs a few tokens. A tap sends three separate fixed requests: a tool the model must call, a JSON answer, and a tiny photo when the list does not say the model takes no photos. It recognizes a native tool call, a call written as text, a refusal, a plain answer, JSON and photo results, and never runs on its own. Each request is separate, so a chat's prompt prefix is unchanged.
- **Stored measurement**: `ModelCheck` is kept with each server's list (`SavedList.checks` on Android, `ModelList.checks` on iPhone). `Caps` and the router use the measured tools, photo and JSON facts over the list's claim or a pool alias promise, while a later real request still wins. A measured refusal or plain answer hides tool features; a text-call measurement keeps tools in words; a refused photo hides photos; a yes offers them. `app_status` and the self-help **Models** report explain from the measurement when present.
- **Tests and vectors**: Shared `tool-probe.json` runs on both apps for plain lines, the self-help summary, and measured Caps results that contradict the list. Android `ModelCheckTest` and iPhone `ModelCheckTests` add stand-in servers for a model that calls tools, one that writes the call as text, one that refuses, and a list that says no photos and gets no photo request.
- **Checks and shots**: Android `make lint test` passed. On the Mac the touched suites passed, then full `CabooseTests` passed once. Screenshots of the probe before, running and showing results, light and dark, normal and largest text, on both apps, are in the shared `probe-shots` folder.
- **Docs**: Updated [Model servers](../../usage/model-servers.md), [Capability-aware model selection](../../architecture/model-routing.md) and [Context engine](../../architecture/context-engine.md).
