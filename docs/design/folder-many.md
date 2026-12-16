---
type: Design
title: Folders with many mails
description: How a folder is started on purpose, and what its page does when a matter has dozens of mails, replies and repeated attachments - the guided start, the summary on top, conversations, the same paper once, quoted text, reflowed lines, labels, long lists, menus and large text, on Android and iPhone.
status: stable
tags: [design, folder, mail, ux, accessibility]
---

# Folders with many mails

A [folder](dossiers.md) works well for a matter of five mails. A real repair case has thirty: every reply quotes the one before, an out-of-office answer comes back, and the same photo is attached to every mail of the thread. This page is how the page stays readable then. It is built in both apps. [Folders](../usage/folders.md) says how it works for the user, [Folders](../architecture/folders.md) how it is built.

## What went wrong

Seen on a real folder of a laptop repair, built from mail, at a normal and the largest text size, light and dark. Names and numbers here are invented.

| Where | Seen | Why it hurts |
|---|---|---|
| Top | A task line, **Ask about this**, "Mail checked today at 18:10", then the lists | Nothing says what the matter is, where it stands, its case number or what happens next, until every mail is read. With large text the first screen holds no fact at all |
| Papers | `40417.jpg, Picture, 1.3 MB` fourteen times, one per mail, dates the only difference | The same picture, attached again to each reply. The rows cannot be told apart, and they push the mails two screens down |
| Mails | One row per message, each with the same three-line subject "Re: Repair KL-4471902 - screen flickers again, ticket 88213" | Twelve rows are one conversation. The subject repeats twelve times and leaves one line for who and when |
| Mails | "Automatic reply: ..." as a row like the others | A machine answer counts as a mail of the matter |
| A mail | Two lines of reply, then the whole history as `> ...`, every older mail again | The thread repeats itself in each mail. What is new is lost |
| A mail | Plain text that was wrapped at 72 signs, wrapped again by the screen | Lines end after one word ("again"), which reads as broken |
| A mail | **Open 40417.jpg** as bare bold text | It does not look like something to tap, and says nothing of what it is |
| A mail | The bar shows "Re: Repair KL-4471902 - screen flick..." | The prefix uses the room, the cut hides the rest |
| Library | "Folder, 31 mails" | The count of messages, not of anything the person does. Nothing about whose turn it is |
| Starting one | Only by asking in a chat, by **Keep track of this** in a menu, or when Caboose offers it under an answer | There is no button that says "new folder". Someone who has not met the offer does not know that folders exist |

How people use a folder like this: they open it when a mail came, when they have to call, or when someone asks "where is your laptop?". They want, in this order: where it stands, the number to quote, what to do next, and when the last news came. The mails and papers are the proof behind it, opened once in a while. So the answer goes on top, and the proof is grouped so that one row stands for one thing.

## Starting a folder

One way in, used everywhere: **New folder**. It stands in Library above the folders, and in place of them when there are none, with one line that says what a folder is: "A folder keeps one matter, such as a repair or a trip, up to date from your mail and papers." The other ways stay, and lead to the same place:

| From | Button | What happens |
|---|---|---|
| Library | **New folder** | The three steps below |
| A mail, a chat, an answer | **Keep track of this**, as before | The card with what was found, as before |
| A mail | **Add to a folder** | The mail goes into the open folder that the person picks. With none open, the button is not there |
| A paper, a file or photo in a chat, a bill | **Keep in a folder**, as before | The paper goes into the folder the person picks |
| A document, picture or attached file in Library, or the open document | **Add to a folder** | The open folders and **New folder**. A copy goes in: a document as its words, a picture as itself, an attached file as its kept PDF or else its words. **New folder** opens the three steps with "It starts with “Repair notes” in it." on step 1, and puts it in once the folder is made. Taking it out with **Not this** never touches Library |
| Under an answer about mails of one matter | **Keep track of this?**, as before | The offer stays, but it is no longer the only way that shows folders |

### Three steps

A page, not a sheet, so that it has room at the largest text size. It says "Step 1 of 3" on top. **Back** goes one step back, and the bar's back arrow leaves the page. Each step has a button that skips it with a choice made for the person.

| Step | What is asked | Choice made for the person | Skip |
|---|---|---|---|
| 1. What is it about | One line: "my laptop repair", "Lisbon trip in May", "flat deposit". Three examples under the field, each one tap to take it | | **Start empty**: a folder named "New folder" with nothing in it, open at once. Papers can be added by hand, and the name changed |
| 2. Where to look | Each mailbox, with a switch. **Photos and files**: after gathering, the page opens **Add a paper**. Without a mailbox, one line says so with **Connect mail**, which opens the mail setup and comes back to this step | Every mailbox that can be read is on. Photos and files are off | **Next** with what is on |
| 3. How far back | Last month, Last 3 months, Last year, Any time | From the line when it names a span ("the last 3 months", "since March"). Otherwise the last year, which covers a repair, a claim and a trip booked ahead | **Gather** with the choice |

Calendar and past chats are not in step 2: a folder does not read the calendar, and what a chat said about a matter comes in through **Keep track of this** in that chat, which notes only the person's own words.

**Gather** does the search of a [folder](dossiers.md#how-one-starts) with these mailboxes and this time, then keeps the folder at once: the person asked for it, so there is no second yes. What fits goes in, what is doubtful waits under **Not sure about**, as always. The page opens while the mails are read, with the line "Read 4 of 12 mails" and then "Keeping the papers on this phone". When nothing was found it says so and keeps the folder empty, with **Add a paper**. A twin of a folder that is there leads to that folder instead.

The line is read by the model once, for a name and up to four search words, as for a chat. The time is read by the app: a number and a unit of days, weeks, months or years, or a month name, in English; else the default.

When neither a mailbox nor a model is there, step 2 says "Caboose can look in your mail once a mailbox is connected." with **Connect mail** and **Start empty**. Nothing is shown greyed out without a way forward.

## The page from the top

| Part | What it holds | Rule |
|---|---|---|
| **Where it stands** | The two sentences, then up to two key numbers, then one line of facts | See [the summary](#the-summary) |
| **Your turn** or **Their turn** | As before | |
| **Ask about this** | As before | Below the summary, not above it |
| You decide, Since you last looked, reminders | As before | |
| **Mail checked** | As before | |
| Numbers and people | People and the numbers that are not in the summary | A number stands in one place only |
| Timeline | As before | 5, then **Show all N** |
| **Papers** | One row per paper, also when it came with many mails | 3 rows, then **Show all N** |
| **Mails** | One row per conversation | 3 rows, then **Show all N** |
| Not sure about, Reminders, Drive | As before | |

**Show all N** names the whole count, so a person knows what it opens. It stays open until the page is left. There is no sort, no filter and no switch to collapse a part: each part is short by itself, the order is fixed (newest first), and a lever more is one more thing to learn. The timeline already is the view by time.

## The summary

One panel on top, made only of what the folder already holds. Nothing in it is written for the panel.

| Line | From | When it changes |
|---|---|---|
| Two sentences, "The workshop waits for a screen. Your laptop should be back on Monday 11 January." | The model, from the entries and today's date, checked as in [Truth](dossiers.md#truth). Without them, the app's own words | When an entry changes, as before, and when a day of an entry has passed since the last look |
| Up to two key numbers, "Case KL-4471902", tap to copy | The first sure entries of kind number with the label case, order or booking, else the first sure numbers. A chip that needs two lines at a large text size becomes a block with small round corners, not a pill | When an entry changes |
| Facts: "Last mail 14 December, from Kestrel Laptops. 31 mails in 4 conversations, 2 papers." | Counted from the rows | With every mail |
| While it reads: "Caboose is still reading these mails." | The work in progress | Gone when it is done |

The panel never shows a sentence without its entries, never a number that is not an entry, and never guesses a status. When no mail was read yet it shows the facts line alone, which is true from the first second. Next step and whose turn stay in their own card below, since they have buttons.

## Mails as conversations

A conversation is a set of mails that answer each other. It is found by the mail's own headers.

| Rule | Detail |
|---|---|
| In one conversation | Two mails share a Message-ID through `In-Reply-To` or `References`. A mail whose parent is not in the folder still joins its siblings through the parent's id |
| Without those headers | A mail whose subject starts with a reply or forward mark joins the conversation with the same subject after the mark. A mail without the mark starts its own |
| Automatic replies | Known by the header `Auto-Submitted` other than `no` (RFC 3834), or `X-Autoreply`. They are folded into their conversation and counted apart: "6 mails, 1 automatic reply". They are never the latest mail of a row |
| The subject | Of the oldest mail that is not automatic, without the reply and forward marks (`Re:`, `Fwd:`, `AW:`, `SV:` and the like, also `Re[2]:`). Only for showing: the stored subject and what the model reads stay as they came |
| Order of rows | By the newest mail, newest first |

A row shows:

| Line | Example |
|---|---|
| Subject, at most two lines | "Repair KL-4471902 - screen flickers again, ticket 88213" |
| Who, how many, when | "You and Kestrel Laptops, 12 mails, 14 December" |
| The first line of the newest mail's own words | "We will collect the laptop on Thursday." |

A tap opens the conversation. A conversation of one mail looks the same, without the count. The menu of the row has **Not this**, which takes out every mail of the conversation, and says how many: "Takes out 12 mails and what they say". **Undo** is there as before.

### Reading a conversation

| Part | Rule |
|---|---|
| Bar | The cleaned subject, two lines at most |
| Order | Oldest first, as it happened. The page opens at the newest |
| Newest mail | Open: sender, address, date, papers, words |
| Older mails | Closed to one row: sender, date and the first line of their own words. A tap opens or closes one. An entry's link opens its mail open, at its sentence |
| Automatic replies | Closed, marked "Automatic reply" |

### Quoted text

Every reply carries the mails before it. In a conversation those are already on the screen, so the repeat is folded behind **Show quoted text**, a button of 48 dp.

| Seen in the mail | Decided by |
|---|---|
| A run of lines that start with `>` up to the end of the mail | The quote marks of RFC 3676, never words. The paragraph right before it is taken along when its last line ends with a colon, which is where mail programs write who wrote it, in any language |
| HTML `blockquote` | Turned into `>` lines when the text is taken from the HTML, so the same rule holds |
| A quote without marks, as Outlook sends it | The words of an earlier mail of the same conversation start there. Its header block before it ("From:", "Sent:", in any language, as lines of a short name, a colon and a value) and a line of only `_` or `-` go with it |
| Quotes between the writer's own lines | Stay, shown as a quote with a bar at the side, since the answer needs them |
| A mail that is only a quote, such as a forward | Nothing is folded |

### Lines that were wrapped

| Mail | What is done |
|---|---|
| `format=flowed` (RFC 3676) | The soft breaks are joined when the mail is read, with `DelSp` and space stuffing as the RFC says |
| Plain text that was wrapped by its program | Two lines of a paragraph are joined when the first is so long that the next word would not have fit behind it: its length, a space and the next word pass the longest line of the mail. Only when that longest line is 60 to 80 signs and at least three lines come close to it |
| Lists, short lines, signatures, addresses | Stay as they are: a short line never meets the rule, and a line that starts with `-`, `*`, `•` or a number and a dot or bracket is never joined to the line above |

### Papers in a mail

Each paper of the mail is a button of its own with its kind, size and, for a picture, a small picture of it: "Picture, 1.3 MB". It is at least 48 dp high. A paper that an older mail of the conversation already showed says "Also in the mail of 9 December" instead of a second picture.

### Answering

The app answers from a folder in one place, the [mail that asks for news](../usage/folders.md#a-mail-that-asks-for-news). It answers the last mail of the thread with `In-Reply-To` and `References`, so the mail program of the other side files it into the same conversation, and it quotes nothing: the case number and the facts are written into the text. So the folder reads its own sent answer like any other, and nothing has to be folded in it. A reply button on each mail is not added: the folder is for following a matter, and the person's mail app is one tap away.

## The same paper once

| Rule | Detail |
|---|---|
| The same file | Same bytes. When a mail brings a file the folder already holds, the new mail points to the same file. It is not stored again, not read again and sends nothing more to the server |
| Older folders | Files of the same name, kind and size count as the same |
| The row | One row: "Picture from Kestrel Laptops", "40417.jpg, 1.3 MB", "In 14 mails, 25 November to 14 December" |
| **Not this** | Takes out the paper from all those mails, and says so: "Takes out this paper from 14 mails" |
| A paper that stays | When the first mail with it is taken out, the paper stays for the others |

### What counts as a paper

| Part of a mail | Paper? |
|---|---|
| `Content-Disposition: attachment`, PDF, picture or pass | Yes |
| A picture without that, but with a `Content-ID`, so it is shown inside the mail's HTML | No, it is part of the mail's look, such as a signature or a logo. Unless it is 100 KB or more, which a logo is not and a photo pasted into a mail is |
| A picture of less than 100 points on its longer side | No, whatever the headers say |
| Anything else | No, as before |

Sizes and headers decide. No file name or word decides whether something is a logo.

### Names that say something

A name such as `40417.jpg` or `IMG_2207.jpg` was made by a camera or a mail program. When the name without its ending has fewer than four letters, or is only hexadecimal digits and dashes, the row leads with what the folder knows: the kind and where it is from ("Picture you sent", "PDF from Kestrel Laptops"). The file name stays in the second line, because it is what the other side may call it. A name with words, such as "Repair quote KL-4471902.pdf", leads.

Pictures show a small picture of themselves, 48 dp, so two photos of different damage can be told apart. A PDF and a pass show their kind as an icon.

## Menus of the rows

| Row | Tap | Menu |
|---|---|---|
| Conversation | Opens it | **Not this**, with how many mails |
| Paper | Opens the paper | **What it says**, when words were read; **Not this**, with how many mails |
| Number | Copies, or calls a phone number | **Open its mail**; **Not right** |
| Timeline entry | Opens its mail at the sentence | **Open its mail**; **Not right** |
| Mail inside a conversation | Opens or closes it | None. **Not this** acts on the conversation |

Every menu button is labelled with its row for a screen reader ("More for the conversation Repair KL-4471902"), and stands 48 dp on each side.

## Library

The folder row in Library said "Folder, 31 mails". Now it says where the matter stands, in the same words as the card on the page: "Your turn: answer by Tuesday", "Their turn", or "Last mail 14 December". Closed: "Closed". The count of new mails stays. Many folders were already handled: closed ones go below and fold away after two.

## Large text and contrast

| Rule | How |
|---|---|
| Rows grow | Every line takes as many lines as it needs. Only the subject of a conversation row stops at two lines, the full one is in the bar of the conversation and read by the screen reader |
| Touch | Rows, **Show all N**, **Show quoted text**, paper buttons and menus are 48 dp or more |
| Colours | Only the theme's own colours, whose contrast `ContrastTest` measures on Android and `ThemeTests` on iPhone: text on its ground 4.5 to 1 or more, the quote bar 3 to 1 or more |
| Quotes | A bar at the side and the second text colour, never a lighter grey or italics alone |
| Screen reader | A conversation row reads as one: subject, who, count, date. A closed mail reads "From Kestrel Laptops, 9 December, closed" |

## Tests

The cases are in `mail-threads.json`, which both apps read.

| Case | Expect |
|---|---|
| 12 replies of one thread, read in any order, one automatic reply | One conversation, 12 mails and 1 automatic reply, the subject without `Re:` |
| A reply whose parent is not in the folder, and its sibling | One conversation |
| `Re: Your order 123` without headers, and `Your order 123` | One conversation |
| Two matters with the same subject without a mark | Two conversations |
| A reply that quotes with `>` and an "On ... wrote:" line over two lines | Own words apart, quote and the line folded |
| An Outlook reply with a `____` line and a header block | Folded from the line |
| Answers between quotes | Nothing folded |
| A paragraph wrapped at 72, a list and a signature | The paragraph joined, list and signature kept |
| `format=flowed` with `DelSp=yes` | Soft breaks joined, the space taken out |
| The same picture in 6 mails, and a logo with a Content-ID | One paper "in 6 mails", no logo |
| `40417.jpg` and `Repair quote.pdf` | "Picture you sent" leads; the quote's name leads |
| "my repair from the last 3 months", "trip since March", "laptop repair" | 3 months back, back to 1 March, the default of a year |

The screen tests walk the three steps, with and without a mailbox, and open a folder of 31 invented mails at the largest text size, light and dark, and check that the summary comes first, that each part shows **Show all N**, and that the conversation opens at its newest mail with the quote folded.

## Decided

- A reply of the person's own counts when it belongs to a conversation that is in the folder, or names its number. The rule that leaves out unrelated mails applies only to mails outside those conversations.
- A conversation row shows the newest mail, whoever sent it. Whose turn it is stays in the summary and its card.
- A paper that came only inside a forwarded mail is kept once, and is labelled from the mail that carried it.
- Calendar and past chats are not sources in step 2, and are not shown greyed out. They may come later.
- Filing to Drive does not change. A document in a folder is a paper like any other: it goes to the drive as a PDF of its words only for a folder whose filing the person said yes to, and it is in a backup only when that is locked.
- A document goes in as a copy, not as a link. So taking it out, or deleting the folder, never deletes it, and changing it later does not change the folder. Adding the changed document again puts in a second paper.
