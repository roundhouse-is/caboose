---
type: Log Entry
title: "Caboose helps itself is built"
description: "app_status and app_change, the state card in the chat, the last fault store and the shared cases, on both apps."
tags: [log, android, ios, tools, approvals, settings]
kind: Feature
status: stable
---

Built option B of [Caboose helps set itself up and fix itself](../../design/self-help.md) on Android and iPhone:

- **Read tool and state card**: `app_status` reads one part (server, models, search, services, mail, memory, runs, phone, tools) from the same code that draws its screen and Connections rows. The report holds the state, the last fault and the offered fixes, never keys, message text or model rankings. The app draws the state card in the chat from the same report, with at most two buttons: the one fix and the way to the screen.
- **Fixes behind the gate**: `app_change` allows only the listed fixes. A check that reads does not ask, except a search service that bills each search, which asks in auto mode too; a download asks with its size in auto mode too. Keys, sign-ins, removals, auto mode, Always, system permissions and instructions are refused before the gate in every mode. A scheduled run reads state only.
- **Last fault store**: a small file outside backups keeps a short code, time and count per part item, and clears it when the part works again. The frozen prompt keeps its bytes: tool descriptions are fixed text and state lives only in tool results.
- **Shared cases and tests**: `android/app/src/test/resources/self-help.json` holds the report lines, card, fixes and asks for every part, forbidden changes and the model choice rule; both apps run it. Screenshots of the fault card, the all-well card and an `app_change` approval were made in light and dark at normal and largest text.
