---
type: Log Entry
title: "A design for reading a web page and its pictures"
description: "Added the draft design page for where the words of a web page come from and how its pictures are put into words. Mock at design/mocks/page-reading.html."
tags: [log, design, web, images]
kind: Update
status: stable
---

[Reading a web page, and its pictures](../../design/page-reading.md) answers two of the owner's questions of 17 December 2026: whether Kagi's MCP server was set aside too early as a page reader, and how a page's images should be communicated. The phone keeps reading pages itself; Kagi's `kagi_extract` reads for a signed-in Kagi person only when a site turns the phone away, then the free readers of the search chain. The reader keeps a page's pictures, and up to 6 that carry meaning are described by the server's own vision model, said once in a read-out and shown in a chat answer; with no such model, captions only, said plainly. Nothing of it is built.
