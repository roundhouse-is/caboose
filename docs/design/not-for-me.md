---
type: Design
title: Not for me, your doctors, folded doctor results
description: One lever to say a suggested place is not for the person, everywhere a place is suggested; found doctors folded to one row each; and Your doctors grown from the practice entry and People rows. The owner's decisions, words, what is stored and where, and how searches and answers respect the list.
status: stable
tags: [design, health, doctors, search, answers, android, ios]
---

# Not for me, your doctors, folded doctor results

The owner asked for doctors near them. Several practices came back with no way to say "not this one", each doctor took a whole screen of mostly "Not stated" rows, and a result in another country had no distance. The owner: "the doctors just pollute the screen and take a lot of screen for no good reason", and "I should be able to add my GP or practice address." The approved proposal and its mockups are in `design/not-for-me/`. Every place and person here is invented.

## Decisions

The owner approved the design on 21 December 2026 ("Build doctor as designed"), with the recommended answers:

| Question | Decision |
|---|---|
| Does **My doctor** replace **Keep** on a found doctor? | Yes. Keep only made a shortlist, and a found list stays 30 days |
| Is Not for me also saved to Nowledge Mem? | No. One list on the phone; Mem can come later |
| Where does a found list fold? | Results with no distance, or farther than 20 km from the search place (or the radius of a wider near-here search), fold into one last row. No setting |

## Found doctors, folded

Both phones show one list, the same in a health folder's **People** part and in a chat's doctor card.

| Part | What it shows |
|---|---|
| Heading | The kind searched and how many: "Family doctors found · 4". Nearest first and Soonest first as chips |
| Folded row | The name alone in bold; one line with the distance and at most two known facts, in this order: new patients, open now, the soonest time; the first red flag as one accent line; a chevron. The whole row is a 56 dp/pt button |
| Opened row, one at a time | Name; kind ("Family doctor, in the 116117 register"); address on its own line; distance and **Directions**; only the facts that are known, label over value; reviews only when found; red flags; one quiet line "Not found: languages, hours. Nothing found against it in 9 pages. Read 21 Dec." |
| Buttons | **My doctor** and **Book** (main), stacked at the largest text with Book on top; under them the quiet word button **Not for me** |
| Last rows | "1 more, distance not known", or "2 more, farther than 20 km or distance not known", which opens those rows; then "1 not for you", which lists them with **Suggest again** |
| Left out | A result that is one of Your doctors, or on the Not for me list, is not shown as a result |

Matching is by identity, in code (`NotForMe.same`): the same site host, or the same name (titles such as Dr left out) together with the same street and number or the same phone number. A name alone never matches.

## Not for me

One act with three doors. No new setting, no button on every answer.

| Door | How |
|---|---|
| An opened found doctor | **Not for me** under its buttons |
| A held chip in an answer | The last row of the chip's sheet, "Not for me" with "{name} is not suggested again" under it. It shows only when the chip belongs to a place the answer's search found: code matches the chip to a source's host or title; otherwise the decision model picks among the source titles or "none". On "none", or no answer, the row is not shown |
| Words | "Not Brenner, he is too far": the model calls the tool `not_for_me`. "You can suggest Brenner again" calls it with `again` |

| What happens | |
|---|---|
| In the doctors list | The row leaves; a note "Dr Otto Brenner is not suggested again." with **Undo** |
| In an answer | The paragraph or item whose chip is the place greys and gets a "Not for me" tag. The stored answer never changes |
| Said in words | A receipt with **Undo** in the chat, no approval card: it changes only what Caboose suggests, on this phone, and one tap undoes it |
| Memory page | A part "Not suggested · N", newest first: name, address, the reason when the person gave one, and **Suggest again**. Absent while the list is empty. Android: Tools, Connections, Memory; iPhone: Settings, Connections, Memory |

### What is stored

| | |
|---|---|
| Where | One table on the phone, `not_suggested`: name, address, site host, phone, the person's reason, when. A place is listed once; the newest wins |
| How long | Until taken back. No expiry |
| Backups | In a locked backup, under the same rule as folders and bills. Never sent to Mem or a server |
| Never | The chat's text |

### How searches and answers respect it

| Where | Rule |
|---|---|
| Web search | One function at the search tool's result step drops a result whose host is a listed place's, or whose title and snippet hold its name together with its street or number. The source line counts it, "· 1 left out", and its list names it under "Left out, not for you" |
| Find a doctor | The research skips a listed place before reading its pages, and drops a candidate whose identity is listed |
| Answers | When the list is not empty, the sensor's decision model is also asked whether the answer could suggest places, businesses or people to go to. On yes, the tail of the newest user message gets one line, newest first, at most 20: "Not suggested, the person said not for them: Dr Otto Brenner (Kirchgasse 17, Oberwiesen); ...". Never in the system prompt or the tool block, see [the context engine](../architecture/context-engine.md) |

## Your doctors

The first part of a health folder, above Medicines. No new store: Your practice stays the `person` entry with label `practice`, whose plan gains `address` next to `phone` and `site`; other own doctors are People rows whose `PersonInfo` gains `address` and `site`, with the kind in `role` (`gp`, `dentist`, `preferred` and the kinds of Find a doctor). A person with no role, or the pharmacy, stays in People.

| Part | What it shows |
|---|---|
| Rows | Your practice first, then one row per own doctor: the label (the kind), the name, the doctor or practice under it, the address and the phone as chips that copy, the page. A tap opens its sheet |
| Add a doctor | One sheet: **Paste their details** first (from their page or a letter; the server fills the fields from the clipboard text, and a value the text does not hold word for word is dropped), then What they are, Name, Address, Phone number, Web page. **Cancel** and **Save**. The practice sheet gains Address |
| From a found doctor | **My doctor** makes it the person's doctor of the searched kind: Your practice for a family doctor when none is set; otherwise it asks "Instead of Hausarztpraxis Lind?" with **Keep both** and **Replace**. A note "Added to Your health" with Undo |
| Said in a chat | "My dentist is Dr Feld, Bahnhofstrasse 30": the folder tool's `doctor` action saves it with the source "said", on a card with Undo. Address, phone and page are kept only where the person's own words hold them |
| Later answers | The health folder's card in the tail gains one line, "Your doctors: ...", with kind, name, address, phone and page of each |

## Tests

| Level | What |
|---|---|
| Shared vectors | `android/app/src/test/resources/not-for-me.json`: normalising and matching (case, punctuation, Dr and Dr., umlauts, street spellings), the search filter, the tail line, the chip match, the fold, the folded and Not found lines and the words. Both phones run them |
| Unit | The store (listed once, newest; Suggest again; restore), the migration, My doctor, Keep both and Replace with Undo, the folder card line, paste |
| UI, one per phone | Found doctors folded, open one, Not for me, Undo; My doctor with Keep both into Your doctors. Debug seed `seed_health=doctors`, see [debug flags](../reference/debug-flags.md) |
