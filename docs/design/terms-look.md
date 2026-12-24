---
type: Design
title: The look of terms and talking with them
description: Adaptive summary cards per agreement kind with deadlines first, tap-to-source sheet, one shared All terms view, and Ask about this agreement chat with kind-fitted questions, quoted answers and not-found honesty on Android and iPhone.
status: draft
tags: [design, folder, terms, chat, accessibility, android, ios]
---

# The look of terms and talking with them

**Verdict.** Every agreement uses one shared card (`TermsCard`) across Trips, Your bills, Your shopping, Your health and generic folders, adapting its 3 to 4 visible rows to `agreement_kind`. Deadlines always sit at the top with human dates and code-counted days left. Empty facts are omitted, and the card hides completely when no facts exist. Tapping any row opens the **Source sheet** with the source paper, date and verbatim quote. One shared **All terms (N)** sheet holds every merged fact, conflicts, failed reads and checked sources. **Ask about this** opens a chat scoped to that one agreement (facts and sources at the tail of the newest user message, keeping the [prompt prefix](../architecture/context-engine.md) byte-stable), with kind-fitted questions, quoted answers and honest not-found recovery.

This page is additive to [What a paper commits you to](terms.md). It refines three visual details: **All rules (N)** becomes **All terms (N)**, deadlines move ahead of key rows in their own strip, and the compact card puts source paper and date behind a tap while **All terms (N)** keeps them inline. All names, providers, reference numbers, domains and dates on this page and in the mockups are invented. Reference date for day counts: Sunday 20 December 2026.

## Shared card anatomy

Both phones use solid theme surfaces from `design/tokens.css`, `14px` card corners, `2px` borders and no drop shadows.

| Part | What it shows | Android | iPhone |
|---|---|---|---|
| Header | Plain card title (**What your ticket allows** on tickets, **What to bring and the rules** on car hire, **What your booking allows** on stays, **What this commits you to** elsewhere) plus short agreement identifier. When the folder has more than one ticket, the way and the day stand under it ("Nordhafen Hbf to Ammerfeld Hbf, Sun 14 Feb"), as far as they are known and not in the title already | `Stencil` or `Section` inside `Panel` | `Stencil` inside solid `.card()` |
| Deadline strip | Soonest actionable deadline with date and code-counted days left | Solid `surface2`, `amberBg` or `redBg` with `2px` border | Same solid fills and borders |
| Adaptive key rows | Top 3 to 4 facts for that `agreement_kind`; empty facts omitted and pulled up; each row taps to the **Source sheet** | Full-width rows, `>= 48dp` tall, trailing chevron | Full-width rows, `>= 44pt` tall, trailing chevron |
| Footer actions | **All terms (N)** (left, outline) and **Ask about this** (right, outline when another main button exists on the page, or main red fill when it is the screen's primary action) | Side by side; stacked full width with main action on top at largest text | Same order and stacking at AX sizes |

Navigation follows each platform: Android uses `ScreenBar` with a `2px` bottom rule and bottom sheets or pushed pages; iPhone uses inline bars with no rule and native `.sheet` with a grabber.

## Deadlines first

Code (`FolderDates`) counts every day count from the paper's verified date. The model never computes days left.

| Urgency | When | Look | Example |
|---|---|---|---|
| Passed or ended | Date is before today | Grey text on `surface2` with a `line` border, no red lamp; terms of a journey that has ended are not drawn on the page and stay only under **All terms** | `Ended 2 days ago` |
| Urgent | Within 14 days for contracts, cancellations and returns; within 3 days for travel, car return and check-in | Amber lamp, solid `amberBg`, `2px` amber border, normal text colour | `1 day left`, `3 days left`, `11 days left` |
| Further ahead | Later than the urgent window | Neutral `surface2`, `2px` `line` border, date in `text`, days left in `text2` | `695 days left` |

When an agreement has multiple deadlines, the strip shows the soonest open one; the rest live under **Deadlines** inside **All terms (N)**.

## Adaptive layout per agreement kind

Only rows with stored `TermFact` entries appear. An empty slot is hidden and the next available fact moves up. Zero facts hides the entire card.

| Kind | Deadline strip (first) | Key rows (order) | Mockup |
|---|---|---|---|
| `flight` | Free change until (or check-in close) | Checked bag, Cabin bag, Changes and refunds, Fare | `design/terms/flight.html` |
| `subscription` | Cancel by | Notice period, How to cancel, Next renewal, Price (`Before:` history) | `design/terms/subscription.html` |
| `car` | Return by (time and station) | Fuel, Mileage, Deposit (and card rule), Excess | `design/terms/car-hire.html` |
| `purchase` (warranty) | Covered until | Length, Covered, Not covered, How to claim | `design/terms/warranty.html` |
| `insurance` | Claim filing window or cancel by | Covered, Excess, How to claim | Follows warranty card pattern |
| `lease` / `telecom` | Notice or cancel by | Term, Notice period, Price changes (`Before:` history) | Follows subscription card pattern |

Fallback for other kinds in `TermFact`:

| Kind | Deadline strip (first) | Key rows (order) |
|---|---|---|
| `train`, `bus`, `boat` | Free cancel or ticket validity | Fare or class, Fixed service or changes, Luggage, What to bring |
| `stay` | Free cancellation until (or check-in) | Check-in and check-out, Cancellation, City tax or deposit, Meals |
| `event` | Doors open or refund deadline | Entry and ID, Bag rules, Refunds, Transferability |
| `purchase` (return) | Last day to return (`ReturnDay`) | Return window, Condition or exclusions, Refund method, Warranty |
| `other` | Soonest open deadline | Plan or tier, Price, Key rule, Cancellation |

## Tap-to-source sheet

Tapping any row on the compact card or inside **All terms (N)** opens the **Source sheet** for that fact.

| Field | Shown | Rule |
|---|---|---|
| Heading | Fact label (for example `Checked bag`) | Sentence case, heading for screen readers |
| Value | Effective merged value | Includes `Before:` line when `effect = replaces` |
| Source | Paper or mail name via `SourceLabel.of` | Never an email address |
| Date | Source date (for example `19 Dec 2026`) | Separate row for clean wrapping at largest text |
| Scope | Whole agreement, leg or item (for example `Flight BX412`) | Shown when scoped |
| In the paper | Verbatim quote on solid `amberBg` with `3px` amber left bar | Exact source wording for tap-to-quote matching |
| Language note | One quiet line in `text2` when summary was translated | Example: `Shown in English from the Swedish and English line.` |
| Actions | **Close** (left, outline) and **Open the paper** / **Open the mail** (right, main red fill) | Stacked full width at largest text: **Open the paper** on top, **Close** below |

For a **Compare** conflict, the sheet displays both quotes side by side (stacked at largest text) with their source names and dates, plus the choice buttons to resolve it. See `design/terms/source-sheet.html`.

## One shared pattern for "All terms (N)"

Tapping **All terms (N)** opens the same structured view for every agreement kind. `N` counts effective merged terms (excluding failed reads and checked source count).

| Order | Section | Content |
|---|---|---|
| 1 | Needs checking | Amber **Compare** conflicts (naming both papers) and any failed reads (naming the unreadable paper with **Try reading it again**). Hidden when none |
| 2 | Deadlines | All open and passed deadlines, soonest first, with dates and code-counted days left |
| 3 | Key terms | The adaptive rows for this kind, with inline source name and date in `text2` and tap-to-source chevron |
| 4 | More terms | Remaining facts (`refunds`, `bring`, `item_rules`, `addon`) with inline source name and date |
| 5 | Sources checked (M) | Clean source list via `SourceLabel.of` (never an email address). Includes one quiet row `More rules on <host>` with **Read terms page** only when online, chat model exists and web reading is on |
| 6 | Footer | Scrollable **Ask about this** button (not pinned, so content stays readable at largest text) |

See `design/terms/all-terms.html`.

## Talking with the terms ("Ask about this")

```mermaid
flowchart LR
    C[TermsCard] -->|Tap Ask about this| O[Chat opens with agreement strip]
    O --> Q[Suggested questions for this kind]
    Q --> T[AgreementTail appended at newest user message tail]
    T --> F{Found in stored facts?}
    F -->|Yes| A[Answer quotes line and names paper + date]
    F -->|No| N[State not found + list checked sources]
    N --> R[Offer Read paper again or Read host with consent]
    F -->|Failed read| E[Name unreadable paper + offer Try reading it again]
```

**Context placement.** Opening **Ask about this** starts a chat with the red-bar **About this agreement** strip above the `Message` composer. `AgreementTail` attaches that agreement's merged facts, verbatim quotes, checked sources, failed reads and any unfetched `terms_link` host at the tail of the newest user message. The frozen system prompt and tool block never change.

**Suggested questions by agreement kind.** Up to 3 chips shown on the empty chat (`design/terms/ask-start.html`). Tapping a chip sends it.

| Kind | Suggested questions |
|---|---|
| `flight` | `Can I take a checked bag?`, `Can I change this flight for free?`, `What are the cabin bag limits?` |
| `subscription` | `Can I cancel before next month?`, `How do I cancel this plan?`, `Has the price changed?` |
| `car` | `What if I return the car late?`, `How much is the deposit and excess?`, `What is the fuel and mileage rule?` |
| `purchase` (warranty) | `Is a cracked screen covered?`, `How long is my warranty?`, `How do I make a warranty claim?` |
| `insurance` | `What is covered and what is the excess?`, `How do I make a claim?`, `Is there a claim deadline?` |
| `lease` / `telecom` | `When is the earliest I can leave?`, `Can the price change during the term?`, `How much notice do I need to give?` |

**Answer states.** Every answer uses source names from `SourceLabel.of`, never email addresses.

| State | What the answer shows | Actions offered |
|---|---|---|
| Found | Plain answer naming paper and date, plus verbatim quote block on `amberBg` with `3px` amber left bar and source line | Tap quote block to open the **Source sheet** |
| Not found | Plain statement that the papers do not say (never "not covered" or "not included"), followed by `Checked:` list of papers | Recovery card: **Not now** (left, outline) and **Read <host>** (right, main red fill, only if web reading is allowed and online per [ADR 0003](../adr/0003-approvals-are-the-users-to-set.md)), plus **Read paper again** (outline) below. At largest text: **Read <host>** top, **Read paper again** middle, **Not now** bottom |
| Failed read | Names the paper that could not be read and states what cannot be confirmed from it | **Try reading it again** (outline) |

See `design/terms/ask-not-found.html`.

## Accessibility, largest text and hidden states

| Area | Rule |
|---|---|
| Largest text (200% Android, AX5 iPhone) | Labels stack above values. Buttons stack full width with the main action on top. Headings stop scaling at 130% and stay at least as large as body text. The `About this agreement` stencil hides so the agreement title keeps room. No sticky footer hides the terms or chat thread |
| Contrast | Source lines inside **All terms (N)** and chat provenance use `text2`, never `text3`. Every lamp pairs with words (`1 day left`, `Compare`). All text sits on solid theme grounds |
| Screen reader | Each row in `TermsCard` and **All terms (N)** is one stop: label, value, urgency or source, and tap action. Quote blocks read the quote, paper name and date |
| Touch targets | Minimum `48dp` on Android, `44pt` on iPhone; `60px`+ stacked buttons at largest text in mockups |
| Hidden when missing | No facts: hide `TermsCard`. No server or no chat model: hide **Ask about this** and **Read paper again**. Web reading off or offline: hide **Read terms page** and **Read <host>** |

## Mockups

Each HTML file under `design/terms/` renders both phones (`Android`, `iPhone`), both themes (`dark`, `light`) and both text sizes (`normal`, `largest`).

| Screen | HTML mockup | Normal PNG | Largest PNG |
|---|---|---|---|
| Flight terms summary | `design/terms/flight.html` | `design/terms/shots/flight-normal.png` | `design/terms/shots/flight-largest.png` |
| Subscription terms summary | `design/terms/subscription.html` | `design/terms/shots/subscription-normal.png` | `design/terms/shots/subscription-largest.png` |
| Car hire terms summary | `design/terms/car-hire.html` | `design/terms/shots/car-hire-normal.png` | `design/terms/shots/car-hire-largest.png` |
| Warranty terms summary | `design/terms/warranty.html` | `design/terms/shots/warranty-normal.png` | `design/terms/shots/warranty-largest.png` |
| All terms (7) sheet | `design/terms/all-terms.html` | `design/terms/shots/all-terms-normal.png` | `design/terms/shots/all-terms-largest.png` |
| Tap-to-source sheet | `design/terms/source-sheet.html` | `design/terms/shots/source-sheet-normal.png` | `design/terms/shots/source-sheet-largest.png` |
| Ask about this (empty chat) | `design/terms/ask-start.html` | `design/terms/shots/ask-start-normal.png` | `design/terms/shots/ask-start-largest.png` |
| Ask about this (not found) | `design/terms/ask-not-found.html` | `design/terms/shots/ask-not-found-normal.png` | `design/terms/shots/ask-not-found-largest.png` |

## Open questions

1. **Source lines on the compact card.** `terms.md` originally showed a source line under every inline row; the owner asked for each line to show its source paper and date on tap. Showing source only on tap keeps the compact card short (especially at largest text), while **All terms (N)** still shows source and date inline. Options: (a) source on tap only on the compact card, inline in **All terms (N)** (recommended); (b) inline source line on both views.
2. **Primary fill on Ask about this.** On a folder page that already has a main action (**Pay**, **Track the parcel**), two red buttons compete. Options: (a) use outline style for **Ask about this** inside pages that already have a main button, and red fill when it is the page's sole main action (recommended); (b) always use red fill for **Ask about this**.
3. **Label change from All rules (N) to All terms (N).** The owner asked for one shared pattern for **All terms (N)**, while `terms.md` uses **All rules (N)**. Options: (a) standardize on **All terms (N)** across both docs and app strings (recommended); (b) keep **All rules (N)** on trips and **All terms (N)** elsewhere.
4. **Urgency threshold for contracts vs travel.** This design uses 14 days for cancellations, contracts and returns (matching Your bills' 14-day Your turn row) and 3 days for travel, check-in and car return. Options: (a) 14 days / 3 days split (recommended); (b) one flat 7-day amber threshold for every kind.
