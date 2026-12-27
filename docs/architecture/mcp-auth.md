---
type: Architecture
title: "MCP sign-in"
description: "How the app signs in to MCP servers with OAuth, keeps the tokens on the phone and refreshes them."
status: draft
tags: [mcp, oauth, security]
---

# MCP sign-in

The app is the MCP client ([decision](../adr/0001-mcp-client-on-device.md)), so it is also the OAuth client. Roundhouse never sees an MCP token. Code: `net/OAuth.kt` (protocol), `net/McpAuth.kt` (flow, refresh, state), `data/McpTokens.kt` (storage), `net/OAuthRedirectActivity.kt`, `net/Mcp.kt` (the header).

## Flow

```mermaid
sequenceDiagram
    participant A as Caboose
    participant M as MCP server
    participant S as Authorization server
    participant B as Custom Tab
    A->>M: server/discover, then tools/list (no token)
    M-->>A: 401 + WWW-Authenticate (resource_metadata)
    A->>M: GET protected-resource metadata (RFC 9728)
    A->>S: GET authorization-server metadata (RFC 8414)
    A->>S: POST register (RFC 7591, public client)
    A->>B: authorize URL: PKCE S256, state, resource
    B-->>A: is.roundhouse.caboose:/oauth?code&state
    A->>S: POST token: code, code_verifier, resource
    A->>M: requests with Authorization: Bearer
```

## Discovery

| Step | Rule |
|---|---|
| Version | The first look is `McpClient.probe()`, in the version the server speaks, see [MCP client and protocol versions](mcp-client.md). A tool list means no sign-in. |
| Challenge | Reads `resource_metadata` and `scope` from a Bearer `WWW-Authenticate` header. Without one, tries `/.well-known/oauth-protected-resource` with the server path inserted, then at the root. |
| Resource check | The metadata `resource` must equal the server URL, or the sign-in is refused. |
| Authorization server | First `authorization_servers` entry. Tries RFC 8414 with the path inserted (with and without a trailing slash), then OpenID Connect discovery. The `issuer` in the answer must match the address it was fetched for. |
| PKCE | `code_challenge_methods_supported` must list `S256`. Absent or without S256 refuses the server. |
| No metadata at all | A server that publishes nothing is treated as its own authorization server at `/authorize`, `/token`, `/register` (2025-03-26 behaviour). |
| Transport | Endpoints must be https. A server the user added over plain http may use http, and loopback is always allowed. |
| Scope | The challenge scope, else the metadata scopes. `offline_access` is added when the server lists it, so a refresh token is issued. |

## Registration

Dynamic registration as a public client (`token_endpoint_auth_method: none`, redirect `is.roundhouse.caboose:/oauth`). A server with no registration endpoint, or one that refuses, returns `NeedsClientId`; the user supplies a client id (and secret if the server issued one) and `begin` runs again. A registration is reused for the same issuer.

## Tokens

| Property | Detail |
|---|---|
| Storage | One sealed record per server in the preferences file `mcp_auth`, sealed by the Keystore key behind `Vault` (AES-GCM, non-exportable). An entry that never opens again reads as signed out. One that does not open now is kept and shown as a fault that passes, see [Sealed secrets](storage.md#sealed-secrets). |
| Backup | `allowBackup` is off, and `backup_rules.xml` and `data_extraction_rules.xml` also exclude `mcp_auth.xml` from cloud backup and device transfer. The app's own export (`BackupDoc`) has no field for tokens. |
| Logging | Nothing in the sign-in code logs. `toString` of records and tokens is redacted, and error messages never carry a response body, token or code. |
| Refresh | Before expiry (60 s early), and once on a 401 from the server. Refreshes run one at a time per server, because a rotating server ends the grant if an old refresh token is used twice. A new refresh token replaces the old one; a reply without one keeps it. |
| Lost sign-in | `invalid_grant` or a refresh token that is missing clears the tokens, sets `NeedsSignIn` and adds the server to `lost`, which the chat shows until a new sign-in or `dismiss`. A second 401 after a fresh token does the same but keeps the refresh token, since it can be a bad hour of the service: the page offers **Try again** next to **Sign in**. A refresh that fails on the network while the token is still valid sets `Degraded` and keeps working. |
| One tool that wants a sign-in | A server can list its tools openly and answer 401 to a call. It then shows as needing a sign-in, and the browser opens only when the person taps it. Its other tools stay on offer. The state ends with a sign-in, when that tool works again, or when the person changes the server. A 403 is a refusal of that call and asks for no sign-in. |
| Static tokens | A server with no sign-in record sends its stored key. `net/ServerKey.kt` reads the stored string: a bare key goes out as `Authorization: Bearer`, and `Name: key` goes out in that header. A key in a custom header follows no redirect, because OkHttp drops only `Authorization` when a redirect leaves the host. A 401 for such a server is reported as `NeedsSignIn` with no retry. |

## State

`McpAuth.states` is a flow of `ServerStatus(state, detail)` per server; `McpAuth.statuses(servers)` maps it to server rows.

| State | Meaning |
|---|---|
| Added | Known, not yet contacted. |
| Discovering | `begin` is looking up metadata. |
| NeedsSignIn | Needs the browser, or is waiting for it. Contributes no tools. |
| Connected | Tools listed or a sign-in just completed. |
| Degraded | Working on a token that could not be refreshed yet. |
| Failed | The server or sign-in service is unreachable or broken. `detail` says why. |
| Disabled | Switched off or permission set to off. |

`ToolRegistry.all()` skips a `NeedsSignIn` server, so a signed-out server adds nothing to the tool block. The state changes the tool list only when it changes, not per turn.

`agent/ServerTools.kt` holds the connections and tool lists for all chats and screens. A chat keeps the list each server gave it, so its prompt prefix stays the same, until `forget` is called for that server: on refresh, sign in, sign out and edit. `net/Mcp.kt` reads every page of a tool list, up to 50 pages. Which MCP version it speaks to a server, and how a lost session is opened again, is in [MCP client and protocol versions](mcp-client.md).

## API

| Call | Use |
|---|---|
| `McpAuth.get(ctx).begin(url, clientId?, clientSecret?)` | Returns `Launched`, `NoAuthRequired`, `NeedsClientId(reason)` or `Failed(reason)`. Opens a Chrome Custom Tab. |
| `complete(redirectUri)` | Called by `OAuthRedirectActivity`; checks `state` (one use, 10 minutes), `iss`, then exchanges the code. |
| `signOut(server)` | Forgets the tokens. Called when a server is removed. |

## iPhone

The iPhone app follows the same rules in `ios/Caboose/Net/OAuth.swift` (protocol) and `ios/Caboose/App/Connections.swift` (flow, renewal, state). These parts are its own:

| Part | On iPhone |
|---|---|
| Browser | `ASWebAuthenticationSession`, which hands the redirect only to the app that started it. One call covers the whole sign-in, so nothing that is pending is stored |
| Storage | One Keychain item for each server, readable after the first unlock and on this device only. The list of servers is a file beside the chats, without secrets and in no backup |
| Key of a record | The server's own id and not its address, so two entries with one address have a sign-in each |
| After deleting the app | iOS keeps Keychain items. The first start after an install clears them |
| `invalid_client` | The registration is dropped too, and the next sign-in registers again |
| Redirects | A request with a key or token follows a redirect only to the same host, and one with a key in a custom header follows none. After a 301 or 302 a POST is sent again as it was when only `http` became `https`, and else not at all: the fault names the address. After a 307 or 308 what has a body, such as a conversation, goes on only inside its host, and a POST only once for the whole chain. A request that stops there names the address: a new one to enter, one that is not encrypted, or one of the same server that gives no answer. This is `SameHost`, for every request of both apps. On the iPhone each redirect goes out as a request of its own (`Hops`): a `URLSession` task that followed one redirect and is refused the next can end with no answer and no error, and that stops the app |

## Limits

- The redirect is a custom scheme, so another app could register it. PKCE keeps an intercepted code useless.
- Sign-in is not revoked at the server on sign-out; the tokens are only forgotten.
- Client ID Metadata Documents are not supported; servers that need a pre-set client id use the fallback.
