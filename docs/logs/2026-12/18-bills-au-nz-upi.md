---
type: Log Entry
title: "Bills from Australia, New Zealand and India"
description: "Both apps check New Zealand accounts, copy New Zealand and BPAY fields in the bank app's order, hand over UPI codes unchanged, and keep NZ and AU payees once."
tags: [log, update, bills, payments, australia, new-zealand, india, android, ios]
kind: Update
status: stable
---

Both phones now read [Australia, New Zealand and India bills](../../design/pay-a-bill.md#australia-new-zealand-and-india).

- **New Zealand**: `BillCheck` has the Inland Revenue account sum for banks `08` D, `25` F, `31` X, `26` G and A or B by bank and base. A words-only bill finds the account, marks it **Number checks out** when right, and keeps a wrong account out with the usual mismatch line. Particulars, Code and Reference are copied with the account, each at most 12 characters.
- **Australia**: a BPAY box gives the biller code and reference. The reference has no public check and is marked **Compare with the bill**. The card copies biller code, reference (CRN) and amount in that order.
- **Copying**: New Zealand and BPAY cards have no **Open in my bank app**. Each field on the card has its own **Copy** button at the end of its row, at least 48 dp on Android and 44 pt on iPhone, moving under the value at the largest text. The accessibility label is **Copy account** and so on, and a tap shows **Copied** on that row for 2 seconds. **Copy details** copies all fields in order with the plain amount, such as `184.50`. Kept payees use the account, or the BPAY biller code, so a new NZ or AU payee is asked about once like others.
- **India**: a UPI code is kept byte for byte and handed over unchanged: on Android as an `ACTION_VIEW` intent with the system chooser, on iPhone as the code picture shared. The payee name and amount from `pn` and `am` are shown to compare. No UPI link is built from a printed VPA.
- **Reading instructions**: the fixed model instructions learn Particulars, Code and biller; the instructions stay fixed text and bill words stay in the tail. The prompt prefix is unchanged.
- **Tests and docs**: `bills.json` has the Inland Revenue public examples with a one-digit-changed failure for each, an NZ words bill, a misread NZ bill, an Australian BPAY bill and a UPI code and bill; the shared cases and bill unit tests pass on both phones. Android lint and all unit tests passed. `BillWorldUiTest` passed (5 tests, including tapping **Copy particulars** and checking the clipboard holds `POWER 417`), and its four shot variants passed on the emulator. On iPhone, the **Copy particulars** UI test passed (pasting into the composer to check the clipboard), the country card UI test passed for all four variants, and full `CabooseTests` passed (1509 tests in 167 suites). [Pay a bill](../../usage/pay-a-bill.md), [Pay a bill on iPhone](../../usage/bills-on-iphone.md), [Bills](../../architecture/bills.md), [Bills on iPhone](../../architecture/bills-on-iphone.md) and the design's Build section are updated. 24 screenshots of the NZ, AU and UPI cards in light and dark, normal and largest text are in the shared `bill-world-shots` folder, with the NZ and AU shots retaken with the row **Copy** buttons.
