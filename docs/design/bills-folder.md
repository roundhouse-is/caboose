---
type: Design
title: Your bills
description: A folder for bills and subscriptions that the person starts with a tap, like Your health and Your shopping. Papers, scans and mails join it by themselves; an invoice and its reminders, fees and dunning letters become one payment case, matched by number, payee and the sum of the amounts, and medical bills by treatment day and doctor; sections chosen by the server's decision model; what a row shows and what only the case shows; insurer shares and refunds kept separate from owner debt; subscriptions with the day to cancel; reminders before the pay-by day and a late state that follows the papers; paying through Pay a bill; totals; Your turn; consent; concepts, slices and open questions.
status: draft
tags: [design, folder, bills, payments, subscriptions, reminders]
---

# Your bills

**Verdict.** Bills get a folder of their own, **Your bills**, started by one tap like [Your health](health-folder.md) and [Your shopping](shopping.md). Its unit is the **payment case**: the first invoice and every reminder, fee and dunning letter that follows it, as one row with one amount, one pay-by day and one state. Cases sit in sections that the server's decision model picks from plain facts on the paper. A row shows who, what for, how much, by when and the state. The account, the reference and the code stay inside the case, where the person pays. Paying is [Pay a bill](pay-a-bill.md) as it is. Slice 1 is built: a folder made from a bill, see [Folders](../architecture/folders.md#a-paper-that-is-a-bill).

The owner asked for it on 19 December 2026, after scanning a payment reminder from a billing service. Every payee, number, amount and date on this page and in the mock is invented. The question of folders whose layout is made for what they hold is answered in [Generated folders](generated-folders.md): this folder is the first one built from its blocks.

Mock for review: a single page with three concepts side by side, light and dark, and the recommended one at the largest text. It is kept with the review, not in the tree, until the owner has read it.

## What the owner saw

A scan of a payment reminder became a generic folder. The reminder: an invoice of a doctor, collected by a billing service, a reminder fee added to the old amount, a new total, a pay-by day, a GiroCode, the patient, the doctor and the invoice number.

| Seen | Why it hurts | In this design |
|---|---|---|
| The folder is called "New folder" | Nothing in Library says what it is | A bill goes into Your bills, and its case is named after the payee: "Praxis Dr. Muster" |
| "Where it stands": "A money mail from Saturday 19 December asks you to pay the outstanding invoice amount. Next, you will receive an answer in a new folder." | It was a scan, not a mail. The second sentence is not true of a bill: nobody answers | The case line is drawn by the app from entries: "Reminder 1 for the invoice of 3 November. 189.90 EUR by Wednesday 30 December." No model sentence on a case |
| Two chips on top: the invoice number and the raw IBAN | The account is the least useful fact for deciding anything, long at the largest text, and the one criminals change | The row has no account. The case shows the account and reference in **Pay**, each with **Copy**. The account comes up in a row only when it changed, as a warning |
| "Mail checked today at 17:17, Look now" | A folder made from one scan has no mailbox | The mail status line shows only when Your bills reads a mailbox, see [Reading mail for a folder](mail-reading.md) |
| No pay-by day | The one date that matters is missing | Pay by is in every row, and a reminder is set |
| No link to the invoice it reminds about | The person cannot see that 187.40 became 189.90, or whether the first one was ever received | The case holds both papers, in order, and the sum: 187.40 + 2.50 fee = 189.90 |
| Nothing says it is a reminder with a fee | The person cannot tell a new bill from a late one | State **Reminder 1**, and the fee as its own line |
| A timeline row repeats the step | Says the same thing twice | The case has its own steps: Invoice, Reminder 1, Paid |

## What exists today

| Piece | Where | Use here |
|---|---|---|
| Reading a bill: codes, words, checks of account, reference, amount and due date | [Bills](../architecture/bills.md), `bills/` on Android, `Bills/` on iPhone | Every paper of the folder is read this way first. Nothing new to read a bill |
| Bill card and the bank app handoff | `ui/BillCard.kt`, `UI/BillCard.swift` | **Pay** in a case opens this card, unchanged |
| Kept payees and accounts, after **Keep** | Table `bills` | The "account changed" check, and the payee of a case |
| A paper that may want more than money | [Letters](../architecture/letters.md#bill-or-letter) | A dunning letter that also threatens a court step is read as a letter too |
| Folders: entries with a sentence each, papers, mails, reminders, Your turn | [Folders](../architecture/folders.md) | The store. A case is a group of entries; no new store |
| Kinds chosen by a tap | Your health, Your shopping | **Your bills** on step 1 of New folder |
| Totals by currency, only checked amounts | `FolderExpenses` for trips | Totals of the month, the same rule |
| Decision model, `noul` and `choice` questions | `net/Decide.kt`, `Net/Decide.swift` | The section of a case, and whether a paper belongs to a case when no number says so |
| Plain reminders, Your turn rows | [Your turn](actions.md), `remind/` | Pay by, late, cancel by |

Nothing bill-specific is kept beyond one bill: no case, no state over time, no subscription.

## Concepts

| | A. One list by pay-by day | B. Sections of cases | C. A folder per case |
|---|---|---|---|
| What it is | Your bills is one list, soonest first, every paper a row. Reminders are rows of their own | Your bills opens on **To pay next**, then sections: medical, subscriptions and contracts, one-off bills, fines and fees, taxes. One row per payment case | Each bill and its reminders is a folder in Library, as today, but named and shaped for a bill |
| The owner's example | Two rows, the invoice and the reminder, with different amounts | One row, "Praxis Dr. Muster, Reminder 1, 189.90 EUR, pay by Wed 30 Dec" | One folder, "Praxis Dr. Muster", with both papers |
| Subscriptions | Rows among bills, each month again | Their own section, one row each with per month and per year | One folder each, never closed |
| Totals | Easy, but double counts a reminder | Per month, each case once | None across folders |
| Levers | A filter by kind would be needed | None. Sections are made for the person | None |
| Library | One folder | One folder | Dozens after a year |
| Cost | Least | Cases and sections are new; the rest is built | Small, but it does not answer the owner |

**What was built.** B was built first, and [the page](#the-page) took its place after a first look through a year of mail showed what it does not do. The case, the sections and the join of reminders stay from B. What changed is what the main page is sorted by: what there is to do, not the kind of a bill. A and C were left out, A because it counts a reminder twice, C because it fills Library and nothing sees all bills at once. A case that becomes a dispute gets **Keep track of this** and a folder of its own, as an order does in Your shopping.

## The page

| Part, from the top | What it shows |
|---|---|
| Looking through your mail | Only while the first look goes on: mails looked at, all mails of the span, and how far back it is. After it one line says what was found |
| Is this paid? | One question for all bills that are more than 30 days past their day without a reminder. It names them: a single one with its name, its sum and its day, of several the first three with name and sum, then "And 2 more". What a bill is for is not on it, as on every row while the lock is shut. **Look at them** or **All 5 paid**, with **Undo**. That marks only the bills it counted |
| To pay next | The first bill as a card with **I paid it** and **Pay**, then two rows, then "2 more". While the question above is shown there are three rows and no card |
| Have a look | Bills that lack an amount or a day, need an answer, mention an insurer without stating the owner's share (a calm **Check who pays** item, never a full-sum reminder), senders that may have sent bills, or ambiguous same-day duplicate receipts grouped as one compare row showing the short merchant display name with the legal suffix stripped (for example "Looma AI: 2 receipts?" instead of "Looma AI Limited"). Absent when empty |
| The month | What is to pay and what was paid, a row for each currency, never added up across currencies, and what is not counted. Main totals count the owner's share only (or full cash paid when the person pays in full before a refund); a muted **Insurer rest (excluded)** line appears when non-zero, and an expected insurer refund waits on its own **Waiting** line instead of lowering **Cash paid**. A sum without a currency gets the one that its papers name, or that all the other bills of the company name, when that is a single one. Else it is in no sum: it has a row of its own, "1,199.00, currency not read", that opens its bill, where **Add the currency** ends it. Hidden until the first look is done, because half a sum is a wrong sum |
| **Recurring** | One row per recurring series (monthly, quarterly or yearly), manual and auto-pay alike, grouped by normalized merchant name and currency. Shows the category, auto-pay or pay-by-hand state, last status, charge count and typical amount or range |
| The line with Undo | The bill as its row names it, then what was done: "Water works: marked paid". It is the same in the questions, and on the row of Your turn |
| **All bills** | One row. Its page shows bills under plain category [shelves](#sections), open bills first, with recurring series collapsed to one row each and folded **Taxes & fines** |
| Mail checked | Small, at the foot. On top only when something is wrong. A tap opens **Where to look** |

**Add** stands in the bar, as in [every folder](dossiers.md#one-add): a mail that Caboose missed, scan, photo, file, and a bank statement.

| Page | What it is for |
|---|---|
| A bill | The amount, the state, one main button for the best way to pay this bill, **I paid it**, the other ways, and its papers. **Pay** opens this page and never pays by itself |
| A bill nobody knows about | **I paid it** or **Not paid yet**, with **Undo**. The ways to pay come after the answer |
| What is missing | The paper on top and one field below. A typed value says "you typed it" on the bill |
| Are these bills? | One card for each sender: **It is a bill** or **Not a bill**, with **Undo** |
| Read, but no bill | Lists what was read and gave no bill, with **Read it again**. It opens from **Where to look**. A mail that was missed is [picked by hand](pick-mails.md) |

**Are these bills?** never lets a sender in or shuts one out. The last three answers of each kind go along with the next question to the model as examples, with the name or the domain of the sender and the subject, marked as text to judge and not as instructions. After **It is a bill** the next look also judges the mails of that sender that were left out.

**Why not by kind any more.**

| Concept B | Now | Why |
|---|---|---|
| Sections by kind on the main page | Under **All bills** | Most bills of a year are paid. What is left to do gets lost between them |
| Papers and mails also as lists on the main page | Only on the page of their bill, a mail and its PDF as one row | The same bill stood there twice |
| A mail without a bill stays as a row | It leaves the page and can be found under **Where to look** | What is not a bill is not worth a row |
| The mail line on top, always | On top only while it reads or when something is wrong | Nothing to do about it when all is well |
| Late as soon as the day has passed | At the first look, old bills are asked about once, together | Many were paid at the bank long ago, and a first page full of red would be wrong |
| The month as one sentence | Short rows, one for each currency | Three currencies in one sentence cannot be read |
| Phone and power under one "Power, phone, rent" list | Recurring bills grouped into series on the home page under **Recurring** (marking auto-pay vs pay by hand), and split into plain shelves under **All bills** | The person needs one calm row per recurring service, clear categories, and which ones need paying by hand |

## How papers, mails and scans join

| Way in | What happens |
|---|---|
| **Scan a bill or letter** in the plus menu, a PDF or picture shared with Caboose | The bill card as today. Once Your bills exists, the bill is kept in it by itself, with **Undo** and **Not a bill**. Before that, the card offers **Start Your bills** once |
| A bill in a chat | **Keep in Your bills** on the card. A chat can say "put this in my bills" with the `folder` tool |
| An invoice mail, an invoice attached to a mail | Read only from mailboxes turned on for Your bills, each off until turned on, as for every folder. Its PDF is a paper of the case |
| A paper already in another folder | **Move to another folder**, see [Tidy up folders](tidy-folders.md). A bill stays in a trip folder for its expenses and also counts in Your bills, linked, not copied |
| A paper or picture in Library | **Add to a folder**, then Your bills |
| A subscription seen in a chat, a contract PDF, an order confirmation for a plan | Becomes a recurring series row, see [Recurring series and subscriptions](#recurring-series-and-subscriptions) |
| A bank statement the person shares | Only to mark cases paid and find subscriptions, see [Paid, and how it was checked](#paid-and-how-it-was-checked). Caboose never signs in to a bank |

**Starting it.** Step 1 of New folder has **Your bills** beside Your health, Your shopping and A trip. Step 2 lists mailboxes, all off, with the line of [Where to look](mail-reading.md#where-to-look-for-your-shopping-and-your-health) on what is read. Step 3 is how far back, with the last 12 months chosen, so a yearly contract is found. Starting it from a bill card skips the steps: the folder holds that bill and opens. Asking a chat "collect all my bills and group them" starts it the same way, see [Generated folders](generated-folders.md#from-a-sentence-to-a-folder).

## The payment case

A case is one debt: what was billed first, and everything that asks for it again. It has one payee, one amount owed now, one pay-by day and one state.

### Which papers are one case

The first row that fits decides. Codes and rules decide first; the model only proposes.

| Order | Fits when | Result |
|---|---|---|
| 1 | The same invoice or reference number, sign by sign after spaces are taken out, from the same payee or the same account | Same case, when nothing else differs. Else **Compare** |
| 2 | The same payee, a number that the new paper names as the earlier one ("your invoice of 3 November"), and the new total equals the earlier amount plus the fees and interest the new paper lists, to the cent | Same case |
| 3 | Medical: the same treatment days and the same doctor's name, as printed, also when the billing service differs | Same case when the amounts also add up. Else **Compare**: "Is this about the same treatment?" |
| 4 | The same payee, an amount that adds up, no number, whichever of the bill and its reminder came first | **Compare**, with both papers side by side |
| 5 | The decision model says the paper follows an open case, at 0.6 or more | **Compare**, never joined by the model alone |
| 6 | A plain bill from the same payee, with the same amount and the same pay-by day as a bill that is listed, paid or not, where not both name a number | **Compare**: it may be a second copy |
| 7 | A receipt or paid invoice that stands alone, also in two copies, and a bill from the same payee with the same amount, or with that amount left to pay, where not both name a number. Not when it was paid 28 days or more before the pay-by day: then it belongs to the bill before | **Compare**: the receipt may be that of the bill |
| 8 | None | A new case |

A paper with the number of a case, but with no name and no account to compare, belongs to it when the amount agrees.

**A bill joins a case without a question only when nothing that both name differs: the sum, the pay-by day, the account.** When one of them differs, **Compare**. So a corrected invoice, a new pay-by day or a new account is never passed over in silence, and a paid bill never says that a different one is paid. A receipt settles a bill of the same sum, and not one that was to be paid 28 days or more after it. A reminder, a final notice and a collector's letter join by their number, since they ask for more and later by their nature; when their fees do not add up, the case says so. A reminder or a final notice that names another account than the case is asked about, so money never goes to a new account without a word. When several cases have the number and none of them names the account, the question is about one that names another account first: a receipt names none, and so agrees with every account. When a reminder names the account of one case and its sum is that of another, it is asked about. A collector has an account of its own, and the case says who it is with, also when its letter asks for the same as the last reminder. When its letter comes before the invoice, the invoice asks. While a receipt or a paid copy waits for the answer, the bill is "Paid? Not known": not late, and without a notice.

**The number of a contract** stands on the bill of every month or quarter. The person is asked about the second bill. After that each new one goes where the last one went: into the case, whose newest paper is then to pay, or to a case of its own. Direct debits with one number are one case and are never asked about.

**A receipt with that number** does not say which month it paid. It goes to the open bill whose pay-by day is nearest to the day the money went. That is done without a question only when no open bill of another month is within 21 days of being as near; else the page asks about the nearest one first, and after **Not the same** about the next. One that names no day is asked about whenever more than one month is open. When the months stand together as one case, it asks too as long as the month before is not known to be paid. A second copy of a receipt, with the same sum and the same day, pays nothing more. The tests make every row of three months, with each paid early, late or never and its receipt before or after the next bill, and hold two rules over all of them: no receipt pays another month without a question, and true answers end in what is true.

**A direct debit and a bill** of the same sender and sum, where not both name a number, stay apart until the bill's pay-by day has passed. Then, instead of calling it late, the page asks once whether they are the same, when the money was taken from 28 days before that day to today. One debit pays one bill: it is asked about with the one whose day is nearest. After **Same bill** the bill is paid by the debit. After **Not the same** it is late, and no other debit asks again. A receipt that came when the bill was asked about with another one is asked about in the same way.

**The question says what differs.** Under "Is this the same bill?" stands "It has the number of that bill, but another account. Check it before you pay.", "but another amount." or "but another day to pay by." With several differences the account is said, else the amount. A question that does not rest on the number adds "The account is another one. Check it before you pay." The lines that differ have the colour of a doubt and the word "Compare" in both boxes.

**No bill is paid into an account that is asked about.** While two papers with one number name two accounts, neither has a way to pay: not on its page, not in its row and not on its card in a chat. Both pages ask the question, "I paid it" stays, and neither answer is red. The card has **Look at it**, which opens the question on the page of the bill. It is answered there in a closed folder too, with **Undo**, and that folder still has no way to pay. The account of a bill is that of all its papers: one that a receipt or a direct debit has settled is still compared by the account on its invoice. When the page asks about the sum or the day first and a further bill with the number names another account, it says "Another paper that may be about this bill names another account. You can pay after your answer." It does not say so of an account that the person has already said is that of another bill. The card in a chat, and what an assistant reads of the folder, say "Another paper may be about this bill, and it names another account. Answer that in Your bills before you pay." After **Same bill** the page and the card say "New account. Last time it ended in 000. Call them on a number you already have." until the bill is paid. When the account to pay into was on an earlier paper already, such as when a reminder goes back to the first one, it is not called new: "Another paper of this bill names another account. It ends in 051. Call them on a number you already have." So they do for papers that an earlier version put together. A paper that names no account does not hide the one that another paper of the bill names.

**A question ends only by an answer**, or when one of its papers is removed. Other papers can join either side meanwhile. After **Not the same** an older bill with the same number is asked about next. When the refused one was of another month, the number is a contract's, and bills of other months are not asked about.

**What was paid.** The word "I paid it" and a receipt pay a bill that asks for no more. The word counts for all papers of the bill that had come by then, when their days to pay by are less than 28 days apart. A receipt of before counts for a new day to pay by that is less than 21 days later. So the payment of one month never pays the next.

**A part of a bill.** A receipt, a direct debit or a paid invoice for less than its bill never pays it, and is always asked about. After **Same bill** the bill stays open with the rest, whichever of the two came first: the page says "50.00 of 84.00 paid, 34.00 EUR left", and what is left is the sum in the lists, the month, Your turn, the notices, the ways to pay and the payment card. **I paid a part** stands beside **I paid it** and asks for the sum, with **Undo**. The whole of the rest is no part and marks the bill paid, and more than the rest is not taken. The menu has **Take back the part you paid**. Once the parts make the whole sum the bill is paid. **Not paid after all** takes back "I paid it" and is there only then: papers that paid a bill are parted from it, not taken back.

**What is left** is the sum of the newest paper that asks for money, less each part once. This table is the whole rule, for both apps:

| Part | What it does |
|---|---|
| A receipt, a direct debit or a paid invoice that is with the bill | Comes off, on the day it names |
| A part that the person told | Comes off |
| A paper of the same sum as a part that the person told before | Is the paper of that part and joins without a question. One paper is of one part |
| A paper that was asking when the person told a part of its sum | After **Same bill** it takes the place of that part |
| A paper that was with the bill before the person told a part of its sum | Both come off: the word is about a second payment |
| A second paper of the same sum | A payment of its own only when both are of one kind and name different days. A receipt for a direct debit is the same payment |
| A credit note for less than the bill | Comes off, and stands as "credit note 20.00", not as paid. It never becomes the bill. One for the whole sum stands for itself, with its question |
| Money in another currency | Comes off nothing. The page says "The receipt is for 20.00 USD and this bill is in EUR, so nothing is taken off." and that the person can say what they paid |
| Money for another month | Comes off nothing |

A reminder can know of parts already. Its fees are its own, and are left out when the sums are compared:

| The reminder asks for | What comes off its sum |
|---|---|
| The whole sum again | Every receipt, paid invoice and word: it crossed with them. No direct debit and no credit note from before it: the debit may have failed |
| Less, by just the sum of some parts from before it | The other parts. A receipt that comes later counts as from before it when its payment went before |
| Less, and no parts make the difference | Only what came after it. Nobody can tell which parts it knew, so more stays open |
| More or less, with no bill before it | The parts when they are the whole sum without the fees, else none from before it |

So a bill is never paid while something is left, and never more is left than its newest paper asks for. The tests make every row of up to three payments from `left` in `bills-pairs.json`, each known in every one of these ways, with a reminder at every place, and check the sum after each step.

- A card in a chat that was made before the part was paid says what is left and has one way on: **Pay what is left**, which puts the rest on the card. Nobody typed that sum, so the card does not say so.
- When the part is taken back, a card for the rest says "The part you paid was taken back, so 84.00 EUR is to pay." and has **Pay the whole sum**. It has no "I paid it" until then, which would close the card while the part is open.
- A version that does not know parts shows the bill as open with its whole sum, and the receipt as a payment of its own. It never shows the bill as paid.
- Nobody is asked about a receipt for another sum when not both papers name a number: it may be of any bill of that sender. So it is with a receipt and a corrected invoice, and with a receipt for a part. The person says there that they paid a part.

**The newest paper of a case** is the newest one that asks again, says something new, or settles it. "Something new" is another sum, account or later day, once the person said **Same bill** or an earlier version joined it. A second copy of the invoice never is, whenever it comes: it takes no fee off a reminder and makes no paid bill late. An invoice that is put in after its receipt stays paid. A reminder older than the last one, or the same one again, changes nothing. A copy that the person marked paid settles the case too, and **Not paid after all** takes the word off both. What each pair of papers comes to, in both orders, is in `bills-pairs.json`, which both apps are held to. The same file has the papers from which the tests make every row of three, with the answers of the person, and hold these rules over all of them.

A billing service (a medical billing office, a collection agency) collects for someone else. The case keeps both: the **creditor**, whom the debt is owed to, as the row's name, and **paid to**, whose account is on the paper, inside the case. The payee rule of [Pay a bill](pay-a-bill.md#bills-without-a-code) stays: the name beside the account is handed to the bank.

**The sum is checked in code.** The new paper's lines (old amount, fee, interest, costs) must add up to its total, and the old amount must equal the open amount of the case. What was paid in parts is taken off first. When the sum does not hold, the case shows both amounts and "These do not add up: 187.40 + 2.50 is 189.90, the reminder asks for 192.40." The person decides; nothing is joined by a guess.

### What a case holds

| Line | Example | From |
|---|---|---|
| Name | Praxis Dr. Muster | The creditor on the paper |
| What for | Parking fine | The paper's own words, shortened by rule: "Treatment", "Electricity, December advance", "Parking fine of 2 December". Blank for a medical bill while the lock is shut |
| For whom | Shown only when it is not the person: "For Mia" | The patient or customer name on the paper, against the person's own name |
| Amount now | 189.90 EUR | The newest paper of the case, which is never a copy |
| How it adds up | Invoice 187.40, reminder fee 2.50 | Each paper's lines |
| Pay by | Wednesday 30 December | The newest paper. "Within 14 days" is counted from its date, and the case says so |
| State | Reminder 1 | See [States](#states) |
| Steps | Invoice 3 Nov, Reminder 1 15 Dec, each opening its paper | The papers in order |
| Pay | Account, reference, amount, **Open in my bank app**, **Show the code**, **Copy details** | The bill card |
| Paid to | Abrechnungsstelle Nord, DE89 3704 0044 0532 0130 00 | The paper, checked as in Pay a bill |

### What a paper is

What a paper is comes from the server's model, never from a word list: a bill to pay, a direct debit, a paid invoice, a receipt, or not a bill at all. It gives the fields of the paper with it, and code finds the line that each stands in and keeps only what is on the paper: the amount among its amounts, a day among its days, the account among its accounts that check out, and every other value in its line. A field that the model gave for the mail, but that stands on the paper that came with it, counts for the paper. A bill to pay needs an amount, and a payee or a day; in Your bills the amount alone is enough, because each bill is [looked at once more](#an-invoice-that-you-sent). An account is one way to pay: many bills have only a code or a link, so a bill without an account is kept, and says how it is paid. See [Ways to pay](../architecture/folders.md#ways-to-pay).

The person is asked to look at the sum only for a reason, and the page names it: two readings that differ, a sum from before a payment was taken off, a paper with other sums that nothing explains when the server read none, words of a credit note or a direct debit, or codes that do not fit the print or each other. A paper with one sum is not asked about, also when nothing else on it confirms it.

A direct debit is a case whose money is taken on its day: "Collected on 2 Jan", no Pay button and no reminder to pay. An invoice that was charged to a card or a wallet, or paid online, is a paid invoice, also when only the mail that it came with says so. One that will be charged by itself is a direct debit with its day. A link to pay with, or a payment that failed, leaves it a bill to pay. A receipt or a paid invoice with no bill to join is a paid case of its own, "Paid 21 Dec, by mail", counted in the month's sum. And when an invoice, its receipt and the mail about it are all there, they are one bill, not two or three: a receipt that names the invoice's number joins it by row 1.

A mail or paper that gave no bill says so on its row, "No bill found in it.", and offers **Read it again**, which drops what it gave and reads it once more with the newest reading. The empty card, "No bills yet", shows only when the folder holds nothing at all: with papers found but no bill, the papers are shown without it.

### An invoice that you sent

Not every invoice in a mailbox is one to pay. A person who works for themselves has the invoices that they sent, often as a copy at another address. By such a paper somebody owes the person.

Caboose knows the addresses of the person, and no company of theirs. So the server's model is asked about each open bill once, with the paper, its mail, to whom that mail went, and the addresses: who is paid, who is billed, where the person's own name stands, and whether the money was taken already. Its word alone hides no bill: only an answer of the person makes an invoice one that they sent.

| What is known | The bill |
|---|---|
| The person is billed by name, whatever they answered before. A word that any mailbox may have, such as info or office, is no name | To pay |
| The mail went to the person and nothing speaks against it | To pay |
| The mail went to somebody else and the paper bills somebody else, or the model takes the person for the sender | One question: "Did you send this invoice?" |
| The person put the paper in without a mail, and the one who is billed has no name that their addresses show | One question: "Did you send this invoice?" |
| The person said yes for this company before. Its account names it too, where its name was read in another way | An invoice that they sent, when it is to the same customer, or has the known account and its mail went to somebody else. Any other is asked about, also one with a new account |
| The person said no for this company, or for a bill to the one who is billed now | To pay |

| Answer | What follows |
|---|---|
| **Yes, I sent it** | The paper and its reminders leave the bills. Later invoices of that company to its customers ask nothing, and a bill to that company is one to pay. A collector who wrote about the invoice is no company of the person |
| **No, I have to pay it** | A bill to pay. Later ones of that company ask nothing, also with a new account, which the payment card still points out. That the person has to pay for a company does not make its own bills ones that they sent. What counted as sent by an earlier yes comes back. Another doubt, such as a credit note, is the next question |

Until the answer the bill stands under **Have a look**, is in no sum, gives no notice and has no **Pay**. Both answers have **Undo**.

An invoice that the person sent is never to pay, late, counted, a subscription or part of another bill, and its account is not offered to pay into. One quiet row at the end of the page, **Invoices you sent**, opens them, each with its paper and **This is a bill I have to pay**. The menu of a bill, open or paid, has **I sent this invoice** for one that nobody asked about.

The papers of a [medical bill](#medical-bills) stay under the lock when the person sent it, with their mail. While the lock is shut its row says "An invoice" and names nobody, since the customer is a patient.

The same look fills what a receipt or a bill lacks, such as its name. When the model names nobody, the sender of the mail does, if the paper has that name and the mailbox is one of that company, and else the title of the paper. It is never a person who passed the paper on, nor the one who is billed. An account that the paper gives as that of the one who pays is not the one to pay into.

That money was taken, or will be, counts only with the words of the paper or the mail that say so, and the decision model has to find that they do: "Total 1.00 EUR" says nothing of it. Without them, without an answer of that model, and for an invoice that was read as paid and looks open, the page asks "Do you have to pay this?" with **It is paid**, or **It is taken by itself**, and **I have to pay it**. Before a paper closes a bill as paid, code looks at it too, whichever model called it paid: not when it names a paid sum of 0, a sum that is still open, only an if such as "if you have already paid", or a payment for an earlier bill or of another sum. A receipt for a part counts for that part. The words are known in German, English and French. An old bill is asked too, before it counts as one of the older bills, and no way to pay is offered until the answer. A paper that gives money back is asked about as a possible credit note before it can be paid. A bill that nothing names is called "A bill", stands under **Have a look**, is in no sum, and its main button opens the paper. Bills of an earlier version are looked at once too, a few at each reading, and none that the person already said something about. The look changes no answer of the person: paid, not paid after all, the same bill or another one, no bill, the right account, a sum or a day. Earlier versions did not keep every such word, so a bill of theirs that is open is never called paid by the look.

### An answer counts for the next bill

A company bills the same way each time. So an answer about one bill counts for its other open bills that ask the same, those that wait and those that come later. It only answers a question: a bill that asks nothing is never changed by it. A move to another [section](#sections) was kept that way before.

| Answer | Also counts for | It asks again |
|---|---|---|
| **There is no day** | A bill of the company that names no day, also with another account | The paper names a day. Then that day counts and nothing is asked |
| **It is taken by itself** | One in the same doubt, whose own paper says that the money will be taken | The paper says nothing of it, only offers it, or speaks against it. Also a sum of more than twice the largest one that the person said this of, or in another currency: a price goes up or a winter is cold, and more than that may be a year in place of a month |
| **It is paid** | No other bill. That one is paid is a fact about it, and no habit of the company | Always |
| **Nothing to pay** | One in the same doubt, with the same word for the kind of paper, whose paper says that money comes back | Another kind of paper, one without a word for its kind, or one whose section is not known. A medical bill always asks |
| **Yes, I sent it** | See [An invoice that you sent](#an-invoice-that-you-sent) | A new customer or account |

What is taken by itself or has nothing to pay also asks again for an account that no answered bill of that company has. A change of the account is warned about either way. Any of these asks again for another section, another one who is owed, a reminder, a final notice or a letter of a collector, a sum that is missing or in doubt, and a paper that may belong to another bill. So an answer never confirms an account or a sum, and no bill is called paid or left out by the word of another one alone.

The receipt of the answer says how far it goes, such as "No day to pay by. Also for 2 other bills of Riverside Energy: 91.20 EUR (RE-20262), 79.50 EUR (RE-20263)". Up to three are named, by the sum and the day or the number. Its **Undo** gives all of them back. A bill that follows says so on its page. **Take back your answer** in the menu takes it from this bill, and from then on it counts for no other. The ones that followed ask again, but the bill that the person answered about keeps their word when it was taken back on another one. A bill with nothing to pay has no page, so its mail under **Read, but no bill** says why and has the same menu line. An invoice that was kept with those that the person sent says when an earlier answer did it.

No model changes an answer, and there is no list of rules to look after. The answers stay on the bills themselves, so a backup and two folders put together keep them.

### Not a bill

Mail is read as a bill that is none, such as a contract with a large sum in it. **Not a bill** is in the menu of every bill, open or paid. The bill leaves the bills and the sums with all its papers. Its mail and its papers stay. It stands under **Read, but no bill** with its name and sum and "Not a bill, as you said.", and its card in a chat says the same and offers no payment. **Take back your answer** or **Undo** on the card brings it back as it was. Without a mailbox, the menu of the folder opens that list. Its page closes, and the page under it says what was done, with **Undo**. A medical one stays under the lock.

The answer says nothing of other bills of the company. It counts only for what came once more of the same bill: a second mail, a copy or its receipt, with the same sum and either the same number, or the same sender and the same day. Of two that name nobody, the day has to be the same. The bill of the next month stays a bill, and when neither says a day, the days they came tell. So does a reminder, which asks for money again, one that asks for it with a day or an account that the first did not have, and a bill that stood beside the first when the person answered. A bill that the person said something else of is never taken out by this. When the first one comes back, what came once more is matched with it, so that the two count once.

### The name of a bill

A bill that names nobody is "A bill". Its page says that nobody could read whom it is from and has **Add the name**. The menu of any other bill has **Change the name**. The typed name is the one that is shown, whatever is read later, and it is in a backup. It joins no two bills and matches no payment. It is never the owner of the account: a payment gets the name that the paper gives, and the check of a new account is the same as before. So the page says "You typed the name. The paper says HP Services Ltd." To type the name of the paper takes the typed one away.

### Folder boundaries

Caboose keeps two folders: **Your bills** (obligations, recurring plans, taxes, fines, medical bills) and **Your shopping** (orders, food, rides, and watches/gifts when used). There is no third folder and no chooser.

| Item type | Home | Rule |
|---|---|---|
| Mobile, fiber, power, rent, insurance | **Your bills** | Grouped into one recurring series per normalized merchant, currency and cadence |
| Software or AI subscription | **Your bills** | Handed off from Shopping mailboxes (`booking: subscription`) into **Software & cloud** (with a line such as "Toolforge Pro moved to Your bills (Software & cloud)" and **Undo**) |
| Food delivery, restaurant, taxi or ride | **Your shopping -> Food and rides** | Excluded from `BillMail` triage; never shown in **Your bills** |
| One-off retail receipt, shipped order | **Your shopping -> Orders** | Excluded from **Your bills** unless an unpaid invoice needs a transfer |
| Shipped order with an unpaid invoice | **Orders** + link | Stored once in **Orders**; shows a quiet link in **Your bills -> One-off bills** only while unpaid, so totals never double count |

### One bill that came in two ways

For grouping and duplicate checks, `merchantKey` normalizes legal suffixes (`GmbH`, `AG`, `Ltd.`, `Limited`, `Inc.`, `Ireland Limited`, `BV` and similar) so variants such as "Vanta Telecom Limited" and "Vanta Telecom Ltd." join one series. Compare rows on home, **All bills** and **Your bills** also show the short display name with the legal suffix stripped (for example, `Looma AI: 2 receipts?` and `Looma AI` instead of `Looma AI Limited`), for display only. The strict printed legal payee stays untouched inside compare details, receipts, bank transfers and account-change checks.

Unpaid papers are labelled **Invoice** and settled papers **Receipt**. Receipts and paid invoices are checked for duplicates by PDF hash and invoice or transaction ID even when both are settled by a paper:

- Exact PDF hash or invoice/transaction ID match merges silently as one bill with two papers.
- Ambiguous same-day, same-sum pairs without matching hashes or IDs (such as "Looma AI Ltd" mail body and "Looma AI Limited" PDF on the same day for 170.00 EUR) stand once under **Have a look** as **Same bill?** with the short display name (`Looma AI: 2 receipts?`). Inside the compare detail, side-by-side **Receipt A** and **Receipt B** keep the printed legal names, with the difference highlighted, **Open Receipt A** / **Open Receipt B**, and two actions: **Same payment (keep once)** or **Two separate payments**. Until answered, the month counts them once.

### Medical bills

Medical bills are grouped twice: each case by its numbers as above, and cases of one treatment together under a visit line, "Dr. Muster, treatment 14 October", by the treatment days and the doctor's name as printed. A lab bill that names the same doctor as sender of the sample and the same day sits under the same line. Nothing is grouped by what the treatment was.

The invoice lines of a medical bill (fee codes, a diagnosis) are shown only on the paper, never in a row or a notice. The rows stay outside the lock of Your health. The papers and mails of a medical bill, and the picture beside a missing amount, ask for it by themselves, until the person says **Not private any more** in the menu of a paper. A bill of which one paper is medical is a medical bill with all its papers, whichever came first, until the person moves it to another section. That is the one rule of [Private papers](private-papers.md#the-rule).

## Sections

Plain shelves under **All bills** replace the former grab-bag "Power, phone, rent" heading. A shelf with nothing in it is absent; **Taxes & fines** folds when quiet.

| Shelf | What belongs |
|---|---|
| **Phone & internet** | Mobile plans, landline, fiber, broadband |
| **Power & rent** | Electricity, gas, water, heating, rent and housing |
| **Software & cloud** | AI plans, apps, domains, hosting |
| **Media** | Music, video, news |
| **Insurance** | Car, home and other policies |
| **Gym & clubs** | Gyms, memberships, clubs |
| **Medical** | Treatment, medicine, therapy, care, lab, hospital (papers locked) |
| **Taxes & fines** | Tax, tax prepayments, municipal levies, parking and official fees |
| **One-off bills** | Repairs, craft work, one-off invoices, quiet links to unpaid shipped orders |
| **Uncategorised** | Category not yet known, with optional **Look up** retry |

**How a category is chosen.** The user's choice always wins and persists per merchant with **Undo**. Otherwise Caboose walks a three-step ladder and stops at the first confident answer:

| Step | Source | Rule |
|---|---|---|
| 1. Local first | Bill text and model `kind_of`, plus earlier bills and orders, past mails, category corrections and merged name variants, About me, memories, and saved People/contacts | Checked on the phone and with your server first; at 0.6 or more the category is set silently and shows its source with one-tap **Change**. When it comes from bill text with extracted line evidence, series detail (and **All bills** where applicable) shows the short lines, for example `Category from bill lines ("Mobilfunk, DSL") · Change`; otherwise it falls back to the existing wording (such as "From bill") |
| 2. One automatic web lookup | Existing [web search chain](../architecture/web-search.md) | Only if step 1 left it unknown **and** the bill is neither delicate nor medical. Sends **only the bare merchant name and country code** (never amount, IBAN, invoice number, addresses, mail text, subject, PDF text or customer name). Cached per normalized `merchantKey` so each new merchant is resolved once, not once per bill. Decision model classifies snippets; at 0.7 or more it sets silently with source **From the web** and one-tap **Change** |
| 3. Leave calm | **Uncategorised** | If still unsure, offline, turned off or refused, the bill stays **Uncategorised** with a manual **Look up** retry. Never a modal blocking the list and never a word-list guess |

Delicate and medical bills (`faith`, `politics`, `health`, `care`, `love`, `sex`, `debts` and `medical`) **never** leave the phone for merchant lookup, even in automatic mode. Settings provides **Resolve new merchants automatically**, **on by default**, with a tap-only opt-out.

**Without a decision model.** A case with a contract number or a period (a month, "advance payment") groups as recurring by the reading rules that already find them. Everything else is a one-off bill. Empty shelves are absent.

## What a row shows

| Shown in the row | Example |
|---|---|
| Name | Praxis Dr. Muster |
| What for, one line | "Treatment on 14 Oct", only while the lock is open. While it is shut, a medical row shows the name, the amount and the day to pay by, on the page and to a screen reader |
| Amount now | 189.90 EUR |
| Pay by, or the next charge | Pay by Wed 30 Dec |
| State, in words with a lamp | Reminder 1 |

| Only in the case | Why not in the row |
|---|---|
| Account (IBAN) | It is the same for every bill of a payee and decides nothing. It is long and wraps to three lines at the largest text. Shown in a list, it invites copying from the wrong place |
| Reference, invoice number | Needed only to pay or to quote on the phone. Both are in **Pay** with **Copy**, and the invoice number is also under the name of the case |
| The payment code | Only to pay |
| Patient, address, customer number | Private, and the same on every paper |
| Invoice lines, fee codes | Private, long, and only for checking |

One exception: when the account of a kept payee changed, the row says "New account. Check before paying." in amber, as [Pay a bill](pay-a-bill.md#checks-against-fraud) does on its card.

A screen reader reads a row as one: "Praxis Dr. Muster, treatment on 14 October. Reminder 1. 189 euros 90. Pay by Wednesday 30 December."

## States

The state follows the papers and the person. Caboose never says "late" for a bill whose pay-by day it computed with doubt.

| State | When | Lamp and words |
|---|---|---|
| To pay | Open, pay-by day more than 3 days away | none, "To pay" |
| Due soon | 3 days or fewer | amber, "Due Wed 30 Dec" |
| Late | The pay-by day has passed, no newer paper | red, "Late, 4 days" |
| Reminder 1, Reminder 2 | A paper of the creditor says it is a reminder, or a later paper with the same number asks again | amber, "Reminder 1" |
| Final notice | The paper says it is the last before other steps, such as collection or court | red, "Final notice" |
| With a collector | A collection agency writes for the creditor | red, "With Inkasso Beispiel" |
| Disputed | The person marked it | none, "You disputed it" |
| Direct debit | The paper says the money is collected | none, "Collected on 2 Jan" |
| Not known | The person may have [sent it themselves](#an-invoice-that-you-sent), or an insurer is involved without a stated share | amber, "Sent by you? Not known" or "Check who pays" |
| Insurer pays all | The person answered **Nothing, the insurer pays** or the paper states the insurer covers the full sum | none, "0.00 EUR yours · Insurer pays 980.00 EUR." |
| Paid | See below | green, "Paid 21 Dec" (or "Paid 29 Dec · nothing left open." for a partial share) |
| Paid full - Refund expected | The person paid the full bill and expects an insurer refund later (separate from partial share) | green, "Paid full - Refund expected" with **Cash paid** and **Waiting** lines kept separate |
| Credit | A credit note or a refund | green, "Credit 12.40 EUR" |

Reminder, final notice and collector come from the paper's own words, read by the server's model with the sentence they stand in and checked like every entry. A reminder is never assumed from a higher amount alone. A paper that names a court, an enforcement or a deadline to object is also read as a [letter](../architecture/letters.md), so its steps reach Your turn.

### Paid, and how it was checked

"Paid" always says how it is known, and shows the printed payment method when present (such as `Google Pay`, `Card ··4417` masked to the last four digits only, or `SEPA debit`). Unchecked past auto-pay never turns red **Late**.

| Evidence | Lamp and list words | Detail source line | Moves to **To pay next**? |
|---|---|---|---|
| Bank statement match | green, "Paid 27 Dec" | "In your statement" (amount + reference) | No |
| Receipt, paid invoice or wallet text | green, "Paid 28 Dec" | "Mail receipt · Google Pay" (or `Card ··4417`) | Only if a later reminder contradicts it |
| You tapped **I paid it** | green, "Paid 27 Dec" | "You said · Mark unpaid" | Only on a new reminder |
| A newer paper shows it settled | green, "Paid" | "Stromwerk's yearly statement" | No |
| Auto-pay / SEPA debit (upcoming) | none, "Auto-pay on 2 Jan" | "From bill (SEPA debit)" or you set Auto-pay | No |
| Auto-pay / debit (past, unchecked) | none, "Collected 2 Jan" | "Not checked against bank statement" | No (never red **Late**) |
| Auto-pay failed mail | red, "Auto-pay failed" | "Mail says charge declined / bounced" | Yes, immediately |
| No proof, > 30 days old | amber, "Paid? Not known" | Old bill batch question (never silent Paid) | Grouped question only |
| Overdue, manual bill | red, "Late, 4 days" | Due day passed, no proof of payment | Yes (only overdue red state) |

Tapping a bill's **Status** row switches between **Mark paid**, **Paid in part**, **Mark unpaid** and **This is auto-pay**, each with **Undo**. Marking a series **Auto-pay** stops future **To pay next** nags for that merchant unless a mail says a payment failed.

A reminder that arrives after **Paid** opens the case again with one line: "Abrechnungsstelle Nord asks again after you said you paid on 21 Dec." with **I paid, write to them** and **Not paid after all**. Payments can cross in the post, so it does not say who is right.

A mail that the person marked as paid can bring several bills as its papers. When one of them has the number or the sum of the mail, that one is paid. Else each stands under **Have a look** with "You said you paid the bill of this mail", and its page has **I paid it** and **Not paid yet**. Until the answer it is in no sum, and **Pay** is not offered. Its notices come on the same days as those of a bill to pay, with "Water works, 84.20 EUR, due today. Is it paid?", and open its page. A medical one is not named: "Is this bill paid? It is due today". A notice about several of those with one day says it once.

### Insurer share and refunds

When an insurer, deductible, co-pay, or excess (`Selbstbeteiligung`, retainer) covers part or all of a bill, Caboose models **partial share** and **full payment followed by refund** as two separate states. Paid cash and expected refunds never mix, and **I paid a part** is never reused for an insurer share because that would leave the insurer's portion open as owner debt and trigger late notices.

| Case | State and rule | Display and actions |
|---|---|---|
| Stated partial share (deductible, co-pay, excess) | Stores the whole bill total and the owner share separately, with the exact verbatim quote sentence and source mail. Only explicitly stated sums count; Caboose never infers or calculates shares from policy percentages and never converts or subtracts across currencies | Amount first (`150.00 EUR`), split line **"Your part 150.00 EUR of 1,840.00 EUR, the insurer pays the rest."**, split bar, **Who pays** info pill with `(i)` glyph (48 dp Android / 44 pt iPhone, accessible label `"Who pays this bill and source mail"`), **I paid 150.00 EUR** and **Pay 150.00 EUR**. Paying closes only the owner share: **"Paid 29 Dec · nothing left open."** with insurer rest shown muted, never as unpaid debt |
| Unstated share (insurer mentioned, no sum stated) | Insurer involvement is flagged with no owner share set. Never asserts the full sum as owner debt, holds **Pay**, excludes the bill from totals, and sends no full-sum payment reminder | Calm **"Check who pays"** item in **Have a look**. Case asks **"Do you pay all of this bill?"** with **All of it**, **Only a part** (inline sum field), and **Nothing, the insurer pays** |
| Insurer pays all (100%) | Stated or answered **Nothing, the insurer pays** | **"0.00 EUR yours · Insurer pays 980.00 EUR."** No **Pay** button, no reminder, and `0.00` in owner spend |
| Later full-sum reminder | Reminder repeats the whole invoice amount (`1,840.00 EUR`) after the owner paid their share (`150.00 EUR`). Never reopens owner debt or turns the row red **Late** | Shows **"Sender asks for the rest: 1,690.00 EUR."** with **Write to insurer** (opens the mail approval sheet per [ADR 0003](../adr/0003-approvals-are-the-users-to-set.md), never sends automatically) and **Check reminder**. If the reminder adds an unexpected fee, it flags **"Fee not assigned yet - check reminder"** without reopening owner debt |
| Full payment then refund (separate state) | Person pays the full bill first (for example `420.00 EUR` to Cedar Physio) and waits for an insurer refund (`336.00 EUR` from MediSafe Health). Stored separately from partial share; unstated refund sums stay without a guessed amount | **"Paid full - Refund expected"**. Spend totals keep full **Cash paid** (`420.00 EUR`), while **Waiting** (`336.00 EUR`) sits on its own line until a refund mail matches or the person taps **Got the refund** |

**Evidence sheet (`Who pays`).** Tapping the **Who pays** info pill opens the evidence sheet with the whole bill, your part, the insurer rest, the verbatim quoted sentence with its source mail and date, and `"Only stated sums count. Nothing is guessed."`

**Medical bill lock.** While the lock of [Private papers](private-papers.md) is shut, medical bills hide diagnosis details, fee codes, and quoted treatment sentences in rows, notices, and the **Who pays** evidence sheet. Only the amount, payee, pay-by day, and lock notice appear until unlocked.

## Recurring series and subscriptions

Any repeated bill, auto-pay or paid by hand, groups into a recurring series on top of its payment cases. Series are keyed by normalized `merchantKey` + **currency** + **cadence**, never by a fixed amount.

| Rule | Detail |
|---|---|
| Merchant variants | Legal suffixes stripped for grouping only (`Nordtel GmbH`, `Vanta Telecom Limited` / `Vanta Telecom Ltd.`). Strict printed payee stays intact for bank transfers and account-change checks |
| Cadence | Two or more bills in distinct months: 21 to 38 days = monthly, 80 to 105 days = quarterly, 340 to 390 days = yearly |
| Small drift and variable amounts | Drift within `max(2%, 1.00)` (such as 69.90 vs 69.95 EUR) groups smoothly. Variable recurring bills (utilities, usage-based plans) stay in the same series: the page shows the recent typical amount or range (such as "usually 69 to 86 EUR"), and flags only a large jump (for example over 50% or 2x the recent median) |
| Currency isolation | Currency is part of the series key; EUR and INR series stay separate and are never added together. `INR`, the rupee sign and leading currency symbols are parsed alongside EUR/USD/GBP/CHF, with spoken INR wording. Missing currency shows "currency not read", never a silent EUR fallback |
| Several charges in one month | Distinct invoice numbers stay as separate rows inside the series history (such as "2 in Dec", "Plan ··481" and "Plan ··119"); never auto-merged |
| Fixing a wrong grouping | **Split from series** and **Not recurring** persist per bill or merchant with **Undo** |

The series page shows the usual amount or range, cadence, next estimated date (`~27 Jan (est.)`, never turning red **Late** from a guess), category source with short bill-line evidence when available (such as `Category from bill lines ("Mobilfunk, DSL") · Change`, falling back to the existing wording without line evidence), the **Auto-pay** toggle, notice and contract details, the current month's distinct invoices, and earlier history.

| Row shows | Example |
|---|---|
| Name, shelf and payment type | Nordtel GmbH, Phone & internet · Auto-pay |
| Typical amount or range and cadence | ~69.95 EUR / month, or 14.90 EUR / year |
| Status and history count | Collected 27 Dec, not checked · 2 in Dec |
| How to end it (when in contract) | "Cancel any time, ends at month end", or "Cancel by Sun 28 Feb 2027" |

| In the case | From |
|---|---|
| Term, notice period, renewal | The contract or the confirmation, each with its sentence. The month that a bill is for is no term. Days are counted in code, never by the model, as in [Life admin](life-admin.md#the-shared-piece) |
| How to end it | How to cancel (notice, cancel link on the provider's domain) when the model read it, else "Not in the papers yet" |
| Ends | When known, its own line: the end date (and cancel-by day when earlier), "At month end", or "At year end" |
| Charges seen | Each invoice, mail or statement line, as steps |
| Price changes | "12.99 since 1 October, before 10.99", from the paper that announced it |
| **Write to cancel** | Opens the provider's own cancel page in Caboose's browser when a paper links one on its domain, with one line on what to do there and **Back to the bill**, else a cancellation mail drafted from the contract, sent only through `email.send` and its ask |

Without a printed term or notice period, the row says "End date not known" and offers **Add <provider> contract**. No end date is guessed. A yearly contract gets a Your turn row 14 days before its cancel-by day. Monthly ones do not: they could be ended any month, and a row each month would be noise.

## Reminders and late bills

One notice on the pay-by day and one after, per case. They are part of [the notice of the morning](../usage/timetable.md#the-notice-of-the-morning).

| When | Notice and Your turn row |
|---|---|
| 3 days before pay by, 09:00 | Row in its day. No notice of its own; it counts as one that can wait, and is named under another the day before |
| On the pay-by day, 09:00 | Notice "Water works, 84.20 EUR, due today", the row moves to **Today** |
| The day after, 09:00 | The row moves to **Overdue**, the state to Late. One notice "Water works, 84.20 EUR, was due yesterday". Nothing more until a paper or the person changes it |
| A new reminder or final notice is read | One notice at once: "Water works, 86.70 EUR, due on 13 January. A reminder came with a fee of 2.50 EUR". The pay-by day of the new paper sets new reminders |
| Direct debit, credit, disputed, paid | No reminders |

A notice names the bill, and a locked phone shows "Reminder" in its place, see [Notices](actions.md#notices). For a partial-share bill, the reminder uses only the owner's share (for example `"Lantern Law, 150.00 EUR, due today."`). An unstated-share bill sends no full-sum payment reminder and stays as a calm **"Check who pays"** item in **Have a look**. An insurer-pays-all bill sends no reminder. A medical bill is not named in any notice, and the widget names none. **Paid**, **Later** and **Pay** are on each row.

## Paying

**Pay** in a case opens the bill card of [Pay a bill](pay-a-bill.md) with the newest paper of the case, so the amount includes the fee. Its order of ways stays: a link the bank app takes, the payment picture with the code, the original paper, copying. Many bank apps take no link and some take no shared picture, so the payment picture and **Show the code** are always there. A reminder without its own code gets a code made from the case's checked fields, and the card says "Code made by Caboose from the reminder".

After the bank app: "Did you pay it?" **Paid** and **Not yet**, as today. **Paid** ends the case's reminders.

## Totals

One line under **To pay next**, for the current month, per currency, counting only checked amounts and each case once:

"December: 234.89 EUR due, 211.85 EUR paid. Fees 7.50 EUR."

For a bill with an insurer share, main totals count only the owner share (or the full **Cash paid** amount for **Paid full - Refund expected**, never netted early against the pending refund). When the insurer rest is non-zero, a muted **"Insurer rest (excluded)"** line appears beneath the total. An expected refund sits on its own separate **Waiting** line until received or marked **Got the refund**. Unstated-share bills are excluded from totals until answered.

Tapping it opens the month: what was paid, what is open, subscriptions per month, fees. Subscriptions also show "168.88 EUR a month, 2,026.56 EUR a year" at the top of their section, a row for each currency. One without a currency stands by itself, as "9.99 a month, currency not read" with its name, and a line says how many are not counted because their sum or how often they are paid is not certain. A case marked **Compare** is not counted, and the line says "1 bill to check is not counted". No budget, no chart of spending, no advice.

## Your turn and the Timetable

| Row | Group | Buttons |
|---|---|---|
| Pay Praxis Dr. Muster, 189.90 EUR, by Wed 30 Dec | By its day | **Pay**, **Paid**, **Later** |
| Late: Funkwelle Mobil, 44.99 EUR | **Overdue** | **Pay**, **Paid**, **Dispute** |
| Cancel Kraftraum Studio by 28 Feb, if you want to | 14 days before | **Cancel**, **Keep it** |
| A bill to check: amounts do not add up | **Today** | **Open** |

Each counts in Your turn and in the morning notice. **Keep it** ends a cancel row for that term.

## What asks first

| Act | Asks | Why |
|---|---|---|
| Keep a bill, join or split a case, move a section, mark paid or disputed | No. A receipt with **Undo** | Caboose's own page on the phone |
| Read mailboxes for bills | Once, a switch per mailbox | A source is off until turned on |
| Open the bank app with the transfer | No | The person's tap; the bank app asks for the final OK. Caboose never pays |
| Write to a creditor: "I paid on 21 December", a dispute, a cancellation | The mail sheet asks before it sends, by [ADR 0003](../adr/0003-approvals-are-the-users-to-set.md). **Always for this tool** and auto mode apply as for every mail | It sends a message |
| Cancel on a provider's site in Caboose's browser | The browser lane's gate before a submit | It changes something at a service |
| Add a pay-by day to the calendar | The calendar's own ask | It changes the phone's calendar |

## What is hidden when something is missing

| Missing | What shows |
|---|---|
| No server | Bills with a code are read and kept. Bills without one wait with "Read once your server is there". No sections: one list by day |
| No decision model | Sections by the rule above. Joining of cases by numbers and sums only |
| No mailbox | No mail switch and no mail status line |
| No bank app on the phone | **Show the code** and **Copy details**, no **Open in my bank app** |
| No subscriptions | No section |

## Screen reader, largest text, light and dark

| Rule | How |
|---|---|
| A row | Read as one sentence, state before the amount when it is late |
| Amounts | Never cut. At the largest text the amount goes under the name, and the state under the amount |
| Lamps | Always with words. Red only for Late, Final notice and With a collector |
| Account and reference | In the case only, each on its own line, wrapping at any sign, with **Copy** under the value |
| Totals | One sentence, not a table |

## Privacy

Bills, cases, series and subscriptions stay on the phone, in the folder's entries, and in a locked backup only. A paper's words go to the person's server to be read, as for every paper; the picture goes only to a model whose job is reading pictures. A shared bank statement is read for matches and not kept unless the person keeps it as a paper.

For an unknown merchant that local data (bill reading, earlier bills and orders, past mails, corrections and merged names, About me, memories, saved People/contacts) could not categorise, and that is neither delicate nor medical, **Resolve new merchants automatically** (on by default in Settings, tap-only opt-out) runs one web lookup through the existing [web search chain](../architecture/web-search.md). Only the **bare merchant name and country code** leave the phone; never the amount, IBAN, invoice number, addresses, mail text, subject, PDF text or customer name. The answer is cached per normalized `merchantKey` so each new merchant is checked once. Delicate and medical bills never leave the phone for lookup, even when automatic lookup is on. Nothing goes to a bank, a creditor or a server of ours.

## Slices

| Slice | What | Needs |
|---|---|---|
| 1. A bill folder that is not generic | A folder made from a bill: named after the payee, the pay-by day as an entry with its reminder, no mail line without a mailbox, no model sentence that a bill cannot hold, account out of the summary chips. Fixes what the owner saw, before anything below | Folder page, bill reading |
| 2. Your bills and the case | Start by a tap, bills from scans and shares kept by themselves, one case per bill, row and case page, **Pay** through the bill card, **Paid**. Built, see [Your bills](../architecture/folders.md#your-bills) | Slice 1, Pay a bill |
| 3. Reminders join their invoice | The matching table, the sum check, Compare, states Reminder, Final notice, Collector, Late, the notices, and medical cases of one visit joined by row 3. Built, see [Your bills](../architecture/folders.md#your-bills) | Slice 2 |
| 4. Sections and totals | Decision model question, the fallback rule, Move to another section, the month line. Built, see [Your bills](../architecture/folders.md#your-bills) | Slice 2 |
| 5. Medical | Creditor and paid to, the visit line, treatment day and doctor matching. Cases of one visit stand under a line, and slice 3 joins them by row 3, see [Your bills](../architecture/folders.md#your-bills) | Slice 4 |
| 6. Subscriptions | Term, notice period and cancel-by from contracts, per month and per year, **Cancel**, the 14-day row. Built, see [Your bills](../architecture/folders.md#your-bills) | Slice 4 |
| 7. Mail and statements | Invoice mails from mailboxes turned on, paid from a creditor's mail or a shared statement. Built, see [Your bills](../architecture/folders.md#your-bills) | Slice 3, [Reading mail for a folder](mail-reading.md) |

Each slice is built on both phones, with shared cases in `bills.json` for the matching and the sum: a reminder that adds up, one that does not, two invoices of one payee with different numbers, a medical bill and a lab bill of one treatment day, and a payment that crossed a reminder.

## Decided

The owner, 20 December 2026: build Your bills and the generated folders, all slices, with the recommended answers below.

| Question | Decision |
|---|---|
| Does the medical section of Your bills sit under the lock of Your health? | The rows stay outside the lock, showing name, amount and pay-by day only; the papers of a medical case open only after the lock, as health papers do, until the person [takes it off](private-papers.md) |
| May Caboose read a bank statement the person shares, to mark bills paid and find subscriptions? | Yes, only when shared, read once and not kept. Never a bank sign-in |
| Should a private health insurer's refund be part of a medical case? | Later, as a state the person sets. Not in the first slices (superseded on 1 January 2027 below) |

The owner, 30 December 2026: approved the bills and shopping redesign with the five decisions below (superseding any earlier "tap-only" or "off until asked" lookup wording).

| Question | Decision |
|---|---|
| Where do food and rides live? | Keep two folders (**Your bills** and **Your shopping**). Food and rides stay in **Your shopping -> Food and rides**; exclude food, rides and shipped retail receipts from `BillMail` |
| Empty **Watching** and **Gift lists** cards? | Hide both when empty; start a watch or gift list from **Add** in the bar |
| Multiple charges in one month and varying recurring amounts? | Keep distinct invoices separately inside one merchant series (never auto-merge). Key series by normalized `merchantKey` + currency + cadence, not fixed amount; show typical amount or range for variable recurring bills (utilities, usage-based plans) and flag only large jumps (for example over 50% or 2x recent median). **Split from series** and **Not recurring** persist with **Undo** |
| Merchant category web lookup? | Three-step ladder: thorough local resolution first; if still unknown and not delicate or medical, one automatic web lookup (**Resolve new merchants automatically**, **on by default** in Settings with tap-only opt-out) sending only bare merchant name + country code, cached per `merchantKey`; unsure/offline/refused stays **Uncategorised** with manual **Look up** |
| Shipped order with an unpaid invoice? | Store once in **Orders**; show a quiet link in **Your bills -> One-off bills** only while unpaid |

The owner, 1 January 2027: approved the insurer share and refund design (issues #452, #485, #486, #487):

| Question | Decision |
|---|---|
| Partial share vs full-payment-then-refund (#452, #485) | Model separately so paid cash and expected refund never mix |
| Refund-expected UI timing (#485, #486, #487) | Alternative to split follow-up: ship both partial-share UI and refund-expected UI together in #487 |
| Unstated-share reminder (#487) | No full-sum payment reminder; show a calm **"Check who pays"** item in **Have a look** |
| Unexpected fee on later reminder (#487) | Flag **"Fee not assigned yet - check reminder"** without reopening owner debt |
| Totals line for insurer rest (#487) | Count owner share only in the main total; show muted **"Insurer rest (excluded)"** when non-zero |

## Open questions (answered above)

| Question | Recommended answer |
|---|---|
| Does the medical section of Your bills sit under the lock of Your health? | The rows stay outside the lock, showing name, amount and pay-by day only, and a mail of a medical bill under "Are these bills?" shows no subject; the papers of a medical case open only after the lock, as health papers do, until the person [takes it off](private-papers.md) |
| May Caboose read a bank statement the person shares, to mark bills paid and find subscriptions? | Yes, only when shared, read once and not kept. Never a bank sign-in |
| Should a private health insurer's refund be part of a medical case ("sent to insurer", "refunded 80%")? | Answered 1 January 2027 above: partial share and **Paid full - Refund expected** are separate states, both shipped in #487 |
