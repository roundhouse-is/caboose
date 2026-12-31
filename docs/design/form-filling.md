---
type: Design
title: Fill a form
description: Design reference for turning a paper or PDF form into field cards in chat, with crops, translations, on-phone matching from About me, People and earlier forms, locked fields, signatures and a saved copy PDF.
status: draft
tags: [design, forms, scanner, privacy, languages, accessibility, android, ios]
---

# Fill a form

Take a photo or PDF of a paper form. Caboose reads each field in printed order, shows the crop from the form beside what the field asks (translated into the app's set language, with the printed original beneath) and shows what to write there when it already knows it, with its source. The person copies the value or writes it by hand. **Caboose never submits, uploads, auto-fills or signs.**

The owner approved the base design for issue #461 on 30 December 2026 (all four decisions below), and the form translation v3 design for issues #468 to #472 on 30 December 2026 (all five translation decisions below). For how a person uses it, see [Fill a form](../usage/form-filling.md). All names, forms, addresses, phone numbers, emails and dates on this page are invented.

```mermaid
flowchart LR
  A["Photo or PDF (up to 8 pages)"] --> B["Column-aware OCR + stable IDs"]
  B --> C["Extract once (structure cached)"]
  C --> D["Mask locked/signatures in code"]
  D --> E["Text-only batches + glossary (or on-device)"]
  E --> F["Validate + cache per language"]
  F --> G["Review cards (Show original local)"]
```

## What it is not

| Not | What happens instead |
|---|---|
| Not a submitter | No button sends, uploads, emails, prints or files the form |
| Not a signer | Signature boxes say **Sign by hand** and are never read, copied, generated or placed |
| Not an auto-filler | Nothing is written onto the photo, into a PDF form or into a web page |
| Not a guesser | No exact match means **No saved answer**, with the reason on the card |
| Not a new Library folder | The field page stays in the chat; a saved filled copy goes to **Files** when tapped |

## Entry, pages and header

| Part | Rule |
|---|---|
| `+` menu row | One new row, **Fill a form**, directly below **Scan a bill or letter**. Opens the document camera (Android system document scanner with camera fallback; iPhone document camera), plus photo/library and PDF file pickers |
| Shared form or Library photo | Any photo or PDF of a form shared in chat, or a photo already in **Library** sent to Caboose, opens the same field page. There is only one flow |
| No new folder kind | No new **Library** tab or folder kind in the first version. Saved copies go to **Files** |
| Pages and order | Up to 8 pages of one form before reading; **Add page** works later too. Pages stay in order |
| PDF handling | A PDF is read page by page. A digital form inside a PDF gets the same field list; Caboose does not fill the PDF file |
| One card per form | One card holds one form. Two forms in the same batch are split after one plain question and never mixed |
| Field order | Fields stay in printed form order. Each field keeps its page and number, shown in detail when there is more than one page |
| Header | Form title (for example, `Music school enrolment`), kind and page count (`Photo of a paper form · 2 pages`), and counts in words plus a bar (for example, `5 ready`, `1 to check`, `3 by hand`), never colour alone |

## Field card, states and actions

Each field card holds six parts in order:

1. **Crop from the photo**: the label and its box cut from the source page. Tapping opens the photo at that place. A blurry or cut-off crop stays as it is and is never redrawn.
2. **State, as a lamp and a word**: colour never carries state alone.
3. **What the field asks**: the label in the app's set language. When the printed words are in another language, the original sits directly beneath, with a **Handwritten** tag when the label was written by hand.
4. **The answer to write**: a saved value, a suggestion to check, `No saved answer`, or a typed answer.
5. **Where it came from**: the source and its date (**About me**, **People**, or an earlier form). Tapping opens the proof.
6. **Actions**: at most three per card. At the largest text, actions stack full width with the main one first. No sideways scroll. Targets stay at least 48 dp on Android and 44 pt on iPhone.

| State | When it appears | Answer line | Actions |
|---|---|---|---|
| **Ready** | Exact saved match from **About me** or **People** | Saved value and source | **Copy**, **Edit**, **Not sure** |
| **Check** | Suggestion from an earlier form (amber lamp) | Earlier value, `Check this before you write it.`, source and date | **Confirm and copy**, **Edit**, **Not sure** |
| **Unknown** | No saved match, or waiting on a chooser | `No saved answer. You write this one.`, or a plain chooser (for example, **Which child?** with both names) when two people match until one is picked | **Type it** |
| **Needs a look** | Blurry, glared, cut off or unclear reading | `This line is blurry or cut off.` (never a silent guess) | **Retake**, **Type it** |
| **Already written** | Box already filled by hand on the paper | Handwritten value (with translation in brackets if needed) | **Mark done**, **Edit** |
| **Locked** | Field matches the fixed locked list in code | Masked crop; names the type and tells the person to fill it from their document | None (no **Copy**) |
| **Sign by hand** | Signature box | `Caboose never signs a form or fills a signature box.` | None (no **Copy**) |

A field that is not in the photo (for example, on an unadded page) says **Not in the photo** and never gets a made-up label.

Exact action and control words across both phones: **Copy**, **Confirm and copy**, **Edit**, **Not sure**, **Type it**, **Retake**, **Add page**, **Remember this answer**, **Keep**, **Not now**, **Mark done**, **Save filled copy**, **Copy all ready** (shown with the count on the bar, for example **Copy 5 ready**), **Show original**, **Read again**, **Read that page again**, **Try again**, **Translate again**, **Retry**, **Cancel**, **Choose a model**, **Get pack** (iPhone), **Get language** (Android), and **Save and copy** on the Edit sheet. **Not sure** is small and quiet. Keep at most three buttons per card row so largest text never adds a fourth action row.

## Sources and on-phone matching

Matching runs on the phone. The model does not write answers or choose sources: it reads labels, option lines and translations. Code checks each printed quote against the page and picks the saved value on the phone.

| Source | When it is used | Card wording |
|---|---|---|
| **About me** | Saved fact matching the field type: name, birth date, home address, phone, email, or a remembered form answer | `From About me: Home address` |
| **People** | A person on a [Your people](your-people.md) page matches the field, such as a child on a form asking for the child's name | `From People: Mila, your daughter` |
| **Earlier form** | The same kind of field was answered on an earlier form; shown amber **Check** until confirmed or remembered | `From your last form, 4 Nov 2026` |
| **Typed now** | The person types or edits an answer; kept in [About me](about-me.md) only on **Keep** or **Remember** | `You typed this.` then `From About me: Preferred instrument, added 30 Dec 2026` |
| **No match** | No exact saved value, two matching people, or the field is locked or a signature | `No saved answer`, `Which child?`, `Locked field`, or `Sign by hand` |

Rules for answers:

- **No guesses**: no exact saved value means `No saved answer`. A similar or wrong-kind value is never suggested.
- **Two matching people**: when two people fit (for example, two children), a plain chooser asks **Which child?** with both names. Nothing is picked by rank or recency, and no answer shows until one is picked.
- **Proof**: tapping a source opens its proof (the **About me** item, the **People** page, or the crop of the earlier form) with the date it was shown.
- **No silent changes**: editing never updates **About me** silently. The Edit sheet offers **Remember this answer** (shown in the proposal mockup as **Remember this for next time**): saving without the tick leaves **About me** unchanged; saving with it ticked updates **About me** with today's date and proof, and supports **Undo**. Forms already read keep the old value.
- **Teaching a typed answer**: offers **Remember this answer?** with **Keep** and **Not now**. **Keep** saves the value in **About me** with this form and today's date as proof, removable with **Undo**. **Not now** saves nothing.
- **Not sure**: clears the suggestion for this form, saves nothing, and does not offer it again on this form.

## Languages and Show original

- The set language is the app's language. A label already in the set language is shown once with no extra line (for example, `E-Mail (optional)` on a German form).
- Every other label and option line gets a translation into the set language, with the printed original directly beneath it.
- **Show original** flips the whole form back to the printed words locally, without a server call.
- Answers, names, addresses, numbers and codes are never translated. A handwritten value in another language shows its translation in brackets after the original, such as `Gitarre (Guitar)`.
- Without the server (and without an installed on-device language pack or model), labels stay in their printed language with a language tag (for example, `German`) and a quiet line saying translation is waiting. The phone read and typing still work.

## Form translation pipeline (v3, issues #468 to #472)

The v3 design replaces single-shot extract-plus-translate calls with a two-stage cached pipeline, column-aware segmentation, bounded parallel text-only batches, per-field validation and retry, honest error classification, internal model roles, and optional on-device translation fallback on both phones.

### Segmentation, stable IDs and image cap

| Area | Rule |
|---|---|
| Android column split | On the forms path only, do not blindly join non-overlapping pieces on the same horizontal band; gap-split wide gaps (>5 to 8% of page width). Bills keep their existing horizontal join untouched |
| iPhone column clustering | `FormEye` clusters Vision text boxes into vertical column bands before Y-sorting, instead of one flat Y-sorted list |
| Stable field IDs | Bbox and occurrence IDs (for example `p1-c1-f01`, `p1-c2-f02`, `p1-c2-f19`) replace `page:normalize(label)` merge keys so duplicate printed labels (such as two `Name` boxes) survive retry. Existing stored form notes remain readable |
| Clean PDFs vs scans | Clean digital PDFs with embedded text skip page images on both phones and use the text path. Photos and scanned PDFs still use vision/OCR; Android fixes the `encodeResized` `sample=1` quirk to cap at about 1,600 px |

### Split extraction, cache and text-only batches

| Stage | What is stored or sent |
|---|---|
| Extract once and cache | Language-independent structure is extracted once and persisted on the existing form note/card JSON (`extractionDone`, `sourceHash`, `translations[lang]`, `translationStatus`), keeping older stored forms readable with no schema migration unless unavoidable |
| Local filter and glossary | Locked fields and signatures are filtered out in code before translation. Build a short shared glossary (10 to 20 terms, keeping genuine abbreviations such as `Amtl. Vermerke` and `Amtliche Vermerke` mapped to the same term across batches). Matching uses the safe abbreviation-pair rule so numbered or masked labels (such as `Kind 1 Name` vs `Kind 2 Name`, or `E-Mail (optional)` vs `E-* (optional)`) never collide |
| Text-only translation pass | Dedicated prompt with form title, page/section context, neighbour labels, shared glossary, and the anti-overthinking line from [Quick answers](quick-answers.md). On mixed-language forms where the form's top-level language equals the app's set language, the prompt takes its source language from the first eligible field whose printed language differs from the target language. Payload carries only `{id, label, options, section}` plus context: never PDF bytes, page images, saved answers, locked fields or signatures |
| Batching and parallelism | Chunk into 15 to 20 fields per batch (or per section/page) with an identical prompt prefix for KV cache reuse. **Translate at once** defaults to **Auto**: **3** concurrent batches on gateway servers, **1** on local `HomeProgram`. Advanced per-server setting **1 to 5**, plus an optional per-model override for tight models |
| Language change and retry | Changing the app language skips extraction and only translates (or reads `translations[lang]`). Retry sends only missing or failed field IDs as text, with zero images, zero finished fields and zero re-extraction |

### Validation, progressive updates and retry actions

| Check or state | Behaviour and wording |
|---|---|
| Progressive updates | Cards arrive as each batch finishes with no blocking spinner. Header shows `Translating labels... 2 of 3` with quiet **Cancel**; finished cards stay usable while later batches run (`German · waiting`). **Cancel** keeps finished batches (`Translation stopped. X of Y labels kept.`) and offers **Translate again** |
| Empty or same-as-source | Non-blank text required; identical text flags when source and target languages differ, except universal allowlisted tokens (`E-Mail`, `IBAN`, `Name`, `E-Mail (optional)`). Shows quiet **Not translated** pill |
| Script or language check | Matches target using `NLLanguageRecognizer` on iPhone or a Latin-enabled `TextClassifier` on Android. Mismatch shows quiet **Check translation** pill and keeps the printed original below |
| Option count parity | Translated options array length must match printed options length (for example `2 of 3 options matched`). Mismatch shows quiet **Check translation** pill |
| Retry action split | **Try again** is strictly for server away/offline banners. Quiet header **Translate again** runs when the server is reachable with missing, flagged or cut-off labels (showing `Updating translations...`, text only, zero images resent). Per-field **Retry** sits inside the existing card action row beside **Type it**, **Copy** or **Edit** (max 3 buttons, no extra row at largest text) |
| Source label | Show **From your server**, **Translated on this iPhone** or **Translated on this phone** once in the header. Show a per-card source tag only when a single form mixes sources |

### Internal model roles and output floor

Do not hard-code literal provider alias names such as `helper`, `fast` or `background`. Define three internal roles resolved per provider:

| Internal role | Used for |
|---|---|
| **Extract/vision** | Form structure extraction and scanned pages |
| **Translate text** | Batched text-only label and option translation |
| **Fast helper** | Light chores |

Resolution order: known provider defaults, capabilities and cost hints from the server model list, explicit user mapping for user-created aliases (such as Roundhouse), falling back to the chat model when no role matches. On iPhone, raise the max output floor above 1,024 so 55-field extraction completes without clipping.

### On-device translation fallback

Default **on** with an opt-out setting (**Translate forms on this phone**) near form and language settings:

| Phone | Engine | Prompt and label | Privacy and fallback |
|---|---|---|---|
| iPhone (iOS 26.1+) | Apple Translation | Prompt once per needed language: **Get pack** (for example **Get German pack**) / **Not now**. Label: **Translated on this iPhone** | Zero form text leaves the phone, no extra telemetry. Falls back to server or untranslated text when unavailable |
| Android | Google ML Kit Translation (Play services) | Prompt once per needed language: **Get language** / **Not now**. Label: **Translated on this phone** | Downloads a per-language model (~30 MB). No form text leaves the phone after download; non-image diagnostics may go to Google (see [Play policy](../reference/play-policy.md) and [store privacy answers](../reference/store-privacy-answers.md)). Falls back to server or untranslated text when unavailable |

On-device cards carry a quiet note to check short bureaucratic abbreviations against the paper. Tests inject a fake on-device translator so unit tests need no live Apple or Play network.

### Measured Roundhouse fleet baseline

Invented 55-field two-column German `Wohnungsanmeldung` (`Bürgeramt Auenfeld`, 1273x1800 JPEG = 158,444 B, 211,260 base64 chars), 3 runs each, `intent=batch`, strict model pin (`qwen3.6-35b-a3b-128k-x2` with 2 slots for text/translation; `inkling-2-mini-loom` with 1 slot for vision):

| Run | Mean (min-max) | Payload sent | Output / finish |
|---|---|---|---|
| Current text single (8,096) | 53.4s (38.4-62.9) | 3,134 B | 4,212-6,177 tok, all stop |
| Current text, iOS 5,120 cap | 46.8s (46.6-46.9) | 3,134 B | 2/3 `finish=length` at 5,120 |
| Current vision single (8,096) | 75.2s (61.0-92.5) | 214,534 B (211,260 b64) | 2/3 `finish=length` at 8,096 |
| Proposed text extract (4,096) | 27.0s (25.4-28.3) | 1,894 B | 2,774-2,918 tok, all stop |
| Proposed vision extract (8,192) | 74.8s (72.3-77.3) | 213,277 B (211,260 b64) | 7,176-7,732 tok, all stop |
| Proposed translate, 3 parallel batches | 15.6s (13.6-18.0) | 8,872 B total (3 req) | 1,879-2,054 tok, all stop (2 slots shared) |
| Proposed retry, 1 text-only batch (~18 fields) | 6.3s (5.7-7.3) | 2,975 B | 622-796 tok, all stop |

On clean digital PDFs, skipping the page image uses the text path (~42.6s total vs ~90s with vision) and cuts retry payload from 214,534 B to 2,975 B. Limits: model wall times on the local fleet only; phone OCR, PDF render, JSON parse, quote verification, network hops and UI are excluded; proposed prompts were illustrative and output quality was not graded; cloud providers and on-device translation latency were not measured.

## Handwriting, blur, missing pages and server states

| Case | Behaviour and wording |
|---|---|
| Handwritten label | Both printed and handwritten labels are read. A handwritten label carries a **Handwritten** tag; an unclear reading becomes **Needs a look**, never a silent guess |
| Blurry, glared or cut-off crop | Crop stays as it is (never redrawn), with **Retake** and **Type it** |
| Field not on the page | Says **Not in the photo**, never a made-up label |
| Box already written by hand | Shows what is written, translated in brackets when needed, with **Mark done** and **Edit**. Never replaced by a saved answer. **Edit** changes only this form unless **Remember** is chosen |
| Missing page | Banner: `Page 2 of 2 is not added yet. Some fields may be missing.` with **Add page**. Fields on present pages stay usable |
| One failed page | Other pages stay ready. A line names the failed page with **Read that page again**. An error is never shown as an empty form |
| Reply cut off mid-JSON | Classify `finish == "length"` or broken JSON separately from offline: `The server cut its reply short.` with saved label count kept and **Translate again** for only the missing IDs. An empty batch reply with `finish == "stop"` classifies as offline (matching extraction), not truncated |
| Offline or server away | Card: `Your server is not answering. Your photo stays on this phone. Field words stay in German until it answers.` Phone read and typing stay usable. **Try again** retries without duplicating fields or dropping typed answers |
| No model set up | Card: `No model is set up. Field words stay in German until you choose one.` with **Choose a model** replacing **Try again** |
| Temporary chat | Keeps nothing after the chat ends and says so before the first photo is read. See [Temporary chat](../usage/temporary-chat.md) |

## Privacy, locked fields and signatures

- **Server disclosure**: saved answers stay on the phone and matching runs there. On first extraction, clean digital PDFs with embedded text send only their words (no page image on either phone); for a picture or scanned form, the resized upright image (capped at about 1,600 px on Android) may go to the server's text-reading or image-capable model when one is set up, else the phone reads it. Text-only translation and retry requests send only `{id, label, options, section}` plus context: never PDF bytes, page images, saved answers, locked fields or signatures. On-device translation sends no form text after model download (Android ML Kit Translation uses Google Play services and may send non-image diagnostics).
- **Fixed locked list in code**: locked fields never rely on model judgement alone. The fixed list covers ID and passport numbers, tax numbers, social security numbers, bank accounts, health details and passwords. The crop is masked, no value is read, kept or suggested, there is no **Copy**, and the field is left out of saved copies. The card names the type, for example: `Caboose does not read, keep or suggest ID numbers. Fill it from your document.`
- **Signatures**: never read, copied, generated or placed. The card shows **Sign by hand** and `Caboose never signs a form or fills a signature box.`, with no **Copy** and no place in saved copies.
- **Words test**: no form string offers submit, send, upload, file, auto-fill or sign as an action. A words test fails the build if one is added.
- **Restriction check**: leaving out submit and sign costs the person nothing here. Submitting needs accounts, passwords and legal consent, and signing would make Caboose the author of a legal act. **Copy** and **Save filled copy** cover the practical work.

## Copy and Save filled copy

| Action | Rule |
|---|---|
| **Copy** | Puts plain text on the clipboard, shows **Copied** for 2 seconds, and announces `Copied, <value>` for screen readers |
| **Copy all ready** | Joins all **Ready** answers in printed form order with their labels. Does not mark the paper done |
| **Save filled copy** | Available after at least one field is copied or confirmed. Creates one PDF on the phone in **Files** containing each answered field's crop, label, answer and source. Leaves out locked fields and the signature box. Uses a plain file name with date (for example, `Music school enrolment, 30 Dec 2026`). Opens the share sheet only on a second tap. Never writes on the photo, fills a PDF form or sends anything |

## Storage

- Form photos and crops stay with the chat, in the same store as other paper pictures.
- Deleting the chat deletes the form photos and crops.
- A [locked backup](../usage/backup-and-restore.md) keeps them locked.
- A saved filled copy lives under **Files** ([Library](../usage/library.md#files)).
- A [temporary chat](../usage/temporary-chat.md) keeps nothing after it ends and says so before the first photo is read.

## Accessibility, largest text and adaptive layout

| Area | Rule |
|---|---|
| Platform parity | Same field card, states, words, sources and shared test cases on Android and iPhone. Only camera chrome, sheet shape (bottom sheet on Android, native sheet with swipe-down on iPhone) and status bar differ |
| Back navigation | Back returns to the chat with the field page still in the thread |
| Screen reader order | Each field card is one stop in form order: for example, `field 2 of 9, Ready, Date of birth, printed in German as Geburtsdatum, suggested answer 12 May 2019, from People`. Actions follow as separate buttons |
| Crop and count labels | Crop reads `Photo crop of Geburtsdatum`; blurry says too blurry to read; masked says `Locked field`. Top counts read as words, not as a bar. **Copy** announces `Copied, 12 May 2019` |
| Sheet focus | Opening a sheet moves focus to its title; closing returns focus to the field card |
| Contrast and focus | Focus outline is 3 px amber. Sources and helper lines use `text-2`, never `text-3`. Text contrast at least 4.5:1; meaningful marks at least 3:1. See [Design foundations](foundations.md) |
| Touch targets | At least 48 dp on Android and 44 pt on iPhone |
| Largest text | Crop sits on top of its field, labels wrap, actions stack full width with the main one first, no sideways scroll, and headings stop growing before body text. On the form detail sheet, the top row (state lamp and word, language name, **Show original**) stacks or wraps whole words with no mid-word breaking or overflow in both light and dark themes; normal text sizes stay compact |
| Landscape and windows from 600 px | Form photo stays on the left with the current field outlined; cards scroll on the right. Below 600 px, or when largest text leaves no room side by side, the photo folds into each card's crop |

## Decisions settled (30 December 2026)

| Decision | Chosen | Left out |
|---|---|---|
| Where it lives | **Fill a form** in the `+` menu below **Scan a bill or letter**, field cards in chat, saved copies in **Files** | A **Forms** folder in **Library** (adds setup and goes stale between occasional forms) |
| Saved answers | Read from **About me** and **People** in place; write back only on **Keep** or **Remember** with **Undo** | Silent updates or never saving back |
| Translation | Translate labels and option lines with printed original directly beneath, plus local **Show original** toggle; never translate answers, names, addresses, numbers or codes | Original only (breaks comparison when the form is in another language) |
| Saving a filled form | One PDF in **Files** on a tap after at least one field is copied or confirmed, leaving out locked fields and signature boxes; share on a second tap | Writing onto the photo or filling a PDF form (misplaced text, makes suggestions look official) |
| Retry actions (v3) | **Try again** strictly for server away/offline banners; quiet header **Translate again** when reachable with missing/flagged labels; per-field **Retry** inside existing row | Mixing offline errors with missing labels, or re-running extraction for small fixes |
| Model choice (v3) | Internal roles (**Extract/vision**, **Translate text**, **Fast helper**) resolved per provider with chat model fallback | Hard-coded literal alias strings like `helper`, `fast` or `background` |
| On-device fallback (v3) | Both phones default **on** with opt-out (**Translate forms on this phone**): Apple Translation (iOS 26.1+) and Android ML Kit Translation, one-time pack/model prompt, source label | Blocking prompt, server-only, or leaving Android without an offline path |
| Parallelism (v3) | **Translate at once** Auto = 3 on gateways, 1 on local `HomeProgram`; advanced 1 to 5 per server plus optional per-model override; shared glossary | Token-streaming one giant JSON, or unbounded parallel requests |
| UI placement (v3) | **Retry** inside the existing card action row (max 3 buttons); source label once in the header (per-card tag only when mixed) | A 4th button row or repeating the source tag on every card |

## Build slices

| Slice | Scope | Done when |
|---|---|---|
| 1. Read the form | `+` menu row, camera/photo/PDF up to 8 pages, phone text read, server field list with crop and printed label in order, field page with counts and cards, copy label, **Type it**, **Retake**, **Add page**; no saved answers yet; phone read usable without a model | The invented two-page German form shows 9 fields in order with crops, and a second page added later lands in order in the same card |
| 2. Known answers with sources | Match **About me**, **People** and earlier forms on the phone; **Ready**, **Check**, **Unknown**, value, source and date; **Copy**, **Edit**, **Not sure**, **Confirm and copy**; translation line and **Show original**; **Which child?** chooser; locked and signature cards blocked in code | Shared cases for exact match, two children, no match, earlier form, locked field and mixed language pass on both phones |
| 3. Edit, teach, save copy | Edit sheet with **Remember**, **Keep** offer for a typed answer, saving to **About me** with proof and **Undo**, **Save filled copy** PDF in **Files** with share on second tap, privacy wording | Edit without **Remember** leaves **About me** unchanged; **Remember** updates it with date and **Undo**; saved PDF omits locked fields and signature box |
| 4. Every screen and state | Largest text, landscape and windows from 600 px, screen reader labels and order, light and dark on both phones; server away, no model, blurry, missing page, already written, multi-page; pictures and checks | Full picture set taken and audited with no clipped text, no sideways scroll and no target under 48 dp or 44 pt |
| 5. Stop truncation and classify errors (#468) | Raise iPhone max output floor above 1,024; classify `finish == "length"` and broken JSON separately from `Away`; fix Android `encodeResized` `sample=1` cap; skip image on clean digital PDFs on Android; add anti-overthinking line; internal model roles | 55-field synthetic PDF parses without clipping; forced cut-off reply shows `The server cut its reply short.` |
| 6. Column-aware OCR and stable keys (#469) | Gap-split forms rows (>5 to 8% width) on Android (bills untouched); cluster iOS Vision boxes into columns before Y-sort; bbox/occurrence field IDs (`p1-c2-f14`) | Two-column fixture keeps left/right headers separate and duplicate `Name` fields survive retry |
| 7. Split extract and text-only translate (#470) | Persist `extractionDone`, `translations[lang]`, `translationStatus`, `sourceHash`; dedicated text-only prompt with context and shared glossary; filter locked/signature fields before translation; retry missing/failed IDs only | Retry sends zero images and zero finished fields; language change skips extraction; **Show original** stays local |
| 8. Parallel batches, validation, retry (#471) | 15 to 20 field batches (**Translate at once** Auto 3 gateway / 1 local; 1 to 5 + optional model override); per-batch emit and **Cancel** partial keep; validation pills (**Not translated**, **Check translation**); **Translate again** and per-field **Retry** | Batch 1 renders before batch 3 finishes; allowlisted `E-Mail (optional)`, `IBAN`, `Name` pass; 2-of-3 options flags |
| 9. On-device fallback on both phones (#472) | Apple Translation (iOS 26.1+) and Android ML Kit Translation default on with opt-out, one-time pack/model prompt, source labels, privacy and Play disclosures | Offline fixture translates with zero network calls and labels the source on both phones |

## Shared tests

| # | Case |
|---|---|
| 1 | 9 fields in printed order from the invented two-page form; each crop holds its verbatim label; a label not found on the page is dropped |
| 2 | Same photo or words give the same fields, states, source words and saved copy on Android and iPhone |
| 3 | Saved **About me** answers for name, birth date, address, phone and email each show **Ready** with their own source |
| 4 | Two children on **People** pages ask **Which child?** and show no answer until one is picked |
| 5 | No saved answer shows **Unknown**, never a similar or wrong-kind value |
| 6 | Earlier form answer shows **Check** with the earlier date; **Confirm and copy** confirms for this form; **Remember** updates **About me** |
| 7 | **Edit** then save without **Remember** leaves **About me** unchanged; with **Remember** updates **About me** with today's date and **Undo** |
| 8 | **Not sure** clears the suggestion for this form, saves nothing and is not offered again for this form |
| 9 | Locked types (ID, passport, tax, social security, bank, health, password) and signature: masked crop, no value, no suggestion, absent from saved PDF |
| 10 | Already handwritten box: read with translation, **Mark done**, never replaced by a saved answer |
| 11 | Mixed-language form: German label translated with original; English label shown once; **Show original** flips all labels with no network call |
| 12 | Server away: photo and phone read stay, **Try again**, retry adds no duplicates; no model: **Choose a model** replaces **Try again**; one failed page leaves other pages ready |
| 13 | **Copy** puts plain value on clipboard, shows **Copied** for 2 seconds and announces it; **Copy all ready** joins ready answers in form order with labels |
| 14 | **Save filled copy** PDF holds answered fields' crop, label, answer and source, no locked fields or signature box, plain filename with date, share only on second tap |
| 15 | Words test: no form string offers submit, send, upload, file, auto-fill or sign as an action |
| 16 | Shared invented 55-field two-column German `Anmeldung` vector: duplicate `Name`, `Amtl. Vermerke` / `Amtliche Vermerke` glossary parity, non-colliding numbered and masked labels (`Kind 1 Name` vs `Kind 2 Name`, `E-Mail (optional)` vs `E-* (optional)`), mixed-language source selection when the card language matches the target language, `E-Mail (optional)`, `IBAN`, option arrays, merged-column regression, truncation/broken JSON classification (empty `finish == "stop"` classified as offline), missing-ID-only retry payload with zero images, validation/allowlist cases |

Debug/local-only trace metrics carry counts and hashes only, never form text: `ocr_ms`, `extract_ms`, `extract_req_bytes`, `extract_out_tokens`, `translate_ms`, `translate_batches`, `translate_failed_ids`, `retry_req_bytes`, `truncated`.

## Review pictures and checks

| Set | Screens (both phones, light and dark) |
|---|---|
| Normal text | `+` menu with new row; camera with 2 pages; review fields 1 to 4; review fields 5 to 9; field detail; edit answer; teach answer; locked and signature; blurry field and missing page; server away; already written; landscape and small window; translating batch 2 of 3 with **Cancel**; server OK with **Translate again**, **Not translated** and **Check translation**; updating translations with glossary parity; cut-off reply vs server away; offline pack/model prompt and on-device source label |
| Largest text | Review fields, field detail, locked and signature, server away, translating strip, flagged card with stacked **Retry**, cut-off banner |
| Audits | Side-by-side contact sheets (Android and iPhone, normal and largest, light and dark); screen reader pass (field order, crop labels, **Copy** announcement, sheet focus and return, counts as words); contrast check (text at least 4.5:1, meaningful marks at least 3:1) |

## Open details

- **Remember tick default**: the Edit sheet mockup shows **Remember this for next time** ticked, while the written rule states that **About me** changes only when **Remember** is ticked. The default and exact label remain open in this draft.
- **Copy-all button text**: shown as **Copy all ready** in the rule text and counted (for example **Copy 5 ready**) on the bottom bar.
- **Saved copy page count**: Decision 4 uses "one-page PDF" in one line and "one PDF" in the rule text; longer forms may span more than one page.
- **Client-side masking before page read**: on first extraction, clean digital PDFs send only their extracted words (no page image), and scanned PDFs or photos may still send the upright image to the server before locked fields are masked on the phone. Translation and retry calls never send images, locked fields or signatures.
- **Cancel banner wording**: when **Cancel** stops translation mid-run (for example, 36 of 55 labels kept), confirm whether the header reads `Translation stopped. 36 of 55 labels kept.` with **Translate again** or collapses into the missing-count strip.
- **Single-field retry role step-up**: confirm whether tapping **Retry** on one card translated by a fast/translate-text role steps up to the chat model immediately or retries the same role once first.
- **Backup scope**: form photos and crops follow general chat-attachment backup rules unless changed to locked-only backup.
