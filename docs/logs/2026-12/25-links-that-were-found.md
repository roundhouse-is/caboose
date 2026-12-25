---
type: Log Entry
title: "A gift idea keeps no made-up link"
description: "A gift idea or a price watch keeps a link from the assistant only when the chat really has it, on both phones."
tags: [log, shopping, gifts, android, ios]
kind: Fix
status: stable
---

- **Only links that were found**: a gift idea keeps a link only when a web search, a page, a mail, a file or the person gave it in this chat, and never a page of search results. Else Caboose looks in shops by the name. See [Where an address may come from](../../architecture/found-links.md).
- **Ideas kept before**: a link of the assistant that is a search page, or that gives no price, no longer stands first. One that the person typed stays. Caboose tells them apart by the card of ideas in the chat. Where that chat was deleted, the link counts as typed.
- **Good links stay**: an address counts also when the assistant left out or added marks of advertisers, and the source's own address is kept. What a part of a job or research really found counts too.
- **The price beside an idea** says "from a web search" only when a search gave the page, else "an estimate".
