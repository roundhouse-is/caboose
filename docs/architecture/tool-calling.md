---
type: Architecture
title: "Tool calling for any model"
description: "How a call stays well formed: strict schemas where the server states it holds to them, and a fixed text protocol for a model that takes no tools."
status: stable
tags: [tools, models, prompt]
---

# Tool calling for any model

A tool call can go wrong in two ways: its shape (a name that is not a tool, arguments that do not parse or miss a field) and its choice (the wrong tool). The apps fix the shape where the server can, and choose the path by facts only, never by the name, size or price of a model. Choice stays with the model.

| Model, by the facts | Path | Code |
|---|---|---|
| Takes tools, and the server holds calls to a schema | Tools in strict mode | `StrictTools` (Android `agent/StrictTools.kt`, iPhone `Agent/StrictTools.swift`) |
| Takes tools, or nobody knows | Tools as they are | `ToolKit` |
| Takes no tools: the list says so, or a request was refused for them | Tools in words, a fixed text protocol | `ToolProtocol` |
| The text protocol failed twice | No tools; a line over the text box says so | `Router.toolsOff`, `Caps.tools` |

What counts as "takes tools" is in [model routing](model-routing.md#tool-support).

## Strict mode

On the OpenAI wire each function gets `"strict": true` and a schema that strict mode takes. With grammar-constrained decoding, as in llama.cpp, a call then has the shape of its schema by construction. A hosted model gets the same from its provider's strict mode. It does not make the model pick the right tool.

| Fact | Strict mode |
|---|---|
| `roundhouse.caps.structured_output` is `true` | On |
| `supported_parameters` holds `structured_outputs` (OpenRouter, and Roundhouse for a local model) | On |
| A request in strict mode went through | On for 7 days |
| A 400 or 422 whose message names `strict` | Off for 24 hours. The same request goes once more without it, in the same turn |
| `roundhouse.caps.structured_output` is `false`, or nothing is said | Off |

The schema of each tool is changed once:

| Strict mode needs | Change |
|---|---|
| Every object closed | `additionalProperties: false` on every object, nested ones too |
| Every property required | `required` lists all properties, in their order |
| Optional stays optional | A property that was not required takes `null` as well: `"type": ["string", "null"]`, `null` added to an `enum`, or `anyOf` with `{"type": "null"}` |
| Only its own keywords | `default`, `minLength`, `title` and the like are left out. The tool checks what it is given |
| No free keys | A function with an object of keys of its own choosing, `oneOf`, `allOf` or `not` goes without strict mode. The others in the block keep it |

A `null` in the arguments of a strict call stands for a property the model left out, so it is taken out before the tool runs. In any call the word "null" for `to`, `from` or `place` is taken out too: some models write it, and the address lookup knows a Van-der-Nüll-Gasse in Vienna. A tool without parameters becomes an empty closed object.

The change is a pure function of the block and is cached per block, so the same tools give the same bytes in every turn. The block changes only when the facts change, at most once a day for a model whose server refuses the word.

## The text protocol

A model that takes no tools through the interface gets them in words. Tool calls were already read from text, see [`TextCalls`](model-routing.md#tool-support); the protocol makes that one deliberate format.

```mermaid
sequenceDiagram
    participant A as App
    participant S as Server
    A->>S: system prompt + "# Tools" block, no tools field
    S-->>A: <tool_call>{"name": "mail_search", "arguments": {...}}</tool_call>
    Note over A: TextCalls reads it, the tool is matched, the usual approval
    A->>S: the answer as it was written, then a user message<br/><tool_result name="mail_search">...</tool_result>
    S-->>A: the answer in words
```

| Part | Rule |
|---|---|
| Where | The end of the system prompt, after the frozen prompt of the chat. Never per turn. |
| What | One call format, `<tool_call>{"name": ..., "arguments": {...}}</tool_call>`, then one line of JSON for each tool: name, description, parameters. |
| Which tools | Those the chat starts with, without what the decision model added for a message. A tool that joins later, by `more_tools` or by the sensor, is described at the end of the newest message, or in the result that added it. |
| When it is made | At the first turn of a chat with that model, keyed by the chat's session and the model, and kept while the app runs. The same tools give the same bytes after a restart. |
| A call | Read from the tags anywhere in the answer, else in any form `TextCalls` reads. A close name goes to the decision model, as before. Approvals, auto mode and "Always" are the same as for any call. |
| The results | One user message with a `<tool_result name="...">` block for each call. The model's answer with the calls is sent back as it was written. A call the app made itself is written in the one format. |
| Earlier turns | Replayed as words, as for a model that refuses tool messages. |
| A first-round refusal | A model that nobody knew about, whose server refuses the tools with a 400, gets the protocol in the same turn: the system prompt is rebuilt once, before anything of the turn was sent. |
| A call that cannot be read | A tagged block that is not JSON, or a name that is no tool, counts as one failure. The model is told the format once, and a second failure ends the turn with a line that nothing ran. |
| Giving up | Two failures within 24 hours turn the protocol off for that model. A call that runs forgets them. |

The request then has no `tools` field, so a server that takes none does not refuse it, and nothing in its head changes between turns: `ToolProtocolTest` and `ToolsForEveryModelTests` send turns to a stand-in server and compare the bytes.

## The line over the text box

"This model can't use tools here, so mail, folders and the phone are off. Pick another model in Settings." stands over the text box only when the model takes no tools and the text protocol failed twice. Until then mail, folders and the phone work on such a model too.

## Tests

| Case | Android | iPhone |
|---|---|---|
| Schema change, same bytes twice, free keys, nulls | `StrictToolsTest` | `StrictToolsTests` |
| Stand-in server that takes strict mode, refuses it, or refuses something else | `StrictToolsTest` | `ToolsForEveryModelTests` |
| Stand-in server without tools: words, results, prefix across turns | `ToolProtocolTest` | `ToolsForEveryModelTests` |
| The same protocol bytes in both apps | `ToolProtocolTest.theWordsAreTheBytesOfTheIphone` | `StrictToolsTests.theWordsAreTheBytesOfAndroid` |
| What lists say | `ModelsParseTest`, `KnownServersTest` | `StrictToolsTests`, `KnownServerTests` |

## Tools about Caboose itself

`app_status` and `app_change` are the two tools about the app. Both sit at the end of the registry with fixed descriptions and schemas. `app_status` is a read of one part and returns the report lines; it puts the app's own state card in the chat from the same report. `app_change` takes an allowed action and target from the report, is checked before the gate, and is offered only to chats, never to scheduled runs. Its checks that only read skip the gate; a billed search check and a download ask even in auto mode. Forbidden changes are refused before any gate. See [context engine](context-engine.md#the-state-of-the-app-stays-out-of-the-prefix) and [chat usage](../usage/chat.md#caboose-helps-itself).
