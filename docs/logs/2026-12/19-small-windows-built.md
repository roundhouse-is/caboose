---
type: Log Entry
title: "Small windows count what is sent and can always add a tool"
description: "The room for tools holds more_tools and a learned template overhead, the base set fits the window, big servers are listed page by page, and every tool of the app has a short text written for small windows."
tags: [log, update, context, tools]
kind: Update
status: stable
---

Both apps now size the tool block the same way, as [tools and prompt in small windows](../../design/small-windows.md#what-was-decided-and-built) describes. A 4k chat can add a tool, a raw 4k window keeps room for the answer, a server of 30 tools is reachable by name at every window that can carry one, and `more_tools` is not offered where no tool could be added. Chats on windows up to 32k send their tool block with the new texts once after the update.
