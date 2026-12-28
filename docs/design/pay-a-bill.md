---
type: Design
title: Pay a bill
description: How a scanned or shared bill becomes a filled-in transfer in the person's own bank app, what each country and bank accepts, Australia, New Zealand and India in detail, what works without Gini, the checks, the screens with their words, the first version and the sources.
status: draft
tags: [design, bills, payments, qr, share]
---

# Pay a bill

Scan a bill, check one card, tap once, and the bank app shows the transfer filled in. Both apps have the first version: [Pay a bill](../usage/pay-a-bill.md) and [Pay a bill on iPhone](../usage/bills-on-iphone.md) say how it works and [Bills](../architecture/bills.md) how it is built. Sources were read on 14 December 2026.

**Caboose never pays.** It reads a bill and hands the details over. It has no bank sign-in, sends no order and never sees an account. The bank's own app asks for the final OK.

## The little-known way

No payment link works in every country. The closest thing is **sharing the bill with the bank app**: the app stands in the share list, takes a PDF or a picture, and opens with the transfer filled in. Banks call it photo transfer and rarely mention sharing. A true link of this kind exists in Slovakia.

| Candidate | Found | The one the owner means? |
|---|---|---|
| Share a PDF, picture or screenshot with the bank app | DKB and PostFinance say so themselves [1][2]. Gini, whose reader is in many German bank apps, says so for its customers [3] | Most likely, about 6 in 10, by judgement |
| The bank code on the bill, EPC QR or GiroCode | A public European standard [4]. The bank app scans it, some also from the gallery | Possible, 2 in 10 |
| A public payment link | Slovakia: `https://payme.sk/2/p/PME?IBAN=...` opens the bank app, also from an invoice. Anyone may create one [5] | Possible, 1 in 10. The best fit to the words "a link I can click" |
| Gini Pay Connect: another app picks the bank app and opens it filled in | Started 2021 with a German health insurer [6]. Needs access from Gini, and the bill details go through its server [7] | Less likely |
| `payto:` (RFC 8905) | Registered as provisional [8]. Works with MoneyMoney on the Mac [9]. No phone bank app found | Unlikely |
| `bank://` of BezahlCode | Not registered [8]. Its website is gone [9]. No bank that names it today found | Unlikely |
| The iPhone camera | Opens UPI apps in India since iOS 15 [10]. Does not do it for bank transfers [9]. No page of Apple on European codes found | No |

## What each country allows

**Sure**: the bank, its association or the standard says it. **Likely**: a supplier, a library or one other source says it. Every way ends with checking and approving in the bank app.

| Country | On the bill | What Caboose hands over | What the person still does | How sure |
|---|---|---|---|---|
| Slovakia | payme code, PAY by square | The payme link, with the due date | Picks the account | Sure. 365.bank, ČSOB, Fio, Prima banka, Slovenská sporiteľňa, Tatra banka and VÚB are listed [11], and their apps are registered for the link [12] |
| Germany | EPC code or only words | The payment picture | Picks the app in the share list on iPhone. Sets the date | Sure that DKB takes shared PDFs and screenshots [1]. Sparkasse takes an upload in the app [13], the VR app a file from the phone: likely [14]. Sharing to those and to Commerzbank, comdirect and Deutsche Bank: likely [3] |
| Switzerland, Liechtenstein | Swiss QR code | The payment picture with the same code | As above | Sure for PostFinance, sharing and upload [2]. Raiffeisen upload: likely [15]. UBS and ZKB: not found |
| Austria | EPC code (Stuzza), payment slip | The payment picture | May have to open the picture inside the bank app | George reads codes and slips with the camera: sure [16]. Sharing: not found |
| Czechia | SPAYD code | The code's text to apps that take it, else the payment picture | Picks the app on iPhone | George reads a code from the gallery: sure [17]. An open library opens 14 Czech bank apps on Android: likely [18] |
| Poland | Code of the bank association | The payment picture | Opens it from the gallery | PKO takes pictures from the gallery: sure [19]. Sharing: not found |
| Belgium | EPC code, or a Bancontact link | The payment picture. A Bancontact link as it is | Opens the picture in the bank app | Almost all banks scan EPC codes: sure [20]. From a picture: not found |
| Netherlands | iDEAL code, rarely EPC. The acceptgiro ended in June 2023 [21] | The iDEAL or Tikkie link as it is, else copying | Follows the link | Link: likely. EPC: differs by bank |
| Slovenia, Croatia | UPN QR, HUB3 barcode | The payment picture, same contents | Scans or copies | Scanning: likely [22][23]. Pictures and sharing: not found |
| Hungary | qvik code, sealed and paid once | The qvik link as it is. Caboose cannot make one [24] | Approves | Sure |
| India | UPI code | The code's text byte for byte, signature included. On iPhone the code as a picture | Picks the app, enters the PIN | Android opens the UPI apps with the link, and NPCI asks every app to take it: sure [54]. Codes from pictures have limits, for example 2,000 rupees for unverified shops: likely [25][56] |
| Brazil | Pix code, boleto | The whole Pix code, copied | Pastes it at "Pix Copia e Cola", which the rules of the central bank ask of every app [26] | Likely |
| Singapore, Thailand | PayNow, PromptPay | The same code as a picture | Opens it from the gallery | Singapore: likely, the state explains it [27]. Thailand: not found |
| Sweden, Norway, Denmark | Giro number with OCR, KID or FI line | Copying | Scans the paper in the bank app or Vipps | Vipps scans bills: sure [28]. A way in for Swish or MobilePay from a bill: not found |
| United Kingdom | Sort code, account, reference | Copying | Types or pastes | No public code for bills found. Request to Pay is a service between companies and banks [29] |
| Australia | BPAY box with biller code and reference. Sometimes a PayID. PayTo is set up by the biller, not from the bill | Biller code, reference and amount, each to copy, in the order the bank app asks for them | Opens BPAY, adds a new biller, pastes each field, picks the account and the day | Copying: sure [37]. A link, a shared picture or a code for BPAY: not found. CommBank's photo-a-bill of 2016 [39] is gone from its guide of 2025 [38] |
| New Zealand | Account number, then Particulars, Code and Reference | Payee name, account, amount and the three fields, each to copy | Pays someone new, pastes, sees the name check | Copying: sure [48]. A code for bills, a link or a shared picture: not found. QR payments go through accredited open banking providers [50] |
| United States, Canada | Account number at the biller | The biller's own payment page, copying | Pays there | No bank code for bills found |

## Reading

| Step | How | Where |
|---|---|---|
| 1. The code | Every code in the picture or on each page is decoded and read by the rules of its standard | Phone, no model |
| 2. The words | Words of a PDF, and of photos on both phones | Phone |
| 3. Fields without a code | The model names payee, amount, reference and due date, each with the words it stands in | The server gets the words, never the picture |
| 4. Confirming | A field counts only if its words are on the page and the rule below holds | Phone |

| Field | Rule | Cannot be confirmed when |
|---|---|---|
| Account | Length for its country, then modulo 97 (ISO 13616). New Zealand: the sum of [Inland Revenue](#new-zealand) | The sum is wrong. It is then not handed over |
| Reference | RF: modulo 97 (ISO 11649). Swiss: modulo 10. Others: exact text | There is no check digit |
| Amount | One currency, two decimals, same as in the code | It comes only from words |
| Due date | A real date, not more than a year away | It is written as "14 days" |
| Payee | Same words in the code and on the page | It comes only from words |

A field from a code is said once above the fields, as **Read from the QR code**, a field with a right check sum **Number checks out**, every other one **Compare**, beside a cut-out of the bill. A check sum finds a misread digit. It does not say whose account it is.

### Bills without a code

Many bills carry only words, and others have their code on the last page. So reading the words is part of the first version, and Caboose then makes the code itself. From the person's side both kinds end at the same button.

| Bills differ in | Rule |
|---|---|
| Where the code is | Every page is searched, at about 300 dots per inch. At half of that a dense code is missed. Codes for the post, an insurer or a form are ignored |
| The account | Any run of letters and digits with the length and check sum of an IBAN counts, also without the word "IBAN". Two different ones: the person picks |
| The reference | What stands at "Verwendungszweck", "payment reference" or their like wins over the invoice number. Without such a label, the number that the bill asks to state. Without that, the invoice number |
| The payee | The name beside the account or on the payment slip, not the letterhead. A billing company often collects for somebody else |
| The amount | The labelled total, with a comma or a point. It is marked **Adds up** when the lines add up to it, or when it stands on a second place such as the slip |
| The due date | A printed date. Otherwise "within four weeks" is counted from the date of the bill, and the card says so |
| Already late | "This was due on 3 August." Nothing else changes |

Rules look first, on the phone. The model is asked only for what they did not find, and the rules check what it says.

### Links of the form `bank://`

Some German bills still print a BezahlCode beside the GiroCode. It holds a link, `bank://singlepaymentsepa?name=...&iban=...&bic=...&amount=5%2C99&reason=...`, from a specification of 2013. No bank app of today was found that opens it, and none that says it does not. So Android asks the phone whether an app takes such a link, and uses it only then. The code itself is read like a GiroCode.

## Handing over

| Order | Way | Android | iPhone |
|---|---|---|---|
| 1 | Public link (payme, UPI, a link in the code) | Opens the app, never the website (`FLAG_ACTIVITY_REQUIRE_NON_BROWSER`) | Opens only an app (`universalLinksOnly`). With two bank apps iOS does not ask which [5] |
| 2 | Share the payment picture | Straight into the chosen bank app, one tap | Share list, then the bank app, two taps. iOS lets no app choose for the person |
| 3 | Save the picture, open it in the bank app | Photos | Photos |
| 4 | Copy each field, or show the code large for a second phone | Always there | Always there |

**The payment picture** solves "the code is on the phone that has to scan it". Caboose draws it from the checked fields: the code on top, the same details in clear print below. An app that looks for codes and an app that reads words both find what they need. A code from the bill keeps its exact contents. Without one, an EPC code is made, only for euros and an IBAN: error level M, at most 331 bytes, a reference or a text, never both [4]. If the bank app refuses the picture, the original bill is offered.

An EPC code has no field for the due date, so the card says it.

## Australia, New Zealand and India

Neither Australia nor New Zealand has a public code for bills, a link that opens a bank app with a payment, or a bank app found that takes a shared picture. So Caboose hands over the fields to copy, one tap each, in the order the bank app asks for them. Sources were read on 18 December 2026.

### Australia

| On the bill | Fields, in the order the bank app asks | Check | What the person does |
|---|---|---|---|
| BPAY box: "Biller Code", "Ref" or "Customer Reference Number" | Biller code, reference, payee name as the nickname, amount. The due date stays on the card | Biller code: digits, no published check found. Reference: digits only, 2 to 20, its last digit a check digit by a rule each biller picks [40][41] | Pay, BPAY, the plus for a new biller, pastes, then the account and Pay Now or Pay Later [37] |
| PayID: a phone number, an email or an ABN | PayID, payee name, amount, reference | Exact text | Pays someone by PayID [38] |
| PayTo | Nothing. The biller sends an agreement, and the person approves it in the bank app [44] | | Approves or declines it there |

The rule of the reference is not printed on the bill. Westpac's default is Mod 10 version 5 [40]. MOD10V01 is the Luhn sum by libraries, not by BPAY: likely [42]. A reference that fails one rule may pass another, so the reference is always marked **Compare** and never refused.

An NPP QR code standard exists since 2019 [43]. No bank app that scans it from a bill was found, and no public specification of a BPAY code. CommBank's app read BPAY details from a photo in 2016 [39]. Its guide of 2025 says to type them [38].

### New Zealand

| On the bill | Fields, in the order the bank app asks | Check | What the person does |
|---|---|---|---|
| Account number `BB-bbbb-AAAAAAA-SS` or `-SSS`: bank, branch, base, suffix | Payee name, account number, amount, then Particulars, Code and Reference for the payee | The sum of Inland Revenue (below). Each of the three fields at most 12 characters [47] | Pays someone new, pastes, then sees the name check, which warns and does not block [49]. A council or utility registered with Payments NZ is picked by name instead [49][48] |

The account sum [45]: pad bank, branch, base and suffix to 2, 4, 8 and 4 digits. The bank picks the weights: `08` D, `25` F, `31` X, which always passes, the other listed banks A, or B when the base is 00990000 or more. Example 3 of the specification uses G for `26`. Multiply each digit by its weight and add. For E and G add the two digits of each product, twice. The sum divided by 11, or by 10 for F and G, leaves nothing. Branches are in the register of Payments NZ, which changes monthly [46]. A wrong sum is not handed over, like an IBAN.

ASB's scanner reads only codes that ASB made, to approve a payment consent [48]. QR payments in shops go through accredited open banking providers [50].

### India

A UPI code holds a link, `upi://pay?pa=...&pn=...&am=...&cu=INR`, from the UPI linking specification of NPCI, version 1.6 of November 2017, the newest public one found [53].

| Field | Says | Rule [53] |
|---|---|---|
| `pa` | Payee address (VPA) | Required |
| `pn` | Payee name | Required |
| `am` | Amount | Without it the person types the amount |
| `cu` | Currency | Only `INR` |
| `tr` | Bill or order number | Required for shops |
| `tn` | Note | |
| `mc` | Merchant category | Passed on as it is |
| `mode`, `orgid`, `sign` | How the link came, who made it, its signature | `sign` is last. A wrong signature is refused, a missing one warned about |

| Phone | Way | How sure |
|---|---|---|
| Android | The link as a view intent with no app named. The system asks which UPI app [54][55] | Sure |
| iPhone | Which app takes `upi://` is undefined when several claim it [57]. Each app has its own scheme, such as `gpay://upi/pay` [58]. So Caboose shows the code from the bill large, and the person scans it with the camera or the UPI app | Sure for the rule, likely for the camera [10] |

NPCI's specification names apps like Caboose: a utility may scan a code and launch the link [53]. Rules for codes from pictures: 2,000 rupees for shops that are not verified, none for international payments since April 2025 [56][25]: likely, the circulars did not open.

**Caboose never builds a UPI link from a VPA printed on a bill.** A built link has no signature, so the UPI app warns, it counts as an unverified intent that may be refused, and a misread or planted VPA goes straight to payment [53][56]. Such a VPA is shown as text to copy, marked **Compare**.

### Test vectors

| Kind | Sample | Result |
|---|---|---|
| New Zealand, algorithm A | `01-902-0068389-00` [45] | Right |
| New Zealand, algorithm D | `08-6523-1954512-001` [45] | Right |
| New Zealand, algorithm G | `26-2600-0320871-032` [45] | Right |
| New Zealand, misread | `01-902-0068388-00` | Wrong |
| Luhn, as MOD10V01 | `79927398713` [51], and `79927398710` | Right, wrong |
| A biller code in print | `75556`, the Australian Taxation Office [52] | Digits |
| UPI | `gpay://upi/pay?pa=merchant%40pspbank&pn=MyNameHere&tr=15330175804633937&tn=Test%20deposit%2015330175804633937%20DH0490&am=5000&cu=INR&mc=621` with `gpay://` made `upi://` [58] | Read, handed over unchanged |

## Without Gini

Gini Pay Connect opens a German bank app with the transfer filled in, on iPhone too, because each bank app registers a link with Gini under contract [62]. What open standards give without a contract:

| Way | Today | Needs | How sure |
|---|---|---|---|
| EPC code in a shared picture | What Caboose does. Sparkasse and ING take an upload or a photo in the app [13][59]. DKB takes a share [1] | Nothing | Sure |
| SEPA Request-to-Pay | Rulebook 4.0 in force since 5 October 2025. Three participants and four providers in June 2026, for shops, invoices and collections. No German bank offering it to consumers found [60] | Joining the scheme as a participant, with homologation and its interfaces. A licence is not required, but a phone app cannot send a request to its own user outside the scheme | Sure for the state, likely for joining |
| Payment initiation under PSD2 | A licensed service [32], in Germany a permit of BaFin [61] | Its own licence or a licensed provider | Sure |
| Bank links or URL schemes with transfer fields | None documented by Sparkasse, Volksbank, DKB, ING, N26, Commerzbank or Deutsche Bank. Gini's route is the bank's link registered with Gini [62] | A contract with each bank or with Gini | Not found |
| `bank://` of BezahlCode | [Dead in practice](#links-of-the-form-bank) | | Likely |
| Android intent filters for EPC content | No German bank app found that declares one. Gini's SDK tells bank apps to take shared pictures and PDFs [62]. The Czech library opens apps with a SPAYD type, EPC is future work [18] | | Not found |

**Verdict.** With no contract and no licence: the payment picture, the original bill shared or opened in the bank app, and copying. With a licensed partner: payment initiation, or Gini's links. To watch: SEPA Request-to-Pay reaching consumers through the EPC directory and the providers planned for 2027 [60], Wero, whose request to pay is between people only today [63], PSD3 and the payment services regulation, adopted by Parliament on 15 December 2026 [64], and any German bank that documents a share target.

## Screens

The card is drawn by the app, not through [`ui_show`](../architecture/generative-ui.md), so a model cannot make one or change a number. `bill_read` tells the model only that the card is shown. The tool is always in the tool block, so the prompt prefix stays the same.

| Moment | Words |
|---|---|
| Plus menu | **Scan a bill or letter**. One entry, because a notice of a fine is both and nobody should have to sort it first |
| Camera | "Caboose tells which one it is. For a bill, the code is enough." |
| A PDF or picture is shared with Caboose and holds a payment code | The card appears by itself. Nothing is sent |
| Card | "Pay Musterstrom GmbH", the amount large, account, reference, "Due 28 December". Button **Open in my bank app**. Below: **Copy details**, **Remind me**, **Show the code** |
| Card, payee and account not kept yet | "Keep Musterstrom and this account for next time?" **Keep**, **Not now**. One line, once per bill |
| Some fields need a look | "Compare the amber lines with your bill." Button **They match**, then the first one |
| First time, Android | "Which app is your bank?" Apps that take pictures, known banks first. "You can change this in Settings." |
| First time, iPhone | "Pick your bank app in the next list. If it is missing, tap Save Image and open the picture in your bank app." |
| Before leaving | "Your bank app shows the transfer. Check it there. Only you can send it." |
| Back in Caboose | "Did you pay it?" **Not yet**, **Paid**. Under them the small action **It did not work** |
| Paid | "Noted as paid on 14 December. The bill is filed in this chat." |
| Not yet | "Remind you on 26 December?" **Remind me**, **No** |
| Reminder | "Water works, 84.20 EUR, due on 28 December". On a locked phone "Reminder". A medical bill, or one of Your health while its lock is on, is "A bill is due on 28 December" |

| Fault | Words |
|---|---|
| Nothing to pay found | "I found no payment details. Take the photo again, or share the PDF." |
| Check sum wrong | "The account number was not read correctly. Type it from the bill." |
| Several codes | "This page has two payments. Which one?" |
| Details are missing and the server cannot be reached | "Some details were not found, and your server does not answer. Try again later, or type them from the bill." |
| Details are missing and no server is set up | "Some details were not found. Type them from the bill." There is no **Try again** |
| The paper does not say clearly which currency it is | "The bill does not say clearly which currency this is. Which one is it?" with the ones it can be. The amount has no currency until then |
| A space in the sum can part two numbers, such as "2 250,00" | "The numbers on the bill can be read in two ways. How much is it?" with both sums. When the lines of the bill add up to one of them, that one counts and nothing is asked. Nor is anything asked where the paper is in a language or currency that writes thousands so, such as French or Swedish, or at words that name what is to pay, such as "Rechnungsbetrag": it is one number there, and the person compares it. No code and no copying until then |
| No account for a bank transfer, as on many bills in pounds or dollars | "No account for a bank transfer was found. Pay it the way the bill says, or type the account." **I paid it**, **Remind me**. No code |
| Bank app did not take it | **It did not work**, then the next way, **Send the original bill**, **Save picture**, **Copy details**. On Android also "Caboose will try another way first next time." when there is one |
| Bank app was removed | "Your bank app is gone. Pick another one." |
| Already paid | "You marked this bill as paid on 3 December." |
| Credit note or direct debit | "This bill says the money is collected by itself. You may not need to pay." |

Reminders use the alarm path of the [timetable](../architecture/scheduling.md) on Android and a local notification on iPhone. A temporary chat files and remembers nothing.

## Paid in one place

A bill can be in Your bills and on a card in a chat. It is paid in both or in neither. Your bills has the say: a card asks it whenever it is shown (`BillPaid`), and nothing is copied onto the card.

| Paid here | Your bills | The card | Timetable, Your turn, widget, Live, morning notice | Reminder of the card |
|---|---|---|---|---|
| Page of the bill, **All paid**, the row or notice of Your bills, a chat, a mail or a statement | Paid | "Paid 14 Dec, you said. Noted in Your bills." | No row | Quiet |
| The card, or its row | Paid. A smaller sum is a part, and the rest stays open | "Noted as paid on 14 December." | No row, or the rest | Quiet |
| The card, before the bill came to Your bills | Paid on the day of the card, once the bill is there | As before | No row | Quiet |
| **Undo** or **Not paid after all**, in either place | Open | Open | One row | Back, when its time is still to come |
| **Not a bill** or **I sent this invoice** in Your bills, or **Not a bill** on the card | Gone | "Not a bill, as you said." or "You sent this invoice, so there is nothing to pay.", with **Undo** and no payment | No row | Quiet |

- One bill has one row. While Your bills shows it, the card has none.
- A card is of a bill when it notes the paper in Your bills, when both come from the very same file, or when sender, sum, day to pay by and the number of the bill itself are all there and the same, with no other account or currency. A customer or contract number alone is no number of a bill: two contracts can share it. When two bills fit, or one of these is missing, both stay open: two phones of one family can cost the same on the same day, and a bill that is hidden by mistake is worse than one that is shown twice.
- A reminder of the sender that comes after the payment opens the bill again, also on the card.
- **Not paid after all** is on every paid card. A receipt can be matched to the wrong bill, and a closed Your bills takes nothing back: then the card alone is open again, with its row and its reminder.
- The notice of a bill says **I paid it** on Android, not **Done**, which can mean "seen". The notice on iPhone has no button.
- **Undo** on such a card brings the bill back in both places. A bill whose paper was taken out of Your bills comes back there too, unless Your bills is closed: then the card alone is open again.
- What was said on the card counts as long as Your bills has no bill of it. A paper that was only taken out closes no card while another paper of the same bill is in Your bills: the bill there decides.
- One **Undo** takes back all that closed the card.
- A paid card has the name of the payee as its title, without "Pay".
- A card with a sum in another currency than its bill pays only itself. A temporary chat tells Your bills nothing.

The cases are in `android/app/src/test/resources/bills-paid.json`, for both apps.

## Checks against fraud

One line above the button, once, without red unless two facts disagree. Criminals change the account on real bills, also inside codes [30].

| Seen | Words | Button |
|---|---|---|
| Code and printed account or amount differ | "The code and the print do not match. The code says account ...606, the bill says ...789." Red | Hidden until one is picked |
| A code whose sum or account is not the one on the card, after a correction or a pick from several | The payment is made from what the card says, and the code as printed is not handed over | Stays |
| The rules and the model read another amount on a bill in a folder | The bill stands under **Have a look**, and its page says that the two totals differ. Two that agree are not asked about, see [Your bills](bills-folder.md) | Stays |
| Other account than on the last bill of a kept payee | "New account. Last time it ended in 606. Call them on a number you already have." Amber | Stays |
| Account in another country than the sender's address | "This account is in France, the sender is in Germany. That can be right." Plain | Stays |
| First bill of a sender, or a payee never kept | Nothing | Stays |

Euro area banks must compare name and account since 9 October 2025, others in the EU from 9 July 2027 [31]. So the payee is handed over exactly as printed, and the card adds: "Your bank checks the name. Stop if it warns you."

## Law and stores

| Line | Kept by |
|---|---|
| In the EU, starting a payment order on an account at a bank is a licensed service [32]. One reading of the German supervisor: without access to the account it is none [33] | No bank sign-in, no order sent, no money held, no fee per payment. This is not legal advice |
| Google Play: every app fills in the financial features form [34] | Update it before release |
| Apple 3.2.1(viii) and 5.1.1(ix): money management and banking come from the institution itself [35] | Review notes say that the app fills in a form and the bank pays. A refusal is possible |
| Claims | Never "paid" by itself, never "safe", never a bank's logo in the app |

## Build

**First version**: EPC, BezahlCode, Swiss and payme codes, and [bills with only words](#bills-without-a-code), as a PDF or a photo. Payment picture, payme link, copying, "Did you pay it?", reminder, account changed, code against print. Built on both phones. It needs no server for a bill with a code, except to read a day to pay by that the rules did not find in its words: a code holds none. Then the server gets the words and may add that day only, shown as "From the letter".

**Built on 18 December 2026**: [Australia, New Zealand and India](#australia-new-zealand-and-india) on Android and iPhone. The New Zealand account number is checked with the Inland Revenue sum and a wrong sum is not handed over. New Zealand and Australian cards copy the fields in the order the bank app asks, each field on its own and all together with **Copy details**, and offer no bank button. Every copyable row has a small **Copy** button at its end, at least 48 dp or 44 pt and under the value at the largest text, with an accessibility label such as **Copy account**. A tap shows **Copied** on that row for 2 seconds, and the copied amount is the plain number. A BPAY reference is marked **Compare with the bill**. A UPI code from a bill is handed over unchanged, as a view intent with the chooser on Android and as a shared code picture on iPhone; no UPI link is made from a printed VPA. The model instructions learn the new fields and stay fixed text. New Zealand and Australian payees are kept once like others. Both phones share the cases in `bills.json`, including the Inland Revenue examples and a one-digit-changed failure for each.

**Decided on 14 December 2026**: bills without a code belong to the first version, and Caboose keeps a list of payees and accounts on the phone. Germany and the euro code come first. A bank app read the payment picture on a real phone.

**Decided on 18 December 2026**: a bill from a payee and account that are not kept yet asks once on its card, "Keep Musterstrom and this account for next time?" with **Keep** and **Not now**. Keep stores the payee and account on the phone. Not now stores nothing and does not ask again on that card. The next bill from that payee asks again. The account-changed warning and the Kept payees list use only kept payees. Payees already stored before this change stay kept, with no question. Both apps follow the same rules and words.

**Before that, one hour on two phones**: share the payment picture with the bank apps at hand and cancel there. This decides whether the picture or the original bill goes first.

| Later | Why later |
|---|---|
| SPAYD, the Polish code, UPN, HUB3, Pix | Same parts, one parser each |
| PAY by square | Packed with LZMA |

| Side | New | Uses |
|---|---|---|
| iPhone, `Bills/` | `BillCode.swift`, `BillCheck.swift`, `BillRead.swift`, `PaymentPicture.swift`, `BillStore.swift`, `UI/BillCard.swift`. No package: Vision reads, Core Image draws | `PageEye`, share extension |
| Both | `bills.json` in the shared test vectors | |

| Test | Sample |
|---|---|
| EPC, both versions | `DE71110220330123456789` with `RF18539007547034`, and `FR1420041010050500013M02606` [4] |
| Swiss | Examples 1 to 4 of Annex A, such as `CH4431999123000889012` with `210000000003139471430009017` [36] |
| payme | The link for `SK6807200002891987426353`, 8.59 EUR, due 30 April 2028 [5] |
| Misread | Each digit of each sample changed once must fail |
| Picture | The drawn code is decoded again and equals the fields, or nothing is handed over |

**Left out**: paying, bank sign-in, reading the account, standing orders, several bills at once, converting currencies, Gini, guessing a missing digit.

## Privacy page

`site/privacy/index.html` would gain these sentences when this ships:

- "When you scan a bill, Caboose reads the payment code on the phone. The words are read on the phone too. If something is missing then, the words of the bill go to your AI server, but not the picture."
- "When you tap Open in my bank app, the payee, account, amount and reference go to the app you pick. Caboose cannot see your account and does not learn whether you paid unless you say so."
- "When a bill is from a payee and account Caboose does not keep yet, it asks once whether to keep them. If you tap Keep, Caboose keeps the payee, account, amount, due date and what you said about paying, to warn you when an account changes. If you tap Not now, it keeps nothing for that payee. They stay on your phone and in a backup that you locked, until you delete the chat or remove the payee in Library."
- Camera: "and for bills you scan".

## Decisions

Decided by the owner on 18 December 2026.

| Question | Decision |
|---|---|
| Which bank apps and countries to test first? | Two German bank apps first, one of them a Sparkasse, then one bank app in Australia and one in New Zealand, which the owner can reach. The euro code comes first |
| May Caboose keep a list of payees and accounts on the phone? | Yes. When a bill's payee is not saved yet, Caboose asks once whether to keep it |
| Should we ask Gini for access? | Not yet. Only if the feature takes off and people ask for it |

## Sources

"Excerpt" means that only a search result showed the text, because the site refused the page.

| | Source | Date |
|---|---|---|
| 1 | [DKB, press release on photo transfer](https://www.dkb.de/presse/pressemitteilungen/pm-230809) | 9 August 2023 |
| 2 | [PostFinance, pay QR-bills](https://www.postfinance.ch/en/support/payments/invoices/pay-qr-bills.html) | undated |
| 3 | [Gini, photo payment](https://gini.net/en/products/payment/photopayment/) and [screenshot payment](https://gini.net/en/products/payment/screenshot-payments/) | undated |
| 4 | [EPC069-12 version 3.0](https://europeanpaymentscouncil.eu/sites/default/files/kb/file/2022-09/EPC069-12%20v3.0%20Quick%20Response%20Code%20-%20Guidelines%20to%20Enable%20the%20Data%20Capture%20for%20the%20Initiation%20of%20an%20SCT_0.pdf) | September 2022 |
| 5 | [Slovak Banking Association, Payment Link Standard 2.1](https://www.sbaonline.sk/wp-content/uploads/2020/06/Payment_Link_standard_2_1.pdf), in force 1 January 2027, 2.0 since 1 January 2026 | 9 November 2026 |
| 6 | [IT Finanzmagazin on Gini Pay Connect](https://www.it-finanzmagazin.de/gini-pay-payment-bank-bezahlen-119791/) | 21 April 2021 |
| 7 | [Gini Health API 5.0](https://health-api.gini.net/documentation/v5/) | undated |
| 8 | [IANA, URI schemes](https://www.iana.org/assignments/uri-schemes/uri-schemes.xhtml), [RFC 8905](https://www.rfc-editor.org/rfc/rfc8905.txt) | read; October 2020 |
| 9 | [T. Curdt, QR codes on Mac](https://torstencurdt.com/tech/posts/qr-barcode-automation/) | February 2026 |
| 10 | [Beebom, UPI in the iPhone camera](https://beebom.com/how-use-iphone-camera-app-make-upi-payments/) | 15 October 2025 |
| 11 | [payme.sk](https://www.payme.sk/en/) | undated |
| 12 | payme.sk, files for [iPhone](https://payme.sk/.well-known/apple-app-site-association) and [Android](https://payme.sk/.well-known/assetlinks.json) apps | read |
| 13 | [Sparkasse, photo transfer](https://www.sparkasse.de/pk/produkte/konten-und-karten/banking/ueberweisung/fotoueberweisung.html) | undated |
| 14 | [Gini on the VR app](https://gini.net/en/products/payment/photopayment/volksbank-raiffeisenbank-vr-banking-app/) | undated |
| 15 | [Bluewin, a QR code on your own phone](https://www.bluewin.ch/de/digital/wie-scanne-ich-einen-qr-code-der-auf-meinem-handy-ist-li.3115459) | 6 November 2026 |
| 16 | [Sparkasse Austria, George app](https://www.sparkasse.at/sgruppe/privatkunden/digitales-banking/apps/george-go-app) | undated |
| 17 | [Česká spořitelna, QR payments](https://www.csas.cz/en/george-help/george-business/transfers-and-orders/new-transfer/qr-payments) | undated |
| 18 | [Pay via bank app, open library](https://github.com/step-up-labs/pay-via-bank-app) | 13 July 2026 |
| 19 | [PKO, scan and pay](https://www.pkobp.pl/klient-indywidualny/aplikacja-iko-ipko/zeskanuj-i-zaplac) | undated |
| 20 | [Febelfin, transfer by QR code](https://febelfin.be/en/themes/digitalization-innovation/digital-payments-online-banking-for-enterprises/automatic-bank-transfer-via-qr-code-a-straightforward-sector-solution) | 15 May 2025 |
| 21 | [ABN AMRO, acceptgiro to end](https://www.abnamro.nl/en/commercialbanking/service-contact/acceptgiro-to-end.html) | undated, names the end of May 2023 |
| 22 | [Intesa Sanpaolo Slovenia, UPN](https://www.intesasanpaolobank.si/en/prebivalstvo/storitve-na-racunu/univerzalni-placilni-nalog-UPN.html) | undated |
| 23 | [Croatian banks, 2D barcode](https://www.hub.hr/sites/default/files/inline-files/2DBK_EUR_Uputa_1.pdf) | September 2022 |
| 24 | [Hungarian National Bank, qvik questions](https://mnb.hu/qvik/gyik) | undated |
| 25 | [Outlook Money on the NPCI circular](https://www.outlookmoney.com/banking/npci-bars-qr-share-pay-for-international-upi-transactions-for-p2m-payments) | April 2025 |
| 26 | [Central Bank of Brazil, user experience rules 7.4](https://www.bcb.gov.br/content/estabilidadefinanceira/pix/Regulamento_Pix/versoes_futuras/IV_RequisitosMinimosparaExperienciadoUsuario-versao7-4.pdf) | undated, excerpt |
| 27 | [Ask.gov.sg, paying a PayNow code on the same phone](https://ask.gov.sg/pa/questions/cm9ko6ez6005xdhoku14b604c) | undated, excerpt |
| 28 | [Vipps, scan an invoice](https://help.vippsmobilepay.com/en-NO/articles/how-do-i-scan-an-invoice) | undated |
| 29 | [Pay.UK, Request to Pay](https://www.wearepay.uk/what-we-do/overlay-services/request-to-pay/) | undated, excerpt |
| 30 | [Commerzbank, payment diversion](https://www.commerzbank.de/hilfe/sicherheit-onlinebanking/payment-diversion/) | undated |
| 31 | [European Central Bank, Instant Payments Regulation](https://www.ecb.europa.eu/paym/retail/instant_payments/html/instant_payments_regulation.en.html) | undated |
| 32 | [Directive (EU) 2015/2366, article 4, point 15](https://www.legislation.gov.uk/eudr/2015/2366/article/4) | 25 November 2015 |
| 33 | [PayTechLaw on the BaFin guidance](https://paytechlaw.com/en/lets-distinguish-technical-service-provider-or-payment-initiation-service/) | undated |
| 34 | [Google Play, financial features declaration](https://support.google.com/googleplay/android-developer/answer/13849271) | undated |
| 35 | [Apple, App Review Guidelines](https://developer.apple.com/app-store/review/guidelines/) | read |
| 36 | [SIX, QR-bill guidelines 2.3](https://www.six-group.com/dam/download/banking-services/standardization/qr-bill/ig-qr-bill-v2.3-en.pdf) | 20 November 2023 |
| 37 | [CommBank, how do I make a BPAY payment?](https://www.commbank.com.au/support/how-do-i-make-a-bpay-payment.html) | undated |
| 38 | [CommBank, how to use the CommBank app](https://www.commbank.com.au/content/dam/commbank-assets/support/docs/how-to-use-CommBank-app.pdf) | file of January 2025 |
| 39 | [CommBank, bill pay with your mobile phone camera](https://www.commbank.com.au/guidance/newsroom/bill-pay-with-mobile-phone-camera-201606.html) | 1 June 2016 |
| 40 | [Westpac, BPAY questions](https://www.westpac.com.au/business-banking/merchants-and-payments/manage/merchant-guides/bpay-faqs/) | undated |
| 41 | [Australian Payments Plus, BPAY CRN generator](https://www.auspayplus.com.au/solutions/bpay-crn-generator), and [BPAY questions](https://www.bpay.com.au/?p=980) for 2 to 20 digits | undated, the second an excerpt |
| 42 | [Tcl wiki, BPAY](https://wiki.tcl-lang.org/page/bpay) and the [bpay package](https://npmjs.com/package/bpay) | undated, excerpt |
| 43 | [Australian Payments Plus, NPP QR code standard](https://www.auspayplus.com.au/npp-qr-code-standard-gives-innovators-access-to-the-benefits-of-real-time-data-rich-payments) | 3 June 2019 |
| 44 | [Australian Payments Plus, PayTo questions](https://www.auspayplus.com.au/solutions/payto-faqs) | undated, excerpt |
| 45 | [Inland Revenue, payroll calculations and business rules 2027 to 2028, version 0.8, section 6](https://www.ird.govt.nz/-/media/project/ir/home/documents/digital-service-providers/software-providers/payroll-calculations-business-rules-specifications/payroll-calculations-and-business-rules-specification.pdf) | 9 December 2026 |
| 46 | [Payments NZ, bank branch register](https://www.paymentsnz.co.nz/resources/industry-registers/bank-branch-register/) | monthly |
| 47 | [ANZ, payments using ISO 20022 in New Zealand](https://www.anz.com/content/dam/anzcom/documents/pdf/corporate/transactive/resources/payment-using-iso20022-new-zealand.pdf) | undated, excerpt |
| 48 | ASB, [code and reference fields](https://www.asb.co.nz/help/what-information-goes-in-code-and-reference-fields.html), [pay someone](https://www.asb.co.nz/how-to/mobile-pay-someone.html), [a QR code for a payment consent](https://www.asb.co.nz/help/using-a-qr-code-to-set-up-an-ongoing-payment-consent.html) | undated, excerpts |
| 49 | [Kiwibank, Confirmation of Payee](https://kiwibank.co.nz/personal-banking/accounts/payments/confirmation-of-payee) | undated, excerpt |
| 50 | [Commerce Commission, changes in the payment system](https://www.comcom.govt.nz/assets/Uploads/Retail-Payment-System-Changes-in-payments-system-9-October-2025.pdf) | 9 October 2025, excerpt |
| 51 | [Luhn algorithm](https://en.wikipedia.org/wiki/Luhn_algorithm) | read |
| 52 | [Australian Taxation Office, pay with BPAY](https://www.ato.gov.au/individuals-and-families/paying-the-ato/how-to-pay/pay-with-bpay) | undated, excerpt |
| 53 | [NPCI, UPI linking specifications 1.6, draft](https://www.labnol.org/files/linking.pdf), a copy | November 2017 |
| 54 | [Google, Google Pay for in-app payments on Android, India](https://developers.google.com/pay/india/api/android/in-app-payments) | undated |
| 55 | [Android, QR scanner with UPI support](https://developer.android.com/about/versions/13/features/qrscanner) | undated |
| 56 | [TaxGuru on the NPCI circulars OC 76 and OC 76A](https://taxguru.in/finance/npci-circular-revision-transaction-limits-upi-merchants.html) | undated, excerpt |
| 57 | [Apple, defining a custom URL scheme](https://developer.apple.com/documentation/xcode/defining-a-custom-url-scheme-for-your-app) | undated |
| 58 | [Google, Google Pay for in-app payments on iOS, India](https://developers.google.com/pay/india/api/ios/in-app-payments) | undated |
| 59 | [ING, photo transfer](https://www.ing.de/wissen/fotoueberweisung/) | undated, excerpt |
| 60 | [EPC, status of payment schemes, ERPB/2026/003](https://www.ecb.europa.eu/paym/groups/erpb/shared/pdf/25th-ERPB%20meeting%20on%2018%20June%202026/Status_update_on_payment_and_payment-related_schemes.pdf), and [taking part](https://www.europeanpaymentscouncil.eu/what-we-do/be-involved) | 18 June 2026; the second undated, excerpt |
| 61 | [BaFin, payment services and PSD2](https://bafin.de/EN/Aufsicht/ZahlungsdienstePSD2/ZahlungsdienstePSD2_node_en.html) | 24 July 2020, excerpt |
| 62 | Gini, [Pay Connect](https://gini.atlassian.net/wiki/x/6ACb) and [open with](https://gini.atlassian.net/wiki/x/n4AgAQ) | undated, excerpts |
| 63 | [Sparkasse, Wero](https://www.sparkasse.de/wero) | undated, excerpt |
| 64 | [Stibbe on PSD3 and the PSR](https://www.stibbe.com/publications-and-insights/what-changes-now-that-the-european-parliament-has-adopted-psd3-and-the-psr) | December 2026, excerpt |

The platform rules are from Android's [Intent](https://developer.android.com/reference/android/content/Intent) and [package visibility](https://developer.android.com/training/package-visibility/declaring) pages and Apple's [universalLinksOnly](https://developer.apple.com/documentation/uikit/uiapplication/openexternalurloptionskey/universallinksonly) page.
