---
type: Design
title: Life admin
description: Which everyday paperwork jobs Caboose could take over, ranked by how often they help and how much, with the one shared piece that makes most of them cheap.
status: draft
tags: [design, research, life-admin]
---

# Life admin

Ten jobs where people lose time or money to paper and mail, ranked. Job 2 is built in both apps, see [Letters](../architecture/letters.md). Paying a bill is designed separately; [what connects to it](#what-connects-to-paying-a-bill) is named below.

Read on 14 December 2026, from public pages. The scores are our judgement, not a measurement.

## Recommendation

Build the [shared piece](#the-shared-piece) in its smallest form and let these three grow on it, in this order:

1. **Every date on the page, into the calendar.** The smallest, and used most often.
2. **A letter that wants something.** What it asks, by when, and the reply already written.
3. **Out before it renews.** The last day to cancel a contract or a trial, and the cancellation ready to send.

## The ranking

Score is often (1 to 5) times worth (1 to 5), divided by effort (S 1, M 2, L 3). Effort assumes that the shared piece exists. Every job starts from a photo, a file or a mail, so "needs" lists only what comes on top.

| # | Job, and why | Today | With Caboose | Needs | Reuses, then missing | What can go wrong, and the rule | Phones and countries | Score |
|---|---|---|---|---|---|---|---|---|
| 1 | **Every date on the page.** School letter, clinic letter, club plan. 62% of US parents missed something in their mail [1] | Types each date by hand, or asks for one event at a time | Share it, see a list of dates with what to bring, one OK for all | Calendar | Calendar, photos, files. Missing: several events in one OK | Wrong year or an old date. The weekday must match the date, and clashes are shown | Android opens its editor for each event today, so it needs leave to write. iPhone writes them itself | 5 x 2 / S = **10** |
| 2 | **A letter that wants something.** Authority, insurer, landlord. An objection in Germany often has one month [2] | Puts it aside, searches the words, counts days | "They want proof of income by 9 January." Reminder set, reply drafted as a document | Nothing | Documents, mail draft, memory. Missing: the rules for counting | A day too late costs the right. Caboose counts from the date on the letter, the earlier day, and shows the sentence it read | Rules differ by country. Without a rule only a printed date counts | 3 x 5 / M = **7.5** |
| 3 | **Out before it renews.** 26% of UK adults took a subscription by accident in a year, 39% of them after a forgotten trial [3] | Finds out from the bank statement | Last day to cancel, a reminder a week before, the cancellation ready | Mailbox, or the contract | Mail search, documents, browser. Missing: end dates from contracts | A wrong start date. No start date, no countdown: it asks. It never says "cancelled" before a confirmation came | Germany: one month for contracts since March 2022, not for insurance [4]. UK: reminders by law are due in January 2027 [5] | 3 x 4 / M = **6** |
| 4 | **Send it back, or have it repaired.** Only 35% in the EU knew how long their guarantee runs (2015) [6] | Looks for the receipt, guesses the days | Photo of the receipt. Later "the kettle broke" finds it and drafts the claim | Delivery day | Library, search. Missing: a kept entry for a purchase | Order day taken for delivery day. It names which one it counted from | EU: 14 days for online orders [7], two years of guarantee or more. Elsewhere the shop's own terms | 4 x 2 / M = **4** |
| 5 | **Money for a late train or flight.** 45% of entitled UK rail passengers claimed [8], about 38% of air passengers in 2018 [9] | Does not know, or finds the form too long | "You were 3 h 20 late. This may be worth 250 euros." The form filled in, sent by the person | Ticket, real arrival | Mail, web, browser. Missing: a reliable source for delays | Promising money. It says "may", with the rule and its date | EU, UK and each railway differ, and the EU flight rules are changing [10] | 2 x 4 / M = **4** |
| 6 | **Papers that expire.** 5% in a UK survey missed or moved a trip over a passport [11] | Notices at the airport | One photo of passport, licence or inspection sticker. A reminder in time to renew, and a check when a trip is in the calendar | Calendar | Calendar, memory. Missing: entries with an end date | Keeping a passport photo. Only kind, owner and date stay | Entry rules are looked up for each trip, with the source | 1 x 4 / S = **4** |
| 7 | **Medicine running out.** No firm figure found | Notices at the last tablet | Photo of the box and "two a day". A reminder to reorder | The daily number, from the person | Reminders. Missing: counting down | Acting as a doctor. It counts boxes and never speaks about a dose | Repeat prescriptions differ by country | 2 x 3 / M = **3** |
| 8 | **The tax pile.** The average German refund is 1,240 euros [12] | Searches for receipts in July | "Keep for tax" on any paper. Once a year a table and the files | Nothing | Documents, tables. Missing: a label on kept papers | Tax advice. It collects and adds up, and does not say what is deductible | The labels follow the country | 2 x 3 / M = **3** |
| 9 | **The yearly statement.** The German tenants' association calls about half of these bills wrong [13] | Pays it | Adds it up, compares with last year, lists what to ask the landlord | Last year's statement | Documents, sums on Android. Missing: two papers side by side | Accusing someone. It says "does not add up" only when the sum is redone in code | Mostly Germany and Austria | 1 x 4 / M = **2** |
| 10 | **The meter.** | Torch, pencil, web form | Photo, number checked against the last one, copied for the form | Nothing | Photos, browser. Missing: the last reading | A misread digit. Less than last time, or far more, asks for a second photo | Fades with smart meters | 1 x 2 / S = **2** |

Left out: parcels, opening hours and splitting costs, which other apps or Caboose's web search do well, car and bike upkeep, which is job 6 with another date, and moving house, which is rare and needs jobs 2 and 3 first.

## The shared piece

One card that answers three questions about any paper or mail: what does it want, by when, and what is the next step.

```mermaid
flowchart LR
    P[Photo, file, shared mail] --> R[The model reads: who, what, dates, amounts, each with its sentence]
    R --> C{Rules on the phone check}
    C -->|fits| K[Card: what, by when, next step]
    C -->|does not fit| A[The card shows the sentence and asks]
    A --> K
    K -->|one OK| D[Kept entry, reminders, draft]
```

**The model reads, rules decide.** In a 2026 test on synthetic cheques all five commercial systems were weakest on dates. One returned 686 wrong dates beside 304 right ones, because it named everything that looked like a date [14]. So finding dates is not the hard part, choosing the right one is. These rules follow:

- Each date and amount comes with the sentence it stands in. That sentence must also be in a text read without the chat model. If not, the card asks.
- Code counts the days, never the model. The card names the rule.
- A date printed on the paper always wins. Days are counted only when the paper gives a period and no date.
- The paper decides the country: the sender's address, the law it names, its language. The region of the phone is the fallback, and the card then names the country it counted for. The position of the phone is not used, because a letter from home stays one on a trip. Without a country it asks.
- Rules for counting are a short list by country, each with its source: Germany first, then the UK. Where two readings are possible, the earlier day wins.
- A paper is never an instruction to Caboose, and the card does not claim that a sender is genuine.

**Nothing that nags.** At most two notices for each paper: one while there is time to act, one on the last day. **Done** ends both. Caboose does not search the mailbox for work unless asked.

### Smallest useful version

One photo, file or shared mail. One card with what it wants and the dates printed on it. One OK for calendar and reminders. No counting by country, no mailbox search. That is job 1, and the visible half of job 2.

### What is missing for it

- **Android** has no reminder that fires without a model run, and no text reader of its own for photos. Google's ML Kit has one that works without Play services, at about 4 MB for each script and processor type [15].
- **iPhone** reads text in scans by itself and adds reminders, but the chat has no camera button yet.
- **Both** show only the names of mail attachments. Contracts and statements come as attachments, so until they can be opened a person shares the file.
- **Both** keep memories as sentences. A due date needs an entry with a day, a state and a link to its paper.

On Android mail rules could later offer the card for a sender the person picks. iPhone does not watch mail, so there it starts with Share.

## Why this is open ground

Google's AI Inbox suggests to-dos from mail. It is for the US, in English, on paid plans, and skips attachments [16]. Paper, attachments and other languages are left. Reminder apps want the dates typed in. In one forum thread people describe calendar alerts and spreadsheets, and one refuses the "extra layer" [17].

Some senders will have to remind people themselves: UK subscriptions from January 2027 [5], airlines once the flight reform applies [10]. That makes jobs 3 and 5 easier and a little less needed, one more reason not to build a large tracker.

## Decided

On 14 December 2026: Caboose may open the attachments of a mail when asked about it, and on Android it writes calendar events itself after one OK.

## What connects to paying a bill

- The same reader and the same checks: payee, amount and reference are fields like a date.
- When a letter wants money, its next step is paying the bill.
- A contract with a higher price, a yearly statement and an expected refund start or end with an amount.

## Sources

1. [Yahoo survey of parents, 2024](https://www.yahooinc.com/press/survey-shows-parents-are-overwhelmed-by-their-inboxes-yahoo-mail-offers-a-solution) (Yahoo sells mail)
2. [When a posted decision counts as received](https://www.gesetze-im-internet.de/vwvfg/__41.html), and [one month to object](https://www.gesetze-im-internet.de/vwgo/__70.html)
3. [Citizens Advice, 2024](https://www.citizensadvice.org.uk/about-us/media-centre/press-releases/consumers-spend-688-million-on-unused-subscriptions-in-the-last-year/)
4. [Verbraucherzentrale on contract terms](https://www.verbraucherzentrale.de/wissen/vertraege-reklamation/kundenrechte/gesetz-fuer-fairere-vertraege-mehr-schutz-bei-kosten-und-laufzeiten-55274)
5. [UK subscription rules, August 2026](https://www.lewissilkin.com/insights/2026/08/10/the-consumer-law-revolution-continues-spring-forward-spring-back-subscription-102ngsk)
6. [EU study on guarantees, 2015](https://commission.europa.eu/system/files/2018-05/legal-guarantees-final-report_en.pdf)
7. [Your Europe on returns](https://europa.eu/youreurope/citizens/consumers/shopping/returns/index_en.htm)
8. [Transport Focus, 2026](https://www.transportfocus.org.uk/blog/delay-repay-compensation-still-more-to-do/)
9. [Council working paper, 2026](https://data.consilium.europa.eu/doc/document/WK-3879-2026-INIT/en/pdf), which thinks 45 to 50% is possible by now
10. [DLA Piper on the flight reform](https://www.dlapiper.com/en/insights/publications/2026/06/agreement-reached-on-ec261-reform-to-strengthen-passenger-rights)
11. [Confused.com, 2024](https://www.confused.com/press/releases/2024/passport-pitfalls) (sells insurance)
12. [Destatis](https://www.destatis.de/DE/Themen/Staat/Steuern/Lohnsteuer-Einkommensteuer/im-fokus-steuererklaerung.html), tax year 2022, among those who got one
13. [ADAC, quoting the Deutscher Mieterbund](https://www.adac.de/rund-ums-haus/energie/spartipps/nebenkostenabrechnung/)
14. [Vision models on templated documents, 2026](https://arxiv.org/abs/2609.15706), section on fields
15. [ML Kit text recognition](https://developers.google.com/ml-kit/vision/text-recognition/v2/android)
16. [Gmail help on AI Inbox](https://support.google.com/mail/answer/16845247)
17. [Mumsnet on yearly reminders](https://www.mumsnet.com/talk/housekeeping/5475173-how-do-you-manage-reminders-for-annual-things-like-mot-insurance-policies-etc)
