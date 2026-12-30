---
type: Design
title: What a paper commits you to
description: One shared reader for conditions and terms across contracts, bookings, tickets, subscriptions, policies and purchases, with verbatim quotes, deterministic merging, per-folder use (trips, bills and subscriptions, shopping, health), source-grounded chat answers, consent for linked web pages, multi-language papers, shared vectors and build slices.
status: draft
tags: [design, folder, terms, contracts, trips, bills, shopping, health, mail, papers, android, ios]
---

# What a paper commits you to

**Verdict.** Reading conditions and terms applies to agreements in general, not only travel tickets: subscriptions, car rental, train and flight tickets, hotel bookings, event tickets, phone and internet contracts, insurance, leases, gym memberships, warranties and return rights on purchases. When any such paper enters a folder (by mail, PDF, photo or pass), Caboose runs one focused call on your server's model right then to read its terms field by field into `FolderEntry` (`kind = "term"`) with a verbatim quote and source paper. Later papers (add-ons, price changes, upgrades, renewals, cancellation confirmations) update the merged facts with pure, deterministic precedence rules without losing earlier extras. Trips, bills and subscriptions, shopping, health and generic folders reuse the same reader and fact shape, and every chat in the folder receives merged facts, checked sources (never an email address) and any failed reads. Missing facts are reported as not found (never "not included"), failed reads stay visible, and linked terms web pages are never fetched without consent. Built in small slices, starting with the shared reader plus trips.

All names, providers, reference numbers, domains and dates on this page are invented.

## What happened

A person asked in a trip folder whether they could bring a games console on a flight.

| What went wrong | Why | In this design |
|---|---|---|
| First answer said no checked bag, though the boarding pass itself listed 1 checked bag (23 kg) in a Swedish and English line | The first read of the long pass only surfaced the fare type and skipped that line; `Leg` stores no fare or baggage fields. Asked again, the model found it | Every paper is read field by field with a quote when added, scanning every section and language instead of relying on one read at question time |
| Run showed "7 steps, 1 failed", yet the answer said nothing about it | Failed read steps were hidden inside a step count instead of attached to the source in folder context | A failed paper read is always named in the answer with an offer to try again |
| It stated the airline's rule with confidence and gave no source | Chat had no rule requiring source and date per condition, and no checked-sources list | Every row and claim names its paper or mail and date, never an email address |
| It turned a missing fact into "not included" | When a fact was not found, the model assumed no bag was included | Missing facts are reported as not found (never "not included"), with an offer to read the paper again |

Add-on receipts also arrive in later mails, and the same failures hit phone and internet contracts, gym and lease terms, insurance policies and purchase warranties whenever answers rely on one skim at question time.

## What exists today

| Piece | Where | Role here |
|---|---|---|
| Folder entries and legs | `FolderEntry` (`kind = "plan"`, bills, subscriptions, orders), `Leg` (`Leg.kt`, `Leg.swift`) | Shared store for trips, bills, orders and health; `Leg` holds route, times and `cancelled`, no fare or baggage fields |
| Paper text | `PaperRead` / `PageEye`, `FolderPapers`, `Pass` | Upright text from PDFs, photos and `pkpass` files (text-reading model, then chat model, then phone) |
| Checks and dates | `Bookings`, `PlanCheck`, `FolderCheck`, `FolderDates` | Verifies verbatim quotes, dates and amounts without a model (13 languages, including Swedish, German, English) |
| Chat context and naming | `FolderAsk`, `FolderTail`, `MailName`, [mail-view.md](mail-view.md), [mail-reading.md](mail-reading.md) | Keeps folder state at the tail of the newest user message so the [prompt prefix](../architecture/context-engine.md) stays byte-stable; `FolderAsk.source` and `FolderAsk.found` still fall back to raw `m.sender` / address today (fixed in Slice 1a) |
| Existing partial readers | `BillSubs` ([Your bills](bills-folder.md#recurring-series-and-subscriptions)), `OrderRead` `returns` / `ReturnDay` ([Help with shopping](shopping.md#the-last-day-to-return)), [Life admin](life-admin.md#the-shared-piece) | Slice 6 reads term, notice and renewal for subscriptions; shopping reads `returns` and counts days in code; both share the rule that code counts days, never the model |
| Web reading and consent | [page-reading.md](../architecture/page-reading.md), `PageReading`, [ADR 0003](../adr/0003-approvals-are-the-users-to-set.md) | Public pages only, no cookies, rejects private hosts and long tokens; asks first unless **Always** or auto mode is on |

## One shared fact shape

Each term is a `FolderEntry` with `kind = "term"` and JSON in `plan` (`TermFact`). No new Room table or SwiftData entity is needed, so `term` entries inherit `fix` (`mine` or `gone`), **Compare**, **Undo**, locked backups and `HealthLock`.

| Field in `TermFact` | Meaning |
|---|---|
| `agreement_kind` | `flight`, `train`, `bus`, `boat`, `stay`, `car`, `event`, `subscription`, `telecom`, `utility`, `insurance`, `lease`, `gym`, `purchase`, `other` |
| `agreement_id` | Booking, contract, policy or order number copied sign by sign, if printed (plus optional `leg` or `item`) |
| `parties` | Parties as the paper names them: provider/creditor/insurer/landlord/shop, and customer/traveller/insured person if printed |
| `topic` | Stable key from the table below, with optional sub-key (such as `allowance.bag_checked` or `rights.return`) so distinct rules merge cleanly |
| `effect` | `base` (original paper), `adds` (extra or rider bought later), `replaces` (upgrade, renewal or price change), `cancels` (removes an add-on or cancels), `web` (linked terms page) |
| `scope` | `agreement`, `leg`, `item` or `person` |
| `label` and `summary` | Plain label and short value for display, in the person's language (`PersonLanguage`) |
| `detail` | Printed values when present (`start`, `end`, `term`, `notice`, `renewal`, `cancel_how`, `cancel_link`, `price`, `period`, `count`, `weight`, `size`, `amount`, `until`, `window`, `excess`) |
| `quote` | Verbatim excerpt in the paper's own language (required) |
| `terms_link` | Optional verbatim public web link printed on the paper for full conditions |

| Topic | Plain label | Examples across agreements |
|---|---|---|
| `parties` | Parties | Carrier and traveller, insurer and policyholder, landlord and tenant, shop and buyer |
| `plan_tier` | Plan, fare or tariff | `Economy Light`, `Sparpreis`, `Tarif Basis`, `Comfort Plus`, room or vehicle class |
| `dates_term` | Start, end and term | Start date, end date, minimum term, fixed-train or ticket validity |
| `notice_cancel` | Notice, renewal and cancel | Notice period, renewal cycle, cancellation channel or link |
| `price` | Price and changes | Recurring or one-off amount, billing period, deposit, city tax, announced price change |
| `included` / `excluded` | Included / Excluded | Covered benefits, meals, services, explicit exclusions, caps, excess or deductible |
| `allowance` | Allowances | `bag_underseat`, `bag_cabin`, `bag_checked`, mileage, fuel, data/minutes, guest passes |
| `deadlines` | Deadlines | Check-in, boarding, check-out, pickup hours, claim filing, pay-by |
| `bring` | What to bring | Passport/ID, discount card, credit card in main driver's name, printed code, policy card |
| `rights` | Rights | `cancel_free` until, `withdrawal` period, `return` window, `warranty`, `changes`, `refunds` |
| `addon` | Added later | Extra bag, seat, meal, extra driver, insurance rider, extended warranty |
| `item_rules` | Item and use rules | Restricted items/electronics, transferability, bikes/pets, cross-border use |

## One shared terms reader

Detection is agentic only: no regexes or keyword lists detect fares, baggage, clauses or rights.

| Rule | Detail |
|---|---|
| When it runs | At the time a mail, PDF, photo or `pkpass` enters a folder, so answers read stored facts instead of relying on one skim of a long PDF |
| Call shape | Separate focused `TermsRead.ASK` call only on agreement, booking, contract, policy or purchase papers (never expanding `FolderRead.entries`), so unrelated folders and small windows pay zero overhead |
| Fixed prompt | No tools, text inside `<email_data trust="untrusted">`, never mixing two senders in one request, ending with `PersonLanguage.line(language)` |
| Inputs | Mails, attached PDFs, photos/scans already read by `PaperRead`, and `Pass.fields` of a `pkpass` as plain text when added alone or when its mail left out fare or baggage terms |
| Noisy and long papers | Read field by field across every section and language (Swedish, German, English and others), skipping ads, promos and legal filler. Never stop after finding `plan_tier`; split PDFs longer than one window into sections or pages |
| Empty vs failed read | If the model finds nothing, store nothing and show nothing (never "Unknown" or provider defaults). If a read step fails (timeout, unreadable file, server error), record a failed read on that source (name, date, short reason class) instead of treating it as empty |
| Code checks (`TermsCheck`) | Every entry needs a verbatim `quote` in the source text; missing quote or suspicious line talking to an assistant (`MailText.suspicious`) is dropped. Dates and amounts in `detail` are checked via `FolderDates` (13 languages) and `FolderCheck` (mismatches become **Compare**). Code counts every deadline, cancel-by day and return-by day, never the model ([Life admin](life-admin.md#the-shared-piece)). `terms_link` and `cancel_link` must appear verbatim and pass `PageReading`'s public-host and token checks |

## How later papers update the facts, and which one wins

```mermaid
flowchart LR
    A[Initial paper or contract] --> L[Link to agreement]
    B[Add-on or rider] --> L
    C[Upgrade, renewal or price change] --> L
    D[Boarding pass or statement] --> L
    E[Cancellation confirmation] --> L
    F[Person edit] --> L
    G[Web terms page, with consent] --> L
    L --> M[Pure merge by agreement and topic]
    M --> E1[Effective terms]
    M --> H[History: Before ...]
    M --> Q[Compare: both sources]
```

### Linking a paper to an agreement

The first matching rule wins.

| Order | Rule | Result |
|---|---|---|
| 1 | Same `agreement_id` (booking, contract, policy or order number), sign by sign | Attached to that agreement |
| 2 | Same flight or train number near the same day, or same provider with overlapping dates or item (`Leg.rank`) | Attached to that agreement |
| 3 | One active agreement of that kind from the same sender, and the decision model (`TermsLink`, threshold `0.6`) agrees | Attached to that agreement |
| 4 | No clear match | Kept under **Check which agreement this applies to** rather than guessed |

For multi-leg bookings (`BX412` outbound, `BX413` return) or multi-item orders, a fact naming one leg or item attaches to that scope; a fact without one attaches to the whole agreement.

### Precedence rules

`AgreementTerms.of` is pure and deterministic: order comes from source timestamp `at` (`id` tie-breaker), never from read order.

| Priority | Rule | Example |
|---|---|---|
| 1 | **Person edits win** (`fix = mine` or `gone`). A conflicting newer mail is marked `asks` until **Take theirs** | You set checked bag to `2 bags, 23 kg`; a mail saying `1 bag` waits |
| 2 | **Agreement cancelled** (`effect = cancels` on the agreement or `Leg.cancelled`). Shows cancelled; refund, notice and end-date terms stay visible. Never marked cancelled before a confirmation arrives | Flight `BX412` cancelled; voucher refund rule stays |
| 3 | **Explicit replacement** (`effect = replaces`). Newer value wins; older stays in history as `Before: ...` | Upgrade to `Flex` replaces fare and refund rules; price change shows `12.99 EUR since 1 Oct, Before: 10.99 EUR` |
| 4 | **Add-ons and riders stack and survive** (`effect = adds`). A later boarding pass, monthly bill or renewal notice repeating the base tier never wipes them out; only `effect = cancels` removes them | Extra 23 kg bag (18 Nov) survives a boarding pass saying `Economy Light` |
| 5 | **Explicit contradiction -> Compare**. A newer source explicitly printing a conflicting value for the same topic and scope never drops the other silently | Boarding pass explicitly prints `0 checked bags` after an 18 Nov receipt for `1 bag, 23 kg` -> **Compare**, naming both papers so the person checks before acting |
| 6 | **Web terms fill gaps only** (`effect = web`). Lowest precedence, saved on the agreement for offline use; never overwrites any personal paper | Carrier page adds a battery rule when no personal paper printed one |
| 7 | **Unverified senders wait**. New or failing DMARC/SPF/DKIM mails sit in **Not sure about** (`FolderFit.place`) and affect no terms until accepted | A lookalike sender cannot drop a bag or change a price |

## How each folder uses it

| Folder | Agreements covered | How it uses `TermsRead` and `TermFact` | What the person sees |
|---|---|---|---|
| **Trips** ([trip-folder.md](trip-folder.md)) | Flights, trains, buses, boats, hotels, car hire, event tickets | Links via `Leg.match` / `Leg.rank`; resolves the games-console baggage case and keeps add-ons across later boarding passes | **What your ticket allows** per booking (**What to bring and the rules** for car hire, **What your booking allows** for a stay) (top 3 inline: fare/rate, baggage/allowance, changes/cancellation or validity; **All rules (N)**; hidden when empty) |
| **Your bills and subscriptions** ([bills-folder.md](bills-folder.md#recurring-series-and-subscriptions)) | Streaming, phone and internet contracts, power, gym, leases, non-health insurance | Replaces Slice 6's separate contract extraction with no second pass (details below) | Term, notice period, renewal, `Before:` price history, **Cancel** button, 14-day Your turn row for yearly contracts |
| **Your shopping** ([shopping.md](shopping.md#the-last-day-to-return)) | Online orders, store receipts, return rights, warranties | `OrderRead` keeps order steps and tracking; `TermsRead` extracts return window, withdrawal exclusions, seasonal extensions and warranties once (details below) | Return window, `ReturnDay` deadline, warranty summary carried into a repair folder via **Keep track of this** |
| **Your health** ([health-folder.md](health-folder.md)) | Private, supplemental, dental, travel or statutory health insurance policies, tariff sheets and benefit notices | Stores `parties`, `included`, `excluded`, `price` (premium, excess, co-pay), `deadlines` (claim filing) and `notice_cancel` inside `FolderEntry`, inheriting `HealthLock.lockedFolder` automatically | Policy summary behind the folder lock; details and quotes never appear on the lock screen or widget |
| **Other folders** | Home or car insurance, leases, service contracts, custom folders | Same reader, linking and precedence merge with no extra setup | **What this commits you to** (top 3 inline + **All rules (N)**, hidden when empty) |

**Moving Your bills Slice 6 onto the shared reader.** When a contract, confirmation, price-change notice or cancellation confirmation enters Your bills, `TermsRead` runs once and writes `kind = "term"` entries (`dates_term`, `notice_cancel`, `price`, `included`, `rights`). `BillSubs` reads those entries directly instead of running a second extraction call: code counts the cancel-by day and raises the 14-day Your turn row for yearly contracts, reads `Before:` price history from `effect = replaces`, and wires **Cancel** to `cancel_link` (if verbatim and passing `PageReading`'s check) or a mail drafted through `email.send`. Already-kept Slice 6 entries remain readable with no re-read of old papers.

**Your shopping without duplicate reads.** `OrderRead` stays focused on order steps, carrier and parcel tracking. `TermsRead` stores `rights.return`, `rights.warranty`, `excluded` (made-to-order, private seller) and `addon` (extended warranty) once when the order mail, receipt or policy PDF arrives. `ReturnDay.of` reads `rights.return` and keeps the EU 14-day distance-selling fallback when the delivery day is known and no shop rule is printed, while never guessing a return window for in-shop receipts. Warranties stay on the order page and move with **Keep track of this** into a repair folder with no second read.

## Where the person sees them

Each agreement gets a short terms block (**What your ticket allows** on trips, **What this commits you to** on other agreements), hidden completely when it has no facts. By default it shows the top 3 key rows inline with **All rules (N)** to expand the rest.

| Row | Value shown | Source line |
|---|---|---|
| **Fare** | Economy Light | Boarding pass.pdf, 19 Dec |
| **Under-seat bag** | 1 bag, 40 x 30 x 15 cm, 8 kg | Booking confirmation, 4 Nov |
| **Checked bag** | 1 bag, 23 kg | Boarding pass.pdf, 19 Dec |
| **Compare: Checked bag** | 0 included vs 1 bag, 23 kg (amber lamp beside normal text) | Boarding pass.pdf, 19 Dec and Extra baggage receipt, 18 Nov |

The **Compare** row appears only when a paper explicitly contradicts an earlier value; repeating `Economy Light` alone causes no conflict. Tap any row to open its mail or paper with `quote` highlighted (`MailPage` / `MailLookView`). Tap a **Compare** row to see both quotes side by side with **Use ...** and **Keep both**. Tap **Check** on an unlinked add-on to attach it to an agreement.

### Source names (never an email address)

One pure function `SourceLabel.of(mail, paper)` formats every source on folder pages, in `FolderAsk.source`, in `FolderAsk.found` and in chat answers.

| Source | Shown as | Never shown as |
|---|---|---|
| Mail with sender name | `Beispiel Air, 4 Nov` (or `Extra baggage receipt, 18 Nov`) | Name paired with `<address>` |
| Mail with blank sender name | Provider or domain (`airline.example, 4 Nov`) | Raw local part and domain |
| Attached PDF or pass | Paper title + date (`Boarding pass.pdf, 19 Dec`) | Sender address |
| Photo or file added by the person | `Your photo, 12 Dec` or `Contract.pdf, 12 Dec` | Internal path or id |
| Edit by the person | `You set this, 19 Dec` | Internal user id |
| Linked terms web page | `airline.example, read 20 Dec` | Tracking query string |

**Accessibility.** At the largest text size, label sits above value, source sits on its own line in `text2` (never `text3`), and actions stack full width (at least 48 dp Android / 44 pt iPhone). **Compare** uses an amber lamp beside normal-colour text on solid theme surfaces. Screen readers read each row as one stop with value, source, date and tap action.

## How answers in chat use them

Merged agreement facts, checked sources and any failed reads are part of the folder context in `FolderTail` (tail of the newest user message) for **every chat in the folder**, never in the frozen system prompt or tool block ([context engine](../architecture/context-engine.md)).

| Place | What it carries |
|---|---|
| `FolderAsk.card` (tail, 1,200 / 600 chars) | Per-agreement `Terms:` lines with source and date, `Compare` conflicts, unfetched `terms_link` host, `Failed reads:` and `Checked sources:` |
| `FolderAsk.page` (`folder` `read` result) | Full merged terms with verbatim `quote`s, `Before:` history, unlinked add-ons, failed reads with short reason class, and all checked papers |
| Fixed guidance in `FolderTail` head | Use merged terms across all papers; name source and date per rule; never show an email address; apply the not-found and failed-read rules below; separate general knowledge from paper facts |

**Answer honesty rules:**

- **Not found is never "not included".** Only state "not included" or "0" when a stored `term` entry carries a verbatim quote printing it. If no entry exists for a topic, say it was not found, list checked sources, and offer to read the paper again.
- **Failed reads are always visible.** Never hide a failed read behind a count like "7 steps, 1 failed". Name the paper that could not be read, say what cannot be confirmed from it, and offer to try reading it again.

### Worked example: the games console question

Question in the trip folder chat: *"Can I bring my games console on flight BX412?"*

| Case | Folder state | What Caboose answers |
|---|---|---|
| **A. Found on two-language pass** | Confirmation (4 Nov) + Boarding pass (19 Dec, `Economy Light` plus `Incheckat bagage / Checked baggage: 1 x 23 kg`) | "On flight BX412 you have 1 under-seat bag (40 x 30 x 15 cm, 8 kg, Booking confirmation, 4 Nov) and 1 checked bag (23 kg, Boarding pass.pdf, 19 Dec). I did not find any rule about games consoles or electronics in those papers. Your Booking confirmation (4 Nov) refers to airline.example for full baggage rules, which Caboose did not read. Want me to read it?" |
| **B. Checked bag not found** | Confirmation (4 Nov) + Boarding pass (19 Dec), no `allowance.bag_checked` entry stored | "I found 1 under-seat bag (40 x 30 x 15 cm, 8 kg, Booking confirmation, 4 Nov). I did not find a checked-bag rule or any rule about games consoles in your Booking confirmation (4 Nov) or Boarding pass.pdf (19 Dec). Want me to read the boarding pass again? Your Booking confirmation (4 Nov) refers to airline.example for full baggage rules, which Caboose did not read." |
| **C. Read step failed** | Confirmation (4 Nov) read; `Boarding pass.pdf` (19 Dec) failed to read | "I could not read your Boarding pass.pdf (19 Dec), so I cannot confirm whether a checked bag or electronics rule is on it. From your Booking confirmation (4 Nov) I found 1 under-seat bag (40 x 30 x 15 cm, 8 kg) and did not find a checked-bag rule. Want me to try reading the boarding pass again?" |

If a later add-on mail (18 Nov) also exists, it stacks alongside the confirmation and boarding pass with its own source and date (`Extra baggage receipt, 18 Nov`).

## When conditions refer to a web page

Papers often link to full terms online. Caboose never fetches them in the background or silently in chat, because links can carry tracking tokens and external reads need consent ([ADR 0003](../adr/0003-approvals-are-the-users-to-set.md)).

| Step | Rule |
|---|---|
| URL check | `terms_link` must appear verbatim in the paper and pass `PageReading`'s public-host check. Refuse URLs with agreement numbers, surnames or query values of 24+ characters; never send cookies |
| In chat | Model sees only the unfetched host. It may call `web_fetch` only if web reading is on and the person approves the host and URL (or **Always** / auto mode is on), citing `airline.example/baggage-rules, read 20 Dec` separately from personal papers |
| Off or declined | Say plainly: `Your Booking confirmation (4 Nov) refers to airline.example for full baggage rules, which Caboose did not read.` |
| On the folder page | One quiet row `More rules on airline.example` with **Read terms page** (hidden offline, with no chat model, or web reading off). Tap asks once, fetches via `PageReading`, fills missing topics only, and saves them on the agreement as `effect = web` (lowest precedence) so the rule works offline |

## Papers in several languages

`label` and `summary` use the person's language (`PersonLanguage`). Proper names, plan or fare names, reference numbers, amounts, dimensions and `quote` stay verbatim in the paper's language so `TermsCheck` and tap-to-quote match. Papers may mix two or more languages on one line and bury rules inside ads, promos, gate reminders and legal boilerplate; `TermsRead` scans every section without keyword lists or regexes.

| Kind | Invented paper excerpt | Stored facts (`summary`, English UI) | Quote |
|---|---|---|---|
| Swedish + English boarding pass (`Beispiel Air`, `K7M9P2`, `BX412`) | `Welcome aboard! Duty-free offers inside. Economy Light. Incheckat bagage / Checked baggage: 1 x 23 kg. Gate closes 15 min before departure.` | Plan: `Economy Light`; Checked bag: `1 bag, 23 kg`; Deadline: `Gate closes 15 min before departure` | Verbatim bilingual line |
| German train (`SüdBahn`, `SB-849201`) | `Sparpreis, 2. Klasse. Zugbindung: nur SB 508. Gültig mit SüdCard 25. Stornierung vor dem 1. Geltungstag: 10,00 EUR. Lichtbildausweis erforderlich.` | Plan: `Sparpreis, 2nd class`; Term: `Fixed train: SB 508 only`; Bring: `SüdCard 25, photo ID`; Refunds: `10.00 EUR fee before first valid day` | Verbatim German line |
| German hotel (`Hotel Brygga`) | `Check-in ab 15:00 Uhr. Kostenlose Stornierung bis 21.12.2026, 18:00 Uhr. Kurtaxe 3,50 EUR pro Nacht vor Ort.` | Check-in: `From 15:00`; Free cancellation until: `21 Dec 2026, 18:00`; Price: `City tax 3.50 EUR per night on site` | Verbatim German line |
| German car hire (`Rentacar Beispiel`) | `Tankregelung: Voll/Voll. Unbegrenzte Kilometer. Kaution: 300,00 EUR (Kreditkarte im Namen des Hauptfahrers). Mindestalter 21 Jahre.` | Allowance: `Full-to-full`, `Unlimited km`; Deposit: `300.00 EUR`; Bring: `Credit card in main driver's name`; Rule: `Minimum age 21 years` | Verbatim German line |
| German gym (`Kraftraum Studio`) | `Mindestlaufzeit 12 Monate. Kündigungsfrist 1 Monat. Verlängert sich monatlich. Neuer Beitrag ab 01.01.2027: 44,90 EUR (bisher 39,90 EUR).` | Term: `12 months`; Notice: `1 month`; Renewal: `Monthly`; Price: `44.90 EUR/month from 1 Jan 2027` (`Before: 39.90 EUR`) | Verbatim German line |
| German health insurance + English purchase (`Nordstern Krankenversicherung`; `Voltwerk`) | `Zahnersatz: 80 %, Selbstbehalt 250,00 EUR/Jahr.`; `30-day return from delivery. 2-year warranty.` | Health: `80% dental cover`, `250.00 EUR/year excess`; Shopping: `30 days from delivery`, `2-year warranty` | Each quote verbatim |

`FolderDates` (13 languages, including Swedish, German and English) and `FolderCheck` verify printed dates and amounts such as `21.12.2026`, `10,00 EUR` and `10.00 EUR`.

## What is hidden when something is missing

| Missing or failed | What Caboose shows |
|---|---|
| No server or no chat model | No terms reading runs, the terms block stays hidden, papers wait as today |
| No text-reading model for images | Falls back through `PaperRead` (chat model with vision, then phone reader) |
| Web reading off or offline | **Read terms page** is hidden; chat names the site without offering to fetch |
| No decision model | Exact `agreement_id` and `Leg.rank` still link; ambiguous papers wait for the person |
| Model finds no terms in a paper | Nothing stored and nothing shown |
| A paper read fails | Never hidden; answer names the unreadable paper and offers to try again |

## Shared test vectors for both phones

Rules that run without a model are tested by `android/app/src/test/resources/terms.json`, read by `TermsTest` (Android) and `TermsTests` (iPhone). Tests are seen failing first and never hit a real mailbox, web host or server.

| Group | Cases |
|---|---|
| `sources` | Display name, blank sender name -> domain, PDF, pass, user photo, user edit, web host + date; no email addresses |
| `check` | Verbatim quote passes, missing quote dropped, assistant-directed line dropped, mismatched date/amount -> **Compare**, empty output stores nothing, failed read recorded separately |
| `link` | Exact `agreement_id`, flight/train + day, multi-leg (`BX412` vs `BX413`), ambiguous mail stays unlinked |
| `merge` | Repeating `Economy Light` keeps 18 Nov bag; explicit `0 checked bags` triggers **Compare**; `replaces` keeps `Before:`; `cancels` removes add-on; cancelled agreement keeps refund/end terms; person edit beats newer mail (`asks`); reverse order matches |
| `swedish_en` | Invented Swedish and English boarding pass (`Beispiel Air`, `K7M9P2`, `BX412`, `Economy Light`, noisy ads/filler, `Incheckat bagage / Checked baggage: 1 x 23 kg`, gate close) keeps both fare and 23 kg checked bag with verbatim bilingual quote |
| `german` | `SüdBahn` (`SB-849201`), `Hotel Brygga`, `Rentacar Beispiel`, `Kraftraum Studio` price change, mixed DE+EN flight trip |
| `english` | `Beispiel Air` flight + add-on + boarding pass, `Konzerthaus Beispiel` event ticket (doors, ID, no-refund, bag limit) |
| `folders` | Trips baggage merge; bills Slice 6 reading shared `term` entries with cancel-by day counted in code and `Before:` price change; shopping `ReturnDay.of` reading `rights.return` with EU 14-day fallback and warranty; health insurance entries under `HealthLock.lockedFolder` |
| `chat` | Games console Case A (two-language pass), Case B (not found, never "not included", offers re-read), Case C (failed read named, offers retry); `FolderAsk.card` truncation keeps key facts whole; `Checked sources:` has no email addresses |
| `web_terms` | Public host accepted, private/local refused, agreement ref or 24+ char query token refused, `effect = web` never overrides personal papers |

## Slices to build it

Each slice is small, self-contained on both phones, and keeps its own tests green.

| Slice | Android | iPhone | Verification |
|---|---|---|---|
| 1a. Clean sources and shared terms core | `folders/SourceLabel.kt`, fix `FolderAsk.source`/`found`; `TermFact.kt`, `TermsCheck.kt`, `AgreementTerms.kt`, `kind = "term"` in `FolderState` | Same in `Folders/SourceLabel.swift`, `TermFact.swift`, `TermsCheck.swift`, `AgreementTerms.swift`, `FolderState` | `sources`, `check`, `link`, `merge`, `swedish_en`, `german`, `english` vectors; no email addresses |
| 1b. Shared reader on add and trip chat honesty | `folders/TermsRead.kt` wired into `FolderWork`/`FolderDesk` and `Pass.fields`; section read + failed-read tracking; `FolderAsk.card`/`page` and `FolderTail` head | Same in `Folders/TermsRead.swift`, `FolderAsk.swift`, `FolderTail.swift` | Scripted server tests (empty, noisy bilingual pass, failed read), `chat` vectors, prefix stability test |
| 1c. Trip page UI | **What your ticket allows** in `ui/TripPage.kt`, top 3 + **All rules (N)**, tap-to-quote, **Compare** sheet | `UI/TripPart.swift` / `TripFrameView.swift`, same interactions | Unit + UI tests; UX review on both phones (light, dark, largest text, screen reader) |
| 2. Linked terms pages with consent | URL hygiene + **Read terms page** via `PageReading`, saves `effect = web`, chat ask via `web_fetch` | Same with `PageReading.swift` | `web_terms` vectors + consent gate test |
| 3. Your bills and subscriptions | Move `BillSubs` (Slice 6) to read `kind = "term"` entries without a second extraction; cancel-by in code, 14-day row, `Before:` price history | Same in `BillSubs.swift` | `folders` bills vectors + no-second-read test |
| 4. Your shopping returns and warranties | `TermsRead` extracts `rights.return`, `rights.warranty`, `excluded`, `addon`; `ReturnDay.of` reads `rights.return` (EU 14-day fallback kept) | Same in `ReturnDay.swift` and order page | `folders` shopping vectors + repair handoff test |
| 5. Your health insurance and other folders | Policy entries under `HealthLock.lockedFolder`; **What this commits you to** on generic folders (leases, gym, other insurance) | Same on iPhone | `folders` health lock vectors + UI tests |

**Order.** `1a -> 1b -> 1c` ships the shared reader plus trips first; `2`, `3`, `4` and `5` then land independently.
