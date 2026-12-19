---
type: Log Entry
title: "Health round 2a and findings 8, 9 and 27 on both phones"
description: "The practice is found, its page read politely once a day, closures and holidays move order days earlier, the practice and order sentence share one card, and the medicine card, order sheet and editor take the review fixes."
tags: [log, health, folder, android, ios]
kind: Feature
status: stable
---

[Your health](../../design/health-folder.md#round-2a-the-practice) has round 2a on both phones: bank holidays in Germany, the UK and the Netherlands; the practice found by its name through a model request with no tools; its page read politely once a day with robots rules, ETags and a kept morning minute; closures, an away doctor and offers in **The practice**; closures moving order days earlier and never later. The practice page and its order sentence stand on one card, and the mail step keeps no "How far back" choice in the mock.

The UX review findings 8, 9 and 27 are fixed on both phones: a collect medicine says **Pick up by** with **Collected** and a past day in red, the order sheet keeps **Copy** and **Call the practice** in its sticky footer with **I ordered** under them and the request folded to three lines with **More**, and the medicine editor is titled with its medicine and saves changes. Certainty is written in plain words. Shared vectors in `android/app/src/test/resources/health.json` cover holidays, closures, practice search, page choice and notices. Screenshots are in `health2a-shots/`.
