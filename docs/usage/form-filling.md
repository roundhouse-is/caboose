---
type: Usage
title: Fill a form
description: Take a photo or PDF of a paper form, check each field beside its crop, copy or edit saved answers matched on your phone, or save a filled copy PDF in Files.
status: draft
tags: [usage, forms, scan, privacy]
---

# Fill a form

Take a photo or PDF of a paper form. Caboose shows each field in printed order beside its crop from the form, translates labels when needed, and shows what to write there when it already knows it on your phone. You copy the values or write them on the paper. **Caboose never submits, uploads, auto-fills or signs.**

All examples below are invented. For the design behind the screens, see [Fill a form](../design/form-filling.md).

## Ways in

| Way | What happens |
|---|---|
| `+` menu, **Fill a form** | Right under **Scan a bill or letter**. Take photos of up to 8 pages, pick from your photos, or pick a PDF |
| Share a photo or PDF with Caboose | Opens the same field page in chat |
| Send a photo from **Library** to Caboose | Opens the same field page in chat |

A PDF is read page by page. A digital form inside a PDF gets the same field list; Caboose does not fill the PDF file itself. If two different forms are in one batch, Caboose asks one plain question to split them instead of mixing them.

Use **Add page** later if you forgot a page. A missing page shows a banner such as `Page 2 of 2 is not added yet.` with **Add page**, while fields from the pages you already have stay usable.

## Each field card

Fields stay in the order printed on the paper. The header shows the form name (for example, `Music school enrolment`), page count (`Photo of a paper form · 2 pages`), and counts in words with a bar (`5 ready`, `1 to check`, `3 by hand`).

Each card shows the crop from the photo (tap to open it larger), the state as a lamp and a word, what the field asks, the answer line, where it came from with its date, and up to three buttons.

| State | Meaning | What you can do |
|---|---|---|
| **Ready** | Matches a saved fact in **About me** or **People** | **Copy**, **Edit**, **Not sure** |
| **Check** | Suggestion from an earlier form (amber lamp), such as `2 years` from `4 Nov 2026` | **Confirm and copy**, **Edit**, **Not sure** |
| **Unknown** | No saved answer, or waiting for you to pick. When two people match, it shows a plain chooser (for example, **Which child?** with both names) instead of `No saved answer` until one is picked | **Type it** |
| **Needs a look** | Blurry, glared, cut off or unclear; the crop stays as it is | **Retake**, **Type it** |
| **Already written** | Box already has handwriting, such as `Gitarre (Guitar)`; never overwritten | **Mark done**, **Edit** |
| **Locked** | ID, passport, tax, social security, bank account, health details or password | Masked crop; fill it from your document. No **Copy** |
| **Sign by hand** | Signature box | Sign the paper yourself. No **Copy** |

## Copy, edit and remember

| Action | What it does |
|---|---|
| **Copy** | Copies the plain answer, shows **Copied** for 2 seconds and announces it |
| **Copy all ready** (for example, **Copy 5 ready**) | Copies all **Ready** answers in form order with their labels; does not mark the paper done |
| **Edit** | Changes the answer for this form. **About me** changes only if you save with **Remember** ticked (with **Undo**). Answers kept only on this form stay with this chat on your phone |
| **Type it** | Lets you type a missing answer, then asks **Remember this answer?** with **Keep** (saves to **About me** with this form and today's date as proof, removable with **Undo**) or **Not now** |
| **Not sure** | Clears the suggestion for this form, saves nothing, and does not offer it again on this form |
| **Show original** | Switches the whole form between translated labels and printed originals without calling your server |
| **Translate again** | Appears quietly in the header when your server is reachable but some labels are missing, flagged or cut off. Sends only those labels as text, with no page pictures |
| **Retry** | Inside a flagged card's action row to translate just that one label again as text |
| **Cancel** | Stops a running translation and keeps the batches that already finished |
| **Save filled copy** | After at least one field is copied or confirmed, makes one PDF in **Files** (for example, `Music school enrolment, 30 Dec 2026`) with each answered field's crop, label, answer and source. Leaves out locked fields and signature boxes. Opens the share sheet only on a second tap |

Labels already in the app's language (such as `E-Mail (optional)`, `IBAN` or `Name`) are shown once without false warnings. Other labels and option lines show a translation with the printed original directly below, read column by column so side-by-side headers stay separate and duplicate labels (such as two `Name` fields) stay distinct. Repeated terms share one glossary so abbreviations such as `Amtl. Vermerke` and `Amtliche Vermerke` translate the same way. Answers, names, addresses, numbers and codes are never translated. Handwritten values in another language show the translation in brackets, such as `Gitarre (Guitar)`.

## Progress, sources and on-device translation

- **Batches as they finish**: labels translate in text-only batches while the cards you already have stay ready to use (`Translating labels... 2 of 3`). **Cancel** keeps finished batches and lets you tap **Translate again** for the rest.
- **Language changes**: Caboose saves the form layout on your phone after the first read. Changing the app language translates from that saved layout without reading the page again.
- **Source label**: the header shows **From your server**, **Translated on this iPhone** or **Translated on this phone**. If one form mixes sources, only the affected card carries its own tag.
- **Translate forms on this phone**: on by default with a switch in Settings (near form and language settings) to turn it off. When a needed language is missing, Caboose asks once (**Get pack** / **Not now** on iPhone; **Get language** / **Not now** on Android). If you decline or the pack/model is unavailable, Caboose falls back to your server or keeps the printed words. Check short official abbreviations from on-device translation against the paper.
  - On iPhone (iOS 26.1 or newer), Apple Translation runs on the device with no form text leaving your iPhone.
  - On Android, Google ML Kit Translation runs through Google Play services after downloading a per-language model (around 30 MB). No form text leaves your phone after the download; Google may receive non-image diagnostics.
- **Translate at once**: defaults to **Auto** (3 batches at once on gateway servers, 1 on a local home program). Advanced per-server settings allow 1 to 5, with an optional per-model override.

## When something goes wrong

| Situation | What you see |
|---|---|
| Server cut its reply short | `The server cut its reply short.` Finished labels stay saved; **Translate again** checks only the missing labels as text |
| Labels missing or flagged | Header shows **Translate again**; affected cards show **Not translated** (empty or unchanged) or **Check translation** (wrong language or mismatched option count, such as `2 of 3 options matched`) with **Retry** |
| Translation stopped | Finished batches stay kept (`Translation stopped. X of Y labels kept.`) with **Translate again** for the rest |
| Server away or offline | `Your server is not answering. Your photo stays on this phone.` Field words stay in their printed language until it answers (unless on-device translation is ready); typing still works. **Try again** retries cleanly and keeps your typed answers |
| No model set up | `No model is set up. Field words stay in German until you choose one.` with **Choose a model** replacing **Try again**. Phone reading and typing still work |
| One page fails | Other pages stay ready; a line names the failed page with **Read that page again** |
| Two matching people | A plain chooser asks **Which child?** with both names; no answer appears until you pick |
| Field not on the page | Says **Not in the photo** and never invents a label |

## Privacy and what is kept

- Your saved answers from [About me](about-me.md), **People** and earlier forms stay on your phone, and matching runs there.
- Your phone reads the form's words first, column by column. On a clean digital PDF with embedded text, only the extracted words go to your AI server (no page image). For a picture or scanned form, the resized upright image may go to your AI server's text-reading or image-capable model when one is set up; otherwise your phone reads the words.
- Layout is read once and saved on your phone. Translation and retries send only the extracted labels, option lines, section context and a short glossary as text, never the PDF file, page images, saved answers, locked fields or signature boxes.
- When **Translate forms on this phone** is on and the language pack or model is installed, no form text leaves your phone for translation. On Android, ML Kit Translation downloads a per-language model through Google Play services and may send non-image diagnostics to Google; switch it off in Settings to make no call to ML Kit Translation.
- Locked fields and signature boxes are never suggested, never sent for translation, have no **Copy** button, and are left out of saved copies.
- Form photos and crops stay with the chat and are deleted when you delete the chat. A [locked backup](backup-and-restore.md) keeps them locked.
- Saved filled copies live under **Files** in [Library](library.md#files).
- A [temporary chat](temporary-chat.md) keeps nothing after it ends and says so before the first photo is read.

## Android and iPhone

Both phones use the same field card, states, words, sources and saved copy rules. Android uses Google's document scanner (falling back to the plain camera when off or unavailable) and bottom sheets with targets at least 48 dp. iPhone uses the document camera and native sheets that close with a swipe down, with targets at least 44 pt. Back returns to the chat with the field page in the thread.
