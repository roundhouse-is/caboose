---
type: Log Entry
title: "Parts on iPhone"
description: "The iPhone app now has the delegate tool and its read-only parts, with the same tool bytes, limits, failure words, list and shared test vectors as Android."
tags: [log, tools, agents, android, ios]
kind: Feature
status: stable
---

Built the `delegate` tool on iPhone to match Android's [job in parts](../../design/subtasks.md):

- **Tool and gate**: The same `delegate` name, description bytes and `tasks` schema as Android. `Caps.research` is false when no text model on the server can call tools, and then `web_fetch`, `delegate` and `research` are hidden from chats and Settings; nothing is hidden before the model list loads.
- **Parts and limits**: A part gets the same read-only tool set (`web_search`, `web_fetch`, memory, calendar, past chats, mail, the helper `skill` variant without draft, `code_run`, and connected service tools marked read-only when allowed without a question), with `delegate` and `research` closed at depth 1. Up to three parts run side by side with the same seat and turn rules, one after another on a known program at home, and one part can be stopped while the others go on. A part never asks: a tool set to ask is not offered, and `calendar_read` reports missing permission instead of prompting.
- **Answers and list**: The chat result keeps Android's fixed layout, `<web_text>` marks, equal share of the room, page note, failure words including "The server reported a fault." and "It gave no answer.", and the note for tasks beyond three. The chat shows the running list with stop and state marks, the folded line with its time, and the opened list with each part's report. Saved steps keep parts with names and reports blanked and capped at 400 characters.
- **Tests and vectors**: Shared `delegate.json` runs on both apps for task parsing, names, formatting, list words and the tool-spec hash; Android `DelegateVectorsTest` and iPhone `DelegateVectorTests` cover it. iPhone tests add a stand-in server for parallel parts, the depth limit, a failed part, an approval inside a part, and the tool hidden without a tool-capable model, plus stop and cancellation tests. Breaking `PartWords.folded` on purpose made `DelegateVectorTests` fail on iPhone; restored, it passed.
- **Checks and shots**: Android `make lint test` passed for both flavors. On the Mac the touched suites passed, then full `CabooseTests` passed once (1408 tests in 152 suites). Screenshots of a delegated job running and done, light and dark, normal and largest text, on iPhone and Android side by side, with invented data and the `seed_parts` / `CABOOSE_SEED_PARTS` debug seeds, are in the shared `delegate-shots` folder.
- **Docs**: Updated [A job in parts](../../design/subtasks.md), [Research and sub-agents](../../architecture/research-and-subagents.md), [iPhone design](../../design/iphone.md) and the debug flags.
