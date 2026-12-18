---
type: Architecture
title: Bills on iPhone
description: How the iPhone reads, checks, shows and hands over a bill, what the model may do, and where payees are kept.
status: stable
tags: [architecture, ios, bills, payments, privacy]
---

# Bills on iPhone

The iPhone's part of paying a bill. What a person sees is in [Pay a bill on iPhone](../usage/bills-on-iphone.md). Code: `ios/Caboose/Bills/`, `App/BillDesk.swift` and `UI/BillCard.swift`. Both apps read the same cases in `android/app/src/test/resources/bills.json`.

## Reading

| Step | How |
|---|---|
| Codes | Vision on each page at high resolution, then Core Image, which finds codes that Vision missed. EPC versions 1 and 2, BezahlCode, Swiss, payme and UPI links. Every other code is left alone. A UPI link is kept byte for byte and never made from a printed VPA |
| Words | `BillEye.rows` joins what stands on one line of the page, so that an amount on the right stays with its label |
| Rules | Check sums of accounts and references, including the Inland Revenue sum for New Zealand accounts, sums of net and tax, dates, and New Zealand Particulars, Code and Reference or an Australian BPAY biller code and reference. Two different totals or accounts are never decided by the app |
| Bill or letter | A paper without everything a transfer needs is first read as a [letter](letters.md#bill-or-letter). When money is all that it wants, or the server does not answer, the bill takes over |
| Model | Only for fields that the rules did not find, and only from the words. An answer counts only when it stands on the page, and it is always amber |

## The card

| Rule | Kept by |
|---|---|
| A model cannot make or change a card | `bill_read` takes a file name and returns that the card is shown, and not what is on it |
| A bill cannot give orders | Its words go to a request of their own that has no tools, and the answer fills fields |
| The tool block stays the same between turns | `bill_read` and `letter_read` stand last in `Tools.all` and are there whether or not a paper is attached |
| The picture says what the card says | `PaymentPicture.draw` reads its own code again and gives nothing when it differs |
| A link opens a bank app or nothing | payme links are opened with `universalLinksOnly`, so never in a browser |
| **Save picture** is not saved twice | Photos gets 20 s. Then the card says "I could not confirm it was saved." A second tap waits for the first save and looks at it before it saves the same picture, see [Calendar events](calendar-events.md#on-iphone) |

A code that was read and not changed is handed on sign for sign. After a change a new EPC code is made. EPC is for euros, so a Swiss bill without its code can only be copied. A UPI code is shared as the code picture, since iOS has no general UPI scheme. New Zealand and Australian BPAY cards copy their fields in the bank app's order: each row has a **Copy** button of at least 44 pt, under the value at the largest text, and shows **Copied** for 2 seconds; **Copy details** copies all with the plain amount. They show no Open button. A BPAY reference says Compare with the bill.

## Keeping

A card is an `Entry` of the kind `bill` with its fields as JSON. It is in no request to the server. The title of its chat is "Bill of" and the day. The pages and the cut-outs are files of the entry and go with it.

There is no second list of payees. `BillBook` reads the kept payees from the entries in saved chats, so there is one place to delete. A new bill starts with `keep: ask`; **Keep** sets `kept` and **Not now** sets `skipped`. A bill from before the question stays kept when it was handed over or marked as paid and not forgotten. Only a kept bill counts for the changed-account warning and for **Kept payees** in **Memory**. **Forget** leaves the bill and takes it out of that reading. A backup holds the cards like other messages, with its lock when it has one. After a restore the reminders are set again.

The reminder is a local notification. A tap opens the chat at the card.
