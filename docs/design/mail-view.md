---
type: Design
title: Showing a mail in a folder
description: How a kept mail reads on both phones. Booking, bill and shop mails come as long HTML layouts and show today as a wall of flat text. Three concepts from light to bold, with their costs at the largest text, for a screen reader, for safety, in effort and with or without a model. The recommended one keeps the mail's structure when the copy is made, puts what the mail adds to the folder on top, folds the small print, and keeps the whole mail one tap away. Exact words, rules for what folds, previews cut at a word, the note that replaces "holds its booking as data for apps", slices and open questions.
status: draft
tags: [design, folder, mail, trips, bills, shopping, accessibility, android, ios]
---

# Showing a mail in a folder

**Verdict.** Caboose turns each mail into plain text when it keeps a copy (`MailText.htmlToText`), and every screen shows that text as it is. For a person's own mail that works. A booking, bill or shop mail is a page of nested tables, and as flat text it is a wall: cells of a row run together on one line, link labels such as "Manage booking" stand alone, and the address, legal text and unsubscribe lines read like the booking. The recommended design keeps the structure of the mail when the copy is made, shows on top what the mail adds to the folder, folds the small print into one closed part at the end, and always offers **Show the whole mail**. It works with no model, adds nothing to the prompt, and sends nothing anywhere new.

All names, places and numbers on this page are invented.

## What the screens show today

Seen in screenshots of the Android folder page, the mail list and the mail page, light and dark, normal and the largest text, and in the code of both phones.

| Finding | Where in the code |
|---|---|
| Table rows become lines whose cells are joined by a space, so "Pick-up Sunday, 27 December 2026, 10:00 Rentacar Example Townname Station" reads as one sentence | `MailText.htmlToText`, the `cell` rule, on both phones |
| Footer, legal text, unsubscribe and "view in browser" stand in the body with the same weight as the booking | Nothing marks them; `hiddenStyle` only drops what the mail itself hides |
| Link labels ("Manage booking", "Download our app") stand as lines of their own and lead nowhere | `FolderPage.MailPage`: "Its links are words here" |
| The Android mail list preview stops after 200 signs, mid-word: "09:00, Rentacar Ex" | `ManyWords.opening` ends in `.take(200)`; `ThreadLines` shows it unbounded |
| The iPhone preview is only the first line, mostly "Your car is booked" or "Hello Alex Example," | `ManyWords.opening` in `FolderMany.swift` takes the first line |
| The Android mail page puts the subject in the bar, cut at the largest text: "Your booking 4400112233 is con…" | `MailPage` calls `ScreenBar(m.subject)`. The iPhone bar says "Mail" and the subject is a heading that wraps |
| A faint grey note in jargon: "This mail also holds its booking as data for apps. Where the two differ, the folder goes by that data." It shows for every mail with schema.org data, also when nothing differs | `FolderPage.MailPage` and `FolderMany.MailOpen`, `T.small` in `C.text2`. The iPhone shows no note, so the phones differ |
| The greeting, thanks and closing are as loud as the dates | One `Text` for the whole body |
| Blank lines are the only structure, so at the largest text a booking is three screens of equal lines | `Blocks` in `FolderMany.kt` splits only quotes from the rest |

What works and stays: entities, invisible signs, scripts, styles, hidden parts and relay banners are removed; no remote image or link is ever loaded; quoted history folds behind **Show quoted text**; the sentence of an entry is marked and scrolled to.

## What any design must keep

| Rule | Consequence here |
|---|---|
| Entries are checked against the mail's words (`FolderCheck`) | `folder_mails.text` stays exactly as it is made today. Anything new is kept beside it, never in its place |
| Never assume model intelligence, work with no model | Every part of the view comes from rules, the booking data in the mail (`MailData`, `Bookings`) and entries already kept. Nothing asks a model to rewrite a mail |
| The prompt prefix stays byte-stable | The model keeps reading `text` in the newest turn, as today. The view is for the screen only |
| Nothing private goes anywhere new | Everything happens on the phone, at the moment the copy is made |
| Remote images and trackers stay blocked | No concept loads a URL. A link stays words with its host |
| The original is one tap away | **Show the whole mail** on every mail page |
| Readable at the largest text, light and dark, solid grounds | Rows stack, nothing is grey that must be read, no text on a picture |

## Three concepts

### A. Tidy text (light)

At display time only, from the stored text. Lines of the form "Label: value" become two-part rows, blank-line runs become paragraphs, and the tail of the mail from the first line with an unsubscribe or copyright sign onward folds. Previews are cut at a word.

### B. Facts first, the mail in its shape (middle, recommended)

When the copy is made, the HTML is still at hand. Beside `text`, `MailText` also writes `look`: a short list of blocks (heading, paragraph, row with label and value, small table, list, and one closed part for small print and links). The page shows, from the top:

1. **What this mail adds**: a card with what the folder took from the mail. Its rows are the checked entries of this mail and its booking data, each with a jump to its place in the mail, and one or two actions (**Copy**, **Map**, **Call**).
2. **The mail**: the blocks, with label and value rows side by side, or label above value at the largest text.
3. **Small print and links**, closed, with the count of lines it holds.
4. **Show the whole mail**: all of `text`, in its order, nothing folded or moved.

A mail kept before this change has no `look` and shows concept A.

### C. The locked original (bold)

The HTML of the mail, cleaned by an allow list of tags and attributes, in a WebView or WKWebView with scripts off, every network request refused, remote images replaced by their alt text, and forms and links disabled. The mail looks as its sender made it.

### How they compare

| | A. Tidy text | B. Facts first | C. Locked original |
|---|---|---|---|
| Largest text | Better than today; rows only where the mail wrote "Label:" | Good: rows stack, headings stop growing at 130%, the card first | Poor: layouts are 600 px wide tables. Zoom scrolls sideways or breaks the layout; font scaling is the sender's CSS |
| Dark mode | Ours | Ours | The sender's colours, or a forced inversion that breaks logos and brand colours |
| Screen reader | Rows read as "Pick-up, Sunday 27 December" | Headings to jump by, the card as a list, rows as label and value, the fold as one button | Layout tables read cell by cell, with spacer cells and image names |
| Safety | No new surface | One new parser of HTML into blocks, bounded like `htmlToText` (size, depth, 2 seconds), output is plain strings | A web engine fed with stranger's HTML. CSS can still fetch (`url()`, `@import`), so every request must be blocked at the engine; a mistake leaks that the mail was opened. Kept HTML is 10 to 100 times the size of `text` |
| Effort, Android | S: a pure function and the page | M: block parser, Room column and migration, card, page | L: sanitizer, request blocking, theme, tests of escapes |
| Effort, iPhone | S | M: the same with SwiftData | L: the same, plus `WKContentRuleList` |
| With no model | Full | Full: booking data and rules; the card shows what the data gives | Full |
| With a model | Same | The card also shows checked entries from the model's reading | Same |
| Trips | Rows help | Card with start, end, place and booking number, jump to the line | Looks like the mail; no link to the trip |
| Bills | Rows help | Card with amount, pay by, reference; the payment code stays in its own card | Looks like the bill |
| Shopping | Rows help | Card with order number, items, delivery | Looks like the shop |
| Old mails | Works | Falls back to A | Needs the HTML again from the mailbox |

## Recommendation

**B, with A as the fallback for mails kept before it, and C not built.** B is the only one that makes a booking mail quick to read at the largest text and with a screen reader, it adds no web engine, and it puts the facts that matter in one place without any model. C fails the largest text and dark mode, which are hard rules, and it opens a surface that has to be right for ever. A alone is too weak, since the table rows that hold the facts have no colon in the flat text.

### The page, from the top

| Part | Android | iPhone | Words |
|---|---|---|---|
| Bar | `ScreenBar("Mail")` | "Mail", as today | **Mail** |
| Head | Subject as a heading, as many lines as it takes; sender name in bold; day in `text2` | The same | "Your booking 4400112233 is confirmed", "Rentacar Example", "1 December" |
| Card | `Panel` with a `Section` heading | The same in a solid card | **What this mail adds** |
| The mail | `Section` heading, then blocks | The same | **The mail** |
| Small print | `TextAction` with its count, closed | The same | **Small print and links, 14 lines** / **Hide small print** |
| Original | `OutlineButton`, full width | `.bordered` button, full width | **Show the whole mail** |

### What this mail adds

The card is there only when the folder took something from the mail. It is not a summary written by anyone; each row is an entry of the folder or a field of the booking data, in Caboose's words, and each opens its place in the mail below.

| Folder | Rows, at most six, in this order |
|---|---|
| A trip, car rental | Booking, Pick-up, Return, Where, Price |
| A trip, hotel | Booking, Check-in, Check-out, Where, Price, Free cancellation until |
| A trip, flight or train | Booking, Leaves, Arrives, Travellers |
| Your bills | Amount, Pay by, To, Reference |
| Your shopping | Order, Items, Arrives, Price |
| Any folder | Each open step of the mail, as the step row shows it |

Under the rows, at most two buttons, side by side or stacked at the largest text: **Copy booking number** (or **Copy order number**, **Copy reference**), and **Map** when a row has an address, or **Call** when the mail gives a phone number. A row marked **Compare** keeps its mark and its tap.

Values are written the way a person says them: "Sun 27 Dec 2026, 10:00", "312.40 EUR, paid".

### The note about booking data

The old note goes. When the booking data and the words agree, nothing is said. When they differ (`Bookings.Booked.doubt`, or a field where `Bookings.join` took the data over the words), the row shows the value the folder uses and, under it, in the normal text colour beside an amber lamp:

> The text of the mail says 11:00. The trip uses 10:00, from the booking details sent with the mail.

For a hotel: "The text of the mail says Sat 9 Jan. The trip uses Fri 8 Jan, from the booking details sent with the mail." A screen reader reads the row, then this line. The same line on both phones.

### The mail in its shape

`MailLook.of(html)` reads the same tokens as `htmlToText`, with the same bounds, and gives blocks:

| Block | From | Shown |
|---|---|---|
| Heading | `h1` to `h3`, or a block that is only bold and at most 60 signs | `T.bold` at normal text; a heading for a screen reader |
| Row | A table row with two filled cells, the first at most 40 signs; or a line "Label: value" with a label of at most 30 signs | Label in `text2`, value in `text`, side by side; at the largest text the label above the value |
| Table | An innermost table of up to 4 columns with a header row | As `Block.Table`; at the largest text one row below the other, each value with its column name |
| List | `ul`, `ol` | Bullets |
| Paragraph | Everything else | Body text |
| Link | An `a` whose text is a whole block, such as "Manage booking" | Moves into the small print as "Manage booking (rentacar.example)". Never followed |
| Small print | See below | One closed part at the end |

Layout tables (a table inside a table, or more than 4 columns) are read as their cells, each a paragraph. Empty spacer cells, image alt texts of logos and tracking pixels give nothing. The greeting and closing stay where they are.

### What folds into Small print and links

A block folds when the mail itself marks it as small print. Words are the last test, not the first.

| Order | Rule | Example |
|---|---|---|
| 1 | Inside `footer`, or a block whose style sets `font-size` below 13 px | The company address under the logo |
| 2 | It holds the link of the `List-Unsubscribe` header, or comes after that block | "Unsubscribe", "Manage your preferences" |
| 3 | The first block, when it is only a link | "View this mail in your browser" |
| 4 | A block that is only links | "Download our app", "Follow us", social links |
| 5 | A block with a copyright sign, `(c)` and a year | "(c) 2026 Rentacar Example GmbH" |
| 6 | Last, words in a short shared list, 13 languages as in `FolderDates` | "unsubscribe", "privacy policy", "abmelden", "datenschutz" |

Never folded, whatever the rules say:

- a block with a date, an amount, a number of 5 signs or more, a phone number or an address that a row of the card or an entry points to;
- a block with a date or an amount when it follows a word of cancelling, refund or deadline, so "Free cancellation until 6 January 2027, 18:00" stays in view;
- the quote of any entry of the folder.

Folded text is not gone: the closed part says how many lines it holds, opens in place, and **Show the whole mail** has it all. When an entry's quote lies in the fold, the fold opens by itself on arrival.

Long link text in the body, such as a tracking address, shows as its host and a mark: "rentacar.example/…".

### Previews and titles

One pure function `MailPreview.of(look, text, subject)` on both phones, read by the shared vectors.

| Where | Rule |
|---|---|
| A mail row in a folder | When the card has rows, the first two as "Pick-up Sun 27 Dec, 10:00. Return Sun 3 Jan, 09:00." Otherwise the first paragraph of the mail that is not the subject again, not a heading, not small print |
| Length | At most 120 signs, cut at the last space before that, then "…". A word longer than 30 signs, such as an address of a site, is left out. Never cut inside a word or a number |
| Lines | All lines it takes, at every text size. The length rule keeps it short |
| Subject in a row | All lines it takes, as the foundations say for words in a list. No `maxLines` |
| Bar of a mail page | "Mail" on both phones. The subject is the first heading of the page |
| Screen reader | The row reads subject, sender, day, preview, as one stop |

### At the largest text, in dark and for a screen reader

- Card rows and mail rows stack: label above value, both in full.
- Buttons of the card stack full width, the copy button first.
- No `text3` for anything a person must read; labels are `text2`, values `text`.
- The lamp of the note is a mark beside text, never the only sign.
- Headings: **What this mail adds**, **The mail** and the mail's own headings, to jump by.
- A card row reads "Pick-up, Sunday 27 December 2026, 10:00, opens its place in the mail".
- The fold reads "Small print and links, 14 lines, closed, button".

### Safety

- `MailLook` has the bounds of `htmlToText`: 2 MB of HTML, 100 000 signs out, depth 1 000, 2 seconds. Its output is strings in a fixed shape, at most 60 KB, never HTML.
- No URL is loaded. The host of a link is shown as text.
- Mail words stay data: `look` never reaches the model, so a block cannot move into the prompt.
- Debug logs carry the count of blocks and of folded blocks, never their words.

## Build

Shared vectors in `android/app/src/test/resources/mail-view.json`, read by both apps: HTML in, blocks out; what folds and what never folds; preview cuts; the note for data that differs. Invented mails of a car rental, a hotel, an airline, a shop and a bill. Each test is seen failing first. No test reaches a mailbox or a server.

| Slice | Android | Tests | iPhone | Tests |
|---|---|---|---|---|
| 1. Previews and the bar | `ManyWords.opening` cuts at a word; `ThreadLines` without `maxLines`; `MailPage` bar "Mail", subject as heading | `ManyWordsTest.cutsAtAWord`, `skipsLongWords`; `FolderManyUiTest.subjectWrapsAtTheLargestText` | `ManyWords.opening`; `ConversationRow` without `lineLimit` | `FolderManyTests.cutsAtAWord`; `FolderUITests.testMailPageAtTheLargestText` |
| 2. The note | Drop the old note; `BookingDiff.line` (pure) under the row | `BookingDiffTest`, from `mail-view.json` | The same, new on iPhone | `BookingDiffTests` |
| 3. Tidy text, the fallback | `mail/MailTidy.kt` (pure): rows from "Label:", fold of the tail, from `text` | `MailTidyTest` | `Mail/MailTidy.swift` | `MailTidyTests` |
| 4. The look | `mail/MailLook.kt` (pure); `folder_mails.look` with a migration; written where `text` is | `MailLookTest` from the vectors, `boundsHold`, `neverFoldsADeadline`; `MigrationTest` | `Mail/MailLook.swift`; SwiftData field | `MailLookTests` |
| 5. The page | `ui/MailLookView.kt` used by `MailPage` and `MailOpen`; card from entries and `Bookings`; **Show the whole mail** | `MailPageUiTest.cardFirst`, `foldOpensForAQuote`, `rowsStackAtTheLargestText`; `ContrastTest` | `UI/MailLookView.swift` in `FolderMailPage` and `ConversationPage` | `FolderUITests.testMailCardFirst`, `testWholeMail` |

**Order.** 1 and 2 stand alone and fix the review findings at once. 3, then 4 and 5. Each slice is whole on each phone. Screenshots of each slice: both phones, light and dark, normal and the largest text, a car rental and a hotel mail.

## Open questions

| Question | Recommended answer |
|---|---|
| Does "the original" mean the sender's layout (concept C) or all its words? | All its words, nothing folded or moved, under **Show the whole mail**. A layout render fails the largest text and dark mode and adds a web engine fed by strangers. Look again only if people ask for logos or pictures |
| Should mails kept before this change be fetched again to get their `look`? | No. They show tidy text. A fetch would read the mailbox again for looks alone |
| Should the model read `look` in place of `text`? | No, not in this design. Entries are checked against `text`, and the turn would change for every kept mail. Measure it apart if reading gets worse on tables |
| Rows in the card from rules alone, with no entry and no booking data behind them? | No. Then the card would repeat the mail. Those rows are in the mail part, already in their shape |
| Should a link in the small print open, after a question? | No. A tracked link tells the sender the mail was read. Its host shows, and the person can open the mail in their mail app |
| The 13 px line for small print | Yes, with the vectors to show where it misses |
