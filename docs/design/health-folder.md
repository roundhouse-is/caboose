---
type: Design
title: A folder for your health
description: A discovery for a folder made for one person's medicines, repeat orders, practice, appointments, letters and results, with what Apple Health, Health Connect and the two stores allow, health data law, where medical device rules start, reading lab papers, reading a practice's website politely, how a repeat is ordered by country, what Germany's E-Rezept allows an app, the flows, what stays on the phone, lock, export and delete, options, a phased plan, risks and open questions.
status: draft
tags: [design, folder, health, privacy, reminders, regulation]
---

# A folder for your health

A discovery, not a build spec. The owner forgets to order a repeat prescription at the practice in time, and keeps letters and results in many places. Caboose already has [folders](dossiers.md) that gather mails and papers around one matter, and [Your turn](actions.md) that gathers what the person has to do. This page asks what a folder made for one person's health would be, and what stands in its way. Sources were read on 17 December 2026 and are listed at the end. Every person, practice, medicine and value here is invented.

Mock: `design/mocks/health-folder.html`, light and dark, at the normal and the largest text size.

## Recommendation

**A health folder is a folder that the person starts with one tap, with four parts of its own: medicines with repeat orders, the practice, appointments, and results. It stays a record keeper and a reminder: it shows what the papers say and never says what they mean.**

| | What | Why first |
|---|---|---|
| Phase 1 | Start by a tap. Papers, letters and mail in. Medicines with the day to order, in Your turn, and the order as a draft the person sends the practice's way. In Germany, then a step to redeem the E-Rezept in the app the person uses. Doctors and the practice. Lock, share as PDF, delete | Solves the owner's real miss, the late repeat order, with what is built: folders, reminders, Your turn, reading a paper. Nothing in it reads or judges a value |
| Phase 2 | The practice's notices from its own website, once a day. Appointments and check-ups due | One more source, with its own checks. It changes only when a reminder comes, and only earlier |
| Phase 3 | Results read from papers, each value confirmed by the person, and a view over time with each lab's own range | The hard part: misread numbers and the line to a medical device. Only after phases 1 and 2 show the reading is trusted |
| Phase 4 | Health Connect and Apple Health, read only: medicines, results and clinical records where offered | Store declarations and, on Android, a store policy for medical records that Google says is still being written [4] |
| Not planned | Telling what a value means, flags of its own, which specialist fits a complaint | That is where software becomes a medical device [9][10][12] |
| Not planned | Reading or sending an E-Rezept inside Caboose | German law opens it only to the gematik app, insurers, pharmacies and approved platforms [29] |

## Who it is for

One adult who looks after their own health papers on their own phone, often with one or two long-term medicines and a condition that needs a test once or twice a year. Also someone who keeps papers for a parent, though a folder for another person raises questions of its own (see [Open questions](#open-questions)). It is not for doctors, and it is not a way to talk to the practice.

## What exists today

Checked in the code on 17 December 2026.

| Piece | Android | iPhone | Use for health |
|---|---|---|---|
| A folder with entries, papers and mails | `folders/Folder.kt`, entry kinds event, deadline, appointment, step, number, person, money, question | `Folders/Folder.swift` | The store. A medicine, a result and a notice are new kinds of entry, each with its source and sentence, as [Truth](dossiers.md#truth) requires |
| Starting in three steps | `ui/FolderStart.kt` | `UI/FolderMany.swift` | Step 1 gets **Your health** as a tap, step 2 its own sources, see [Starting](#starting-one) |
| A day view by kind | `folders/FolderTrip.kt`, `ui/TripPage.kt` | `Folders/FolderTrip.swift` | The precedent for a folder that looks different by what it holds. A trip is found from its entries; health is chosen, see [Options](#how-a-health-folder-is-told-apart) |
| Reminders | `remind/Reminders.kt`, `folders/FolderRemind.kt` | `Folders/FolderRemind.swift`, `Folders/FolderBell.swift` | The repeat order is a dated step with two reminders |
| Your turn | `actions/ActionRules.kt`, kinds `folder_step`, `reminder`, and others | `Actions/ActionRules.swift` | A medicine to order is a `folder_step`. No new kind is needed |
| Reading a paper | `scan/PaperRead.kt` asks the server about the page | `Bills/BillEye.swift` reads text on the phone with Vision first | Results need two readings that agree, see [Reading lab papers](#reading-lab-papers) |
| Reading a web page | `agent/Web.kt`, size cap, own User-Agent | `Agent/Web.swift`, `Agent/WebPages.swift` | The practice page. No robots rules and no conditional requests today |
| Lock | Nothing: no `BiometricPrompt` anywhere | Nothing: no `LocalAuthentication` anywhere | New |
| Backup | Folders only in a locked backup ([Storage](../architecture/storage.md)) | The same | Keeps working |
| Filing in a drive | `folders/FolderFiling.kt`, Google Drive after a yes | Not built | Off for a health folder, see [Storage](#what-stays-on-the-phone) |
| Apple Health, Health Connect | Nothing | Nothing | New, phase 4 |

## The challenges, from public sources

### Apple Health on iPhone

| Fact | Meaning for Caboose | Source |
|---|---|---|
| Clinical records come as `HKClinicalRecord` with the FHIR text inside. They are read only and need their own entitlement, a usage text and their own permission per type | Read only; Caboose never writes a record. A row for them shows only where `supportsHealthRecords` says yes | [1] |
| Health Records on iPhone is offered in the US, the UK and Canada | Elsewhere the row is not there | [2] (support page not opened, launch news 2020) |
| A Medications API, `HKUserAnnotatedMedication`, since iOS 26, with permission for each medicine | The person's own medicine list from Health could fill the folder. Whether a third party may write to it was not confirmed | [3] |
| An app is never told whether reading was refused: a refusal looks like no data | "Nothing found in Apple Health" must not say "you said no" | [1] |
| Protected data cannot be read while the iPhone is locked | Reading happens when the app is open, not in a background task | [1] |

### Health Connect on Android

| Fact | Meaning | Source |
|---|---|---|
| Medical records are FHIR R4 in Health Connect, read and written by apps, with a permission per group: lab results, medicines, conditions, vaccines, visits, practitioner details and others | Phase 4 can read lab results and medicines as FHIR, with their codes and units, which is safer than reading a photo | [4][5] |
| The API is marked experimental, and "the Play Policy for Medical Records access is still being developed" | Not before it is stable and the policy is published | [4] |
| An app reads 30 days back from the first grant, unless it has the history permission. Background reads need their own permission | Ask for history only when the person turns it on; read when the app is open | [6] |

### What the stores ask

| Store | Rule | Source |
|---|---|---|
| Google Play | Health permissions need a clear benefit in an approved use, the least data, a privacy policy reachable from the app and the listing, a justification for each permission. No selling, no ads, no use for credit, insurance or jobs | [7] |
| Google Play | Every app fills in a health apps declaration in the Console. A health app that is not a medical device says so in its description and tells people to see a professional | [8][9] |
| App Store 1.4.1 | Medical apps get more scrutiny, must show data and method behind any claim of accuracy, and should remind people to check with a doctor | [10] |
| App Store 5.1.2(vi), 5.1.3 | Health data, from HealthKit or elsewhere, not for ads or data mining. **No personal health information stored in iCloud.** No false data written to HealthKit | [10] |

The iCloud rule matters: the [folder filing](dossiers.md#filed-in-the-persons-drive) to iCloud Drive is not offered for a health folder on iPhone.

### Health data and the law in the EU and UK

| Point | What it says | Source |
|---|---|---|
| Health data is special | GDPR Article 9: data about health, including results, may only be processed under narrow conditions such as explicit consent. The ICO counts test results as health data | [11][12] |
| A person's own records | GDPR does not apply to a person for purely personal or household activity. It still applies to those who "provide the means" for it | [13] |
| Who is a controller | The EDPB: a controller does not need access to the data; deciding purposes and means is enough | [14] |

For Caboose this reads as: the person keeping their own folder is in the household exemption. The publisher of the app designs where data goes, so it cannot assume it has no duty, even though it never receives anything. What keeps the duty small is real: no server of ours, no analytics, no crash report with text, data only to a server the person chose, delete that deletes. The privacy page says so in plain words, and the store forms match it. A lawyer should read this before a store release; no source settles it for an app whose publisher never receives the data.

The person's own model server receives the words of letters they add. That is the person's choice of server, which Caboose trusts with private text (see [What stays on the phone](#what-stays-on-the-phone)), but for a hosted service it means a third party reads health letters. The start says so once, by name.

### Where a medical device starts

| Place | Not a device | A device, or likely |
|---|---|---|
| EU, MDCG 2019-11 rev. 1 (June 2025) | Software whose action is limited to storage, archival, communication, "simple search" or lossless compression. A health record that replaces a paper file | Software that processes, analyses or interprets medical information for a medical purpose, or "alters the representation of data for a medical purpose". Software that analyses lab values falls under the IVDR side [15] |
| UK, MHRA guidance (1 July 2023) | Booking, requesting a prescription, a patient record that replaces a paper file. Decision support that only reproduces a paper, or offers only "referral advice (e.g. see your GP)". Calculators whose result is easy to check | Software that influences treatment or "results in a diagnosis or prognosis". Disclaimers do not help when claims are made elsewhere [16] |
| US, FD&C Act 520(o)(1)(D) | Transferring, storing, converting formats or displaying clinical laboratory results | Unless the function is intended to "interpret or analyze" them [17] |
| US, FDA examples (2022) | Enforcement discretion for medicine reminders the user sets, and for tracking and trending readings to share with a doctor | [18] |
| US, FDA General Wellness and CDS guidance, both January 2026 | Updated; their changes were not read in detail | [19][20] |

So the safe side is: keep, show, convert units by a fixed rule that the person can check, and remind. The other side is: say high or low by Caboose's own judgement, say what a value means, warn of a disease, suggest a dose, or pick a specialist from a complaint. The words matter as much as the code: the store text, the screens and the onboarding make the intended purpose [16]. No "monitor your condition", "spot problems early" or "know when something is wrong".

### Reading lab papers

| Trap | Example | Rule |
|---|---|---|
| Units | HbA1c in % or mmol/mol; glucose in mmol/L or mg/dL | A value without a unit read from the paper is not kept in a trend |
| Conversions | 5.9 % is 41 mmol/mol by the IFCC formula | Only a short fixed table of analytes with a published formula. The original stays beside it and the point is marked |
| Ranges | One lab says 20 to 41, another 20 to 42 | Each value keeps its own lab's range. No shared band is drawn |
| The lab's own flag | "H" printed by the lab | Shown as printed, in words: "The lab marked it H". Caboose adds no flag |
| Misread digits | A decimal point lost in a photo: 5.2 read as 52 | Two readings must agree sign by sign: the phone's text reader and the server. Else **Compare**. A preprint found that a low-resolution scan kept 89 % of characters right but misread a third of lab values [21] |
| Dates | 09/12/2026 is 9 December or 12 September | The country of the lab and the other dates on the paper decide; else **Compare** |
| "<5.0", "not detected" | A limit, not a number | Kept as words, never drawn as a point |
| The same test, other names | "HbA1c", "Glycated haemoglobin" | A small table of names, and the person's yes when a name is new. LOINC codes when they come from Health Connect or Apple Health [5] |

Models are good but not exact at this: a study had a general model get 91 % of fields right from medical reports [22]. One wrong value in ten is too many for a trend, so nothing goes into a trend before the person says it is right, with the place on the paper shown beside it.

### Reading a practice's website politely

| Point | Rule | Source |
|---|---|---|
| Is it a crawler? | One page, one person, once a day, is closer to a person looking than to a crawler. Caboose still keeps robots rules: a page they forbid is not read | [23] |
| robots.txt | Cached a day at most. A 4xx answer means allowed, a 5xx or no answer means not now | [23] |
| How often | Once a day, at a random minute in the morning, and when the folder is opened after more than 12 hours. Never more | |
| Unchanged pages | A conditional request with the ETag or the date it last changed. An unchanged page costs nothing and is not sent to the server | [24] |
| Which page | The one the person confirmed at the start: the practice's own news or opening hours page. Caboose follows no other link by itself | |
| Pages change | A new address, a page gone or one that no longer has dates: the part says "Could not read the practice page since Tuesday" in amber, keeps the last notices, and offers **Change the page** | |
| What is read | The model returns notices only with the sentence they come from, checked as in [Truth](dossiers.md#truth). A page is data from strangers, so it changes no step or medicine | |

### Repeat orders

The NHS says to order "up to 5 working days" before the medicine is needed, and the NHS App says a prescription is usually ready in 3 to 5 days [25][26]. Practices publish their own times and their closures. Neither page names bank holidays.

### A wrong reminder, a misread value

| Wrong | Harm | How it is kept small |
|---|---|---|
| A reminder too early | A day of nuisance | Accepted. The app always rounds toward early |
| A reminder too late, or none | Days without a medicine | Two reminders per order; a notice can move one earlier but never later and never cancel one; a reminder ends only with **I ordered** or **Done**; the days a practice needs default to 5 working days when the practice says nothing |
| A misread value | A wrong trend, a wrong worry or comfort | Two readings that agree, the person's yes, the place on the paper always one tap away, no judgement of the value |
| A wrong notice from the website | A wasted trip, or an order missed | A quote with every notice, **Open the page**, **Not right**. Only moves reminders earlier |
| A wrong medicine or dose read from a letter | The order reminder for the wrong thing | A medicine is kept only after the person's yes. The folder never tells anyone what to take |

## Design

### How a health folder is told apart

| | A. A folder like any other | B. A kind chosen by a tap (recommended) | C. A Health place of its own |
|---|---|---|---|
| What it is | Letters and results go into a normal folder. No medicines, no notices | **Your health** on step 1 of New folder. The same folder, with four parts of its own | A tab or a screen beside Library and the Timetable |
| Fits the rules | Yes, but the late order is not solved | A tap, never guessed. Like a trip, but chosen, because health is private and a guess could be wrong in both ways | A new place to learn, and a tab moved, as in [Your turn](actions.md#where-it-lives) |
| Cost | Nothing | New parts on the page and its own sources | A screen of its own and its own way in |
| Many people | Many folders | One per person. A second one is for someone else | One |

Why B: it costs least that solves the miss, and the person already knows folders. A, kept for anything that is not a health folder, still works: a hospital letter can go into any folder.

### Starting one

| Step | What is asked | Made for the person |
|---|---|---|
| 1 | The line, as for any folder, and under it **Your health**, one tap | |
| 2 | Where to look: each mailbox, **Photos and files**, and, in phase 4, **Health Connect** or **Apple Health**. Then **Your practice**: a name | Mail on, Photos and files on. Health switches off until turned on, which opens the system's own permission screen |
| 3 | How far back, as before | The last 2 years: a repeat prescription and a yearly test lie further back than a repair |

**Your practice** is a name. Caboose searches for it, shows the top three with their address, and the person taps theirs. Then it shows the news page it found, with **Use this page** or **Not this page**. Nobody types a web address. Without a web search the field takes an address, or is skipped.

At the end one line says what goes where: "Letters and photos you add are read by your server, Example AI. Everything else stays on this phone." Then **Lock this folder?** with **Lock it** and **Not now**.

### The page

| Part, from the top | Holds | Hidden when |
|---|---|---|
| **Your turn** | The nearest step: an order, an appointment to book, a paper to check | Nothing waits |
| **Medicines** | Each medicine with its dose and when the next order is due | None yet: one line "Add a medicine from a prescription, a photo or by hand" |
| **The practice** | Its name, the newest notice, how fresh it is | No practice given |
| **Appointments** | The next one, then check-ups due | None |
| **Results** | One row per test, with the newest value and the count. Phase 3 | None, or before phase 3 |
| **People** | The GP, preferred doctors, specialists from letters, the pharmacy | None |
| **Papers**, **Mails**, Not sure about | As in any folder | As before |

The two sentences on top of other folders are left out. A summary of someone's health written by a model is the first step to an interpretation; the page draws only from entries.

### Medicines and the repeat order

A medicine is an entry with its name, strength, dose a day, the size of the last pack, the day it began, and the days the practice needs. It comes from a prescription paper, a letter, the repeat slip, Apple Health or Health Connect, or by hand. Each field shows its source and can be put right; the person's value wins for good.

| Step | Rule |
|---|---|
| Runs out | The day the pack began, plus the tablets divided by the dose, minus one day. **Pill count** puts in today's count instead |
| Order by | Runs out, minus the days the practice needs, counted in working days, minus the days the practice is closed in between |
| Reminders | One three working days before **Order by**, and one on the day at 09:00. On a locked screen: "Reminder from Caboose" |
| In Your turn | A `folder_step` "Order Ramipril", by the order day, with **Done** and **Later**, as any step |
| **Order now** | Shows the order, drafted, and opens the way the practice takes it: its app or web form, a phone call with the words ready, or a mail only where the practice takes mail. The person sends it. See [Ordering a repeat, by country](#ordering-a-repeat-by-country) |
| **I ordered** | The step becomes "Collect Ramipril", due when the practice said it is ready. In Germany it is "Redeem Ramipril", see [E-Rezept in Germany](#e-rezept-in-germany). **Collected** starts the next pack from that day |
| A dose that varies | "1 or 2 a day" counts with the larger dose, so the order comes early |
| As needed | No order day; only a row |

### Ordering a repeat, by country

**Caboose drafts the order; the person sends it, the way their practice takes it.** No country has one way to send it, and in Germany mail is rarely the way. So the order is a draft with the words a practice needs, and **Order now** opens the practice's own way with the draft beside it.

How practices take a repeat order, from public sources read on 17 December 2026:

| Country | The ways | What comes back | Source |
|---|---|---|---|
| United Kingdom | The NHS App or NHS website; the online service the practice uses; a registered online pharmacy; the pharmacy alone only when the GP set up repeat dispensing. The NHS page says "Ask your GP surgery how to let them know" and names neither phone nor mail | The GP approves, the prescription goes to the chosen pharmacy, usually ready in 3 to 5 days. Some medicines the GP does not allow to be ordered in the app | [25][26] |
| Germany | A *Folgerezept* without a visit when the card was read at the practice in the same quarter. Asked by phone, often in set hours or on an answering machine, by the practice's web form, or by mail where the practice says so. Whether Doctolib's patient requests carry prescription orders was not confirmed | An E-Rezept on the server of gematik, redeemed with the card at any pharmacy, in an app or with a printout, see [E-Rezept in Germany](#e-rezept-in-germany). For a long-term medicine the doctor may issue up to 4 at once, valid for a year, each from its own date | [28][43][44] |
| Netherlands | A recorded prescription line by phone, often open day and night; the practice's portal or app, such as Uw Zorg online or MedGemak; the label of the empty box left in a tray at the practice | Ready at the pharmacy the practice works with | [45], from search results only |
| Elsewhere | Not researched. The same ways are assumed: an app, a web form, a phone call, mail, a paper | | |

What Caboose does for each way:

| Way | **Order now** does | Caboose never |
|---|---|---|
| An app (NHS App, the practice's app) | Opens the app, with the list below it: each medicine with its strength and pack, ready to copy | Signs in to the app or taps in it |
| A web form | Opens the form in the browser, with the same list and the person's name and date of birth ready to copy | Fills in or sends the form. Filling it, with the person watching and sending it themselves, waits for [browser automation](browser-and-automation.md) and its rules |
| A phone call | **Call the practice** opens the phone app with the number. The screen shows the words to say, large, in the practice's language: "Hello, this is Sam Example, born 4 March 1970. I would like a repeat prescription for Ramipril 5 mg, 28 tablets." In Germany it adds "My card was read this quarter" when the person said so | Calls by itself |
| Mail | Only when the practice's page or one of its letters names a mail address for orders: a draft in Caboose's mail, to that address, which asks before it is sent ([ADR 0003](../adr/0003-approvals-are-the-users-to-set.md)) | Guesses an address, or sends without the person's OK |
| In person, a paper slip | The reminder only, with the practice's hours | |

**How the way is known.** At the start, when the person confirms the practice's page, Caboose looks on it for how orders are taken and shows the sentence: "Repeat prescriptions: use our online form or call between 10 and 12." The person taps **That is how I order** or picks another way. With nothing found, the default is a phone call to the practice's number, which every practice has. The way can be changed on the medicine's card at any time.

**Germany, the first order of a quarter.** A repeat without a visit needs the card read in that quarter [28]. On the first order day of a quarter the reminder says "If you have not been to the practice this quarter, they may ask you to bring your card." It is a line, not a rule Caboose enforces: practices differ.

### E-Rezept in Germany

The owner asked, on 17 December 2026, whether the German digital prescription could be a native feature that works with the E-Rezept apps, as Caboose works with bank apps. The short answer: the law lets only a few kinds of app touch an E-Rezept, Caboose is none of them, and the way that fits is the one [Pay a bill](pay-a-bill.md) took: hand over to the app that may act, and never sign in.

#### How a patient gets and redeems one today

| Step | How | Source |
|---|---|---|
| The practice issues it | Signed and stored on the E-Rezept server of gematik. Deleted 100 days after it is dispensed | [29] |
| The person gets the access | On paper, a printout with the codes, or electronically, as the person chooses | [29] |
| Redeem with the card | The card in the pharmacy's reader. No PIN. The pharmacy fetches the open prescriptions | [28] |
| Redeem in the gematik app | Sign in with an NFC card, its PIN and the 6 digit number on the card, or with the insurer's app and its GesundheitsID. Send to a chosen pharmacy for pickup or delivery, or show the code. Without a sign-in, the app can only scan and keep printouts | [27][28][46] |
| Redeem in an insurer's app | Allowed since the Digital Act of March 2024, with a GesundheitsID: for example the AOK app shows prescriptions of the last 100 days and reserves at a pharmacy | [29][37] |
| Redeem in a pharmacy app (CardLink) | Hold the card to the phone, an SMS code and the card number, no PIN. Approved by gematik for DocMorris, Redcare (shop apotheke), gesund.de, the Gedisa app of local pharmacies and others. A bridge until a new proof, PoPP: approvals run to 31 January 2027, Redcare expects March 2028 | [33][34][35][36] |
| Redeem with the printout | The pharmacy scans the code, or a mail-order pharmacy gets the paper by post | [27][28] |
| Several at once | Up to 4 for a long-term medicine, a year, each locked until its date | [28] |

#### Who may call the E-Rezept server

| Who | Rule | Source |
|---|---|---|
| The gematik app | gematik must provide the components that give the insured access, after a security assessment confirmed by the BSI | [29] § 360 (10) |
| Insurers' apps | May offer the same components, with the same BSI confirmation | [29] § 360 (10) |
| A pharmacy's own app | May take access data straight from the insured, for that pharmacy and its branches only | [29] § 360 (16) 3 |
| Platforms that pass access data to pharmacies | BSI state of the art, the gematik directory of pharmacies and its standard interfaces, an authentication part, an application to gematik, and no pharmacy favoured. This is the lane CardLink apps use | [29] § 360 (16) 4, [33] |
| Anyone else | "The provision and operation" of systems outside the telematics network that pass on e-prescriptions or their access data "is prohibited" | [29] § 360 (16) |
| Data for value-added uses | With the person's consent, gematik passes listed fields to recipients connected to and authenticated in the telematics network: makers of prescribed health apps (DiGA), insurers, pharmacies, doctors, hospitals. Never the access codes for prescription-only medicines. No advertising | [30][31] |
| Third parties and money | Third parties may not collect, broker or forward prescriptions or their access data for an advantage | [32] |

The interface documentation is public: FHIR profiles and the insured person's use cases on GitHub, as of 1 October 2025 [38]. The gematik app is open source under the EUPL 1.2, for Android and iPhone, last changed 30 November 2026 [39]. Open code is not access: whether a rebuilt app may sign in to the live server was not found, and § 360 (10) ties access to the component with the BSI confirmation, so the answer is very likely no. **Unknown.**

The gematik app opens from two links on both systems, checked in its Android manifest and the site's Apple file [39][40]: `https://erezept.gematik.de/open` opens the app, and `https://erezept.gematik.de/prescription#[...]` takes a task id and an access code, the way a prescription is shared from one app user to another.

#### The ePA and the medication list

| Point | Fact | Source |
|---|---|---|
| Who opens it | The insured through the user interface their insurer must provide, or a representative they name, or the insurer's ombudsman. No third-party app is named | [41] |
| The medication list | Filled from E-Rezept data. Insurers cannot read it. Shown in the insurer's ePA app. The medication plan was due in the ePA by 31 March 2026 | [41][42] |
| For Caboose | No way for an app of the person's choice to read the list was found. **Unknown** whether insurer apps export it as a PDF the person could add to the folder; if they do, that PDF is a paper like any other | |

#### Options

| | A. Remind, and open the right app (recommended) | B. Hand over the prescription code | C. A native E-Rezept app |
|---|---|---|---|
| What it is | The order reminder, the call or form, then a step "Redeem Ramipril" with **Open the E-Rezept app** (the gematik app by its link, or the pharmacy or insurer app the person picked once, as the bank app in [Pay a bill](pay-a-bill.md)), or "Take your card to the pharmacy" | A: plus reading the codes on a printout and handing them to the gematik app by its prescription link, or sharing the printout's picture with a pharmacy app | Caboose shows the person's prescriptions and sends them to a pharmacy itself, through CardLink now or PoPP later |
| Certification | None. Caboose never touches an E-Rezept | Unclear. Holding and passing access data from an app outside the network may fall under the ban in § 360 (16); passing it to the person's own app on the same phone may not. A lawyer would have to say | An application to gematik, BSI state of the art and its assessment, the gematik directory, no pharmacy favoured. Approvals so far went to pharmacies and their service companies |
| Cost | Small: a link, a picked app, a step | Small to build, a legal reading, and a code that redeems medicine kept on the phone | High and ongoing: a service with a connection to the telematics network, which is a server of ours, against the rule of no server component; audits; following PoPP. A pharmacy partner at least |
| What the person gets | Never late, and one tap into the app that may redeem. Cards and printouts keep working | Saves scanning the printout with the gematik app, which the gematik app already does with its camera | Everything in one app, if it were allowed. Today it is not open to an app like Caboose |

**Recommendation: A.** It solves the miss, the late order, and the step after it, with no certification and nothing of the prescription in Caboose. It is the bank pattern: the institution's app does the act. B saves one scan and buys a legal question; it waits for a lawyer's reading and is not planned. C is not open to a general app without a server and a pharmacy behind it; it is looked at again if the rules open a lane for an app the insured chooses, or if the PoPP module for apps is open to anyone.

Two rules follow from A:

| Rule | Why |
|---|---|
| A printout photographed into the folder has its codes covered on the phone before the page goes to the server, and the codes are not kept | The code redeems the medicine. Caboose has no use for it, and the server should not see it |
| **Open the E-Rezept app** shows only when the gematik app or a picked app is on the phone; otherwise the step says "Take your card to the pharmacy" | Only offer what is there |

### Practice notices

| Notice | What it does |
|---|---|
| A closure with dates | Shown on the page, and every order day that falls in or just before it moves earlier |
| A doctor away | Shown; a note on the preferred doctor's row |
| A flu jab or check-up offer | Shown, with **Remind me**, which the person taps |
| Anything else | Not kept. The page is not a news feed |

A notice is kept with its sentence and the day it was seen. One that ended goes to "Past" and leaves after a month.

### Appointments and check-ups

An appointment comes from a letter or mail, a calendar entry the person picks, or by hand, with the evening-before reminder that folders have. A check-up due is a step the person sets once ("every year, blood test") or that a letter states ("repeat in 6 months"); it comes into Your turn a month before, as **Book**. Caboose never suggests how often a test is needed.

### Results over time (phase 3)

| Rule | Detail |
|---|---|
| In | Only values the person confirmed, from a paper, or from Health Connect or Apple Health |
| The view | One test at a time: points and their dates, the newest first in a list below. A list, not a chart, when there are fewer than three |
| Ranges | Each value with its own lab's range, as words beside it. No band, no colour for good or bad |
| Units | One unit per view. A converted point is drawn hollow and says "converted from 5.9 %" |
| Words | "Your own results, as your papers state them. Caboose does not say what they mean for you. Ask your doctor about them." On the view, once, not on each row |
| **Take these to my appointment** | A PDF of the values with their papers, for the doctor |
| In a chat | **Ask about this** gives the values, as for any folder. The answer is the model's, in a chat, not the folder's; the folder adds no reading of its own |

### Doctors and specialists

| | Recommendation |
|---|---|
| Who is in it | People named in letters, mails and by hand: GP, preferred doctor, specialists, pharmacy, with what the letter said they are |
| Preferred doctor | Marked by the person. Used only to show a notice of their absence |
| Suggesting specialists | Not from a complaint. When a letter names a referral ("to a dermatologist"), **Find dermatologists near me** is a web search the person starts, listing who is near with their own pages, in the order of the search. Phase 5, if at all |

### What stays on the phone

| Data | Stays on the phone | Goes to the person's server | Elsewhere |
|---|---|---|---|
| Medicines, results, notices, people, reminders | Yes | Only in a chat the person opens with **Ask about this**, or that names the folder | Never |
| A letter, a photo, a PDF | Yes | Its words, once, when it is read, and its pages to a server that reads pictures | Never |
| The practice page | Last copy | The page's text, once a day, only when it changed | The practice's site sees the request |
| Apple Health, Health Connect | Read on demand, the values kept like a paper's | As above | Never written back |
| Backup | | | Only a locked backup, as for folders today |
| Drive filing | | | Not offered for a health folder. On iPhone never iCloud [10] |
| Memory | Folder facts are not copied into memory, as for every folder | | |
| Notifications and widget | "Reminder from Caboose" and the count only | | |

A health folder never joins a chat's tail by a sender or a number it holds; only by its name or **Ask about this**. A clinic's mail in another chat stays where it is.

### Lock, share, delete

| Action | Rule |
|---|---|
| Lock | `BiometricPrompt` with the device code as fallback on Android, `LocalAuthentication` on iPhone. Asked when the folder opens, and again after 5 minutes away. Library shows the row as "Your health, locked" without a step. The tool `folder` gives nothing of a locked folder to a chat started outside it, and says "the folder is locked" |
| Storage | Files of the health folder kept with iOS complete protection. On Android the app's storage is encrypted by the system; a key held by the Keystore that needs the lock to open is a choice, see [Open questions](#open-questions) |
| Share as PDF | The page and the papers, as for any folder, with what goes in shown first |
| Save all papers | The papers as they came, in one zip, to a place the person picks |
| Delete | Medicines, results, notices, people, reminders, papers, small pictures, search numbers. The question names what stays: mail, the health apps, the practice's records, older backups. **Undo** for a few seconds. Then a link to the permission screen of Health Connect or Apple Health to take back the reading |

### What is hidden when something is missing

| Missing | What shows |
|---|---|
| No server | Papers, medicines by hand, orders and reminders all work. A paper is kept without being read, and the page says "Read once your server is there" |
| A server that cannot read pictures | A photo is read by the phone's own text reader where there is one (iPhone), and the person confirms each field. Results from photos wait on Android |
| No mailbox | No mail switch on step 2 |
| No web search | **Your practice** takes a web address instead of a name, or is skipped |
| Health Connect not on the phone, or too old | No switch |
| Apple Health without health records in the country | No row for records. Medicines still, from iOS 26 |
| A permission refused | The switch goes back off with one line: "Caboose can read it once you allow it in Health Connect", with **Open Health Connect** |
| The practice page forbids reading | "The practice's site asks apps not to read it", and the part goes away |
| No lock on the phone | The lock row says "Set a screen lock on this phone first" with **Open settings** |

### Screen reader, largest text, light and dark

| Rule | How |
|---|---|
| Medicine row | Read as one: "Ramipril 5 milligrams, one a day. Order by Friday 18 December." |
| Values | Units read in words: "46 millimoles per mole". A converted value says so |
| The chart | An image with its points as words; the list below holds the same values, so nothing is only in the chart |
| Largest text | Tables become cards of label and value, as in [deep research](deep-research.md); buttons stack, each 48 dp or 44 pt |
| Colours | Theme colours only, measured. No red or green for a value |

## Risks

| Risk | How it is handled |
|---|---|
| The app is held to be a medical device | Keep, show, remind. No judgement of values, no flags of its own, no specialist from a complaint. The store text says it keeps papers and reminds, and tells people to see their doctor [9][16]. A regulatory reading before phase 3 ships |
| A late order reminder | Two reminders, early rounding, notices move only earlier, the person's **I ordered** ends it |
| A misread value | Two readings that agree, the place on the paper shown, the person's yes, no trend before it |
| Health text reaches a service the person did not think of | The start names the server. The folder never enters other chats by guess |
| A lost or shared phone | Lock, no words on the lock screen or widget, locked backup only |
| Store rejection | Phases 1 to 3 use no health permission. Phase 4 waits for Google's medical records policy and goes with the health declaration and a privacy page in place |
| A practice site changes or blocks | Amber freshness, last notices kept, robots rules kept, one page only |
| Legal duty of the publisher | No server, no analytics, delete that deletes, a privacy page in plain words, and a lawyer's reading before store release |

## Decisions

The owner accepted these on 17 December 2026.

| Decision | What it means |
|---|---|
| The order is a draft the person sends | Caboose writes the order and opens the practice's way: its app or web form, a phone call with the words ready, or mail only where the practice takes mail. Nothing is sent by Caboose. See [Ordering a repeat, by country](#ordering-a-repeat-by-country) |
| The lab's H or L as printed, in words | "The lab marked it H". No flag and no colour of Caboose's own |
| Units from a short fixed table, with the original shown | Only analytes with a published formula. The original value stays beside the converted one, and the point is marked |
| Specialists only from a referral a letter names | A search the person starts, after phase 4. Never from a complaint or a symptom |
| One folder per person | "Your health", or a folder with a parent's name; reminders say whose |
| No separate encrypted store in phase 1 | The lock on opening, the system's encryption and locked backups. Looked at again with phase 3, when values are kept |

## Open questions

| Question | Recommended answer |
|---|---|
| Start with the repeat order alone, as phase 1, without results? | Yes. It is the owner's real miss, uses what is built, and has no device question |
| Health Connect and Apple Health in phase 4, or sooner? | Phase 4. Apple Health medicines could come earlier on iPhone, but both apps move together and Google's policy is not out |
| May the practice page be read in the background on iPhone? | Only when the app is opened or the timetable's task runs. Reminders are planned ahead, so a closure seen late still moves the next ones |
| E-Rezept: which option? | A: remind, then open the gematik app or the pharmacy or insurer app the person picked once. No certification, nothing of the prescription in Caboose |
| Hand the printout's codes to the gematik app (B)? | Not planned. It saves one scan, and § 360 (16) may forbid it. Only after a lawyer's reading, if ever |
| A native E-Rezept app (C)? | No. The law opens it to the gematik app, insurers, pharmacies and approved platforms, and it needs a server in the telematics network. Looked at again if a lane opens for an app the insured chooses |
| Read the codes on a printout at all? | No. They are covered on the phone before the page goes to the server, and never kept |
| Fill a practice's web form for the person? | Not in phase 1. Later only with the rules of browser automation, the person watching and sending it |
| Should Caboose place the call to the practice? | No. **Call the practice** opens the phone app with the number; the person calls, with the words on screen |

## Sources

| | Source | Date |
|---|---|---|
| 1 | [Apple, Accessing health records](https://developer.apple.com/documentation/healthkit/accessing-health-records) and [Protecting user privacy](https://developer.apple.com/documentation/healthkit/protecting-user-privacy), only titles opened | undated, read 17 Dec 2026 |
| 2 | [Apple, Health Records support](https://support.apple.com/en-us/105016) and [UK and Canada launch](https://www.apple.com/newsroom/2020/10/health-records-on-iphone-available-today-in-the-uk-and-canada) | October 2020 |
| 3 | [Apple, HKUserAnnotatedMedication](https://developer.apple.com/documentation/healthkit/hkuserannotatedmedication), [WWDC25 session 321](https://developer.apple.com/videos/play/wwdc2025/321/), from search results | June 2025 |
| 4 | [Android, Medical records in Health Connect](https://developer.android.com/health-and-fitness/health-connect/medical-records) | undated, read 17 Dec 2026 |
| 5 | [Android, Medical records data format](https://developer.android.com/health-and-fitness/guides/medical-records/data-format) | undated |
| 6 | [Android, Read data in Health Connect](https://developer.android.com/health-and-fitness/health-connect/read-data) | updated 2026 |
| 7 | [Google Play, Health Connect permissions](https://support.google.com/googleplay/android-developer/answer/12991134) | undated |
| 8 | [Google Play, Health apps declaration](https://support.google.com/googleplay/android-developer/answer/14738291), from search results | undated |
| 9 | [Google Play, Health apps policy](https://support.google.com/googleplay/android-developer/answer/16679511) | undated |
| 10 | [App Store Review Guidelines](https://developer.apple.com/app-store/review/guidelines/), 1.4.1, 5.1.1 to 5.1.3 | read 17 Dec 2026 |
| 11 | GDPR, Article 9, Regulation (EU) 2016/679 | 27 April 2016 |
| 12 | [ICO, What is special category data](https://ico.org.uk/for-organisations/uk-gdpr-guidance-and-resources/lawful-basis/special-category-data/what-is-special-category-data/) | undated |
| 13 | [GDPR Recital 18](https://gdpr-info.eu/recitals/no-18/) | 27 April 2016 |
| 14 | [EDPB Guidelines 07/2020 on controller and processor](https://www.edpb.europa.eu/system/files/2021-07/eppb_guidelines_202007_controllerprocessor_final_en.pdf), from summaries | 7 July 2021 |
| 15 | [MDCG 2019-11 rev. 1](https://health.ec.europa.eu/latest-updates/update-mdcg-2019-11-rev1-qualification-and-classification-software-regulation-eu-2017745-and-2025-06-17_en), section 3 and decision step 3, read in the PDF | June 2025 |
| 16 | [MHRA, Medical device stand-alone software including apps](https://www.gov.uk/government/publications/medical-devices-software-applications-apps), v1.10g, read in the PDF | 1 July 2023 |
| 17 | [21 U.S.C. 360j(o)(1)(C) and (D)](https://www.law.cornell.edu/uscode/text/21/360j) | as in force, read 17 Dec 2026 |
| 18 | [FDA, Examples of software functions under enforcement discretion](https://www.fda.gov/medical-devices/device-software-functions-including-mobile-medical-applications/examples-software-functions-which-fda-will-exercise-enforcement-discretion), items 11, 12 and 14 | 29 September 2022 |
| 19 | [FDA, General Wellness](https://www.fda.gov/regulatory-information/search-fda-guidance-documents/general-wellness-policy-low-risk-devices) | January 2026 |
| 20 | [FDA, Clinical Decision Support Software](https://www.fda.gov/regulatory-information/search-fda-guidance-documents/clinical-decision-support-software) | January 2026 |
| 21 | [Research Square preprint on lab values in low-resolution scans](https://www.researchsquare.com/article/rs-11720966), synthetic papers, from the abstract | not peer reviewed |
| 22 | [JMIR AI, structured data from medical reports](https://pubmed.ncbi.nlm.nih.gov/40608403/), from the abstract | 2025 |
| 23 | [RFC 9309, Robots Exclusion Protocol](https://www.rfc-editor.org/rfc/rfc9309) | September 2022 |
| 24 | [RFC 9110, HTTP Semantics](https://www.rfc-editor.org/rfc/rfc9110), conditional requests, section 13 | June 2022 |
| 25 | [NHS, Order a repeat prescription](https://www.nhs.uk/nhs-services/prescriptions-and-pharmacies/order-a-repeat-prescription/) | reviewed 17 October 2023 |
| 26 | [NHS App, Ordering a prescription](https://www.nhs.uk/nhs-app/nhs-app-help-and-support/prescriptions-in-the-nhs-app/ordering-a-prescription/) | reviewed 24 September 2024 |
| 27 | [gematik, E-Rezept questions and answers](https://www.das-e-rezept-fuer-deutschland.de/en/faq), parts date from the 2021 start | undated, read 17 Dec 2026 |
| 28 | [Verbraucherzentrale, E-Rezept questions and answers](https://www.verbraucherzentrale.de/wissen/gesundheit-pflege/aerzte-und-kliniken/elektronische-rezepte-wichtige-fragen-und-antworten-zu-erezepten-64285) | 6 September 2024 |
| 29 | [§ 360 SGB V](https://www.gesetze-im-internet.de/sgb_5/__360.html), paragraphs 9, 10, 11 and 16 | as in force, read 17 Dec 2026 |
| 30 | [§ 361a SGB V](https://www.gesetze-im-internet.de/sgb_5/__361a.html) | as in force, read 17 Dec 2026 |
| 31 | [E-Rezept-Fachdienst-Schnittstellen-Verordnung (ERFSV)](https://www.gesetze-im-internet.de/erfsv/BJNR1B10A0024.html) | 20 December 2024 |
| 32 | [§ 11 Apothekengesetz](https://www.gesetze-im-internet.de/apog/__11.html), paragraph 1a | as in force, read 17 Dec 2026 |
| 33 | [Apotheke Adhoc, CardLink in overview](https://www.apotheke-adhoc.de/nachrichten/detail/e-rezept/card-link-das-neue-verfahren-im-ueberblick/) | 9 April 2024 |
| 34 | [Pharmazeutische Zeitung, CardLink nears its end](https://www.pharmazeutische-zeitung.de/card-link-naehert-sich-dem-ende-162242/) | 27 January 2026 |
| 35 | [Pharmazeutische Zeitung, Redcare sees PoPP on course](https://www.pharmazeutische-zeitung.de/redcare-sieht-popp-auf-kurs-168138/), Redcare's own account | 8 September 2026 |
| 36 | [Apotheke Adhoc, after CardLink](https://www.apotheke-adhoc.de/nachrichten/detail/e-rezept/nach-cardlink-so-gehts-2026-weiter/) | 16 June 2025 |
| 37 | [Apotheke Adhoc, E-Rezepte in the AOK app](https://www.apotheke-adhoc.de/nachrichten/detail/e-rezept/nach-tk-nun-auch-e-rezepte-via-aok-app/) | 9 July 2024 |
| 38 | [gematik, api-erp](https://github.com/gematik/api-erp), E-Rezept API documentation | state of 1 October 2025 |
| 39 | [gematik, E-Rezept-App-Android](https://github.com/gematik/E-Rezept-App-Android), licence, `AndroidManifest.xml` of the features module and `SharePrescriptionUrls.kt` read | last push 30 November 2026 |
| 40 | `https://erezept.gematik.de/.well-known/apple-app-site-association`, the paths `/open` and `/prescription` | read 17 Dec 2026 |
| 41 | [§ 342 SGB V](https://www.gesetze-im-internet.de/sgb_5/__342.html) | as in force, read 17 Dec 2026 |
| 42 | [KBV, the ePA](https://www.kbv.de/praxis/digitalisierung/anwendungen/elektronische-patientenakte) and [Pharmazeutische Zeitung on the ePA at the pharmacy](https://www.pharmazeutische-zeitung.de/arzneimittelabgabe-ohne-blick-in-die-epa-162218/), from search results | undated, read 17 Dec 2026 |
| 43 | [Ärzte Zeitung, a prescription line](https://www.aerztezeitung.de/Panorama/Rezept-Hotline-schafft-Freiraeume-344370.html), from search results: known patients order by phone in set hours, or by mail or the practice's website | undated |
| 44 | [ZWP, Doctolib patient requests for all practices](https://www.zwp-online.info/zwpnews/dental-news/branchenmeldungen/patienten-wuschen-sich-mehr-flexibilitat-bei-der-kommunikation-mit-arzten), from search results; prescription requests not named | 21 February 2024 |
| 45 | Dutch practice pages on praktijkinfo.nl, from search results; the pages refused automated reading | read 17 Dec 2026 |
| 46 | [gematik, signing in to the E-Rezept app](https://www.das-e-rezept-fuer-deutschland.de/media/erezept/Medien/Dokumente/gematik_E-RezeptApp_Anmeldung.pdf), from search results | undated |
