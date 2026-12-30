---
type: Design
title: Fill a form
description: Design reference for turning a paper or PDF form into field cards in chat, with crops, translations, on-phone matching from About me, People and earlier forms, locked fields, signatures and a saved copy PDF.
status: draft
tags: [design, forms, scanner, privacy, languages, accessibility, android, ios]
---

# Fill a form

Take a photo or PDF of a paper form. Caboose reads each field in printed order, shows the crop from the form beside what the field asks (translated into the app's set language, with the printed original beneath) and shows what to write there when it already knows it, with its source. The person copies the value or writes it by hand. **Caboose never submits, uploads, auto-fills or signs.**

The owner approved this design for issue #461 on 30 December 2026 (all four decisions below). For how a person uses it, see [Fill a form](../usage/form-filling.md). All names, forms, addresses, phone numbers, emails and dates on this page are invented.

```mermaid
flowchart LR
  A["Photo or PDF (up to 8 pages)"] --> B["Phone reads words first"]
  B --> C["Field list and crops in printed order"]
  C --> D["On-phone match (About me, People, earlier forms)"]
  D --> E["Field cards in chat (locked and signature blocked)"]
  E --> F["Copy, Edit, Keep, or Save filled copy PDF"]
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
| **Unknown** | No saved match, or waiting on a chooser | `No saved answer. You write this one.` | **Type it** |
| **Needs a look** | Blurry, glared, cut off or unclear reading | `This line is blurry or cut off.` (never a silent guess) | **Retake**, **Type it** |
| **Already written** | Box already filled by hand on the paper | Handwritten value (with translation in brackets if needed) | **Mark done**, **Edit** |
| **Locked** | Field matches the fixed locked list in code | Masked crop; names the type and tells the person to fill it from their document | None (no **Copy**) |
| **Sign by hand** | Signature box | `Caboose never signs a form or fills a signature box.` | None (no **Copy**) |

A field that is not in the photo (for example, on an unadded page) says **Not in the photo** and never gets a made-up label.

Exact action and control words across both phones: **Copy**, **Confirm and copy**, **Edit**, **Not sure**, **Type it**, **Retake**, **Add page**, **Remember this answer**, **Keep**, **Not now**, **Mark done**, **Save filled copy**, **Copy all ready** (shown with the count on the bar, for example **Copy 5 ready**), **Show original**, **Read again**, **Read that page again**, **Try again**, **Choose a model**, and **Save and copy** on the Edit sheet. **Not sure** is small and quiet.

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
- Without the server, labels stay in their printed language with a language tag (for example, `German`) and a quiet line saying translation is waiting. The phone read and typing still work.

## Handwriting, blur, missing pages and server states

| Case | Behaviour and wording |
|---|---|
| Handwritten label | Both printed and handwritten labels are read. A handwritten label carries a **Handwritten** tag; an unclear reading becomes **Needs a look**, never a silent guess |
| Blurry, glared or cut-off crop | Crop stays as it is (never redrawn), with **Retake** and **Type it** |
| Field not on the page | Says **Not in the photo**, never a made-up label |
| Box already written by hand | Shows what is written, translated in brackets when needed, with **Mark done** and **Edit**. Never replaced by a saved answer. **Edit** changes only this form unless **Remember** is chosen |
| Missing page | Banner: `Page 2 of 2 is not added yet. Some fields may be missing.` with **Add page**. Fields on present pages stay usable |
| One failed page | Other pages stay ready. A line names the failed page with **Read that page again**. An error is never shown as an empty form |
| Offline or server away | Card: `Your server is not answering. Your photo stays on this phone. Field words stay in German until it answers.` Phone read and typing stay usable. **Try again** adds only what is missing, never duplicates a field, and never drops a typed answer |
| No model set up | **Choose a model** replaces **Try again**. Nothing pretends a translation or suggestion can be made |
| Temporary chat | Keeps nothing after the chat ends and says so before the first photo is read. See [Temporary chat](../usage/temporary-chat.md) |

## Privacy, locked fields and signatures

- **Server disclosure**: saved answers stay on the phone and matching runs there. Form photos and their words go to the person's own AI server the way a bill is read ([Pay a bill](pay-a-bill.md)): the phone reads words first, and the upright image may go to the server's text-reading or image-capable model when one is set up; otherwise the phone reads it.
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
| Largest text | Crop sits on top of its field, labels wrap, actions stack full width with the main one first, no sideways scroll, and headings stop growing before body text |
| Landscape and windows from 600 px | Form photo stays on the left with the current field outlined; cards scroll on the right. Below 600 px, or when largest text leaves no room side by side, the photo folds into each card's crop |

## Decisions settled (30 December 2026)

| Decision | Chosen | Left out |
|---|---|---|
| Where it lives | **Fill a form** in the `+` menu below **Scan a bill or letter**, field cards in chat, saved copies in **Files** | A **Forms** folder in **Library** (adds setup and goes stale between occasional forms) |
| Saved answers | Read from **About me** and **People** in place; write back only on **Keep** or **Remember** with **Undo** | Silent updates or never saving back |
| Translation | Translate labels and option lines with printed original directly beneath, plus local **Show original** toggle; never translate answers, names, addresses, numbers or codes | Original only (breaks comparison when the form is in another language) |
| Saving a filled form | One PDF in **Files** on a tap after at least one field is copied or confirmed, leaving out locked fields and signature boxes; share on a second tap | Writing onto the photo or filling a PDF form (misplaced text, makes suggestions look official) |

## Build slices

| Slice | Scope | Done when |
|---|---|---|
| 1. Read the form | `+` menu row, camera/photo/PDF up to 8 pages, phone text read, server field list with crop and printed label in order, field page with counts and cards, copy label, **Type it**, **Retake**, **Add page**; no saved answers yet; phone read usable without a model | The invented two-page German form shows 9 fields in order with crops, and a second page added later lands in order in the same card |
| 2. Known answers with sources | Match **About me**, **People** and earlier forms on the phone; **Ready**, **Check**, **Unknown**, value, source and date; **Copy**, **Edit**, **Not sure**, **Confirm and copy**; translation line and **Show original**; **Which child?** chooser; locked and signature cards blocked in code | Shared cases for exact match, two children, no match, earlier form, locked field and mixed language pass on both phones |
| 3. Edit, teach, save copy | Edit sheet with **Remember**, **Keep** offer for a typed answer, saving to **About me** with proof and **Undo**, **Save filled copy** PDF in **Files** with share on second tap, privacy wording | Edit without **Remember** leaves **About me** unchanged; **Remember** updates it with date and **Undo**; saved PDF omits locked fields and signature box |
| 4. Every screen and state | Largest text, landscape and windows from 600 px, screen reader labels and order, light and dark on both phones; server away, no model, blurry, missing page, already written, multi-page; pictures and checks | Full picture set taken and audited with no clipped text, no sideways scroll and no target under 48 dp or 44 pt |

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

## Review pictures and checks

| Set | Screens (both phones, light and dark) |
|---|---|
| Normal text | `+` menu with new row; camera with 2 pages; review fields 1 to 4; review fields 5 to 9; field detail; edit answer; teach answer; locked and signature; blurry field and missing page; server away; already written; landscape and small window |
| Largest text | Review fields, field detail, locked and signature, server away |
| Audits | Side-by-side contact sheets (Android and iPhone, normal and largest, light and dark); screen reader pass (field order, crop labels, **Copy** announcement, sheet focus and return, counts as words); contrast check (text at least 4.5:1, meaningful marks at least 3:1) |

## Details checked against the final build

While Android and iPhone implement this design, verify these exact details at landing:

- **Remember tick default**: the Edit sheet mockup shows **Remember this for next time** ticked, while the written rule emphasises that **About me** changes only when **Remember** is ticked. Confirm the final default and exact label.
- **Copy-all button text**: shown as **Copy all ready** in the rule text and counted (for example **Copy 5 ready**) on the bottom bar.
- **Saved copy page count**: Decision 4 says "one-page PDF" in one line and "one PDF" in the rule text; longer forms may span more than one page.
- **Whole-page image vs locked field**: when the server has a text-reading or image-capable model, the upright page image may be sent to that server for reading; verify whether any client-side masking happens before sending, and keep `site/privacy/index.html` accurate.
- **Locked backup scope**: confirm whether form photos and crops follow locked-only backup or general chat-attachment backup rules.
