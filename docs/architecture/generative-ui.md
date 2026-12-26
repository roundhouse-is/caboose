---
type: Architecture
title: Generative UI wire format
description: The ui.show tool, its component schemas, validation, fallback, return path and limits.
status: draft
tags: [generative-ui, tools, schema, security]
---

# Generative UI wire format

The contract for rich components in a chat. The design side is in [rich chat](../design/rich-chat.md); the catalogue in [design foundations](../design/foundations.md). The model proposes a component through one tool call. The client validates it in code, renders it with its own widgets, and falls back to text when anything is wrong.

## Decisions

| Question | Decision | Why |
|---|---|---|
| Transport | One tool, `ui.show`, one component per call | Tool calls are the one structured output small and local models already produce. No second parser for markers inside prose. |
| Shape | Flat object: `type` plus a few short fields. No nesting beyond rows | Fewer tokens, fewer ways to be wrong, easy to constrain with a grammar on local backends. |
| Strictness | Strict schema, forgiving reader | The reader repairs common slips (see normalisation). The schema rejects what it cannot repair. |
| Who renders | The client, always | The model sends data, never layout, colour, markup or code. |
| Failure | Plain text fallback, never a blank or broken card | The assistant text already carries the answer. |
| Return path | The selection becomes the next user message | Append-only history, cache-safe. See [return path](#return-path). |
| Tool block | `ui.show` is a core tool in every tier, with a fixed description | The tool set of a chat only grows. See [context engine](context-engine.md). |

AG-UI events remain the streaming envelope in the design reference. Nothing in this contract depends on them: a component arrives as a completed tool call.

## The tool

Name `ui.show`. The description is frozen text. Where the tools have little room, only its first sentence or its first 120 characters are sent, so those say when to call it: to visualize, plot or compare numbers. The shape of a chart is in the schema, which every tier gets whole.

```json
{
  "name": "ui.show",
  "description": "Show a chart, table or card; the only way to visualize, plot or compare numbers. Call it, do not write its JSON. Still answer in text. chart: x has the names, y the numbers, kind range has two series, low and high. Other types: table (cols, rows), departures (rows to pick one from), card, code, receipt.",
  "parameters": {
    "type": "object",
    "required": ["type"],
    "properties": {
      "type":    {"type": "string", "enum": ["departures","table","code","chart","card","receipt"]},
      "title":   {"type": "string"},
      "alt":     {"type": "string"},
      "rows":    {"type": "array"},
      "cols":    {"type": "array", "items": {"type": "string"}},
      "text":    {"type": "string"},
      "lang":    {"type": "string"},
      "exit":    {"type": "integer"},
      "x":       {"type": "array", "items": {"type": "string"}},
      "series":  {"type": "array", "items": {"type": "object", "properties": {"name": {"type": "string"}, "y": {"type": "array", "items": {"type": "number"}}}}},
      "kind":    {"type": "string", "enum": ["bar","line","pie","point","range"]},
      "unit":    {"type": "string"},
      "facts":   {"type": "array"},
      "actions": {"type": "array"},
      "detail":  {"type": "string"},
      "status":  {"type": "string"},
      "tool":    {"type": "string"},
      "link":    {"type": "object"},
      "multi":   {"type": "boolean"}
    }
  }
}
```

The fields are a flat union on purpose. Models fill one flat object more reliably than a tagged union. Per-type meaning is below. Unknown fields are ignored.

Result returned to the model (a normal tool result, kept short and stable):

| Outcome | Tool result text |
|---|---|
| Valid | `shown` |
| Valid after repair | `shown` (repairs are not reported) |
| Unknown `type` | `not shown as a card, only its title and text.` |
| Invalid, first failure this turn | `error: <path>: <reason>. Send ui_show again or answer in text.` Maximum 160 characters. |
| A chart, first failure this turn | `error: <path>: <reason>. Send ui_show again, like` and the shortest valid chart, so the model sees the form to send |
| Invalid, second failure | `error: not shown. Answer in text.` The client renders the text fallback. |
| Over the per-turn count | `error: limit 3 cards per reply.` |

## Component schemas

Limits are counted after normalisation. A string over its limit is cut and ends with `...`. An array over its limit is cut, and the card footer reads `+N more`. A type's required fields are marked R.

Common fields on every component:

| Field | Type | Limit | Notes |
|---|---|---|---|
| `type` | enum | | R. Matched case-insensitively. Unknown type: fallback to text. |
| `title` | string | 60 | Header of the card. Optional except where marked. |
| `alt` | string | 200 | Optional accessibility summary. The client writes its own if absent. |

### departures (selectable list)

| Field | Type | Limit | Notes |
|---|---|---|---|
| `rows` | array of row | 2 to 12 | R. |
| `rows[].label` | string | 60 | R. What the user reads. |
| `rows[].time` | string | 12 | Left column, mono. Free text, not parsed. |
| `rows[].meta` | string | 60 | Second line. |
| `rows[].value` | string | 80 | What is sent back. Defaults to `label`. |
| `multi` | boolean | | Default false. True shows checkboxes and a Send bar. |

One row valid and the rest invalid: the valid row is kept only if two or more remain, else the whole card is rejected. A single option is not a choice.

### table

| Field | Type | Limit | Notes |
|---|---|---|---|
| `cols` | array of string | 1 to 6, 24 each | R. |
| `rows` | array of array | 1 to 30 | R. Cells are string, number, boolean or null. Short rows are padded, long rows cut to `cols`. |
| `text` | string | 120 | Optional caption. |

Numbers right-align. On a narrow screen the card is a table, a table that scrolls sideways or a list, by the rule for [every table](../design/tables.md). No cell is cut. Total cells at most 120.

### code (code or tool output)

| Field | Type | Limit | Notes |
|---|---|---|---|
| `text` | string | 8000 | R. Shown verbatim in mono. |
| `lang` | string | 16 | Label only. No highlighting in v1. |
| `title` | string | 60 | File name or command, as text. |
| `exit` | integer | | 0 shows a green lamp and `EXIT 0`. Non-zero shows red and `EXIT n`. Absent shows no status. |

The client never runs it. A `code` card from the model is a claim about output, so the lamp is neutral unless `tool` names a sandbox tool that completed in this turn, as for `receipt`.

### chart

| Field | Type | Limit | Notes |
|---|---|---|---|
| `kind` | `bar`, `line`, `pie`, `point` or `range` | | See below. |
| `x` | array of string or number | 2 to 24, for `line` and `point` 60, 40 each | R. Names, times or places on the axis. |
| `series` | array of `{name, y}` | 1 to 3 | R. `y` is an array of numbers, same length as `x` (padded with gaps, cut if longer). |
| `rows` | array of number | | Shorthand for one unnamed series. Used only when `series` is absent. |
| `unit` | string | 16 | Shown after values. |

The data decides when the kind does not fit it or is missing.

| Kind | Needs | Otherwise |
|---|---|---|
| `bar` | Nothing. The axis always starts at 0 | |
| `line` | Numbers, dates, months or other labels in time | `bar`: a line between shops says nothing |
| `pie`, drawn as bars of the whole with their percent | One series, nothing below 0 | `bar` |
| `point` | Numbers in `x` | `bar` or `line` |
| `range` | Two series, the first never above the second | `bar` or `line` |
| none | | `line` for four or more labels in time, else `bar` |

Series 1 uses Caboose red, the others neutrals. No lamp colours. The chart always has a table view (the same data, via the card's Table toggle) and a generated summary for screen readers. How it is used is in [rich chat](../design/rich-chat.md#charts).

#### Near misses

The reader takes these shapes for a chart too. Numbers may be written as people write them: `€1.173,20`, `1,200`, `12%`.

| Shape | Read as |
|---|---|
| Numbers in `x`, names in `labels` | Names in `x`, one series |
| `labels` with `values`, `data` or `y`; `x` with `y` | One series |
| `series` as numbers, as one object, or with `values` or `data` for `y` | The same series |
| `rows` or `data` as `[name, number]` pairs or as objects, `cols` with `rows` | One series for each column of numbers |
| `data` with `labels` and `datasets` | The same series |
| Pairs in `y`, or `low` and `high` | A range |

### card

| Field | Type | Limit | Notes |
|---|---|---|---|
| `title` | string | 60 | R. |
| `text` | string | 600 | Body. Inline markdown only: bold, italic, code, line breaks. |
| `facts` | array of `[key, value]` | 8, 24 and 60 | Rendered as a label and value list. |
| `actions` | array of `{label, value}` | 3, 24 and 80 | Buttons. Each returns `value` as the next user message. Default `value` is `label`. |
| `link` | `{label, url}` | 40 and 300 | Shown, not opened. See [untrusted content](#untrusted-content). |

v1 cards do not nest other components. A card holds text, facts, actions and one link.

### receipt (result of an action, as reported)

| Field | Type | Limit | Notes |
|---|---|---|---|
| `title` | string | 60 | R. One line, past tense: "Reminder set". |
| `detail` | string | 120 | Second line. |
| `status` | `ok`, `fail` or `pending` | | Default `ok`. |
| `tool` | string | 48 | Name of the tool call this reports on. |
| `link` | `{label, url}` | | As in card. |

Trust rule: the lamp is green only when `tool` names a tool call in the same turn that finished without error, and for `fail` only when that call failed. Otherwise the lamp is hollow and the label reads REPORTED. A model cannot make a green receipt by asserting one. Undo is never part of the schema: the client attaches Undo only to receipts it generates itself from tools that register an undo (for example Remember).

## Normalisation (the forgiving reader)

Applied in this order before validation. None of these is reported to the model.

| Step | Rule |
|---|---|
| 1. Arguments | Accept an object, or a string holding JSON (double-encoded). Strip a code fence. Remove trailing commas. Replace curly quotes used as delimiters. If it still does not parse, error `bad JSON`. |
| 2. Type | Trim, lower-case. Aliases: `list`, `options`, `choices`, `picker` to `departures`; `grid` to `table`; `graph`, `plot` and the name of a kind to `chart` (and set `kind`); `output`, `result` to `code`; `summary` to `card`; `done` to `receipt`. Without a `type`, the name of one in `kind` counts. |
| 3. Field aliases | `items`, `options`, `choices` to `rows`. `columns`, `headers` to `cols`. `body`, `content`, `message` to `text`. `values`, `data` to `rows` (chart). `subtitle`, `sub` to `meta` on rows. |
| 4. Coercion | Numeric strings to numbers where a number is expected (`"3"` to 3, `"1,200"` to 1200, `"12%"` to 12). Numbers and booleans to strings where a string is expected. `"true"` and `"false"` to booleans. A bare string row in `departures` becomes `{label}`. A row that is a list, or an object without `label`, is read in the order it came: the first text is the label, the others the meta line, and all of them the value. With a `label` and no `meta`, the texts of other fields are the meta line. A fact in one string is split at its first `: `, and one without goes into the text. The `rows` of a receipt without `detail` become its detail. A bare string in `actions` becomes `{label}`. |
| 5. Clean | Trim, collapse runs of whitespace in single-line fields, strip control characters and bidirectional override characters (U+202A to U+202E, U+2066 to U+2069), strip zero-width characters. |
| 6. Clamp | Cut strings and arrays to their limits. |
| 7. Drop | Remove rows that fail their own required fields, keeping the others. |
| 8. Validate | Check required fields and minimum counts on what is left. |

## Validation and fallback

```
tool call arrives (streamed)  --> skeleton for `type` as soon as it is readable
call complete                 --> normalise --> validate
  valid                       --> store, render component, result "shown"
  invalid, first time         --> result "error: ...", model may retry once
  invalid, second time        --> text fallback
unknown `type`                --> text fallback immediately, result says that there is no card
```

Text fallback is built by the client from whatever fields survived normalisation, never from the model's raw string:

| Type | Fallback text |
|---|---|
| departures | `Options:` then one line per row, `time label (meta)`. |
| table | Header line, then rows joined by ` \| `, in a fenced block. |
| code | The `text` in a fenced block. |
| chart | `Title: series name, x1 y1, x2 y2, ...` capped at 12 points. |
| card | Title, body, `key: value` lines. |
| receipt | `Done: title. detail.` or `Failed: ...`. |
| nothing survived | No fallback text. The assistant message text stands alone. |

A fallback is shown as ordinary assistant text, followed by a muted line, "Shown as text." It is not stored as a model message. A repaired component shows nothing extra.

## Streaming and skeleton

| Phase | Behaviour |
|---|---|
| Tool name seen, `type` not yet readable | Generic skeleton: a card outline with three grey bars. |
| `type` readable in the partial arguments | The skeleton for that type (see the design page). The client never renders partial rows. |
| Complete | One swap from skeleton to component, 120 ms cross-fade. Instant with reduced motion. |
| Stalled over 15 s with no new bytes | Skeleton stays; the existing turn timeout and error handling apply. |

## One set of cases for both apps

`android/app/src/test/resources/cards.json` holds what models sent and what comes out: the card, its words, its summary, its table and the order of its rows. `CardCasesTest` on Android and `CardTests` on iPhone run all of it. A change of a rule starts with a case there, so the two apps cannot drift apart.

## A chart without a call

A model may write the card as text, print it from a script, or only say that it drew one. `CardNet` looks at each answer once it is whole, in chats where cards can be shown.

| What the model did | What happens |
|---|---|
| A script printed a valid card, as JSON or as a Python dict | The card is drawn. The result tells the model so |
| The answer holds a valid card as JSON, with or without a fence or the marks of a call | The card is drawn and the JSON leaves the answer. While the answer is written, the JSON is not shown. Later turns see a call of `ui_show` in its place, so the numbers stay known |
| A script used a drawing library, or a chart was refused, and the answer has a table of names with numbers | The table is drawn |
| The decision model finds that the user asked for a chart, or that the answer speaks of one, and the answer has such a table | The table is drawn |
| A chart was refused and the model went on in words, or it never sent one although the user asked for a chart or the answer speaks of it, and there is no table | The model gets one more try in the same turn. Its first answer is taken back, because it may speak of a fault that is gone |
| The same without a table, and the answer speaks of a chart | The answer ends with `No chart was drawn for this answer.` Not when the decision model finds that the answer says so itself |

The data of a chart is read from each way to write it that has one meaning: lists sent as text, `{"Jan": 82.4}`, one series for each name, names inside a series, points, one more frame around the card, `line_chart` as the type, a bracket missing at the end, a Python dict. What is cut off inside a number or a name is refused.

Only an object with nothing but the fields of a card counts, so other JSON stays in the answer, and so does all JSON when the message asks for JSON. The card goes through the checks of a call: the same limits, at most three for one answer, and a receipt without its tool stays REPORTED. A card that was drawn already is not drawn twice. There are no scripts and no written documents on iPhone, so the rows about them do not hold there. The decision model is asked only about an answer without a chart that has a table or three numbers.

## Return path

Selection never calls a tool and never edits history. It appends one user message.

| Event | User message text sent to the model | Local metadata (not sent) |
|---|---|---|
| Tap a `departures` row (single) | `Picked: <value>` | `ui_ref` = id of the card, `ui_pick` = row index |
| Send in a `multi` departures card | `Picked: <value1>; <value2>` | as above, list of indexes |
| Tap a card action | `Chose: <value>` | `ui_ref`, `ui_pick` = action index |
| Form submit (v1.1) | `Submitted <title>: <key>=<value>; ...` | `ui_ref` |

Rules:

1. The text is built by the client from the validated component, not typed by the model. Maximum 300 characters, values cut with `...`.
2. The message is a normal user turn. It goes through the same send path as typed text: tail additions (time, memories) and the prompt prefix are unchanged. The card in the earlier assistant message is not rewritten.
3. The card locks after a pick: other rows dim, the chosen row shows a check and the word PICKED. The lock is derived from `ui_ref` on the next user message, so it survives restart and sync. Tapping a locked card does nothing. Tapping the chosen row again opens nothing.
4. An unanswered card stays live. The user can also ignore it and type; the card then stays unlocked and a later tap still sends a pick.
5. A pick is an answer, not an authorisation. If the next step changes something on the phone or in a connected service, or sends a message, the normal [gate](../design/foundations.md) still asks.
6. A pick while offline is queued like any send. See the offline rules in [rich chat](../design/rich-chat.md).

## Storage

A component is stored as a message with `kind = "ui"` and `content` holding the normalised JSON plus a schema version, `{"v":1, ...}`. It is validated again on load with the same code. Failure or an unknown `v` or `type` renders the text fallback. The model-facing history keeps the original assistant tool call and the `shown` result as sent, so the prompt is append-only. Existing kinds (`text`, `track`, `gate`, `image`, `error`) are unchanged. `gate` is never produced by `ui.show`: the enum does not contain it, and a `type` of `gate` or `consent` is treated as unknown.

## Limits

| Limit | Value | On breach |
|---|---|---|
| Raw arguments per call | 6 KB (about 1500 tokens) | Error `too large`, one retry allowed |
| Calls per assistant reply | 3 | Further calls get `error: limit 3 cards per reply.` |
| Rows, cols, series, points | Per component above | Cut, footer `+N more` |
| Strings | Per field above | Cut with `...` |
| Table cells | 120 | Rows cut |
| Rendered height | Collapsed at 360 dp, with a Show all control | Never scrolls inside the thread |
| Stored per message | 12 KB | Same as the raw limit after normalisation |

## Untrusted content

Every string in a component is data from a model that may have read hostile web pages or messages. Rendering never executes anything.

| Rule | Detail |
|---|---|
| No markup | No HTML. Inline markdown in `card.text` only, limited to bold, italic, code and line breaks. Markdown images, headings, tables and raw links in any field are shown as plain text. |
| No fetches | Components never load a URL. There are no remote images, fonts, favicons or previews. Images in the thread come from the gateway's image result, stored locally. |
| Links are shown, not opened | A `link` renders as its label, then the host and path in mono, for example `example.com/path`. Tapping asks "Open example.com in your browser?" with the full URL visible. Only `https` and `http` are accepted. `tel`, `sms`, `intent`, `file`, `content`, `javascript` and custom schemes are dropped. An address with a login in it (`user@host`) and a host with letters outside ASCII, which is shown in punycode, get a warning mark. |
| No auto-open, no auto-send | A component cannot start an app, a call, a message or a download. `actions` and picks only send text as the user's turn. |
| No consent look-alikes | Components use the neutral surface and a 2px grey rule. Amber, the gate header and the words ALLOW, NOT NOW and NEEDS YOUR OK are reserved to client-built gates. A `ui.show` string cannot style itself. The title of a card is plain text and always sits under a fixed client label, `FROM THE ASSISTANT`. |
| Receipts are checked | See the receipt trust rule. |
| Code is inert | Shown verbatim, selectable, never run, never parsed as a command. Copy puts the text on the clipboard and nothing else. |
| Secrets | Components never prefill form fields from memory or the clipboard. A form with a field named like a password or token is rejected in v1.1. |
| Logs | Debug logs carry the type, size and a hash. Never the strings. |

## Accessibility text

The client writes one spoken summary per component, used as the content description and as the selection announcement. A model-supplied `alt` replaces it only when it is plain text of 200 characters or fewer.

| Type | Generated summary |
|---|---|
| departures | `<title>. <n> options. <first label>, <time>.` Each row: `<time> <label> <meta>. Option <i> of <n>.` Locked: `<label> picked.` |
| table | `<title>. Table, <rows> rows, <cols> columns: <col names>.` Each row is one stop: `<title>. <column>: <value>.` An empty cell is not read. |
| code | `<title or "Code">. <lines> lines. Exit <n>.` The body is a selectable text block. |
| chart | `<title>. <kind> chart, <series> series, <points> points. Highest <label> <value>, lowest <label> <value>.` The table view is one tap away. |
| card | `<title>. <text>. <facts as key value>. <n> actions.` |
| receipt | `<Done or Failed or Reported>: <title>. <detail>.` |

## Capability and version

`ui.show` is offered only when the chat model supports tools or tool support is unknown. When a model is known not to take tools, the client does not send it, and the assistant answers in text. Nothing is hidden from the user for this reason: the answer is simply text.

Schema changes are additive. New fields are ignored by older clients. A new `type` falls back to text on a client that lacks it. A breaking change raises `v`.

## Test vectors

Valid, repaired, and rejected inputs every implementation must handle the same way.

| Input (abridged) | Result |
|---|---|
| `{"type":"departures","rows":[{"label":"A","time":"18:42"},{"label":"B"}]}` | Valid, two rows. |
| `{"type":"List","items":["A","B"]}` | Repaired to departures with two rows. |
| `{"type":"departures","rows":["A"]}` | Rejected: `rows: need 2 or more`. |
| `{"type":"table","cols":["a","b"],"rows":[[1,2,3],[4]]}` | Valid. Row one cut to 2 cells. Row two padded. |
| `{"type":"chart","x":["a","b"],"series":[{"name":"s","y":["1","2"]}]}` | Valid. Strings coerced to numbers. |
| `{"type":"chart","x":["a","b"],"series":[{"y":[1,"n/a"]}]}` | Gap at point 2, valid. |
| `{"type":"chart","kind":"bar","x":[1173.2,1176.01],"labels":["A","B"]}` | Repaired. Names A and B, one series. |
| `{"type":"chart","kind":"line","x":["Shop A","Shop B"],"series":[{"y":[1,2]}]}` | Valid, drawn as bars. |
| `{"kind":"bar","x":["A","B"],"y":[1,2]}` | Repaired: without `type`, a kind or names with numbers make a chart, and `cols` with `rows` a table. |
| `{"title":"Prices"}` | Rejected: `type: required`. |
| `{"type":"chart","x":["a","b"]}` | Rejected: no numbers. |
| `{"type":"gate","title":"Allow"}` | Unknown type, text fallback. |
| `{"type":"card","link":{"label":"x","url":"javascript:alert(1)"}}` | Rejected: `link.url: scheme`. Card shown without the link if it has a title, error returned once. |
| `` ```json {"type":"table",} ``` `` | Repaired, valid if the rest passes. |
| Argument string 7 KB | Rejected: `too large`. |

## Acceptance checklist

- [ ] `ui.show` is in the core tool set in every tier and its text never changes between turns.
- [ ] Every test vector above passes in a unit test with no Android dependency.
- [ ] No component loads a network resource. A test with the network blocked renders every type.
- [ ] A `gate` cannot be produced by any `ui.show` input.
- [ ] A receipt is green only with a matching completed tool call in the same turn.
- [ ] A pick adds exactly one user message and changes no earlier message or the prompt prefix.
- [ ] The lock state survives a restart.
- [ ] A rejected component twice in one turn shows the text fallback and one muted line.
- [ ] Hostile strings (bidi overrides, 10000 characters, markdown images, `javascript:` links) render as inert text.
- [ ] Every type has a skeleton, a rendered state and a fallback, and a TalkBack summary matching the table above.

## In the app

Code is `agent/UiShow.kt` (reader, validation, text forms, return path), `agent/ChartData.kt` (data, kinds and axis of a chart), `agent/CardText.kt` and `agent/CardNet.kt` (cards without a call), `ui/RichChat.kt` and `ui/ChartCard.kt` (drawing). Where the app differs from the contract above:

| Contract | App |
|---|---|
| Tool name `ui.show` | Registered as `ui_show` because function names cannot hold a dot. The step label is `ui.show`. |
| Core in every tier | In every tier. The small tiers get one more tool slot to hold it (4 and 6 instead of 3 and 5). |
| Skeleton while streaming | Not drawn: a call arrives complete, and the card is stored after the reply text. |
| 8000-character code text | The 6 KB raw limit applies first. |
| Cards stored as `kind = "ui"` | Stored with role `system`, so they never reach the model as history or a summary. |
| `ui_ref` metadata | Kept in the user message's `mediaPath` as `ui:<card id>:<picks>`. A message picked for the web or the phone has `mode:<name>` there, and one for which the app found by itself that it needs the web has `mode:web`. |
| Receipt Undo, form, nested card | Not built. |
| Collapse at 360 dp | Code collapses past 12 lines and tables past 8 rows, each with a Show all control. |
