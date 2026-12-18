---
type: Design
title: Pay a bill
description: How a scanned or shared bill becomes a filled-in transfer in the person's own bank app, what each country and bank accepts, the checks, the screens with their words, the first version and the sources.
status: draft
tags: [design, bills, payments, qr, share]
---

# Pay a bill

Scan a bill, check one card, tap once, and the bank app shows the transfer filled in. The Android app has the first version: [Pay a bill](../usage/pay-a-bill.md) says how it works and [Bills](../architecture/bills.md) how it is built. The iPhone app has nothing of it yet. Sources were read on 14 December 2026.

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
| India | UPI code | `upi://pay` as it stands on the bill | Picks the app, enters the PIN | Likely. Codes from pictures have limits, for example 2,000 rupees for unverified shops [25] |
| Brazil | Pix code, boleto | The whole Pix code, copied | Pastes it at "Pix Copia e Cola", which the rules of the central bank ask of every app [26] | Likely |
| Singapore, Thailand | PayNow, PromptPay | The same code as a picture | Opens it from the gallery | Singapore: likely, the state explains it [27]. Thailand: not found |
| Sweden, Norway, Denmark | Giro number with OCR, KID or FI line | Copying | Scans the paper in the bank app or Vipps | Vipps scans bills: sure [28]. A way in for Swish or MobilePay from a bill: not found |
| United Kingdom | Sort code, account, reference | Copying | Types or pastes | No public code for bills found. Request to Pay is a service between companies and banks [29] |
| Australia | BPAY biller code and reference | Copying | Pastes | A way in from another app: not found |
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
| Account | Length for its country, then modulo 97 (ISO 13616) | The sum is wrong. It is then not handed over |
| Reference | RF: modulo 97 (ISO 11649). Swiss: modulo 10. Others: exact text | There is no check digit |
| Amount | One currency, two decimals, same as in the code | It comes only from words |
| Due date | A real date, not more than a year away | It is written as "14 days" |
| Payee | Same words in the code and on the page | It comes only from words |

A field from a code is marked **From the code**, a field with a right check sum **Number checks out**, every other one **Compare**, beside a cut-out of the bill. A check sum finds a misread digit. It does not say whose account it is.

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

## Screens

The card is drawn by the app, not through [`ui_show`](../architecture/generative-ui.md), so a model cannot make one or change a number. `bill_read` tells the model only that the card is shown. The tool is always in the tool block, so the prompt prefix stays the same.

| Moment | Words |
|---|---|
| Plus menu | **Scan a bill or letter**. One entry, because a notice of a fine is both and nobody should have to sort it first |
| Camera | "Caboose tells which one it is. For a bill, the code is enough." |
| A PDF or picture is shared with Caboose and holds a payment code | The card appears by itself. Nothing is sent |
| Card | "Pay Musterstrom GmbH", the amount large, account, reference, "Due 28 December". Button **Open in my bank app**. Below: **Copy details**, **Remind me**, **Show the code** |
| Some fields need a look | "Compare the amber lines with your bill." Button **They match**, then the first one |
| First time, Android | "Which app is your bank?" Apps that take pictures, known banks first. "You can change this in Settings." |
| First time, iPhone | "Pick your bank app in the next list. If it is missing, tap Save Image and open the picture in your bank app." |
| Before leaving | "Your bank app shows the transfer. Check it there. Only you can send it." |
| Back in Caboose | "Did you pay it?" **Paid**, **Not yet** |
| Paid | "Noted as paid on 14 December. The bill is filed in this chat." |
| Not yet | "Remind you on 26 December?" **Remind me**, **No** |
| Reminder | "A bill is due on 28 December." It names nobody and no amount |

| Fault | Words |
|---|---|
| Nothing to pay found | "I found no payment details. Take the photo again, or share the PDF." |
| Check sum wrong | "The account number was not read correctly. Type it from the bill." |
| Several codes | "This page has two payments. Which one?" |
| Server cannot be reached | "There is no code on this bill, and your server is needed to read it. Try again later, or type the details." |
| Bank app did not take it | "Did your bank app open with the details?" **No**, then the next way, **Send the original bill**, **Save picture**, **Copy details** |
| Bank app was removed | "Your bank app is gone. Pick another one." |
| Already paid | "You marked this bill as paid on 3 December." |
| Credit note or direct debit | "This bill says the money is collected by itself. You may not need to pay." |

Reminders use the alarm path of the [timetable](../architecture/scheduling.md) on Android and a local notification on iPhone. A temporary chat files and remembers nothing.

## Checks against fraud

One line above the button, once, without red unless two facts disagree. Criminals change the account on real bills, also inside codes [30].

| Seen | Words | Button |
|---|---|---|
| Code and printed account or amount differ | "The code and the print do not match. The code says account ...606, the bill says ...789." Red | Hidden until one is picked |
| Other account than on the last bill of this sender | "New account. Last time it ended in 606. Call them on a number you already have." Amber | Stays |
| Account in another country than the sender's address | "This account is in France, the sender is in Germany. That can be right." Plain | Stays |
| First bill of a sender | Nothing | Stays |

Euro area banks must compare name and account since 9 October 2025, others in the EU from 9 July 2027 [31]. So the payee is handed over exactly as printed, and the card adds: "Your bank checks the name. Stop if it warns you."

## Law and stores

| Line | Kept by |
|---|---|
| In the EU, starting a payment order on an account at a bank is a licensed service [32]. One reading of the German supervisor: without access to the account it is none [33] | No bank sign-in, no order sent, no money held, no fee per payment. This is not legal advice |
| Google Play: every app fills in the financial features form [34] | Update it before release |
| Apple 3.2.1(viii) and 5.1.1(ix): money management and banking come from the institution itself [35] | Review notes say that the app fills in a form and the bank pays. A refusal is possible |
| Claims | Never "paid" by itself, never "safe", never a bank's logo in the app |

## Build

**First version**: EPC, BezahlCode, Swiss and payme codes, and [bills with only words](#bills-without-a-code), as a PDF or a photo. Payment picture, payme link, copying, "Did you pay it?", reminder, account changed, code against print. Built on Android, open on iPhone. It needs no server for a bill with a code.

**Decided on 14 December 2026**: bills without a code belong to the first version, and Caboose keeps a list of payees and accounts on the phone. Germany and the euro code come first. N26 read the payment picture on a real phone.

**Before that, one hour on two phones**: share the payment picture with the bank apps at hand and cancel there. This decides whether the picture or the original bill goes first.

| Later | Why later |
|---|---|
| SPAYD, the Polish code, UPN, HUB3, Pix, UPI | Same parts, one parser each |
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
- "Caboose keeps the payee, account, amount, due date and what you said about paying, to warn you when an account changes. They stay on your phone and in a backup that you locked, until you delete the chat or delete them in Library."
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

The platform rules are from Android's [Intent](https://developer.android.com/reference/android/content/Intent) and [package visibility](https://developer.android.com/training/package-visibility/declaring) pages and Apple's [universalLinksOnly](https://developer.apple.com/documentation/uikit/uiapplication/openexternalurloptionskey/universallinksonly) page.
