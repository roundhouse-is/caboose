---
type: Log Entry
title: "A design for web search with several services"
description: "Added the draft design page for one search tool with free services behind it, a person's own key first, rests after a refusal and a measured order. Mock at design/mocks/search-providers.html."
tags: [log, design, search]
kind: Update
status: stable
---

[Web search with several services](../../design/search-providers.md) answers the owner's request to add Exa and free services out of the box. The model keeps one tool, `web_search`. Behind it, Parallel, Tavily, Firecrawl and Exa answer on their keyless offers in an order set by a measured check, then Wikipedia. A service that refuses rests for the time it asks or for 60 seconds to 15 minutes. A service with the person's own key, such as Brave, Kagi or Mojeek, goes first and falls back only to the free ones. DuckDuckGo leaves the list, since its rules shut out the address Caboose reads. Nothing of it is built.
