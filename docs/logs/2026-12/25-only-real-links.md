---
type: Log Entry
title: "Only addresses that somebody gave are links"
description: "An address in an answer, a card, a document or a draft is a link only when a search, a page, a mail, a file, a server or the person gave it, on both phones."
tags: [log, tools, search, android, ios]
kind: Feature
status: stable
---

- **Answers**: an address that the assistant wrote from memory is plain text. Its words stay. The check runs while the answer is written, so no link comes and goes. See [Where an address may come from](../../architecture/found-links.md).
- **Tools**: a card shows no button, and setting up from a link or checking a listing does nothing, for an address that nothing gave. Drafts, events, memories and documents keep the words without the link.
- **Tried pages**: the assistant may still open an address it guessed. It counts once the page answered. A page of results of a search site is refused.
- **More counts than before**: a link inside the words of a search result, and the address of a page that moved.
- **Every way of writing**: a found address counts however the answer writes it, such as in a table, in quotes, with an umlaut, in back quotes or without `https://`.
- **The person's own links** in their instructions, and those in memories, stay links in answers.
- **Advertisements** are left out of the results of a web search.
- **Backups of the iPhone** now carry where the links of an answer came from.
