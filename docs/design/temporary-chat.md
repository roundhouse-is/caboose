---
type: Design
title: Temporary chat privacy
description: Approved design for the temporary chat Privacy info sheet, status line, per-chat switches, redaction review, provider facts, metadata stripping, pause-only recents cover and memory reset (issues #478 to #484).
status: draft
tags: [design, chat, privacy, redaction, android, ios]
---

# Temporary chat privacy

Temporary chat already saves nothing on the phone and turns memory off. This design makes those limits visible in one tap, checks personal details before sending, strips file metadata on every send path, covers the app-switcher preview without blocking screenshots, and groups ordinary-chat memory reset into one place.

The owner approved this design on 1 January 2027 for issues #478 to #484, with three explicit choices recorded under [Owner decisions](#owner-decisions-settled-1-january-2027): web search starts **ON** and remembers the last choice, attachments get a per-attachment **Redact** toggle defaulting to **OFF**, and Android does **not** use `FLAG_SECURE` so screenshots keep working. User-facing guidance is in [Temporary chat](../usage/temporary-chat.md); implementation details are in [Temporary chat architecture](../architecture/temporary-chat.md). All examples on this page are invented (`Nora Lind`, `nora.lind@example.test`, `+49 30 555 0194`, `DE12 0000 0000 0000 1234 56`, `home-gateway`).

```mermaid
flowchart LR
  A["1. Attach (#481): strip EXIF, GPS, file metadata"] --> B["2. Review (#480): local redaction on text and search"]
  B --> C["3. Gate (#479): per-chat switches and Local only"]
  C --> D["4. Network (#478, #483): AI server, search, IP notice"]
  D --> E["5. Close (#480, #482): RAM restore, recents cover, wipe"]
```

## Progressive disclosure

Three layers keep the default chat calm while putting every fact and control within reach:

| Layer | What shows | Purpose |
|---|---|---|
| 1. Default chat | One labeled **Privacy** `(i)` button (`>=48 dp` Android, `>=44 pt` iPhone) and one status line directly under the header | Glanceable state with zero blocking dialog and zero wall of toggles |
| 2. **Privacy** sheet (1 tap) | Three short groups (**Stays on this phone**, **Can leave this phone**, **Still limited**) plus links to **This chat**, search provider facts and **Memory summary** | Full plain-language summary under 6 short lines per group |
| 3. Detail on demand | **What is hidden?**, **Network & proxy**, **Individual switches**, and one-line OS crash and scanner limits | Deeper detail only when the person asks for it |

The header button carries the accessible label `"Privacy and limits for this temporary chat"` and role button. No fake anonymity claims (`"anonymous"`, `"untraceable"`, `"fully private"`) appear in any copy.

## Per-chat switches and defaults (#479)

| Control | Default | Behaviour |
|---|---|---|
| **Web search** | **ON** (remembers last choice) | Applies to temporary chat and remembers the last pick per person; status line always shows `Web on` (with active provider, e.g. `Web on (SearXNG)`) or `Web off` |
| **Page reading** | **OFF** | Blocks free reader fallbacks (Parallel, Firecrawl, Exa) |
| **Research and tools** | **OFF** | Blocks browser, mail and phone actions; keeps allowed local/needed tools |
| **Local only** | **OFF** (shown when an on-device model is ready) | Keeps the whole turn on the phone with nothing sent over the network |
| **Hide personal details** | **ON** | Runs automatic redaction review on outgoing message text and search queries |
| Attachment **Redact** toggle | **OFF** (per attachment) | Opt-in per attached PDF, image or file; attachment content is never silently redacted |
| **Use Private mode** | One-tap preset | Sets the same safe defaults for new ordinary chats; existing chats stay unchanged |

The status line updates live to reflect active switches, for example:

- `No save · Web on (SearXNG) · Readers off · Tools off · Redact on`
- `No save · Web off · Tools off · Redact on`

## Redaction and placeholder restore (#480)

| Part | Rule |
|---|---|
| Scope (default ON) | Outgoing temporary-chat message text and search queries |
| Scope (per attachment, default OFF) | Per-attachment **Redact** toggle on attached files, PDFs and images; when off, honest note states handwriting and photos are not scanned |
| Detected classes | Names, email addresses, phone numbers, card/IBAN/account numbers, tax and social-security IDs, and street addresses |
| Review card | Calm sheet (`Hide 4 details before send?`) showing each raw value struck through beside its placeholder (`[NAME_1]`, `[EMAIL_1]`, `[PHONE_1]`, `[IBAN_1]`), with **Edit**, **Keep** and **Turn off for this chat** |
| Mapping lifetime | Held in RAM only; never written to disk, the in-memory database, backups or logs |
| Restore | Displayed replies swap placeholders back to real values locally in memory (`Restored on this phone · Mapping cleared on close`); follow-up turns send placeholders unless the person retypes a value |
| Fallback | If no model is available or detection fails, falls back gracefully without crashing or silently dropping the message |

Behind `(i)`, **What is hidden?** renders a two-column explainer:

| Hidden first | Still leaves |
|---|---|
| Names and emails | Sentence meaning |
| Phone numbers | Unflagged words |
| Cards, IBAN, accounts | Handwriting in photos |
| Tax and social IDs | Dates and amounts |
| Street addresses | IP address without a proxy |

## Search provider and network identity (#483)

| Item | Design |
|---|---|
| Recommended option | **Own SearXNG** (marked **Recommended**): runs on the person's server, no provider training, check server logs |
| Hosted search option | Shows retention and training facts at search time; exact terms must be verified per provider before promising them in user-facing copy |
| **Free page readers** | **OFF** by default in temporary chat (Parallel, Firecrawl, Exa) to limit who sees URLs |
| Ephemeral / no-log headers | Sent where supported, without promising anonymity |
| IP notice | `Your IP address is visible without a proxy.` |
| **Network & proxy** | Collapsed optional user-controlled proxy or relay path |
| Ordinary chats | Search behavior stays unchanged unless the person taps **Use Private mode** |

## Automatic metadata stripping and residue (#481, #482)

| Area | Design |
|---|---|
| Images and photos | Re-encoded from pixels on every send path (camera, picker, share sheet) preserving orientation, dropping EXIF, GPS and device tags |
| Files and PDFs | Strip author, title and creation metadata before sending extracted text |
| Forms | Mask locked fields before images or words leave the phone where feasible; state clearly where a whole-page scan is required |
| Quiet notice | `Photos and files lose location and hidden data before sending.` |
| Recent-apps / app-switcher cover | Pause-only overlay cover when leaving or backgrounding the app; clears snapshot where the OS allows. **No `FLAG_SECURE`**: screenshots stay enabled while using temporary chat |
| Cache wipe | Temporary cache folder clears on close or background where the OS allows; a hard kill cleans leftovers at next launch |
| Copy and share warning | Brief confirmation (`Copy outside chat?`) before text or images leave the temporary chat: `Other apps and your clipboard may keep this text after this chat closes.` |
| Platform limits | One line noting OS or TestFlight crash logs, Android Safe Browsing and ML Kit scanner diagnostics (when enabled) follow Apple and Google rules, not Caboose |

## Memory summary and reset (#484)

One page behind the **Privacy** sheet (and Settings) shows ordinary-chat memory status while stating that temporary chats ignore every row:

- **About me (ordinary chats)**: active mode and saved fact count (for example `14 saved facts`).
- **Nowledge Mem**: reads and writes in ordinary chats only.
- **Past-chat search**: finds ordinary chats only.
- **Reset memory**: one action that sets **About me** to **Nothing** and deletes all saved facts on this phone together. Does not delete chats in Chats or Nowledge Mem, and does not touch temporary chat data.
- **Provider note**: `Earlier ordinary chats sent to your AI provider may still exist there.`
- **Individual switches**: collapsed row for granular controls.

## Copy decisions (STE-100 style)

Short active sentences, one instruction per sentence, shared terms on Android and iPhone:

| Moment | Approved copy |
|---|---|
| Header entry | **Privacy** with `(i)` glyph; accessible label `"Privacy and limits for this temporary chat"` |
| Status line | `No save · Web on (SearXNG) · Readers off · Tools off · Redact on` (live) |
| Empty state | `Nothing is saved here.` |
| Redaction review | `Hide 4 details before send?` / `We send placeholders. We put real values back on this phone.` |
| Mapping note | `Mapping stays in memory only. Never saved.` |
| Search and IP | `Own SearXNG · Recommended.` / `Your IP address is visible without a proxy.` / `Free page readers: Off.` |
| Metadata line | `Photos and files lose location and hidden data before sending.` |
| Copy warning | `Copy outside chat?` / `Other apps and your clipboard may keep this text after this chat closes.` |
| Recents cover | `Preview covered when you switch apps. Cache clears on close where the OS allows.` |
| Memory reset | `Reset memory` / `Earlier ordinary chats sent to your AI provider may still exist there.` |
| Platform limit | `OS or TestFlight crash logs follow platform rules, not Caboose.` |

## What we did not choose

| Rejected option | Why |
|---|---|
| Wall of toggles in the chat header | Overwhelms the header and hides the main status |
| Blocking warning modal on every chat | Trains people to tap past it without reading |
| `FLAG_SECURE` on Android | Blocks wanted screenshots during temporary chats |
| Silent unreviewed redaction | Breaks code, addresses and quotes with no explanation or opt-out |
| Fake absolute privacy promises | IP and sent words still leave the phone without a proxy and zero-retention server |

## Owner decisions settled (1 January 2027)

| Choice | Issue | Settled decision | Rejected alternative |
|---|---|---|---|
| 1. Web search default | #479 | Start **ON** and remember the last choice; status line always displays `Web on` or `Web off` | Always start **OFF** |
| 2. Text and search redaction default | #480 | Start **ON** with calm review card, **Edit**/**Keep**, and explicit off switch | Start **OFF** until enabled |
| 3. **Private mode** for ordinary chats | #479 | One-tap preset setting safe defaults for new ordinary chats; past chats stay | Persistent locking toggle |
| 4. Attachment redaction | #480, #481 | Per-attachment **Redact** toggle defaulting to **OFF**; text and search keep auto-redaction **ON** | Silent scanning or no attachment control |
| 5. Android recent-apps cover | #482 | Pause-only overlay cover (no `FLAG_SECURE`); screenshots stay enabled | `FLAG_SECURE` blocking screenshots |

## Issue map and accessibility

| Issue | Scope | Screens |
|---|---|---|
| #478 | Plain **Privacy** `(i)` button, status line and 3-group sheet | Empty state, Privacy sheet, largest text |
| #479 | Per-chat switches, **Local only** and **Use Private mode** | Empty state, This chat switches |
| #480 | Automatic redaction, review card, placeholders, restore, per-attachment **Redact** | Review card, restored reply, **What is hidden?** |
| #481 | Strip EXIF/GPS and document metadata on every send path; pre-send form mask | Empty state line, Privacy sheet |
| #482 | Pause-only recents cover (no `FLAG_SECURE`), cache wipe, copy/share warning, OS limits | Empty state, Privacy sheet, largest text |
| #483 | Search provider card, **Own SearXNG** recommendation, readers off, IP/proxy notice | This chat switches, Search provider card |
| #484 | **Memory summary** and one-tap **Reset memory** | Privacy sheet, Memory summary |

At largest text, headers wrap whole words without overflow, buttons stack full width with zero sideways scroll, and touch targets stay at least `48 dp` on Android and `44 pt` on iPhone.

## Verification coverage

| Area | Checks (invented fixtures only) |
|---|---|
| Redaction engine | Shared JSON vectors covering every PII class, overlapping matches, placeholder restore, per-attachment **Redact** toggle (default OFF), off switch and graceful fallback |
| Switches and gating | Web search default ON + remembered choice, status line state, readers/tools OFF, **Local only** gating, **Use Private mode** preset |
| Metadata stripping | Per-send-path verification that camera, picker, share, PDF and form paths drop EXIF/GPS and document metadata while preserving orientation; locked form field masking |
| Residue and overlay | Pause-only overlay state with `FLAG_SECURE` unset (screenshots allowed), snapshot clear/cover, cache wipe on close/background/launch, copy/share warning trigger |
| Memory reset | Ordinary-chat summary counts, combined `Nothing` + delete-all reset, temporary chat untouched |
