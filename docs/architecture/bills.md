---
type: Architecture
title: Bills
description: How Android reads a bill, what is checked by rule, how the card reaches the bank app, and what is kept.
status: stable
tags: [bills, payments, qr, ocr, share]
---

# Bills

[Pay a bill](../usage/pay-a-bill.md) says what the person sees, [the design](../design/pay-a-bill.md) why it is so. The code is in `android/`, package `bills`, with the card in `ui/BillCard.kt`. Reading pages, codes and amounts is in the package `scan`, and the parts of the card are in `ui/PaperParts.kt`. Both are shared with [letters](letters.md).

```mermaid
flowchart LR
  F[Photo or PDF] --> C[Codes on every page]
  F --> W[Words, read on the phone]
  C --> R[Rules]
  W --> R
  R -->|payee, amount or reference missing| S[Server gets the words]
  S -->|only what stands on the page| R
  R --> K[Card]
  K --> B[Bank app]
```

## Reading

| Part | How |
|---|---|
| Codes | ZXing core, in plain Java. Pages are drawn or decoded with a long edge of up to 4800 pixels, because a dense code is lost at half of that |
| Words of a PDF | As for [documents](documents.md) |
| Words in a picture | Tesseract with its small German file, which reads English too. It is in the app, has no network access and needs no Google service. The page is made level and its light even before. A page that lies on its side is read in the other three turns of a small copy when the first read is poor, and the best is kept, see [Who reads a picture](folders.md#who-reads-a-picture). A page without any amount is read a second time in single pieces, because a wide gap can hide the column of amounts |
| Account | Length for its country and modulo 97 for IBAN, the Inland Revenue sum for New Zealand. A wrong sum is kept as wrong and not handed over |
| Reference | Modulo 97 for RF, modulo 10 for Swiss ones. A BPAY reference is never checked and is marked Compare with the bill |
| Payee fields | New Zealand Particulars, Code and Reference, each at most 12 characters. Australian BPAY biller code and reference. They count only when found on the page |
| Server | Asked for payee, amount, reference, due date, New Zealand Particulars and Code, and a BPAY biller code. Its instructions are fixed text and the bill words come in the tail. An answer counts only if its words stand on the page, and it never gives the account |

A paper that the rules cannot read completely is first [read as a letter](letters.md#bill-or-letter), because it may want more than money.

The bill is data from a stranger. The request to the server has no tools and no chat in it.

## The card

The card is a message of the kind `bill` with the role `system`, so it is never part of what a model gets. The app draws it. `bill_read` looks for a bill in the last messages of the person, and its answer says only that a card is shown. It is in the tool block wherever tools are, so the [prompt prefix](context-engine.md) stays the same.

A photo in a chat is stored smaller than it was taken. The full photo and the PDF stay in the cache for a day, for a person who asks to pay later.

## Handing over

| Order | Way | Found by |
|---|---|---|
| 1 | Public link on the bill | Opened only in an app, never in a browser, from Android 11. A UPI link is an ACTION_VIEW intent with the system chooser |
| 0 | Copy only: New Zealand and BPAY | No Open button. Fields are copied in the order the bank app asks: each row has a **Copy** button of at least 48 dp, under the value at the largest text, and shows **Copied** for 2 seconds; **Copy details** copies all with the plain amount |
| 2 | `bank:` link | The bank app takes `VIEW` for it |
| 3 | Payment picture | The bank app takes `SEND` with `image/png` |
| 4 | The same as a PDF | The bank app takes `SEND` with `application/pdf` |
| 5 | Picture in the photos, bank app opened | Always |

The answer to "Did your bank app open with the details?" is kept for each bank app. A way that worked comes first, one that failed last.

A code on the bill is drawn again with its exact contents. When a field was typed or there is no code, a euro code is made. The drawn code is decoded again and compared with the card. If they differ, nothing is handed over. No UPI link is ever made from a printed UPI ID; a UPI code on the bill is handed over as it came.

The list of apps is needed for the question which one is the bank. It stays on the phone. No logo of a bank is shown.

## What is kept

| What | Where |
|---|---|
| The bill and the cut-outs | Files of the chat, deleted with it |
| Kept payee, account, amount, reference, due date, day of payment | Table `bills`, only after Keep, until its chat is deleted or the payee is removed in Library. Not now stores no row, so the next bill asks again. Only in a locked backup. Rows from before the question stay kept |
| Bank app and the ways that worked | Settings, not in a backup |
| Saved payment picture | `Pictures/Caboose` until the person says that they paid |
| Reminder | [Plain reminder](scheduling.md#plain-reminders), deleted with **Paid** |

Both apps share the test cases in `android/app/src/test/resources/bills.json`, including the New Zealand Inland Revenue examples and their one-digit-changed failures, New Zealand and BPAY word bills, and a UPI code.
