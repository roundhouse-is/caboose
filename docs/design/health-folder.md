---
type: Design
title: A folder for your health
description: A discovery for a folder made for one person's medicines, repeat orders, practice, appointments, letters and results, with what Apple Health, Health Connect and the two stores allow, health data law, where medical device rules start, reading lab papers, reading a practice's website politely, how a repeat is ordered by country, what Germany's E-Rezept allows an app, finding a doctor with research and a card per candidate, the flows, what stays on the phone, lock, export and delete, options, a phased plan, risks and open questions.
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
| Phase 2 | The practice's notices from its own website, once a day. Appointments and check-ups due. **Find a doctor**: research for a kind of doctor the person names, a card per candidate, booking the practice's way | One more source, with its own checks. It changes only when a reminder comes, and only earlier. Finding a doctor uses research, which is built, and needs no health permission |
| Phase 3 | Results read from papers, each value confirmed by the person, and a view over time with each lab's own range | The hard part: misread numbers and the line to a medical device. Only after phases 1 and 2 show the reading is trusted |
| Phase 4 | Health Connect and Apple Health, read only: medicines, results and clinical records where offered | Store declarations and, on Android, a store policy for medical records that Google says is still being written [4] |
| Not planned | Telling what a value means, flags of its own, which kind of doctor fits a complaint, ranking doctors by skill | That is where software becomes a medical device [9][10][12] |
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
| **People** | The GP, preferred doctors, specialists from letters, the pharmacy, and **Find a doctor** (phase 2) | None: only **Find a doctor** |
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
| Who is in it | People named in letters, mails and by hand: GP, preferred doctor, specialists, pharmacy, with what the letter said they are. A doctor found with **Find a doctor** joins when the person taps **Keep** |
| Preferred doctor | Marked by the person. Used only to show a notice of their absence |
| Finding one | **Find a doctor**: research the person starts for a kind of doctor they name, one card per candidate, and a booking step that hands over to the practice's own way. See [Finding a doctor](#finding-a-doctor) |

### Finding a doctor

The owner, on 17 December 2026: "would be great if this is agentic - in that it researches each candidate, provides insights, calls out any red flags etc, and also provides insights on how to make an appointment - if email allows me to request a draft in the appropriate language etc. And essentially gives me quick 'card' to assess various options."

The earlier draft offered only a web search from a referral, in search order. This replaces it: Caboose researches each candidate with the machinery of [Deeper, grounded research](deep-research.md) and shows one card per candidate. The line to a medical device stays where it was: **the person names the kind of doctor, Caboose finds and checks practical facts about who offers it.** Finding and booking a practice is on the safe side in the UK guidance, which counts booking and "referral advice (e.g. see your GP)" as not a device [16]; the EU guidance counts communication and simple search as not a device [15]. A card that judged which doctor treats best, or which kind a complaint needs, would leave that side.

#### The flow

```mermaid
flowchart TD
    K[The person names the kind: from a referral, or picked from a list] --> S[Start card: kind, where, insurance, languages]
    S --> P[Plan card of research: candidates and depth. Start]
    P --> C[Candidates: official register, web search, practice pages]
    C --> L1[Line per candidate] & L2[Line per candidate] & L3[More lines]
    subgraph line [Each candidate, as a research line]
        O[Own website] --> B[Booking page, register entry]
        B --> R[Reviews where reading is allowed]
        R --> X[Facts, each with a quote, a source and a date]
    end
    L1 & L2 & L3 --> G[Quote check, support check]
    G --> N[Other side: closed, moved, complaints, only private]
    N --> CD[One card per candidate, nearest first]
    CD --> BK[Book: the practice's own way]
```

| Step | What happens | Holds it |
|---|---|---|
| The kind | From a referral a letter names ("Überweisung an Dermatologie"), a doctor the person already has ("another cardiologist"), or picked from a list of kinds, such as GP, dermatologist, eye doctor, dentist, gynaecologist, psychotherapist | Never from a complaint. "My knee hurts, who should I see?" gets: "Caboose does not choose the kind of doctor. Your GP can say. Find a GP?" with **Find a GP** |
| Where | Near here, or near home, or a town the person types. The search gets the town or postcode, never the exact position | The distance on each card is worked out on the phone from the practice's address |
| Insurance | In Germany **Gesetzlich (public)**, **Privat (private)**, **Selbst zahlen (self-pay)**; asked once, kept in the folder. In the UK **NHS** or **Private**. Elsewhere not asked | Money, so the person says it once; never guessed |
| Languages | The app's language and the country's, changed by a tap | |
| Depth | Quick (3 candidates), Normal (6), Deep (10), as the plan card of research has it | Normal by default |
| Candidates | The official register first where there is one: the 116117 doctor search in Germany, which comes from the KBV doctor register and lists languages, access and opening hours [49]. Then the web search, and the practice's own page | A practice that is in no register and has no own page is a candidate with a flag, not a dropped one |
| Each candidate | One line of research: its own website, its register entry, its booking page, reviews where a site allows reading, then the other side: "closed", "moved", "Praxisaufgabe", complaints | Every fact goes through the quote check and the support check of research. A fact without a quote is not on the card |
| The cards | Nearest first. One tap sorts by the soonest appointment a source states | No order by quality, no "best", no stars as a verdict |

#### The card

One card per candidate, the same rows on each, so they can be laid side by side. Each row is a fact with its source and the day it was read, or says plainly that it is not known.

| Row | Shows | Comes from | Unknown says |
|---|---|---|---|
| Who | Name, kind, practice, address. "In the 116117 register" when it is | Register, own page | "Not in the register", a flag only when the practice says it takes public insurance |
| Distance | "2.1 km in a straight line", and the stop or parking the practice's page names. **Directions** opens the maps app ([Location](location.md)) | Phone, own page | |
| New patients | "Takes new patients", "No new patients", or the wait the practice states: "about 3 months for new patients" | Own page, booking page | "Not stated on its page or booking site" |
| Insurance | "Public and private", "Private and self-pay only", for the person's own insurance | Own page first, then the register (it lists doctors of the public system), then a booking page | "Not stated" |
| Languages | As the practice or the register lists them | Register, own page, booking profile | "Not stated" |
| How to book | Online (the practice's booking site, such as Doctolib), phone and its hours, web form, mail. Only the ways the practice names | Own page, booking profile | The phone number, which every practice has |
| How soon | A wait the practice states, or the next free time where a source may be read | Own page | Doctolib's free times are not read (see below): "Free times: open Doctolib to see" |
| Open | Opening hours and holidays from the practice's own page, with today's state: "Open now until 12:00", "Closed 21 Dec to 3 Jan" | Own page, register | "Hours not found" |
| Reviews | Per site: "4.4 of 5 from 87 reviews on example-reviews.de, 23 in the last 12 months". Then what people report, by theme, with counts: "Waiting: 9 of the 23 recent reviews mention long waits". Short quotes, never the reviewer's name | Review pages Caboose may read | "No reviews found". Few reviews is a count, not a flag |
| Red flags | Each a fact with its source, see below | | Nothing to flag says "Nothing found against it in 14 pages read" |
| Not known | One line that lists what stayed open | | |

**Reviews.** Reviews are opinions: they show as "people report" in the claim states of research, never as a fact about the doctor. Stars are not averaged across sites and are never turned into an order. Themes are practical: waiting, getting through on the phone, time taken, friendliness, language, booking. What reviews say about a diagnosis or a treatment is counted under one theme, "Treatment", with quotes from both sides, and no summary of its own: Caboose does not judge medical skill.

**Red flags.** Facts that make a candidate a poor fit for this person's booking, each with its source:

| Flag | When | Source kind |
|---|---|---|
| No new patients | The practice's page or booking site says so | Official |
| Not for your insurance | "Privatpraxis", "only private patients and self-payers", for a person with public insurance. In Germany a court found Doctolib's public-insurance filter misleading because it still showed self-pay practices [50]; the consumer centre counted 144 of 349 offers as self-pay [51]. So the card trusts the practice's own words and the register, not a booking site's filter | Official, register |
| Closed or moving | "Praxis geschlossen", a successor named, a register entry gone, a new address | Official, press |
| Many recent complaints | At least 5 reviews in the last 12 months, and a third of them or more, on one practical theme (waiting, not reachable) | People, with the count |
| Identity unclear | Name, address or kind differ between sources, no imprint on the own page, or no register entry for a practice that says it takes public insurance | Code compares the sources |
| Sources disagree | Two checked facts say opposite things, such as "new patients welcome" on the booking site and "no new patients" on the own page | Shown both, as in research |

A flag says what was found, never "avoid". A flag from people's reviews always shows its count beside it.

#### Book

**Book** on a card opens the practice's own ways, as **Order now** does for a repeat ([Ordering a repeat, by country](#ordering-a-repeat-by-country)). Caboose books nothing by itself.

| Way | **Book** does | Caboose never |
|---|---|---|
| Online booking (Doctolib, the practice's own) | Opens the profile or booking page in the browser or the booking app, with the words below it to copy: "New patient, referral from my GP, public insurance" | Signs in, picks a time or books |
| Phone | **Call the practice** opens the phone app. The screen shows the phone hours and whether they are open now, and the words, large, in the practice's language, with the person's own language under them: "Guten Tag, mein Name ist Sam Example. Ich bin gesetzlich versichert und habe eine Überweisung zur Dermatologie. Haben Sie einen Termin für neue Patienten?" | Calls by itself |
| Mail | Only where the practice's page names an address for appointments: a draft in Caboose's mail (`email_draft`), in the practice's language, with the person's own language beside it. Sending asks first ([ADR 0003](../adr/0003-approvals-are-the-users-to-set.md)) | Guesses an address, or sends without the person's OK |
| Web form | Opens the form, with the same words to copy | Fills in or sends it, as for orders |
| 116117, Germany, public insurance | Shown when the referral carries the twelve-digit code: the appointment service must offer a specialist within four weeks, but the person cannot choose the doctor [48]. **Book through 116117** opens its app or site, with the code to copy | Calls or books there |

**Health details.** The words and the mail say only: the name, the insurance kind, "referral from my GP" and the kind of doctor. The reason on the referral ("for the mole on the left arm") is left out, and the draft shows **Add the reason from the referral** as a tap; the person sees the line before it is in. Nothing from the folder's medicines or results goes in. The model writes the mail with a placeholder for the name; the phone fills it in.

**After.** **I booked** asks for the date, or takes it from the practice's confirmation mail when one comes, and adds the appointment to the folder with its evening-before reminder. The candidate becomes a person in **People**. Other cards stay for 30 days, then go; opening them later runs the research again.

#### What may be read

| Source | Rule | Why |
|---|---|---|
| The practice's own website | Read, keeping robots rules [23] | The best source of its own facts |
| 116117 doctor search | Read; its robots rules forbid only an error page [49] | The official register in Germany |
| Doctolib | Doctor profile pages, when the web search finds them. Never its search, its free times, its booking pages or its filters: its robots rules forbid `/search`, `*availabilities*`, `*/booking/*`, `*insuranceSector=` and `*languages[]=` [52]. Its terms forbid unlawful extraction such as web scraping [53]. One profile page, read once for one person, as research reads any page, is not extraction of the site; whether a profile carries its text without running its scripts is **unknown** and tested in the build | Respect the site's rules; the free times stay on Doctolib, one tap away |
| Google Maps reviews | Not read. Google's robots rules forbid `/maps/` place pages, and its terms forbid automated access against them [54]. The Places API needs a key and a billing account, and its terms allow keeping only positions [55]. The card offers **Reviews in Maps**, which opens the maps app | Only offer what is there |
| Other review sites (Jameda and others) | Read only where robots rules allow and a page loads for a plain request. Jameda refused automated reading on 17 December 2026; its terms were not read. **Unknown**, so not counted on until checked | A German court held in 2018 that Jameda was not a neutral intermediary while paid profiles were shown without competitors [56]: a site's listing is not a neutral fact either |

#### What is never done

| Never | Instead |
|---|---|
| Choose the kind of doctor from a complaint or symptom | The person names the kind; a GP for the rest |
| Rank by medical skill, average stars, or mark one "best" | Nearest first, or soonest a source states; facts side by side |
| Book, call or send by itself | The practice's own way, opened by a tap; a mail asks before it goes |
| Send health details to a practice without the person's OK | Name, insurance, "referral" and kind only; the reason is a tap |
| Sign in to a booking site, or read its free times or search | Open it for the person |
| Keep reviewers' names | Counts, themes and short quotes |

#### What goes where

| Data | Goes to |
|---|---|
| The kind, the town or postcode, the insurance kind, the languages | The person's server, to plan and read, and the web search service in the queries ("Dermatologie Köln Ehrenfeld neue Patienten") |
| Pages read | The person's server, to pull out the facts |
| The referral's reason, the person's name, medicines, results | Nowhere, unless the person adds the reason to a mail; the name is filled in on the phone |
| The exact position | Stays on the phone; the distance is worked out there |
| The practice | Only what the person sends or says |

#### Where it lives

| Place | How |
|---|---|
| The health folder, **People** | **Find a doctor**, and on a referral read from a letter, **Find a dermatologist**, with the kind filled in from the letter. Cards and the booked one stay in the folder |
| A chat | "Find an English-speaking dermatologist near me" runs the same research; the plan card shows the kind the person named. Cards show in the chat; **Keep** puts one in the health folder, or in no folder when there is none. A message that names only a complaint gets the GP line, not a kind |

#### Phase

**Phase 2, with practice notices.** It no longer waits for Health Connect or Apple Health: it uses research, which is built on both apps, the polite reading of practice pages that phase 2 brings, `email_draft`, and `maps_open`. It needs the folder's People part from phase 1, and nothing of results. The chat path can ship in the same step.

#### Edge cases

| Case | What shows |
|---|---|
| No web search on the server | **Find a doctor** is hidden. A referral still shows in People |
| No mailbox | The mail way shows the text to copy, with the address |
| Location not allowed | The start card asks for a town |
| No candidates found | "No dermatologists found within 10 km that take public insurance and new patients", with **Search further** and **Any insurance** |
| A site refuses reading | The row says "Could not read example-reviews.de" and the card counts on what was read |
| Offline | The cards kept stay, with their read date. **Find a doctor** waits for the network |
| A country not researched | Insurance is not asked; the rest of the card is the same |
| Screen reader | A card is read as one: "Dr Lena Beispiel, dermatologist, 2.1 kilometres. Takes new patients. Public and private insurance. Speaks German and English. Book online or by phone. One red flag: many recent complaints about waiting, 9 of 23 reviews." Then the rows |
| Largest text | The card's rows stack as label and value; the comparison view becomes one card at a time, swiped |
| Light and dark | Theme colours only. A flag is an outlined row with a word, never only a colour |

### What stays on the phone

| Data | Stays on the phone | Goes to the person's server | Elsewhere |
|---|---|---|---|
| A doctor search | The cards and their sources | The kind, the town, the insurance kind and the pages read, see [What goes where](#what-goes-where) | The web search service gets the queries |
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
| A wrong fact on a doctor's card | Every row has its source and read date; facts go through the quote and support checks; sources that disagree show both; **Book** opens the practice's own page, where the person sees it |
| A red flag that is unfair to a doctor | Only facts with a source, counts beside every flag from reviews, never "avoid", no order by quality, no reviewers' names |
| A site's terms | Robots rules kept, no Google Maps place pages, no Doctolib search or free times, one page per candidate per run |
| Legal duty of the publisher | No server, no analytics, delete that deletes, a privacy page in plain words, and a lawyer's reading before store release |

## Decisions

The owner accepted these on 17 December 2026.

| Decision | What it means |
|---|---|
| The order is a draft the person sends | Caboose writes the order and opens the practice's way: its app or web form, a phone call with the words ready, or mail only where the practice takes mail. Nothing is sent by Caboose. See [Ordering a repeat, by country](#ordering-a-repeat-by-country) |
| The lab's H or L as printed, in words | "The lab marked it H". No flag and no colour of Caboose's own |
| Units from a short fixed table, with the original shown | Only analytes with a published formula. The original value stays beside the converted one, and the point is marked |
| Never a kind of doctor from a complaint | The person names the kind. On 17 December the owner widened the search into research with a card per candidate, see [Finding a doctor](#finding-a-doctor); this rule stays |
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
| Finding a doctor: when? | Phase 2, with practice notices. It needs no health permission and uses research, which is built on both apps |
| Finding a doctor: may a person pick a kind with no referral? | Yes, from a list of kinds, or by naming it in a chat. Never from a complaint: then the GP line |
| In what order are the cards? | Nearest first, with one tap for the soonest a source states. Never by stars or skill |
| Read Doctolib? | Its doctor profile pages only, found by the web search. Not its search, free times or booking, which its robots rules forbid; **Book** opens it |
| Read Google reviews? | No. Its robots rules and terms forbid it; **Reviews in Maps** opens the maps app |
| Put the referral's reason in a booking mail? | Only by the person's tap, shown before it is in |
| Offer 116117 in Germany? | Yes, when the person has public insurance and the referral carries the code: four weeks, but no choice of doctor, said plainly |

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
| 47 | Owner's comment on this page | 17 December 2026 |
| 48 | [Verbraucherzentrale, a specialist appointment within 4 weeks through 116 117](https://www.verbraucherzentrale.de/wissen/gesundheit-pflege/aerztinnen-und-kliniken/termin-beim-facharzt-nach-4-wochen-so-vermittelt-sie-die-nummer-116-117-12494) | 1 October 2024 |
| 49 | [KBV, doctor search](https://kbv.de/html/arztsuche.php) and [KV Baden-Württemberg, tips for the doctor search](https://www.kvbawue.de/kvbw/arztsuche/hinweise-zur-arztsuche-fuer-patienten), from search results; `https://www.116117.de/robots.txt` read | read 17 Dec 2026 |
| 50 | [vzbv, Doctolib misled people with public insurance](https://www.vzbv.de/urteile/arzttermine-doctolib-wegen-irrefuehrung-von-gesetzlich-versicherten-verurteilt), LG Berlin II, 52 O 149/25, not final, appealed | judgment 18 November 2025, page 15 January 2026 |
| 51 | [Verbraucherzentrale, Doctolib shows paid appointments despite the filter](https://www.verbraucherzentrale.de/wissen/gesundheit-pflege/aerztinnen-und-kliniken/doctolib-zeigt-kassenpatientinnen-trotz-filter-kostenpflichtige-termine-123863) | 6 July 2026 |
| 52 | `https://www.doctolib.de/robots.txt` | read 17 Dec 2026 |
| 53 | [Doctolib, terms of use for patients, July 2022](https://media.doctolib.com/image/upload/v1657275000/legal/B2C-CU-Website_App-July-22-DE.pdf), from search results; the current terms were not read in full | July 2022 |
| 54 | `https://www.google.com/robots.txt`, and [Google Terms of Service](https://policies.google.com/terms) on automated access | effective 30 July 2026, read 17 Dec 2026 |
| 55 | [Google Maps Platform Service Specific Terms](https://cloud.google.com/maps-platform/terms/maps-service-terms), Places API caching | 16 December 2026 |
| 56 | BGH, VI ZR 30/17, as reported by [Deutsches Ärzteblatt](https://www.aerzteblatt.de/nachrichten/89328/Bewertungsportal-Jameda-muss-klagende-Aerztin-loeschen), from search results | 20 February 2018 |
