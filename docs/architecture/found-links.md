---
type: Architecture
title: Where an address may come from
description: "An address that the assistant passes to a tool counts only when a real source of the chat gave it: a search, a page, a mail, a file or the person. Checked by code on both phones."
status: stable
tags: [tools, search, architecture, android, ios]
---

# Where an address may come from

A model without a real page may write an address that looks right. `FoundLinks` tells such an address from a real one, by code and not by words to the model. It stores nothing: it reads what the chat holds already.

| Source | Read from |
|---|---|
| `person` | The person's messages and the texts they pasted |
| `search` | The sources of a `web_search` step that went well |
| `page` | The page of a step that read one, and the links in the results of `web_fetch` and the browser tools |
| `mail` | Links in the results of `email_search` and `email_read`. Those give most links only as the name of their host, so few count |
| `paper` | The words of an attached file, and the results of `document_read` for a file that the person attached |

- **What is compared**: the address without its scheme, a slash at the end, the place on the page and `utm_` parts (`Citations.key`). The address as its source wrote it is used, not the one the model wrote.
- **What does not count**: an address that a result only repeats from the call, a call that failed, a document that the assistant wrote, and results of `research`, `delegate` and connected servers.
- **Nothing remembered**: no address. Results of tools leave a long chat with time ([Context engine](context-engine.md)), the sources of its searches stay.

Gift ideas and price watches of the `shop` tool use it ([Your shopping](../design/shopping.md)). They also refuse a page of search results (`ShopLinks.isSearch`), unless the person gave it. Both phones run the cases of `found-links.json`.
