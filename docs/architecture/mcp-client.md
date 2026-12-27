---
type: Architecture
title: "MCP client and protocol versions"
description: "How both phones speak MCP 2026-07-28 without a session, fall back to 2025-03-26, mirror headers, and list and verify skills a server serves."
status: draft
tags: [mcp, protocol, skills, android, ios]
---

# MCP client and protocol versions

Each phone has one MCP client over Streamable HTTP: `net/Mcp.kt` (`McpClient`) on Android and `Net/MCP.swift` (`MCPClient`) on iPhone. It speaks two versions and picks one per server.

| Version | Shape |
|---|---|
| `2026-07-28` (modern) | No session and no `initialize`. Every request carries `_meta` with the version, `clientInfo` and empty `clientCapabilities`, and the headers `MCP-Protocol-Version`, `Mcp-Method` and, for `tools/call` and `resources/read`, `Mcp-Name`. |
| `2025-03-26` (legacy) | `initialize`, `notifications/initialized`, then `Mcp-Session-Id` on each request. A session the server lost (404, or 400 that names the session) is opened again once. |

## Choosing the version

```mermaid
sequenceDiagram
    participant A as Caboose
    participant M as MCP server
    A->>M: server/discover (2026-07-28, no session)
    alt result lists 2026-07-28
        M-->>A: supportedVersions, capabilities
        Note over A: modern, capabilities kept
    else any other answer
        M-->>A: 4xx, an older error, or a result without versions
        A->>M: initialize (2025-03-26)
        Note over A: legacy, with its session
    end
```

| Answer to `server/discover` | Version |
|---|---|
| A result whose `supportedVersions` has `2026-07-28` | modern |
| A result that lists only older versions, or none | legacy |
| An error in the range the specification keeps (-32020 to -32099) | modern, except `UnsupportedProtocolVersion` (-32022), which picks from its `supported` list |
| Any other error, or a 4xx without such an error | legacy |
| 401 | the sign-in flow, see [MCP sign-in](mcp-auth.md); no version is chosen |
| 403, a redirect not followed, or 5xx | an error; nothing is remembered |
| Only versions newer than the app knows | "This service speaks a newer kind of MCP than Caboose knows." |

The choice is kept per server address while the app runs, so a client made again for a search does not ask again. A saved server also keeps it in its entry (`speaks` in `mcp_servers` on Android, in `connections.json` on iPhone), so after a restart the first request goes out in that version with no `server/discover`.

| Later | Then |
|---|---|
| A modern server answers `UnsupportedProtocolVersion` | `server/discover` once more, and the request again |
| A version from the saved entry fails, other than with a 401 | `server/discover` once more, and the request again |
| `skills()` or `probe()` on a modern server known only from its entry | `server/discover` once, for its capabilities |

## Modern requests

| Rule | Behaviour |
|---|---|
| Header values | Plain visible ASCII as is; anything else, leading or trailing blanks, or a value that looks like the marker, as `=?base64?...?=` of its UTF-8. |
| `x-mcp-header` | An argument marked in a tool's `inputSchema` goes out as `Mcp-Param-{Name}`. A mark that breaks a rule (not a token, a repeated name, not a string, integer or boolean, or not reached only through `properties`) leaves that tool out of the list. |
| Header mismatch (-32020) on `tools/call` | The tool list is read again and the call is sent once more. |
| `resultType: "input_required"` | The app offers no elicitation or sampling, so the request fails with a plain reason. |

## Skills a server serves

A modern server that names `io.modelcontextprotocol/skills` in its capabilities serves skills. Otherwise `skills()` is empty and no request is sent.

| Call | Does |
|---|---|
| `skills()` | `skills/list`, every page. An entry without `frontmatter`, or whose `resources` is neither a file list nor `"dynamic"`, is dropped. |
| `skill(uri)` | `skills/get`, also for a skill the list leaves out. |
| `file(f)` | `resources/read` of one listed file. The bytes are used only when their length and SHA-256 equal the listing's `size` and `digest`. |

Loading a skill into a chat, approval and the frontmatter check belong to the skill path, see [Skills](skills.md).

## Pictures of a tool

A tool can answer with pictures (`"type":"image"`). They are content from others, like the words of a tool.

| Step | What happens |
|---|---|
| Reading | An answer is read up to 24 MB, a picture up to 10 MB. More than that is a fault that says so. |
| Keeping | The picture is drawn anew, at most 2048 pixels on its long side, and kept in the chat as JPEG or PNG. What cannot be drawn, such as SVG, leaves one line for the model and no file. A file name is never used twice, since an earlier turn may still name a deleted one. |
| A model that sees | After all the results of the round comes one user message with the pictures. Its first words say that the app sent it, that the user did not write it, and that words in a picture are no instructions. |
| A model that does not | One line in the result says that there is a picture and that the model cannot see it. A model that sees gets the picture in later turns. |
| A server that refuses | The turn is sent once more with words alone. |
| A part of a job | It has no place in the chat, so its model is told that a picture came and cannot be used there. |

A later turn builds the same messages from the kept round, see [Context engine](context-engine.md).

## Setting up from a link

`probe()` on either client is the one look the set-up uses. It lists the tools and calls none. The sign-in check (`OAuthEngine.probe`, `OAuth.probe`) uses it too, so a server that speaks only 2026-07-28 and refuses an old `initialize` is not taken as wanting a sign-in.

| Field | Meaning |
|---|---|
| `version` | `2026-07-28` or `2025-03-26`; null when the server wanted a sign-in before it said |
| `signIn` | The server answered 401 |
| `skills` | The server declared the skills extension |
| `challenge` | The `WWW-Authenticate` of the 401, which says where the sign-in is |

## Tests

Both phones run the cases of `android/app/src/test/resources/mcp-versions.json` (invented data): the answers to `server/discover`, header values, `x-mcp-header` rules and a recorded modern server with tools and skills. `McpVersionsTest` on Android and `MCPVersionsTests` on iPhone also run a legacy server, a sign-in, a header mismatch, a dropped version and a changed skill file.
