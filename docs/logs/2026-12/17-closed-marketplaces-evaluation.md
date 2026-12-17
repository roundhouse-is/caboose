---
type: Log Entry
title: "Closed marketplaces through the browser lane"
description: "The shopping design adds an evaluation of Kleinanzeigen and other closed marketplaces in the person's own signed-in session in the Android browser lane."
tags: [log, design, shopping, browser]
kind: Update
status: stable
---

[Help with shopping](../../design/shopping.md#closed-marketplaces-through-the-browser-lane) now has a section on closed marketplaces, after the owner's review comment. The person would sign in by hand in Caboose's own browser, the agent would search and read listings at a human pace while the person can watch, and every send keeps the browser lane's approval card. The terms of Kleinanzeigen, Vinted, Meta and Amazon forbid automated tools, so the page lists the risks with sources, what a lawyer would need to read, and a 30-day evaluation on a test account in the emulator with a pass bar. Nothing is built: phase 4b evaluates, phase 4c builds only if it passes, and the open-with-search-ready fallback stays otherwise.
