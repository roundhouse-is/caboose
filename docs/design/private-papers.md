---
type: Design
title: Private papers
description: Make private in the menu of a paper, photo or attached file; it then opens only with the screen lock wherever it lies, while its name, dates, amounts and chats stay; one word that hangs on the file, one rule with the medical bills of Your bills, and one unlock with Your health.
status: stable
tags: [design, folder, chat, library, lock, privacy, bills, android, ios]
---

# Private papers

The approved design of 23 December 2026 (issue #153), built on both phones. All names, places, numbers and dates are invented. Mockups are in `design/private-papers/index.html`.

Pick **Make private** in the menu of a paper. From then on it opens only with your screen lock, wherever it lies. **The page asks, the facts stay**: its picture, its pages, its file and the words read in it ask; its name, the amount, the date and the chats about it do not.

## The mark

The word of the person hangs on the bytes of the file (SHA-256) and not on a row or a name. So it holds in every folder, chat and mail, also for one that comes in later, and a paper that is moved, taken out and put back keeps it.

| Field | Meaning |
|---|---|
| `hash`, `size` | The file. A file of a size that no word has is known to be another one without being read |
| `first` | The file that this one is a copy of, made smaller, turned or put in a PDF by Caboose, or itself. The word stands there and counts for all of them, also when it comes after the copy |
| `word` | True for private, false for not private any more, nothing while the person said nothing |
| `at` | When |

Both phones keep the same rows (`folders/PrivatePapers.kt`, table `private_papers`; `Folders/PrivatePapers.swift`, `PrivatePaper`). A new photo of the same page is another file, and Caboose does not guess.

**The word belongs to the paper, whatever part of it is there.** A paper has parts, each with a row of its own, and all of them share one word:

| Part | Known by |
|---|---|
| The file: a PDF, a picture | Its bytes |
| The words of a paper in a folder | The text as it is kept |
| The words of an attached file of a chat | The text as it is kept, and what stands in the message, which is the same on both phones |

So a paper that lost its file, as after a restore, stays private by its words, and gets its file back as a private one. **Not private any more** opens all parts, **Undo** closes them again. New words, from a first or a later reading, take the word of the paper.

- When two parts were told different things, the paper is private.
- Words that several files have, such as two copies of a form, are no link between them. The words alone are private while one of those files is.
- A file with exactly the text of a private paper is shown as Private too, until the person says otherwise. Caboose cannot tell it from the private paper after that one lost its file.
- A page without words is no part. Many scans have the same nothing.
- The parts are tied with each word, before a backup and before a restore, when files are tidied, and at the start of the app, which also ties the marks from before.
- The iPhone keeps the hashes of the parts in a table of its own (`PaperIndex`), which is in no backup, and reads beside the screen only the papers that are new or changed. It begins with the first word about a paper, so nothing is read while nobody said anything. Until a paper was read it asks, if anything is private. When the papers cannot be read, the next use tries again, and no backup is written meanwhile.

- A PDF that Caboose made from the photos of a chat before the update is not tied to its photo, so a word on one says nothing about the other. The person says it for each.

Cases: `lock.json`, `parts`. What the page of a bill shows is under `pages`.

## The rule

Cases for both phones: `lock.json`, key `private`.

1. What the person said about the paper counts, everywhere.
2. If the person said nothing, only the papers of medical bills in [Your bills](bills-folder.md#medical-bills) ask, there and on the card in a chat that **Open in my bank app** on the page of the bill made. The payment on that card needs no lock. While Caboose asks "Is this the same bill?", the paper on the other side of a medical bill asks too, whatever its own section, and so does one that hangs on it by a further question. After **Not the same** it follows its own section.
3. A card of version 0.19.0 or before does not say whether its paper is of a medical bill. It looks for its bill in Your bills each time it shows (`BillLink`), so a later change of the section or a word on the page of the bill counts at once. A closed Your bills counts too. With an open and a closed one, the one where it finds its bill for sure counts, and a medical bill in one of them is enough. While it looks, the cut-outs are hidden.

| What an old card finds | What it does |
|---|---|
| Its bill: by the bytes of the file, by the paper it notes, or by the sender with the same number or the same sum and day | It asks when that bill is medical and its papers ask |
| Only bills with the same account | It asks when one of them is medical, as it may be that one |
| Nothing, and it was made on the page of a bill or taken out of Your bills | It asks while a medical bill is there, as it may be of one that is gone. One unlock shows it |
| Nothing, and it never came from Your bills | It shows as before |

An old card that finds its one bill says **New account**, and waits while the page of that bill asks which account is right. When that Your bills is closed, it can be paid from the card, still says **New account**, and only the lock stays. A card that notes its bill, old or new, waits for the question also while Your bills is closed, so closing it is no way around the question. An old letter card looks in the same way.

A newer card says itself what it is. One that **Open in my bank app** on the page of a bill made also follows that bill when it moves to another section or out of Medical. A card of a scan, and a letter card, stay as they were made. Cases: `lock.json`, `cards`.

Caboose sets no marks by itself. Taken off a medical bill, it stays off, also when a reminder joins the bill; the new paper of that reminder asks until it is taken off too. The mails of a medical bill ask until none of its papers does.

## Words

| Where | Words |
|---|---|
| Menu | **Make private**, "Opens only with your screen lock". **Not private any more**, "Opens without the lock again". After **What it says**, before **Not this**. Your bills has no list of papers, so there both are in the menu of the page of a bill, last, and count for all papers of that bill: its own and the one that says it is paid, and for a medical bill also the other papers of the mail and its conversation. A paper of another bill stays out |
| Made private | "Private. It opens with your screen lock." with **Undo**. No unlock is asked for, and a paper that is open closes |
| Taken back | "Not private any more." While the lock is shut it asks first. **Undo** right after making it private does not |
| A row, tile or card while shut | A lock in the place of the picture, the name, "Private" |
| An open paper | "Private, PDF, 6 pages" |
| The prompt | "Unlock private papers", on Android with "Stays open for 5 minutes after you leave" |
| A page that is locked on iPhone | "Private papers are locked". Over Your health, and over what belongs to a medical bill in Your bills, "Your health is locked" |
| No screen lock | "Set a screen lock on this phone first", "A private paper opens with the lock of your phone. This phone has none.", **Not now**, **Open settings** |
| The switch is off | "The lock is off", "Private papers use it, and Your health does too.", **Not now**, **Turn it on** |
| Screen reader | "Work contract, Nordlicht Werke. Private, locked. Opens with your screen lock." On iPhone these are the name, the value and the hint |

The last two sheets show only after a tap on **Make private**. The paper is not made private until the lock is there. At the largest text the lock stands above the name, and nothing is cut.

## Every place

| Place | While locked | Asks for the lock |
|---|---|---|
| Folder, list of papers | Name, lock, Private | Opening it, **What it says** |
| Folder, dates, terms and steps | Unchanged, without the sentence of the paper in **What is right?** | The way from a date or a term to its sentence in the paper |
| The page of a bill in Your bills | Its sum, its day and the ways to pay it, unchanged. The treatment and the visit of a medical bill show only while the lock is open, or when the person took its papers off. The question "Is this the same bill?" then leaves out that the doctor and the treatment day are the same, and still warns about another account. A paper says Private, and when all of them are private one row, **Unlock to open the papers**, stands for them. No sentence out of them, and in the place of the picture beside a sum or a day that is asked for, **Unlock to see the paper** | Opening a paper |
| Chat, photo or file | Name or "Photo", lock, Private | Opening it |
| Bill card, letter card | Unchanged. One row, **Unlock to see the paper**, stands for the cut-outs of the bill | **Show the bill**, **Show the letter**, **Send the original bill** |
| A document of Caboose with a private picture in it | The picture is covered, the rest unchanged | Sharing, saving and printing it |
| Library | Name, lock, Private; a lock tile among pictures | Opening it |
| Search | Found by its name, not by its words, and never under **Similar**. Its words do not find the chat either | Opening it |
| Details beside a chat (Android) | Name | Opening it, **Share** |
| Share, Save, Open in another app | In the menu | Yes, and once for several papers together, a folder as PDF or an expense claim when one of them is private |
| Delete, **Not this**, Move | As before, with **Undo** | No |
| Notices, Your turn, reminders, widget | Unchanged. They never carry a page | Opening the paper from there |
| App switcher | A cover instead of the open page, on Android from version 13 on | No |
| The mail it came with | The mail opens, its attachment is locked | Opening the attachment |

Whatever opens a paper over a page goes through the gate of [Your health](health-folder.md), which closes it five minutes after the person left. One unlock opens Your health and every private paper. When only a row was tapped to unlock and nothing under the lock is open, the five minutes start with the unlock. Cases: `lock.json`, `opens`. Swiping from an open paper goes past the private ones.

## The chat

It reads a private paper, answers from it, quotes it and says it aloud in Live without an unlock. The lock is about eyes on the phone, not about the server, which is trusted and has read the paper already. An answer never shows the page itself. A step of an answer that looked into a folder keeps the first words of what it found, and these can be from a private paper. They can be read in the opened step, as the chat stays unlocked by design. Since 26 December 2026 the same holds for Your health: a chat answers from it while it is locked, and shows nothing of its pages.

So who holds the open phone can still read the name of the paper, the facts that Caboose wrote down and the chats about it, and can ask. Delete the chat if that must go too.

## Edge cases

| Case | What happens |
|---|---|
| The phone loses its screen lock later | Private papers open freely, as Your health does. The mark stays |
| The prompt is cancelled | Back at the row, no message |
| The app was ended with a paper open (Android) | Nothing of the paper is drawn before its mark is read. Then it asks |
| Backup | The rows are in it (`privatePapers`), the same in both apps. They are put back before any file, so a new phone shows none of them open. The files of mails are in no backup, and the others are not with **Pictures and files** off, so the parts of each paper are tied first and its words stay private. **A restore opens no paper**: the rows of the phone stay and those of the backup join them. A file and its copies get one word, and private wins. This holds with and without a passphrase; without one the folders are not in the file and stay on the phone. "Not private" from the backup counts only when no folder here has the file without a word, as a medical bill may ask for it. The marks of files that are gone stay too, as after Delete, for the day the file comes back. A restore that fails in the middle takes no mark away. A backup of an earlier version has none and takes none away. Cases: `lock.json`, `restores` |
| A copy in Drive, or a paper that was shared | Stays readable there |
| **Show ticket** | The code of a ticket shows without the lock, as a boarding pass does, since it must open at the gate. The names of the travellers, the seats and the order number beside it show too. **Open paper** below it asks |
| Temporary chat | No **Make private**. Its files go when it closes |

## Not built, and why

| Left out | Why |
|---|---|
| Private folders and private chats | Around a paper nothing should lock. Your health is the locked folder |
| A setting, a list of private papers, a filter | The mark is on the paper. There is nothing to manage |
| Asking "Make this private?" | It would be a guess about what the person wants to hide |
| A PIN of Caboose, or an unlock each time | More to remember and more unlocks |
| Hiding the name | It is needed to find the paper, and is in the dates and chats anyway |
| Documents that Caboose wrote, pictures it drew, sound clips, boarding passes | They came out of a chat that stays open, or must open at the gate. A document with a private picture asks before it leaves the app |
| A second encryption, a block on screenshots | The phone encrypts its storage already, and a screenshot is the person's choice |
