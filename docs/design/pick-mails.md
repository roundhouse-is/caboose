---
type: Design
title: Pick mails by hand
description: One page to pick mails from the mailbox by address, subject and days, read them first, and put them into a folder, Your bills, Your shopping or a message.
status: stable
tags: [design, mail, folders, chat, bills, shopping]
---

# Pick mails by hand

The page shows the newest mails at once: tick, **Add**, done. It is the same page for a folder and for a message, on both phones.

Code: `mail/MailPick.kt`, `mail/MailPicker.kt`, `ui/MailPickUi.kt`, `folders/MailAdd.kt` and `docs/ChatMail.kt` on Android, `Mail/MailPick.swift`, `Mail/MailPicker.swift`, `UI/MailPickView.swift`, `Folders/MailsAdded.swift` and `Files/ChatMail.swift` on iPhone. Both run the cases of `android/app/src/test/resources/mail-pick.json`.

## The ways in

| Place | Row | Opens |
|---|---|---|
| [**Add** of a folder](dossiers.md#one-add) | **Mail** | The page |
| End of the mails in a folder | **Is a mail missing?** | The page |
| Your bills | **Is a bill missing?** | The list of **Add** |
| An empty folder | **Add a mail**, **Add something else** | The page, the list of **Add** |
| + of a chat | **Mail** | The page, for the message |
| A chat, after a search of the mail found some | A row of the [card of the mails](answer-cards.md) | That mail, with **Ask about it** and **Add to a folder** |
| A chat, after a search of the mail found nothing | **Look for it yourself** | The page, for the message |
| The search over the chats found nothing | **Look in your mailbox** | The page with the words typed. What is picked begins a chat |

Without a mailbox that may be read, none of these rows is there. The assistant still adds a mail by itself when asked.

## The page

| Part | Rule |
|---|---|
| Before typing | The mails of the last 7 days, newest first, from all mailboxes that Caboose may read |
| One field | "Address or subject". Each word must be in the address, the name or the subject. "ue" and "ü" find each other |
| Suggestions | Senders in the list and in folders, not the contacts, and none of a locked folder. A tap looks for that exact address, from it and to it |
| Time | 1 day, 3 days, 7 days, Month, Dates. At the largest text it is one line that opens the choice. 1 day is the last 24 hours |
| A row | A tap ticks it, the arrow opens the mail to read. With two or more mailboxes it names its own |
| Already there | "In this folder", in Your shopping also "In an order", or "In your message", and it cannot be ticked |
| Several | Up to 20 for a folder, 10 for a message |
| Read first | **Add this mail** adds it at once. With others ticked it is ticked too, and the list is back with **Add 3 mails** |
| Further back | **Look further back** under the list goes to the next longer time |
| Button | **Add 2 mails**, with one line above it that says what the server gets. It stays at the foot at every text size, because the list can be long |
| Afterwards | Back where the person was. In a folder with **Undo** |

| State | What it shows |
|---|---|
| Nothing found | Caboose tries a month, a year, then everything, and offers the first that has something: **Show the 4 mails**. **Look inside the mails too** searches the text |
| One mailbox is slow | The mails of the others are there, and a line names the one that is still asked |
| No connection, or a mailbox does not answer | What is true, with **Try again**. What was ticked stays ticked |
| The password is no longer taken | **Sign in again**, which leads to that mailbox |
| It fails while Caboose looks further back | The same: it is shown, with **Try again** |
| A mail cannot be loaded while adding | Nothing is added, the ticks stay, and a line says why |
| The person goes back while mails are added | No more go in. What is in is said, with **Undo** |

## In a folder

| Folder | What happens to a mail |
|---|---|
| Any | It goes in with its files, and the folder reads it. The tap is the yes for this mail, also when its mailbox is off for the folder, and turns nothing on |
| Your bills | It is read for a bill. A card says what came of it: "The mail is a bill". One without a bill is named, with **It is a bill** and **Take it out**. What was read and gave no bill stands under **Where to look** |
| Your shopping | A mail about an order becomes the page of that order. Any other stays under Mails. Without the server it stays there too, and a line says that it was not read |
| Your health, or a locked folder | The mail has the lock of its folder |

A mail in an order of Your shopping is there already. One that waited under **Not sure about** leaves it when it becomes an order.

**Undo** takes back the mails and the order that came from them, and a mail that waited waits again. **Add to a folder** at a mail of a chat does the same, with **Undo** there, and for Your bills it says what came of the mail.

## In a message

| Topic | Rule |
|---|---|
| Cards | Above the message, one for each mail with its files, and one for all from the fourth mail on. After sending they stand above the words |
| The same mail in two mailboxes | It goes in once |
| Files | They go along by themselves, up to 25 MB each. A tick on the page takes one out. Small pictures of a signature do not go |
| What cannot go | It is named on the page, in a line over the text box and in the mail that the model gets: a program, a picture without a model that sees, more pictures than one message takes |
| Long mails | Each mail sends at least its sender, day, subject and start. The mails quoted in it are cut first. The card says "Long. The start goes along, the rest when the answer needs it." and `document_read` gives the rest |
| Several long ones | They share the room for files, so that none is left without its start |
| The start of the request | The mails go with the newest message and stay in it byte for byte |
| Whose words | A stranger's. The model is told so, and a message to an address in them is asked about first |
| Temporary chat | The mails go when it ends |
| A chat of a locked folder | Its cards name no sender and no subject while the lock is shut |

## Promises

| What | Where it goes |
|---|---|
| Words typed and days | Only to the mailbox |
| The list | Shown and forgotten |
| A mail that was added | To the phone, and to the server that reads it |
| The mailbox | Not changed. Nothing is marked as read |
| Spam and Trash | Not searched, and the page says so when nothing was found |

## What a mailbox can search

| Topic | How |
|---|---|
| One request | `UID SEARCH` takes sender, receiver, subject and days together (RFC 3501) |
| Days | They are whole and have no time zone there. Caboose asks for one day more on each side and sorts out the rest on the phone |
| Parts of words | The standard matches them. For a server that matches whole words only, the mails already loaded are searched on the phone as well |
| Where | A mailbox with a folder for all mail is searched there. In any other only the Inbox is searched, and "nothing found" says that |
| Loading | Sender, subject, day and names of files in steps of 25. The whole mail only when it is opened or added |
