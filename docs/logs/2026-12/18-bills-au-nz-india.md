---
type: Log Entry
title: "Bills in Australia, New Zealand and India, and without Gini"
description: "The pay-a-bill design gets the fields, checks, hand-over and test vectors for Australia, New Zealand and India, and a section on what open standards give in Germany without Gini."
tags: [log, design, bills, payments, australia, new-zealand, india]
kind: Update
status: stable
---

[Pay a bill](../../design/pay-a-bill.md#australia-new-zealand-and-india) now covers the countries the owner can test next. Australia and New Zealand have no public code or link for bills and no bank app found that takes a shared picture, so Caboose hands over fields to copy in the order the bank app asks: BPAY biller code, reference and amount; a New Zealand account number with Particulars, Code and Reference. The New Zealand account number has a public check sum from Inland Revenue, with three worked examples now used as test vectors. A BPAY reference has a check digit by a rule each biller picks, so it is always marked Compare. India hands over the UPI code from the bill unchanged, as a link on Android and as a picture on iPhone, and never builds a UPI link from a printed address. A new section, [Without Gini](../../design/pay-a-bill.md#without-gini), weighs SEPA Request-to-Pay, payment initiation and bank links: without a contract or a licence only the payment picture, the shared bill and copying remain. The Build line now says both phones have the first version.
