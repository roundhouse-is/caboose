---
type: Design
title: Set up from a link
description: One tool, set_up_from_link, that reads a page a person sends, finds a skill on it by its structure and a service by asking the decision model and then the service itself, and offers both on one card with Not now and Set up, on both phones.
status: stable
tags: [design, skills, connections, mcp, tools, cards, approvals, android, ios]
---

# Set up from a link

A person sends a link and asks to be set up from it: "Set me up as my personal shopper by reading korbwerk.example/skill.md". Before, Caboose read the page and summed it up in words, because it had no tool to act on it. Now one tool, `set_up_from_link`, reads the page and offers what it provides on one card: a skill, a service, or both. The person taps **Set up** or **Not now**. The approved proposal is forge issue 48; its mockups are in `design/set-up-from-link/`.

The examples are invented: a shop called Korbwerk at `korbwerk.example`.

## Decided

| Question | Decision |
|---|---|
| The tool | `set_up_from_link(url, services?)`. `services` is optional: service addresses the model read on the page, separated by spaces |
| Who calls it | The chat model, by its own judgment that the person wants to be set up from a page. No words are matched |
| Steps | Run in code behind the one tool, in a known order, see [Steps](#steps). The model makes one call and gets one result |
| A skill on the page | Found by structure: the page parses as a `SKILL.md` with the import validation of [Skills](skills.md) 3.4 |
| A service on the page | The decision model is asked which link, if any, is a service to connect to. Never a regular expression or a word list on the prose. Without a decision model only the addresses the model passed count |
| Only what works | A service is offered only when it answers as a service Caboose can use (invariant 2) |
| Consent | The card is the question: adding a service is a change, so it asks first by default. In auto mode the tool adds it at once and the card is a receipt with **Undo** ([ADR 0003](../adr/0003-approvals-are-the-users-to-set.md)) |
| The skill | Saved off and not reviewed, in every mode. It turns on only on the import review that exists: **I read it. Enable.** That is the import trust rule, not an approval |
| Prompt prefix | One more tool in the block, with fixed text that names no site. A new service's tools and the new skill are found as today, in the next request and by `skill op=list` |
| Page text | Untrusted. The tool never follows it; install commands on a page are never run |
| Levers | None. No setting, one card, two buttons |
| Already there | A service whose address is already added, or a skill whose name is already saved, is not offered again |

### Owner decisions, 21 December 2026

| Question | Decision |
|---|---|
| A service's cart and checkout tools | Allowed like any service tool: a tool that changes something asks first by default, and the person may allow it for good or use auto mode. Caboose itself still builds no basket, see [Shopping](shopping.md) |
| A suggested Shop row in Add a service | Yes, after the MCP 2026-07-28 slice: one row, "Search many shops. No account needed.", with no ranking against other rows |
| A client id document for services without registration | A static client ID metadata document may live on the landing site under `site/`. Decided under forge issue 1; not built here |

## Steps

```mermaid
flowchart TD
  A[set_up_from_link url, services] --> B[Read the page with the phone reader, raw text kept]
  B --> C{Valid skill frontmatter?}
  C -- yes --> D[Fetch linked files in the same folder]
  D --> E[Check with the import validation]
  C -- no --> F
  E --> F[Links from markdown link syntax]
  F --> G[Decision model: which link is a service?]
  G --> H[Probe each candidate by MCP]
  H --> I{Skill or usable service?}
  I -- no --> J[Result: nothing to set up]
  I -- yes --> K{Auto mode?}
  K -- no --> L[Card: Set up or Not now]
  K -- yes --> M[Add the service, save the skill off, receipt]
```

| Step | Rule |
|---|---|
| Read | The phone's own reader, as `web_fetch` reads first. A text or markdown page keeps its raw text |
| Skill | `SkillPack.fromSkillMd` on the raw text. A page that fails it is no skill, and the tool says nothing of it |
| Linked files | Targets of markdown links, not of pictures, that resolve under the page's own folder, with an extension import takes (`md`, `txt`, `js`, `json`, `csv`, `yaml`, `yml`), not the page itself, at most 3 folders deep, at most 20. Each is read as text and checked with the skill, within the import limits. A file that cannot be read is left out |
| Service links | Absolute `http` and `https` targets of markdown links and of `<...>` autolinks, not the page and not a linked file, at most 8, in page order. Code blocks hold no links. A web page that is not markdown gives its links as the reader found them |
| Decision | One request to the decision model with one yes-or-no question per link: is this an address of a service an app connects to (an MCP server), not a page to read? A link with a chance of 0.5 or more is a candidate. With no decision model, or no answer, no page link is a candidate |
| Order | The addresses the model passed first, then the decision model's candidates. At most 3 are probed |
| Probe | One function on each phone, `SetUpProbe.probe`. It takes one look with the MCP client's own probe, then lists the tools for their count |
| Probe answers | Ready (name, line, tool count), needs sign-in (a 401), newer (the service names only versions newer than the client speaks), or none |
| One service | The first ready or sign-in service is offered. Newer is remembered only for the words |

### The probe

The [MCP client](../architecture/mcp-client.md) speaks 2026-07-28 and falls back to 2025-03-26. The probe asks it for one look (`McpClient.probe()` on Android, `MCPClient.probe()` on iPhone). The name and the line come from what the service said of itself: its `serverInfo` in the answer to `server/discover` or `initialize`, and its `instructions`. A service whose `server/discover` names only versions newer than both is "a service that needs a newer version of Caboose", and the card says so.

| Field | From |
|---|---|
| Name | `serverInfo.title`, else the last part of `serverInfo.name`, capitalised; without either, the main part of the host |
| Line | `serverInfo.description`, else the first sentence of `instructions`, at most 120 letters, then "Works without an account." or "Needs you to sign in." |
| Tools | The count from `tools/list` |

## The card

Under the answer that called the tool, in the order of the mockups. A card is shown only when there is something to offer.

| State | Title | Line under it | Buttons |
|---|---|---|---|
| A service, with or without a skill | Set up Korbwerk? | From the page you sent. Nothing is added before you say so. | Not now, Set up |
| Only a skill | Add the korbwerk-shopper skill? | From the page you sent. Nothing is added before you say so. | Not now, Add skill |
| Only a skill, the service needs a newer Caboose | Add the Korbwerk skill? | The page also names a Korbwerk service. This version of Caboose cannot use it yet. | Not now, Add skill |

Then one part per thing offered, each a small heading, a name and one line:

| Part | Name | Line |
|---|---|---|
| SERVICE | Korbwerk | Finds products in many shops and follows your orders. Works without an account. The host in mono under it, at every text size |
| SERVICE, needs sign-in | Korbwerk | Its line, then "Needs you to sign in." |
| SKILL | korbwerk-shopper | The first sentence of its description, then "Stays off until you read it." At the largest text: "Off until you read it." |

At the largest text the line under the title leaves the card and the buttons stack, main on top. The host stays: who gets the connection is what the person agrees to.

### After Set up

| Part | Receipt |
|---|---|
| Service | **Korbwerk added**, then "9 tools. Changes ask first." In auto mode only the count. A service that needs sign-in: "Sign in to it under Tools, Services." |
| Skill | **korbwerk-shopper is off**, then "Read it to turn it on." Once enabled: **korbwerk-shopper is on** |
| Buttons | **Undo** removes what this card added. **Read it** opens the import review of the saved skill, shown while the skill is not reviewed |

The card keeps the ids of what it added. A service that was there before, or that the person removed and added again, and a skill that was edited since stay: a sign-in or edits would be lost. The receipt says so above the buttons: "korbwerk-shopper stays as it is. You can remove it under Skills." With nothing of its own left, the card has no **Undo**. The same holds for a card of a version that did not keep the ids.

**Not now** leaves one quiet line, "Not set up." Nothing was stored.

The state comes from what is stored: the card is a receipt when every part it offered is added. So Undo brings the offer back, and a chat opened later shows what is true now.

## The tool result

Fixed words, so the model does not repeat the card and knows what to do next:

| Case | Result |
|---|---|
| Offer | `Card shown: service Korbwerk (9 tools, no account needed), skill korbwerk-shopper. Wait for the person: they decide on the card, so do not list what it says.` With sign-in: `service Korbwerk (needs sign-in)` |
| Offer, service newer | `Card shown: skill korbwerk-shopper. The service on the page needs a newer version of Caboose, so it is not offered. Wait for the person: ...` |
| Auto mode | `Set up: service Korbwerk added (9 tools), skill korbwerk-shopper saved and off until the person reads it. Go on with what the person asked.` |
| Already there | `Already set up: Korbwerk. Go on with what the person asked.` |
| Nothing | `Nothing to set up on this page: no skill and no service Caboose can use. Caboose cannot run install commands from a page. Answer in words.` |
| Nothing, service newer | `Nothing to set up on this page. Its service needs a newer version of Caboose. Say so in words.` |

The description for the model: "Offers to set up what a page provides: a skill, a service, or both. Use when the person asks to be set up from a link. The person decides on a card." The parameter text is fixed too.

## The page reader

When `web_fetch` reads a whole page whose raw text is a valid skill, its result ends with one line: "This page is an Agent Skill. set_up_from_link can offer it." The same parser as import decides; no words are matched.

## Shared vectors

`android/app/src/test/resources/set-up-from-link.json` holds the cases both phones run: frontmatter detection, linked files and service links of a page, the card's words for each state, and the tool results.

## Not in this slice

| Later | Where |
|---|---|
| Skills a service serves (`skills/list`, `resources/read`, a hash check), replacing the page's skill when the names match | A later slice |
| Sign-in for a service without registration | Forge issue 1 |
| The suggested Shop row in Add a service | Next, now that the MCP client speaks 2026-07-28 |
