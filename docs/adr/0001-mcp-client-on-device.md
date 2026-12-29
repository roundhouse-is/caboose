---
type: Decision
title: "The app is the MCP client"
description: "Caboose connects to MCP servers itself; the gateway does not host them."
status: stable
tags: [adr]
---

# The app is the MCP client

## Context

Roundhouse is an inference gateway. It does not host or proxy MCP servers.

## Decision

Caboose speaks MCP (Streamable HTTP) directly to each server the user adds, by URL and optional headers. Server configuration is stored on the phone. Each tool has a permission level: auto, ask each time, or off.

## Consequences

- Tools from added servers are offered to the model only when they match the chat, so a large server does not enlarge every prompt.
- Web search is part of the app: the phone asks the search services itself and needs no extra account. The gateway takes no part in it. See [Web search](../usage/web-search.md).
