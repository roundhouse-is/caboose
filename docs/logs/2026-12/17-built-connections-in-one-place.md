---
type: Log Entry
title: "Built Connections in one place"
description: "Implemented Option A Connections across Android and iPhone with shared state/offer vectors, Settings pointer row, plus-menu entry, and missing-connection chat offers."
tags: [log, android, ios, connections]
kind: Feature
status: stable
---

Implemented Option A of [Connections](../../design/connections.md) across Android and iPhone, following the 17 December decisions:

- **Option A placement**: On Android, [Tools](../../usage/connections.md) opens on **Connections** (`Server`, `Web search`, `Memory`, `Mail`, `Other services`, `This phone`) with **Skills** and **What Caboose may do** levels below on the same tab; Android **Settings** drops Web search and Nowledge Mem and adds a **Connections** pointer row at the top. On iPhone, `Web search`, `Memory`, `Mail`, `Other services` and `This phone` form one **Connections** section directly under **Models** in Settings, while **Tools** keeps Auto mode, Skills and What Caboose may do.
- **Unified row states and counts**: Both platforms evaluate all five states (`On`, `Off`, `Needs you`, `Not working`, `Set up` / `Not asked`) via pure rules (`ConnRules`) tested against shared vectors (`connections.json`), keep non-checking last states when the device is offline, count only `Needs you` in the Connections heading (with no dot on the Tools tab), and show `"On this phone"` with `"Use Nowledge Mem"` when Mem has no address.
- **Chat offers and Invariant 1**: Missing search (Wikipedia fallback) and missing mail (`Sensor` decision-model `missing:mail` >= 0.6, no keyword fallback) render a calm offer once per kind per chat under the newest answer, never in temporary chats and never again after three **Not now** taps, without modifying the frozen prompt prefix or tool block; both `+` menus end with a fixed **Connections** row.
