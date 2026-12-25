---
type: Architecture
title: Where an address may come from
description: "An address that the assistant passes to a tool counts only when a real source of the chat gave it: a search, a page, a mail, a file or the person. Checked by code on both phones."
status: stable
tags: [tools, search, architecture, android, ios]
---

# Where an address may come from

A model without a real page may write an address that looks right. `FoundLinks` tells such an address from a real one, by code and not by words to the model. For the chat's own calls it stores nothing: it reads what the chat holds already. Only what a helper found is kept with the step or the card that sent it.

| Source | Read from |
|---|---|
| `person` | The person's messages and the texts they pasted. Also the words of a scheduled run, see below |
| `search` | The sources of a `web_search` step that went well, and its kept result |
| `page` | The page of a step that read one, and the links in the results of `web_fetch` and the browser tools |
| `search`, `page` of a helper | What the searches of a part of `delegate` gave and which pages it opened (`finds` on the step), and the pages that `research` opened (`opened` on its card or step) |
| `mail` | Links in the results of `email_search` and `email_read`. Those give most links only as the name of their host, so few count |
| `paper` | The words of an attached file, and the results of `document_read` for a file that the person attached |

- **What is compared**: the address without its scheme, `www.`, a slash at the end, the place on the page and marks of advertisers and newsletters such as `utm_`, `gclid` and `fbclid`. The address as its source wrote it is used, not the one the model wrote.
- **What stays in the comparison**: every part that can choose another product, so also `ref`, `variant` and unknown names. Names like `qid` and a last path piece like `ref=sr_1_3` go only where they say no more than the way to the page.
- **What does not count**: an address that a result only repeats from the call, a call that failed, a page in the browser whose site said it is not there (`status` in the page's mark), a document that the assistant wrote, the written answer of a helper, and results of connected servers.
- **Status in the browser**: 400 and up, but not 401, 403, 429 and 503. Those can be a check or a sign-in that lets the person through. A page that says "not found" with status 200 cannot be told.
- **Scheduled runs**: the assistant may draft the words of a run, but nothing runs until the person saw all of them in a field they can change, and saved them. So its addresses count as the person's. Nothing kept says which words the assistant drafted.
- **With a price**: a find says whether its source gave a price with it: the entry of a search, or a page that names one to three amounts. A product page may carry `?q=` or `_nkw`, so with a price that alone does not make it a page of search results.
- **Nothing remembered**: no address counts. Results of tools leave a long chat with time ([Context engine](context-engine.md)), the sources of its searches stay.

Gift ideas and price watches of the `shop` tool use it ([Your shopping](../design/shopping.md)). They also refuse a page of search results (`ShopLinks.isSearch`), unless the person gave it.

An idea kept before links were checked does not say who gave its link. `GiftPage.typedBefore` tells it once, at the start of the app or after a backup came back: a link that a card of ideas names for this idea is the assistant's, any other the person's. When that chat was deleted, the link counts as the person's.

The comparison is built once for a call and away from the screen. Both phones run the cases of `found-links.json`.
