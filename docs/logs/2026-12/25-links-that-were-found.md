---
type: Log Entry
title: "A gift idea keeps no made-up link"
description: "A gift idea or a price watch keeps a link from the assistant only when the chat really has it, on both phones."
tags: [log, shopping, gifts, android, ios]
kind: Fix
status: stable
---

- **Only links that were found**: a gift idea keeps a link only when a web search, a page, a mail, a file or the person gave it in this chat, and never a page of search results. Else Caboose looks in shops by the name. See [Where an address may come from](../../architecture/found-links.md).
- **Ideas kept before**: a link that is a search page, or that gives no price, no longer stands first. The app cannot tell for these who typed the link, so one typed by hand without a price loses that place as well, until it is added again. A new one that the person types stays first.
- **The price beside an idea** says "from a web search" only when a search gave the page, else "an estimate".
