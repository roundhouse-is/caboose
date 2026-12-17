---
type: Log Entry
title: "Built the improved first run on both apps"
description: "Connected opens the chat with What works behind a green line, the ways fold under Other ways, the model list is probed with one word, permissions explain first, and the remaining offers share the suggestion ledger."
tags: [log, android, ios, onboarding, permissions, models, suggestions]
kind: Feature
status: stable
---

Implemented the improved first run from [First run and quiet suggestions](../../design/onboarding.md) on Android and iPhone, keeping invariants 1, 2 and 4:

- **Connected opens the chat**: the Ready page became a sheet behind one green line (`Connected to <server>. What works`, showing its address when the server has no name and stacking the words above the button at accessibility text sizes) in the first chat and in Settings, gone once the first answer is in. Both welcome screens offer **I used Caboose before**, so a restore comes before the server question.
- **Quieter first question and connect**: ChatGPT, AI plans, a typed address and the example fold under **Other ways** with the decided order and Recommended mark and shorter lines; Roundhouse help and base URL wording moved behind **Where do I find these?**; the iPhone home computer page warns about the local network line before Connect.
- **Starters and model probe**: empty chats show at most three starters (news, reminder, plan, calendar when allowed in its place, draw when available), waiting for the list and staying away after a restore. A names-only list sends one word (`OK`) to each candidate and keeps the first that answers instead of asking for a bare name; the choice stays in **What works** and Settings. This uses stand-in servers in tests only.
- **Permissions at the moment**: reminder and research ask with a plain reason before the system notice question, iPhone offers notices on coming back rather than leaving, a line comes before the microphone and calendar questions (calendar through `CalendarConsent` on iPhone), and a new Android run asks for notices inside the run sheet when saved.
- **One ledger for offers**: notice, second opinion, folder and voice suggestions now use the shared ledger, its budget and **No thanks** first. Settings hides not-set states and Android shows **Allow exact times** only once a run exists.
- **Skipped as already built**: fix 4 (the offer ledger with the five checks and connection offer) and fix 14 (Tools hiding Draw an image and Make an audio clip when the server has no model) were already in the tree from the quiet suggestions work and were not redone.

Tests cover first-run path states, starter rules, folded ways, probe behaviour with stand-in servers, permission timing, quiet settings states and ledger-backed offers on both apps; shared ledger vectors still pass. A deliberate break of the three-starter limit made `StartersTest` fail and was reverted. `make lint test` passed; on the Mac the touched unit suites, the first-run, power, ChatGPT and home UI tests, the screenshot walk, and full `CabooseTests` ran. The measured clean-install emulator path is 7 taps and about 165 words for a names-only typed address (was 11 taps and 307 words) and 4 taps and about 130 words for Roundhouse (was 5 and about 250). Screenshots of each first-run step in light and dark, normal and largest text, for both apps are in the onboarding shots folder.
