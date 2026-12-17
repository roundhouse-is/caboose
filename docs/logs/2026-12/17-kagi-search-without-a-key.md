---
type: Log Entry
title: "A design for Kagi search without a key"
description: "Added the draft design page for turning on Kagi search with a sign-in at Kagi, the cost per search where the person decides, a guided key path, and the answer on Kagi's MCP server. Mock at design/mocks/kagi-search.html."
tags: [log, design, search]
kind: Update
status: stable
---

[Kagi search without a key](../../design/kagi-search.md) answers two research items. Kagi's hosted MCP server takes a sign-in at Kagi with Kagi's public client and makes an API key by itself, so a person who pays for Kagi can turn on Kagi search with **Agree and sign in with Kagi** and never see a key. The price, $12 for 1,000 searches and billed apart from the Kagi plan, is said at the choice, before the browser opens and on each research plan. A guided key page stays for Family and Team members. Kagi's MCP server is not offered a second time, because the sign-in already connects to it and its other tool does what Caboose does for free. Nothing of it is built; a spike with a real account comes first.
