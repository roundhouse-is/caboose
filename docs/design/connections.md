---
type: Design
title: Connections
description: Design for adding and managing MCP servers, sign-in for servers that need it, and the Nowledge Mem integration.
status: draft
tags: [design, ux, mcp, memory]
---

# Connections

In all words a person reads, what is connected here is a **service** and the section is called **Services**. "Server" means only the one that runs the models. On this page and in the code, "server" is the MCP server.

Connections is where Caboose reaches outside the phone: MCP servers and Nowledge Mem. It extends the existing Tools screen and the Settings screen. It adds one server detail screen, one sign-in sheet, one Mem section in Settings, a Working Memory card on the empty chat and a "Save as decision" action on assistant messages. Visual rules come from [Design foundations](foundations.md). A static mock is at `design/mocks/connections.html`.

## 1. Purpose

| Goal | Rule |
|---|---|
| Add a server in one paste | The user pastes a URL. Caboose finds out whether it needs sign-in and says so. |
| Sign-in is ordinary | Servers such as alphaXiv and Readwise sign in through a Custom Tab. No tokens are copied by hand. |
| State is always visible | Every server shows a lamp and a text tag. A fault shows one line of reason. |
| The model sees only what works | A server that is signed out, down or off offers no tools and costs no prompt tokens. |
| Search needs no account | The built-in search works with nothing set up. A search service is a setting, not a server, see [web search](../usage/web-search.md). |
| One Mem | One shared Nowledge Mem, default space, one global switch. |

## 2. Where it lives

| Surface | Change |
|---|---|
| Tools tab | Section "MCP servers" is renamed "Services". Rows show lamp, name, host, tag and tool count. Tap opens the server detail. "Add" opens the add sheet. Built in tools and Android access stay as they are. |
| Server detail (new) | Status, sign-in, tools list with per-tool Auto, Ask, Off, server-wide level, disable, remove. |
| Add sheet (new, replaces the dialog) | URL first. Name is taken from the server and can be edited. Advanced: header name and value for servers that use a key. |
| Settings | New section "Nowledge Mem", placed after "Your instructions". |
| Chat, empty | Working Memory card above the prompts. |
| Chat, assistant message | "Save as decision" under More. |

Nowledge Mem is also listed in Connections as a managed row. It cannot be removed or edited there. Tapping it opens the Mem section in Settings.

## 3. States

The lamp is a colour plus a text tag. Colour is never the only signal. Existing lamp colours apply: green connected, amber working or needs the user, red fault, grey off.

| State | Lamp | Tag | Row copy | Tools offered |
|---|---|---|---|---|
| Empty | none | none | A service gives Caboose more tools, such as your notes or research papers. | n/a |
| Adding | amber, pulse | ADDING | Saving | none |
| Discovering | amber, pulse | CHECKING | Checking the address | none |
| Needs sign-in | amber, steady | SIGN IN | Sign in to use this service | none |
| Connected | green | READY | 12 tools | enabled and not Off |
| Degraded | amber, steady | PARTIAL | Reachable, slow or some tools failed | those that loaded |
| Failed | red | FAULT | Cannot connect. Reason in one line. | none |
| Disabled | grey | OFF | Off. Tools are not offered. | none |

Fault reasons are short and specific: "Address not found", "Timed out after 10 s", "Not an MCP server", "Sign-in refused", "Server returned an error (502)".

Expired sign-in is the Needs sign-in state with different copy: "Sign-in expired. Sign in again." The tag is SIGN IN and the action is "Sign in again".

## 4. Flows

### 4.1 Add by URL

1. Tools, Services, Add. The add sheet opens with the URL field focused and a paste button.
2. The user pastes a URL and taps "Add service". State: Adding, then Discovering.
3. Caboose contacts the server. Three outcomes:

| Result | Next |
|---|---|
| Server answers with tools | Connected. The detail screen opens with the tools list. |
| Server asks for sign-in and publishes sign-in details | Needs sign-in. The sign-in sheet opens (4.2). |
| Server asks for sign-in and gives no details, or wants a key | The sheet shows the Advanced fields: "Header name" and "Key". Copy: "This service wants a key, not a sign-in." |
| No answer | Failed with a reason. The URL stays in the field and "Try again" is the primary action. |

The server stays in the list after a failed add, with the FAULT lamp, so the user can retry later. "Remove" is one tap away.

### 4.2 Discover auth and sign in

The sheet names where the user will go before it opens the browser. This is the phishing guard.

```
 Sign in to alphaXiv
 ------------------------------------
 alphaXiv asks you to sign in.
 You will sign in at: <sign-in host>
 Caboose keeps the token on this phone.

 [ Continue to sign in ]      (primary, 48dp)
 [ Cancel ]
```

- "Continue" opens a Custom Tab. The user signs in on the provider's own page. Passwords never touch Caboose.
- The provider redirects back to the app. The sheet shows "Signing in" with an amber lamp for the token exchange, then the server moves to Discovering, then Connected.
- If the user closes the Custom Tab, the server stays Needs sign-in. A snackbar says "Sign-in cancelled." The row action stays "Sign in".
- If the provider returns an error: Failed with "Sign-in refused". The detail screen offers "Sign in again".

### 4.3 Signed in

The detail screen shows "Signed in" with the account label if the provider gives one, the tool count and two actions: "Look for new tools" and "Sign out". Sign out deletes the token on the phone and moves the server to Needs sign-in. It does not remove the server.

### 4.4 Token expired

**Different in the app:** the card is a line above the chat, so it also shows in a chat that has not called the server yet. It has **Sign in again** and a button to put it away.

- Caboose refreshes the token silently when it can. The user sees nothing.
- If refresh fails, the server moves to Needs sign-in with "Sign-in expired. Sign in again."
- If this happens in the middle of a chat, the prompt prefix and tool block do not change. A call to that server returns a short tool result: "Sign-in expired for alphaXiv." The chat shows a card with the action "Sign in again" (opens 4.2). Nothing is retried silently.

### 4.5 Server down

- Failed state, FAULT tag, reason in one line, row actions "Retry" and "Remove".
- In a chat, a call to a down server returns "alphaXiv is not reachable." and the assistant carries on without it.
- Caboose does not poll in the background. It checks when the Tools screen opens, on "Retry", and when a chat first needs the server.

### 4.6 Tools list and permissions

Server detail lists every tool the server reports. Each row shows the title the server gives the tool, or else its name in words, the exact name below it in small mono, one line of description, and its level. The list is behind **More**, under one level for all tools of the server.

| Level | Meaning |
|---|---|
| Runs by itself | The tool runs without asking. |
| Asks first | A gate appears each time (Allow once, Always for this tool, Not now). |
| Off | The tool is never offered to the model. |

- A server-wide level sits above the list. Changing it sets all tools. A tool can differ from it.
- Defaults for a new server: read-only looking tools (name or server annotation says read) start as Ask on first add, never Auto. Auto is always the user's choice. Tools with side effects (create, update, delete, send, post) are Ask and show a "CHANGES DATA" note when the server marks them destructive.
- Phone actions from a server always ask first unless the user sets Auto.
- Search field appears when a server has more than 12 tools.

### 4.7 Catalogue

Add sheet has a "Suggested" list above the URL field. Entries carry their URL, so a tap on one leads to its sign-in.

| Entry | Type | Copy |
|---|---|---|
| alphaXiv | Sign-in | Search and read research papers. Sign in with your alphaXiv account. |
| Readwise | Sign-in | Your highlights and Reader library. Sign in with your Readwise account. |
| Nowledge Mem | Managed | Set up in Settings. |

## 5. Screen layouts

Annotations in brackets. All rows are at least 48dp, server rows at least 56dp.

### 5.1 Tools, Services

```
 TOOLS                          [+] [gear]
 =====================================
 BUILT IN
  (g) Web search           gateway  AUTO
  ...
 SERVICES                          Add
  (g) alphaXiv         READY  12 tools  >
      api host
  (a) Readwise         SIGN IN          >
      Sign-in expired. Sign in again.
  (r) My server        FAULT            >
      Timed out after 10 s   Retry
  (-) Nowledge Mem     OFF              >
      Turn on in Settings
 -------------------------------------
 ANDROID ACCESS ...
```

- Row tap opens the detail. The switch moves to the detail screen so a row has one tap target and no hidden state.
- The tag replaces the old server-level permission tag on the row. The server-wide level lives in the detail.
- Empty state: one paragraph (see 3) and a primary "Add a service" button.

### 5.2 Add sheet

```
 ADD A SERVICE                        [x]
 -------------------------------------
 SUGGESTED
  alphaXiv     Sign-in      >
  Readwise     Sign-in      >

 Address
 [ https://                    ] [Paste]
 Name (optional)
 [                                    ]
 > Advanced: header and key
 [ Add service ]               (primary)
```

Below the button while working: lamp, tag and one line ("Checking the address").

### 5.3 Server detail

**Not built:** the account label after Signed in.

```
 < alphaXiv                        [switch]
 =====================================
 (g) READY    Signed in as <account>
 12 tools        [Refresh] [Sign out]

 ALL TOOLS            [AUTO ASK OFF]
 -------------------------------------
 discover_papers
   Search papers by topic            ASK
 get_paper_content
   Read a paper                     AUTO
 save_papers_to_folder
   Changes your library   CHANGES DATA ASK
 ...
 -------------------------------------
 [ Remove service ]          (red text)
```

- The switch disables the server (state Disabled). Tools are not offered and the token is kept.
- Remove asks once: "Remove alphaXiv and its sign-in from this phone?"

### 5.4 Settings, Nowledge Mem

**Not built:** the `Space` line.

```
 NOWLEDGE MEM
 -------------------------------------
 Use Nowledge Mem                [switch]
 Memory and context come from your Mem.
 When off, Caboose uses its own memory.
 -------------------------------------
 Address
 [ https://                           ]
 API key
 [ ******                             ]
 [ Save and check ]    (g) Connected
 Works on your tailnet or with an
 Access Anywhere address.
 -------------------------------------
 Space                    Default  >
 Sync chats after they go quiet  [switch]
 Show Working Memory in new chats [switch]
 -------------------------------------
 Last sync 14:02 . 3 chats
```

- The global switch is the only switch that decides the memory source. Off means local memory, as today. Address and key stay saved when it is off.
- The switch can be turned on before the check passes. The status line then reads "Not checked" (grey) and chats use local memory until the check passes.
- Status line values: Connected (green), Checking (amber), Unreachable (red, "Cannot reach Mem. Using local memory."), Key refused (red), Not checked (grey).
- Space is a row that opens the list of names. It is drawn only when Mem is on and has more than one space.
- The two sub-switches are visible only when the global switch is on. Show Working Memory defaults on. Sync chats is off until the user turns it on, because it sends chat text.
- The key field follows the Roundhouse key field: write only, "Key saved. Paste a new one to replace."

## 6. Nowledge Mem behaviour

| Aspect | Design |
|---|---|
| Memory source | Global switch on: Mem. Off: local. One source at a time. |
| Context bundle | Taken once, at the first message of a chat, and written into the frozen system prompt. It never changes for that chat. A chat started with local memory stays local. |
| Mem unreachable at chat start | The chat starts with local memory. A grey chip in the chat header reads "Mem offline. Using local memory." It is not retried in that chat. |
| Mid-chat memory | Volatile matches ride at the tail of the newest user message as today. They do not enter the prefix. |
| Mem tools | Mem is also a server with search memory, add memory and working memory tools, using the same Auto, Ask, Off levels. Defaults: search Auto, working memory Auto, add memory Ask. |
| Thread sync | After a chat has had no new message for a quiet period, the thread is sent to Mem once. One way, phone to Mem. New messages after a sync are sent in the next pass. |
| Sync visibility | A grey chip under the chat header shows "Synced to Mem 14:02" or "Not synced". Failures retry quietly and show in Settings as "Last sync failed". |
| Per-chat opt out | Tap the sync chip: "Do not sync this chat". Shown only when the switch is on. |

### 6.1 Working Memory card

Shown on the empty chat, above the composer, only when Mem is on, reachable and returns content. Otherwise nothing is drawn, with no placeholder.

```
 WORKING MEMORY             [ Hide today ]
 Finish the Connections design
 OAuth redirect on Android 14
 Keep tokens on the phone
```

- A glance, not a document: the headline of each focus area, up to 3 of them and 2 with text above 1.5 times the normal size. Each is one line, 14sp, cut after a word. The prompts below must stay in view on a phone 360dp wide, so the mark above the title is not drawn while the card is there.
- Tapping the card opens the whole text in a sheet that scrolls, with headings, lists and bold. Ids of memories are left out. A memory with a name is a link and opens in a sheet above, so going back leads to the text.
- "Hide today" hides the card until the next day. The card never loads in the middle of a chat.
- A screen reader hears each headline whole, also where the line is cut.
- The card reads Mem once when the empty chat opens. It uses the same read as the context bundle when one was fetched in the last minute.

### 6.2 Save as decision

Entry: the More menu of an assistant message. The label is "Save as decision". It is shown only when Mem is on.

```
 SAVE AS DECISION                     [x]
 -------------------------------------
 Title
 [ Keep tokens on the phone          ]
 What was decided
 [ message text, editable ...        ]
 Goes to your Nowledge Mem.
 [ Save to Mem ]  (primary)   [ Cancel ]
```

- The sheet opens prefilled: the title is the first sentence of the message cut at 80 characters, the body is the message text. The user can edit both.
- "Save to Mem" is the consent step. The text goes to the user's own Mem and nowhere else. The first use shows one extra line: "This sends the text to your Mem at the address in Settings."
- Success: the sheet closes and a green receipt line appears under the message: "Saved to Mem as a decision. Undo". Undo is offered for 10 seconds and removes the entry if the Mem API allows it. If it does not, the receipt has no Undo.
- Failure: red line under the message: "Not saved. Mem did not answer. Retry".
- The action is separate from the existing "pin to memory". Pin writes local memory. Save as decision writes a decision to Mem.

## 7. What the model sees

| Server state | Tools in the tool block | Prompt cost |
|---|---|---|
| Connected, enabled | Tools that are not Off, chosen by the existing keyword planner | Only the tools planned for the chat |
| Needs sign-in | none | none |
| Failed, Disabled | none | none |
| Degraded | tools that loaded | as connected |

- A server's tools are never listed in the system prompt. They go through the normal tool planning, so the prefix stays byte-stable.
- Adding, signing in or removing a server does not change an existing chat. New chats pick it up. This follows the rule that the tool set is a pure function of the chat.
- Mem context bundle lands in the frozen system prompt once per chat. Working Memory and Save as decision never touch the prefix.

## 8. Privacy copy

| Where | Copy |
|---|---|
| Sign-in sheet | Caboose keeps the token on this phone. It is not sent to Roundhouse. |
| Server detail footer | Tokens and keys are sealed on this phone and left out of backups. |
| Backup screen | Server sign-ins and keys are not in backups. After a restore, sign in again. |
| Mem section | Chats you sync go to your own Mem. Nothing goes to Roundhouse for this. |
| Remove service | Removing a service deletes its sign-in from this phone. |

Backups carry the server list (name, URL, per-tool levels). They exclude tokens, keys and the Mem key. After a restore every server that needs sign-in shows SIGN IN.

## 9. Voice

Plain, short, operational. No emoji, no em-dashes, no "please".

| Moment | Copy |
|---|---|
| Add, first line | A service gives Caboose more tools, such as your notes or research papers. |
| Checking | Checking the address |
| Sign-in needed | alphaXiv asks you to sign in. |
| Cancelled | Sign-in cancelled. |
| Connected | Connected. 12 tools. |
| Expired | Sign-in expired. Sign in again. |
| Down | Cannot connect. Timed out after 10 s. |
| Signed out | Signed out. Tools are off until you sign in. |
| Empty tools | This service has no tools. |
| Mem on, unreachable | Cannot reach Mem. Using local memory. |
| Mem key refused | Mem refused the key. |

## 10. Accessibility

- Every row, tag, switch and sheet button is at least 48dp high and wide.
- Lamps carry a text tag and a content description that includes the state, for example "alphaXiv, ready, 12 tools".
- State changes are announced once through a polite live region: "alphaXiv connected, 12 tools", "Readwise needs sign-in", "My server cannot connect". Pulsing lamps stop under reduced motion and keep the text tag.
- The sign-in sheet takes focus when it opens. After the Custom Tab closes, focus returns to the server row and the result is announced.
- The permission tag exposes its value and action: "Permission Ask. Double tap to change to Off." Order is Auto, Ask, Off, as now.
- The Working Memory card is reachable in reading order before the composer. Its action is "Read all", and "Hide today" is a button of its own.
- Save as decision is a dialog: focus on the title field, close on back, result announced ("Saved to Mem").
- At 200% font scale rows grow and tags wrap under the name. Nothing clips.
- Contrast follows foundations. Amber and green lamp text uses the existing `amberText` and green tokens.

## 11. Acceptance checklist

An engineer can check each line without reading this page twice.

Servers
- [ ] Pasting an open server URL ends in Connected with a tool count and no sign-in step.
- [ ] Pasting a URL for a server that needs sign-in shows the sign-in sheet naming the sign-in host before any browser opens.
- [ ] Sign-in opens a Custom Tab and returns through the `is.roundhouse.caboose:/oauth` redirect. The server ends Connected with its tools listed.
- [ ] Closing the Custom Tab leaves the server in Needs sign-in with "Sign-in cancelled."
- [ ] Expired and unrefreshable tokens show SIGN IN with "Sign-in expired. Sign in again." and the server offers no tools.
- [ ] An expiry in the middle of a chat returns a short tool result, shows a "Sign in again" card and leaves the prompt prefix and tool block byte-identical.
- [ ] A server that is down shows FAULT, one reason line, Retry and Remove.
- [ ] A failed add keeps the server in the list.
- [ ] The detail screen lists every tool with Auto, Ask or Off. Off tools are never sent to the model.
- [ ] A new tool never starts as Auto.
- [ ] Needs sign-in, Failed and Disabled servers add zero tools and zero tokens to a request.
- [ ] Sign out removes the token and keeps the server. Remove deletes both.
- [ ] Tokens and keys are not in logs, in Room backups or in the backup file. After a restore, servers show SIGN IN.
- [ ] Web search works with no server added.

Mem
- [ ] The global switch off means local memory and no Mem calls of any kind.
- [ ] With the switch on and Mem reachable, a new chat gets the context bundle once, in the frozen system prompt, and a second turn sends an identical prefix.
- [ ] With Mem unreachable at chat start, the chat uses local memory and shows the grey chip. It does not retry in that chat.
- [ ] The Working Memory card shows only on an empty chat, with Mem on and content returned. It draws nothing otherwise.
- [ ] Save as decision opens a prefilled editable sheet. Nothing is sent until "Save to Mem". The receipt line appears on success and a retry line on failure.
- [ ] Thread sync runs once after the chat is quiet, is one way, and can be skipped per chat.
- [ ] The Mem key is stored sealed and is write only in the field.
- [ ] Both an address on a tailnet and an Access Anywhere address work with the key.

Accessibility
- [ ] All targets are at least 48dp. TalkBack reads state and count for each server row. State changes are announced once. Reduced motion stops the pulse.
