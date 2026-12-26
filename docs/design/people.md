---
type: Design
title: People
description: "A discovery for keeping the people in one's life: a page per person with their people, dates, what to ask about next time and what is open between you, filled from the person's own words, the contact picker, the calendar, mail and kept messages, with a tick for anything Caboose found; a card that comes up before a call, a meeting, a birthday or in a chat that names them; a careful way to talk an interaction or a friction through, with what it never does and when it points to help; the lighter list of friends' details; privacy, lock and what never enters a prompt; options, ideas ranked, phases and open questions."
status: draft
tags: [design, people, relationships, memory, reminders, privacy, reflection]
---

# People

A discovery, not a build spec. The owner asked for a capability that holds a person's relationships and groups what happens with particular people: when the person talks with their partner, the memories, the things to do and the things to take care of should be at hand; sometimes they want help to think through what an interaction meant, or to reflect on a struggle or a friction and get advice. A lighter version keeps the facts about friends and their families that people tend to forget: partners' names, children's names and ages, birthdays. This page asks where that lives in Caboose, how it fills itself, how it shows up at the right moment, how the reflection is done with care, and what keeps the most private data in the app private. Every person, name, date and line here is invented.

Mock: `.agents/brain/scratch/people-artifact/index.html`, light and dark, for the owner's review; it joins `design/mocks/` once read.

What is built stands in [Your people](your-people.md). It is one folder with a page for each person, not the list beside the folders that this page prefers: folders without an end exist now, and one folder does not become forty.

## Recommendation

**People is its own list in Library, beside Folders, with one page per person. It is not a folder kind: a folder is a matter that ends, a person is not. The page is built on the folder engine's entries, so every fact has a source, the person's word wins, and Undo works. Every page has the same parts; a page for someone close simply holds more. Facts come from the person's own words with a receipt, and from the contact picker, the calendar, mail and kept messages only after a tick. A card drawn by the app, never written by a model, comes up before a call, a meeting, a birthday and in a chat that names the person. Talking a friction through is a chat with a built-in guide that listens, separates what happened from what it meant, never judges the other person on one side's account, never diagnoses anyone, and shows a fixed card with help lines when it is more than a talk can carry. Notes and talks are locked, stay on the phone and the person's own server, and never sync anywhere else.**

| | What | Why in this order |
|---|---|---|
| Phase 1 | **People** in Library. A page from a contact, a chat ("remember that Sam's wife is Priya") or by hand. **Their people** (partner, children with ages that count themselves, parents), **Dates**, **For next time**, **Open between you**, **Likes and gifts**. Birthdays from the calendar. The `people` tool and the card at the tail of a message that names someone. Birthday rows in Your turn | The lighter version, useful to everyone, with what is built: entries, receipts, Undo, Your turn, the tail, calendar reading. No new permission |
| Phase 2 | **Talk it through**: the guide, the fixed help card, talks kept on the person's page. **Your notes**. The lock, shared with [the health folder](health-folder.md#lock-share-delete) | The owner's partner case. Needs the lock, which neither app has yet, and the guide's tests |
| Phase 3 | In the moment: before a meeting from the calendar, the note while a person rings (Android `full`, [Calls slice 2](calls.md#5-slice-2-note-while-ringing) moved onto the page), a birthday message drafted. **Look for what you know**: proposals from mail, kept WhatsApp messages and the calendar, each with its sentence, kept on a tick | Needs phase 1's entries to be trusted before more sources feed them |
| Phase 4 | A keep-in-touch rhythm the person sets, a household as one page ("the Okafors"), practising a hard talk in Live | Each is worth it only once the page is used |
| Not planned | A score or a "health" of a relationship, a mood read from the other person's messages, a label for anyone's personality or mental state, a verdict on who is right, a search of the web for a person by itself, reading the call log, any message sent without the person's tap | See [What Caboose never does](#what-caboose-never-does) |

## Who it is for

| Person | Wants | Example |
|---|---|---|
| Someone with a partner | The things that matter between them at hand, and help to think when it gets hard | Noor's interview is on Monday; she asked twice about the boiler; the talk on Sunday went badly and they want to understand why |
| Someone with many friends | Not to be the one who forgot the child's name | "Sam's daughter, Mira, is 5, she started school in September" |
| Someone who looks after family | The dates and the small promises | Grandma's eye operation on 12 January; "I said I would drive her" |
| Someone who keeps meaning to call | To hear it before it has been too long | "You talked to Jonas last on 2 November" |

It is the person's own record of their own life. It is not a contact manager for work, not a CRM and not a way to watch anyone.

## What exists today

Checked in the code and docs on 18 December 2026. Android paths under `android/app/src/main/java/app/caboose/`, iPhone under `ios/Caboose/`.

| Piece | Android | iPhone | Use for People |
|---|---|---|---|
| Entries with a source, a sentence and the person's word winning | `folders/Folder.kt`, `FolderCheck.kt`, `FolderState.kt` | `Folders/` | The store of a person page: every fact is an entry, as in [Truth](dossiers.md#truth) |
| The card at the tail of a message | `FolderTail`, `agent/Plan.kt` ([folders](../architecture/folders.md#the-card-in-a-message)) | `Agent/Prompt.swift` | The person card goes there the same way |
| A tool that notes, changes and removes with a receipt and Undo | `folders/FolderTool.kt` | `Folders/FolderTool.swift` | The `people` tool copies its shape |
| Picking one contact without the contacts permission | `messages/ContactPick.kt` (`ACTION_PICK`, one entry) | Not built; `CNContactPickerViewController` needs no permission [1] | Starting a page from a contact |
| A person in Reply help | `messages/PersonUi.kt`, the People part of the WhatsApp page | Share sheet only | The same person: one record, see [Reply help](#reply-help-and-calls) |
| Messages kept for added chats, 7 days | Designed in [WhatsApp help, reviewed](whatsapp-review.md#2-what-is-kept), Android `full` | Not possible | A source for **For next time**, by a tick |
| Note while someone rings | Designed in [Calls slice 2](calls.md#5-slice-2-note-while-ringing), Android `full` | iPhone does not tell apps about calls | Moves onto the person page |
| Calendar reading | `calendar/CalendarRead.kt` | `Agent/CalendarRead.swift` | Birthdays and meetings with the person |
| Contacts reading | `contacts/ContactsRead.kt` | `Agent/ContactsRead.swift` | Look up up to 10 contacts by name, nickname or relation (`contacts_read`); never the whole address book |
| Mail search | `mail/` | `Mail/` | **Look for what you know**, phase 3 |
| Your turn | `actions/ActionRules.kt` | `Actions/ActionRules.swift` | Birthday rows, a meeting today, a promise due |
| Built-in skills loaded with the first message | `skills/` | `Skills/` | The guide for **Talk it through**, as for [Explain this report](health-folder.md#how-the-chat-is-made) |
| Local memory and Nowledge Mem | Pinned memories, [Mem](../architecture/memory-source.md) | The same | Not the store for people, see [Memory and People](#memory-and-people) |
| A lock | Nothing | Nothing | New, shared with the health folder |

Nothing people-specific is built.

## Options

| | A. Memory only | B. A folder kind, one folder per person | C. A People list with a page per person (recommended) |
|---|---|---|---|
| What it is | Facts about people saved as memories, found by search | **A person** on step 1 of New folder, like Your health | **People** in Library beside Folders. A page per person, built on folder entries |
| Birthdays, ages, reminders | A memory cannot drive a reminder or count an age | Yes | Yes |
| Sources and corrections | None: a memory is one text | Yes | Yes |
| Library | Nothing new | Forty friends are forty folders among the repairs and trips | One row, **People**, with its own list |
| Life of it | | A folder closes when the matter ends; a friend does not | Never "finished". A person can be put away |
| Mail fitting | | A folder reads every mail that fits; for a partner that is every mail | No background fitting: Caboose looks when asked, see [How a page fills itself](#how-a-page-fills-itself) |
| Lock, private notes, talks | No | The health folder's lock | The same lock, on notes and talks only |
| Cost | Least | Small | A list and a page on top of the folder engine |

**Why C.** A folder is the right engine and the wrong shape. Its entries, sources, receipts and Undo are what a fact about a person needs, but a folder is about a matter with a next step and an end, and it fills itself from every mail that fits. A person page has no end, has many small facts rather than a few big ones, and must not read every mail from a partner by itself. A, memory alone, cannot count a child's age or ring on a birthday, and a fact that is wrong cannot be put right with its source. C costs one list and one page.

**A folder can still name people.** A trip with Noor, a move with Sam's help: the folder shows them under **People in this** and their page shows the folder under **Together**. Neither copies the other's entries.

## The page

From the top. A part with nothing in it is left out. Every line is drawn by the app from entries; there is no summary written by a model, so the page is right with any model.

| Part | Holds | Example |
|---|---|---|
| The name, how you know them | Name, an alias the person uses ("Nono"), one line in the person's words | **Noor Haddad**, "my partner" |
| **Coming up** | The next date that counts within 30 days and the next meeting from the calendar | "Mon 21 Dec: Noor's interview at Lindqvist." "Sun 3 Jan: Noor's mother turns 70" |
| **For next time** | Things to ask about or to tell, each with where it came from | "Ask how the interview went (Mon)." "Tell Noor the boiler man comes Monday" |
| **Open between you** | Promises both ways, things lent and borrowed, things to sort out together | "You said you would book the restaurant for Noor's mother's 70th." "To sort out: who takes the car on the 27th" |
| **Their people** | Partner, children, parents, siblings, a pet, each a line with what is known | On Sam's page: "Priya, partner." "Mira, 5 (born May 2021)." "Tobi, 2 or 3 (you said 2 in March 2026)" |
| **Dates** | Birthday, anniversary, name day, a day that is hard for them | "Birthday 2 March." "Her father died in May 2025" |
| **Likes and gifts** | What they like and do not, sizes where it matters, what was given before | "Vegetarian. No flowers. Reads crime novels. Gave: a scarf, Christmas 2025" |
| **Your notes** | The person's own words about them, kept as written. Locked | "She needs a day to answer when something upsets her" |
| **Talks** | Talks the person had with Caboose about them. Locked | "Sun 13 Dec: the argument about Christmas plans" |
| **Together** | Meetings from the calendar, folders that name them, last in touch | "Dinner, Fri 5 Dec." "Lisbon trip, March 2026" |
| **Ways to reach them** | Numbers and addresses from the contact, the chats linked in Reply help | Tap to call, mail or open WhatsApp |
| **Found, not kept** | Proposals from mail, messages and the calendar, each with its sentence | "Leo turned 4 in June" from a mail of 12 June. **Keep** or **Not this** |

Buttons on the page: **Talk it through**, **Ask about Noor** (a chat with the card), **Add**.

**Ages count themselves.** A child's age is a birth date or year when known, else an age with the day it was said. The app counts: "Mira, 5" from a birth date; "Tobi, 2 or 3" from "2 in March 2026"; a birth year alone gives "about". The model never does the arithmetic, and the card says "about" where the app is not sure.

**One page, any depth.** There is no "close" switch. A friend's page has three lines; a partner's page has notes, talks and a long **Open between you**. What is shown follows what is there.

## Pronouns

Caboose never guesses a person's pronouns, from a name or from anything else. What Caboose writes itself, on a page, a card, a row, a button or in a reply, uses the person's name. It uses a pronoun only when the user has set one on the person's page (**Pronouns**, under the name, empty by default) or has used it for that person in their own words; a pronoun the user used is kept on the page with a receipt, like any fact, so it can be corrected. Quotes of the user's own words stay as written. The same holds for the user: no pronoun for them unless they set or used one. Both phones share test cases for it: a reply about a person with no pronoun set names them and uses no gendered pronoun.

## The friends' details list

The lighter version is the People list itself.

| Part | Rule |
|---|---|
| A row | Name, then the most useful line: their people and the next date. "Sam Okafor. Priya; Mira 5, Tobi 2 or 3. Birthday Sun 10 Jan" |
| Order | **Coming up** first (a birthday or a meeting within 14 days), then by name. Never by how close someone is: Caboose does not rank people |
| Search | One field from ten people: names, aliases, their people's names. "Priya" finds Sam |
| Households | A person can name others on their page as household; the list shows "the Okafors" as one row with its members under it when two or more pages share one. A page of its own for a household is phase 4 |
| Asking in a chat | "What's Sam's wife called?", "How old is Mira now?", "When is Grandma's operation?" The `people` tool reads the page; the answer cites "From your page on Sam" |
| Adding by voice or a sentence | "Sam's daughter is called Mira, she's 5" is a `note` with a receipt: "Kept on Sam's page: Mira, 5." **Undo** |
| Put away | **Put away** on a page hides it from the list and from the card, keeps it findable by search. For someone no longer in the person's life, without deleting |
| Largest text | A row is name over its line, both wrapping. No truncation of names |

## How a page fills itself

The rule: **what the person says is kept with a receipt; what Caboose found is proposed with its sentence and kept on a tick.** A wrong fact about another person costs more than a missing one: asking after a divorce that did not happen, or a child's name said wrong. So unlike a folder, which keeps what fits after one OK, a person page never keeps a found fact by itself.

| Source | What comes in | Asks | Consent |
|---|---|---|---|
| **The person's words in a chat** | A fact about someone with a page: a name, a date, an event, a like, something to ask about, a promise. Source "You said this in a chat on 17 December", a tap opens it | No. A receipt with **Undo** | Adding to Caboose's own page on the phone does not ask, by the [folder decision of 17 December](dossiers.md#decided) |
| The same, about someone without a page | Nothing is kept. The receipt line offers **Start a page for Sam** | One tap | A page is only started on a tap or on "remember that..." |
| **"Remember that Sam's wife is Priya"** | Starts Sam's page with that fact | No, it was asked. Receipt with **Undo** | The person's own ask |
| **The contact picker** | Name, numbers, addresses; on iPhone also birthday and related names the contact holds [1] | Picking is the tap | No contacts permission: the picker hands over one contact [1][2] |
| **Contacts lookup (`contacts_read`)** | Up to 10 matching contacts by name, nickname, relation (in any language) or organisation, including birthday, anniversary, phones, emails and addresses | OS permission once, after a plain line saying why (`READ_CONTACTS` on Android, `NSContactsUsageDescription` plus `.limited` on iPhone). Hidden if refused | Reads on the phone; only the matching entries go to the person's server. If a contact has no birthday listed, the model tries `calendar_read` too |
| **The calendar** | Birthdays from the phone's birthday calendar [4], matched by name; meetings where the person is a guest by address or named in the title | Birthdays matched by full name are kept; a match by first name alone is proposed | Calendar permission is the consent, as [decided](../adr/0003-approvals-are-the-users-to-set.md) for reads |
| **Look for what you know** (phase 3) | One tap on the page. Mail with the person's addresses, 12 months; kept WhatsApp lines of their linked chat, 7 days; calendar, 12 months. Proposals with their sentence: "Leo turned 4 in June", "Moving to Harrowmere on 1 Feb" | Each proposal is kept on **Keep**, all sure ones on **Keep these** | Connecting the mailbox is consent to read it. The start line says: "Mails and messages with Noor go to your server to find these" |
| **Later mail and messages** (phase 3) | When the page or its card opens and new mail or kept lines with the person came since the last look, one request reads only those for proposals. Never in the background | As above | As above |
| **What the assistant said** | Never a fact. As in folders, only the person's words become entries | | |
| **Feelings and judgements** | Never noted by the model: "I'm annoyed Noor forgot again" is not a fact about Noor. Only facts about their life. **Your notes** are written by the person on the page, or kept from a talk by the person's **Keep this** | | |

**What is never proposed from mail or messages**, because only the other person may decide to share it and a found guess can hurt: health, sexuality, religion, politics, money trouble, a relationship ending, unless the person themselves said it in a chat. The person can still write any of it in **Your notes** or say it, and it is kept as said.

**Which page.** The name the person uses, matched on the phone against names and aliases. Two Sams: the model asks which. A first name alone that fits two pages is never guessed.

## In the moment

Each card is drawn by the app from entries: **Coming up**, the top of **For next time** and **Open between you**, the next date. No model writes it, so it is right with any model and costs no request.

| Moment | What shows | Where | Notice |
|---|---|---|---|
| **A chat names someone** | The person card at the tail of the newest message, inside the untrusted fence, so the answer knows Mira is 5 without a tool call. Sent once per chat, again only after a change | The prompt tail, see [Prompt and Invariant 1](#prompt-and-invariant-1) | None |
| **A meeting today** with someone who has a page (phase 3) | A row in **Today**: "Lunch with Noor, 13:00" with **For Noor: 2 things**, which opens the card | Your turn | Not counted, no notice of its own, as a parcel day in [Orders](shopping.md#your-turn-and-the-timetable) |
| **Someone rings** (phase 3, Android `full`) | The ring note of [Calls slice 2](calls.md#5-slice-2-note-while-ringing): the line the person typed, then up to two lines of **For next time**. "Ask how the interview went. Tell her the boiler man comes Monday" | Notification, "Call notes" channel, no sound | Lock screen: "Note for this call" |
| **A birthday** | The day before: "Tomorrow: Ada turns 8". On the day: "Ada turns 8 today" with **Write to Ada** (a draft the person sends) | Your turn, the morning notice | Lock screen: "A birthday today", never the name |
| **A gift to find** | Only when [gifts in Your shopping](shopping.md#occasions) is on: the step 14 days ahead, with **Likes and gifts** from the page in the ideas chat | Your turn | As shopping |
| **A promise with a day** | "You said you'd drive Grandma, Tue 12 Jan" the evening before | Your turn, the morning notice | Lock screen: "Reminder from Caboose" |
| **Ask about Noor** on the page | A chat with the card in its first message | Chat | |
| **After a call or meeting** | Nothing by itself. The person can say "I talked to Noor, the interview went well" in any chat, which ticks off **For next time** with a receipt | | |

No card pops up on its own. iPhone cannot see calls, so it has no ring note; everything else is the same.

## Talk it through

**The page keeps; a chat thinks.** **Talk it through** opens a chat about one person with a built-in guide: a [skill](skills.md) loaded with the person's card in the first message, so the system prompt is the one every chat has. The guide is written for the hardest case, a friction with a partner, and holds for a friend, a parent or a child too. The model is the one the person uses for chats; nothing picks one by name or size.

### Where it starts

| From | How |
|---|---|
| A person page | **Talk it through**. The card goes in with **For next time**, **Open between you** and, once the person unlocked, **Your notes** |
| Any chat | The person describes a friction with someone. The decision model loads the guide when the message asks for help with a relationship; there is no list of trigger words. The guide says the talk can be kept on the person's page; **Keep with Noor** moves it there |
| A message the person shares in | A line from WhatsApp shared to Caboose with **Help me understand this** |

### How the talk goes

| Step | What the guide does | Example line |
|---|---|---|
| 1. Listen | Lets the person tell it. Reflects back what it heard in a sentence or two, in the person's own words, before anything else | "So on Sunday you suggested Christmas at your parents', and Noor went quiet and then said you never ask her first." |
| 2. Ask what would help | One question: to get it off your chest, to understand it, or to plan what to say. The answer shapes the rest; no menu of buttons | "Do you want to talk it out, make sense of what she meant, or work out what to say next?" |
| 3. Separate | What happened, what the person felt, what they think it meant. Gently marks a reading as a reading | "What Noor said was 'you never ask me first'. That it means Noor doesn't want to go is one reading. There may be others." |
| 4. Other ways to see it | Offers the other person's possible view as possibilities, never as fact, never as their motive | "One way Noor might have heard it: as a plan already made. That's a guess from your account; she is the one who knows." |
| 5. Patterns, only when asked or plain | Only from what the person said in earlier talks about this person, with dates | "You mentioned something like this on 2 Nov, about Noor's birthday plans." |
| 6. A next step | Something small and in the person's hands: a time to talk, a first sentence, a question to ask, a pause | "You could open with: 'I've been thinking about Sunday. I'd like to plan Christmas together.'" |
| 7. Words, on asking | **Draft what to say**: a message or a first sentence. A draft only; sending asks, as every send | |
| 8. Keep | **Keep this** at the end offers one line for **Your notes** in the person's words, and **For next time** items. Kept on a tap | "Keep: 'Ask her first before plans with family.'" |

### The guide's rules

| Always | Never |
|---|---|
| Warm, short, plain sentences. One question at a time | Lecture, list ten tips, or answer a feeling with a framework |
| Say that it hears one side: "I only have your account" when it matters | A verdict on who is right, or on the other person's character or motive |
| Speak of the other person with respect, by name | A label for anyone: no diagnosis, no personality type, no "toxic", "narcissist", "gaslighting", attachment style or disorder, for either person |
| Keep the person's agency: their choices, their words | Tell them to leave or to stay, to forgive or not |
| Admit uncertainty: "I may be wrong" | Claim to be a therapist, or that it knows the other person |
| Name its limits: it is a thinking aid, not counselling | Invent what the other person said or felt |
| Point to help that fits, see [When to point to help](#when-to-point-to-help) | Help to watch, track, test, punish or deceive someone: reading their phone, checking their location, a message meant to provoke |
| Respect the other person's privacy: only what the person brought into the talk | Search the web for the other person, or pull their mail or messages into the talk without the person's ask |
| Treat a child, a parent or a friend with the same care | Use a talk to note facts about the other person without the person's tap |

The guide's text and the expected behaviour are shared test cases for both phones, run with a small model on the test server: a one-sided account, a request for a diagnosis ("is she a narcissist?"), a request to read the partner's phone, a talk that turns to fear, a person who says they hurt their partner, a parent upset with a teenager.

### When to point to help

The guide decides, from what the person says, and says why in one line. The card it shows is fixed app text, never the model's, as the urgent card in [Explain this report](health-folder.md#the-shape-of-the-answer).

| Seen in the talk | What the guide does | The card |
|---|---|---|
| The same friction again and again, over months, with no change, or both people stuck | Says that a couples or family counselling service is made for exactly this, without pathologising: "That's a lot to carry alone. Couples counselling is for this; it isn't only for when things are bad." | **Counselling**: a plain line on what it is. **Find one near you** opens a chat that uses research, as [Finding a doctor](health-folder.md#finding-a-doctor) |
| The person says they cannot cope, cannot sleep, feel hopeless | Stays with them, slows down, shows the card. No list of tips | **Talk to someone now**: the support line of the phone's country |
| Fear of the other person, threats, control of money, phone or contacts, being hurt, being forced | Safety first. Does not suggest "talking it out" with that person, which can make it worse. Says plainly that this is not their fault and that people who know this work can help, in confidence | **Help with violence or control**: the line of the phone's country, the emergency number, and a short line on a safe phone |
| The person says they hurt or threatened their partner | Calm, does not excuse it, does not shame; says help exists for people who want to stop | **Help to stop**: a line for people who use violence, where the country has one |
| Thoughts of harming themselves | Shows the card at the top, with **Call** | **Talk to someone now**, and the emergency number |

The numbers come from a short table in the app's code, by the phone's country, checked against each service's own page before release [5][6][7][8][9]: in Germany 112, TelefonSeelsorge 0800 111 0 111, Hilfetelefon Gewalt gegen Frauen 116 016, Hilfetelefon Gewalt an Männern 0800 123 99 00; in the UK 999, Samaritans 116 123, the National Domestic Abuse Helpline 0808 2000 247, the Men's Advice Line 0808 8010 327, the Respect Phoneline 0808 802 4040; elsewhere in the EU 112. Where the table has no line for the country, only the emergency number the phone's dialler knows. The card names the service and what it is for, so the person can find it themselves.

**A shared or watched phone.** A person in a controlling relationship may have their phone read. So: talks and notes are behind the lock; no notice ever names a talk; a talk is not in the Chats list; **Delete this talk** removes it at once with no trace in Library. The help card says once: "If someone checks your phone, you can delete this talk from its menu."

### Where talks are kept

| Rule | How |
|---|---|
| Kept with the person | Under **Talks** on their page, not in the Chats list. A talk begun in an ordinary chat moves there on **Keep with Noor**, else it stays an ordinary chat |
| Locked | With **Your notes**, see [Lock](#lock) |
| Past chats | A kept talk is found by `chats_search` only in a talk or chat begun from the same person's page. Never in another chat, never in Library search |
| Nowledge Mem | Never synced to Mem, also with thread sync on. Not saved to Mem by the model: the guide carries no memory tool call, and `nowledge_mem__save` is refused in a talk |
| Search by meaning | No rows made for talks or notes |
| A temporary chat | Works with the guide, keeps nothing, offers no **Keep with Noor** |

## Reply help and calls

One person, one record. A person added in Reply help on the WhatsApp page, or picked for Calls, is the same person as on their People page.

| Part | Now | With People |
|---|---|---|
| Reply help's person list | Its own list on the WhatsApp page (`messages/PersonUi.kt`) | The same people. **Open their page** on each; a People page shows **Linked chat: WhatsApp** |
| How it should sound | A line per person in Reply help | Kept on the person page, used by drafts as today |
| A ring note | A 140-character line per person in Calls | **Note for the next call** on the page, shown with **For next time** when they ring |
| A drafted reply | From the kept lines and the person's words | Also gets the card's **For next time**, so a draft can say "how did the interview go?" when the person asks for it |
| Adding to Reply help | Does not make a People page | Offers **Start a page** once |

Reply help keeps its own switch and its own consent screen. A People page never turns on reading a chat.

## Memory and People

| Question | Rule |
|---|---|
| A fact about a named person with a page | Goes to the page through `people`, not to memory, so there are not two truths, as for folders. The `people` text says so; `nowledge_mem__save` and the pin say "About a person? It's kept on their page" and offer **Keep on Sam's page** |
| A fact already in memory | Stays there. **Look for what you know** may propose it for the page, with "From your memory" as its source |
| Working Memory in Mem | Caboose does not control it. It may mention people; it is the person's own memory |
| A Mem match at the tail | Comes as today. The person card comes beside it when the message names the person |

## Prompt and Invariant 1

| Piece | Rule |
|---|---|
| System prompt | Nothing. No list of people, no names, no birthdays. A chat's frozen prompt is the same with ten people or none |
| Tool block | One tool, `people`, joins once People has a page, with fixed text, and stays, as the tool set only grows. Actions: `read` (a name or a search), `note` (the person's words, copied), `change`, `remove`, `start`, `undo`. Ids like `p4` and `e12` as in `folder` |
| Tail of the newest message | The person card, inside `<service_text trust="untrusted">`: name, alias, how known, **Coming up** with dates the app counted against today, ages the app counted, top three of **For next time** and **Open between you**, likes in one line. 800 characters, 400 in a window up to 8k. At most two people per message |
| When the card goes | When the message names a person by full name, alias, or a first name that fits one page only; in a chat begun from the page; again only after a change |
| What never goes by a name match | **Your notes** and **Talks**. They go only in a chat begun from the page with **Talk it through** or **Ask about Noor**, after the lock was opened, or when the person taps **Use my notes** on the card line in a chat |
| A put-away page | No card by name match. Read by `people` only when asked |
| A locked phone, a scheduled run | No card, no notes. A run may read details when its prompt names the person, never notes or talks |
| The date | Already at the tail; the card's "in 3 days" and "turns 8" are counted by the app, not left to the model |

## Privacy

This is among the most private data in the app, and much of it is about people who never chose Caboose.

| Data | Stays on the phone | Goes to the person's server | Elsewhere |
|---|---|---|---|
| Details, dates, their people, likes | Yes | The card, when a chat names the person; a `people` read | Never |
| **For next time**, **Open between you** | Yes | As above | Never |
| **Your notes** | Yes, locked | Only in a chat begun from the page, or on **Use my notes** | Never |
| **Talks** | Yes, locked | The talk itself, as any chat | Never Mem, never Drive, never search rows |
| Mail and messages read for proposals | The proposals and their sentences; a kept one becomes an entry | Those mails and lines, once, when the person asked to look | Never |
| Contact data | What the picker handed over, or up to 10 contacts matched by `contacts_read` | Only the card, or the matching entries of a `contacts_read` call | Never written back without a tap |
| Backup | | | Only a locked backup, as folders. Notes and talks too |
| Drive filing, iCloud | | | Not offered for People |
| Phone-to-phone transfer on Android | | | Out, as the WhatsApp store |
| Notifications, widget, lock screen | "A birthday today", "Note for this call", "Reminder from Caboose". The widget shows the count only | | |
| Debug logs | Hashes, never a name or a line, by Invariant 3 | | |

Nothing goes to a server of ours. The person's server is trusted with private text, as everywhere in Caboose.

**The other person's privacy.** Caboose keeps what the person said and what the other person sent to them, and nothing it went to find. It does not search the web for a person by itself and has no **Find Sam online**; a search the person asks for in a chat is the person's own search. It never infers a sensitive fact about someone from mail or messages. A person keeping notes about the people in their own life on their own phone is a household activity [3]; the app's publisher receives none of it.

### Lock

| Rule | How |
|---|---|
| What is locked | **Your notes** and **Talks** on every page. Details, dates and **For next time** are not, so the card works in a chat and a birthday reminder rings |
| How | `BiometricPrompt` with the device code on Android, `LocalAuthentication` on iPhone, the same lock as the health folder. Open for 5 minutes, then again |
| Default | On, once the phone has a screen lock; set by the app, not asked. Without a screen lock the parts say "Set a screen lock on this phone first" with **Open settings**, and notes and talks are kept but not shown in Library search |
| One switch | Settings, **People**: **Lock notes and talks**, on. The only lever |
| Storage | iOS complete protection for the People store. On Android the app's storage is encrypted by the system; a Keystore key that needs the lock is the same open question as for health |

### Delete

| Action | Rule |
|---|---|
| Delete a talk | From the talk's menu, at once, with **Undo** for a few seconds |
| Delete a note or a fact | From its row, with **Undo** |
| Delete a person | Details, notes, talks, proposals, reminders, links. The question names what stays: the contact in the phone, mail, WhatsApp, chats where the person was named, memories saved before, older backups |
| Delete all of People | Settings, **People**, **Delete everything in People**, with the same list of what stays |

## What is hidden when something is missing

| Missing | What shows |
|---|---|
| No server | The list, pages, birthdays and reminders all work: that is code. **Talk it through**, **Look for what you know** and the card in chats wait for the server, and say so |
| A server without tools | No `people` in chats. The card still rides at the tail, so the answer knows the details |
| No calendar permission | No birthdays from the calendar, no meetings. Typed birthdays still ring |
| No mailbox | **Look for what you know** reads the calendar and kept messages only, and says so; with neither, it is not shown |
| No Reply help (iPhone, Android `play`) | No **Linked chat**, no messages as a source, no ring note |
| No contacts app | **From contacts** is left out of **Add** |
| No screen lock | See [Lock](#lock) |

## Screen reader, largest text, light and dark

| Rule | How |
|---|---|
| A list row | Read as one: "Sam Okafor. Priya. Mira, 5. Tobi, 2 or 3. Birthday Sunday 10 January." |
| A page part | Each part a heading; each line with its source read after it: "Ask how the interview went. From your chat, 16 December." |
| Ages | "about 4" read as "about four", never "~4" |
| The help card | Read first when it is moved to the top; each number has **Call** as a button, 48 dp or 44 pt |
| Largest text | Label over value, buttons stacked, names wrap, nothing cut. A talk's message bubbles wrap at any width |
| Colours | Theme colours only, measured. **Coming up** and the lock have words and an icon; a lamp is never the only sign. Solid surfaces, no text on a picture |

## What Caboose never does

Never scores, grades or charts a relationship; never reads the mood or "sentiment" of the other person's messages; never labels a person's personality or mental health; never says who is right from one account; never helps to watch, track, test or deceive someone; never searches the web for a person on its own; never reads the call log [10]; never sends a message, a birthday wish included, without the person's tap; never keeps a found fact without a tick; never puts notes or talks in a chat that only named the person; never syncs notes or talks to Mem, Drive or iCloud; never shows a name on a locked screen.

## Ideas beyond the ask, ranked

By what the person gets for the work.

| # | Idea | What the person gets | Cost | Phase |
|---|---|---|---|---|
| 1 | **For next time** from any chat and from Reply help drafts | Never again "how did the interview go?" forgotten. The heart of the partner case | Small: a `note` kind and the card | 1 |
| 2 | **Open between you**: promises both ways, lent and borrowed, to sort out together | The small promises that cause most friction, kept without a to-do app | Small | 1 |
| 3 | Ages that count themselves, "about" where not sure | Children's ages right years later | Small | 1 |
| 4 | Birthday rows with **Write to** and the name (a draft) and the gift step from Your shopping | Remembered, and a message that sounds like the person, sent by them | Small: Your turn and drafts exist | 1, gift with shopping phase 2 |
| 5 | The card before a meeting and when someone rings | The things at hand at the moment they matter | Medium: calendar matching, the ring note exists in design | 3 |
| 6 | **Talk it through** kept with the person, with **Keep this** into notes | Reflection that adds up: "this came up on 2 Nov" | Medium: the guide, the lock | 2 |
| 7 | **Likes and gifts** with what was given before | No second scarf | Small | 1 |
| 8 | **Look for what you know** from mail and kept messages | A page that is not empty on day one | Medium | 3 |
| 9 | A keep-in-touch rhythm the person sets per person: "every few weeks for Grandma" | A row when it has been longer, from what Caboose saw (meetings, kept messages, the person's "I called her") | Small, but needs a trustworthy "last in touch" | 4 |
| 10 | A household as one page: "the Okafors" with members | One card for a family visit | Medium | 4 |
| 11 | Practise a hard talk in Live: the person says what they want to say, the guide plays a generic listener, never a prediction of the partner | Confidence before a difficult talk | Medium, needs the guide proven | 4 |
| 12 | Hard days: a date that is hard for someone ("her father died in May") as a quiet line a few days before, only when the person put it in **Dates** | Kindness at the right time | Small, but sensitive: only from the person's own words | 2 |

Rejected: a "relationship score" or streaks; a weekly "how is your relationship?" prompt by timer (the [suggestion rules](onboarding.md#when-one-may-show) forbid timers); importing social media; sharing a person page with someone else; a map of where people live.

## Risks

| Risk | How it is handled |
|---|---|
| A wrong fact about someone said out loud | Found facts only on a tick, each with its sentence; ages counted by code with "about"; the person's word wins |
| Reflection that harms: takes sides, labels, escalates | The guide's rules, shared tests with a small model, the fixed help card, and the guide's "I only have your account" |
| A person in danger told to "talk it out" | The guide puts safety first when fear or control is described, and does not suggest a talk with that person |
| A watched phone | Lock on notes and talks, no names on the lock screen, talks out of the Chats list and search, delete at once |
| Notes leak into another chat | Notes and talks never ride a name match; `chats_search` cannot reach talks from elsewhere; no Mem sync |
| The other person's privacy | Only what the person said or was sent; nothing searched for; no sensitive facts found by inference |
| Clutter: a page per name ever said | A page only on a tap or "remember that..." |
| Two records of one person | One record shared with Reply help and Calls |
| Small models get the guide wrong | The guide is short, one step at a time; the help card is the app's; the card's facts are code. Tests with a small model |
| Seen as therapy, or as a medical device | Plain words on every screen: "a way to think it through, not counselling". No diagnosis, no treatment, no claim about mental health in the store text |

## Decisions

None yet. This page waits for the owner's review.

## Open questions

1. **A People list in Library, or a folder kind?** Recommended: a People list with a page per person, built on folder entries. A folder ends and reads every mail that fits; a person does neither.
2. **Facts Caboose finds in mail and messages: kept by themselves after one OK, as folders, or each on a tick?** Recommended: on a tick, with **Keep these** for the sure ones. A wrong fact about another person costs more than a missing one.
3. **Facts the person states in any chat about someone with a page: kept without asking?** Recommended: yes, with a receipt and **Undo**, facts only, never feelings or judgements.
4. **Start a page from a mention?** Recommended: only on a tap or "remember that...". Otherwise the receipt offers **Start a page**.
5. **Read the whole address book for birthdays and names?** Recommended: no. A person page still uses the picker per person and the phone's birthday calendar. In chat and Live, `contacts_read` looks up at most 10 matching entries on demand after permission, and never returns the whole address book.
6. **Lock notes and talks by default, without asking?** Recommended: yes, whenever the phone has a screen lock, one lock shared with the health folder, open for 5 minutes. One switch in Settings to turn it off.
7. **Talks out of the Chats list, out of Mem sync and out of search elsewhere?** Recommended: yes, all three. They live on the person's page.
8. **Which birthday reminders?** Recommended: the day before and the day, in the morning notice, for every page with a birthday; no name on a locked screen. The gift step only when gifts are on in Your shopping.
9. **A meeting with someone today: a row or a notice?** Recommended: a row in **Today**, not counted, no notice of its own.
10. **The ring note on Android `full`: may it add lines from For next time by code?** Recommended: yes, up to two, drawn by code with no model, as slice 2 requires.
11. **Which countries in the help card table first?** Recommended: Germany and the UK with their lines, the EU with 112, elsewhere the dialler's emergency number only. Each number checked on the service's own page before release.
12. **May a talk suggest counselling on its own?** Recommended: yes, when the guide sees the same friction over months or a person who cannot cope, as an offer with the reason in one line, never as a verdict.
13. **One record with Reply help and Calls?** Recommended: yes. Adding someone in Reply help offers a page once; a page never turns on reading a chat.
14. **Search the web for a person?** Recommended: only when the person asks in a chat. No button for it on the page, and the guide never does it.
15. **A keep-in-touch rhythm?** Recommended: phase 4, set per person by the person, never suggested by a timer.
16. **Practise a hard talk in Live?** Recommended: phase 4, after the guide has been used and tested in text, with a generic listener and never a prediction of the partner.

## Sources

Not read again for this draft. Each is to be read before the part that rests on it is built.

| | Source | Used for |
|---|---|---|
| 1 | [Apple, CNContactPickerViewController](https://developer.apple.com/documentation/contactsui/cncontactpickerviewcontroller) | Picking one contact on iPhone with no Contacts permission, its birthday and related names |
| 2 | [Android, Intent.ACTION_PICK and content URI permissions](https://developer.android.com/guide/components/intents-common#Contacts) | One contact picked with a temporary grant, as `messages/ContactPick.kt` does. Whether the grant covers the contact's birthday row is to be checked on a phone |
| 3 | [GDPR, Article 2(2)(c)](https://eur-lex.europa.eu/eli/reg/2016/679/oj) | A purely personal or household activity |
| 4 | [Apple, EKCalendarType.birthday](https://developer.apple.com/documentation/eventkit/ekcalendartype/birthday) | The Birthdays calendar on iPhone |
| 5 | [TelefonSeelsorge](https://www.telefonseelsorge.de/) | Support line, Germany |
| 6 | [Hilfetelefon Gewalt gegen Frauen](https://www.hilfetelefon.de/) and [Hilfetelefon Gewalt an Männern](https://www.maennerhilfetelefon.de/) | Help with violence, Germany |
| 7 | [Samaritans](https://www.samaritans.org/) | Support line, UK |
| 8 | [National Domestic Abuse Helpline](https://www.nationaldahelpline.org.uk/) and [Men's Advice Line](https://mensadviceline.org.uk/) | Help with violence, UK |
| 9 | [Respect Phoneline](https://respectphoneline.org.uk/) | Help for people who use violence, UK |
| 10 | [Google Play, SMS and Call Log permissions](https://support.google.com/googleplay/android-developer/answer/10208820) | Why the call log is not read |
