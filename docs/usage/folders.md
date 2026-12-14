---
type: Guide
title: Folders
description: Keep track of a repair, a claim, a trip or another matter from the mails about it.
status: stable
tags: [folders, mail, library]
---

# Folders

A folder holds one matter, such as a repair, a claim or a trip. Caboose finds the mails about it and shows where things stand and whose turn it is. [On iPhone](#on-iphone) says what is not there yet. You need a [mailbox](email.md) with **Read** switched on.

## Start one

Say "Keep track of my laptop repair". Caboose searches your mail and shows a card with what it found. Mails that fit are ticked. The ones under **Not sure about** are not, and each says why. Change the ticks if you like, then tap **Keep this folder**. Until then nothing is kept for good: a card you leave alone goes after a day.

You can also tap **Keep track of this**, which leads to the same card:

| Where | How |
|---|---|
| A mail you opened from a notification | The button below the sender |
| A chat in [Library](library.md) or the sidebar | The menu beside it |
| The last answer of a chat | Its menu, under **Keep in Caboose** |

Sometimes Caboose asks by itself. When an answer was about several mails of one matter that goes on for a while, one line under it says **Keep track of this?** **Yes** leads to the card. **No**, or just writing on, ends it, and Caboose does not ask about that matter again. To decide whether to ask, your server gets the sender, the subject, the date and the first lines of these mails.

From a chat, the card also lists **What you said**, such as a day they promised you on the phone. Untick what does not belong. Only your own words are used, not those of the answers.

Ask for the same matter again and Caboose shows the folder you have, also when it is closed, and makes no second one. It tells them apart by their case or order number, and without one by their mails, not by the name.

## What the page shows

It opens after **Keep this folder**, and later from the card in the chat. On Android your folders also stand at the top of [Library](library.md), on iPhone over the chats on the first page.

| Part | What it is |
|---|---|
| First lines | Where the matter stands, in one or two sentences |
| **Your turn** or **Their turn** | The next step, and by when |
| **You decide** | A mail speaks against something you wrote or took out. See [When something is not right](#when-something-is-not-right) |
| **No news since** | Nothing came in the time there is for an answer. See [A mail that asks for news](#a-mail-that-asks-for-news) |
| **Since you last looked** | What new mails brought, with what it replaced struck through |
| **Mail checked** | When all your mailboxes were last searched for this folder. **Look now** does it at once |
| **Numbers and people** | Case numbers, phone numbers and names. Tap one to copy it, or to call |
| **Timeline** | What happened, the newest first. Tap an entry to see its mail at that sentence. Something that changed shows what holds now |
| **Mails** | The copies in this folder. **Not this**, in the menu of a mail, takes it out with all it says |
| **Not sure about** | Mails that wait for you. **Belongs here** takes one in, **Not this** leaves it out |
| **Reminders** | The switch for the [reminders](#reminders) of this folder, and when the next one can come |

## A trip

This is in the Android app.

Say "Keep track of my Lisbon trip". When the mails hold at least two bookings with a day and a place, the page shows the trip by itself. There is nothing to choose.

| Part | What it is |
|---|---|
| **Next** | What comes first from now on, such as "Gate closes 06:50, terminal 1" or "Check in at Casa Azulina from 15:00", and what comes after it |
| Below it | Which mail says so and of which day. Caboose has no live flight data, so check the board at the airport |
| The days | Each day with its times, places, booking numbers and seats. Days that are over are folded away |
| **Less time between two parts** | A change left you less time for the next flight or train. Both times are there, and you judge |
| **Files on this phone** | The tickets and passes from the mails |

Times are those of the place, such as "Lisbon time". When neither the mail nor the place says which, it says "local time", and nothing is converted. A time that changed stands beside the old one, which is struck through. A cancelled part stays, marked as cancelled.

Below a booking are its tickets, **Map** and **Call**. The menu beside it has:

- **Open its mail**
- **Add to your calendar**, which shows what goes in and asks once. The menu at the top does it for the whole trip
- **Not right**, see [below](#when-something-is-not-right)

The page, the addresses and the tickets open without a connection. The map app may need one. A pass shows its code to scan; show the original in another app if the gate does not take it.

The [reminders](#reminders) do not know bookings yet. Put what matters into your calendar.

From the day after the last one, the page offers **Close folder**. It does not close by itself, since a refund may still come.

## Ask, and tell

In any chat, ask "What is the case number of my laptop repair?" or "Whose turn is it?". The answer comes from the folder and names the mail it is from, and the card below it opens the page. When something is marked to check, the answer says so. This also works for a closed folder, and when your mailbox cannot be reached.

When your message names a folder, or a number or sender in it, Caboose sends a short card of the folder along: whose turn it is, the dates, the numbers and what changed last. So the answer comes at once.

**Ask about this** on the page of a folder opens a new chat about it. The folder stands above the text box, so you need not name it: "When is it ready?" Press **x** there to take it off, or the name to open the page.

Tell it what no mail says: "I called them, they promised Friday". Caboose notes it and shows a card with **Undo**. On the page it stands with "You said this" and the day. It counts like something you corrected, so a later mail that says otherwise asks first. When your words do not name a day for sure, no day is noted.

"Take that back" does the same as **Undo**.

All of this works in [Live](voice.md) too. Caboose says in a few words what it noted, and the screen shows it with **Undo**. Picking mails for a new folder does not work by voice. Caboose says so, and **End and open the chat** leads to the card.

When two folders could be meant, Caboose asks which one. A closed folder takes nothing in until you open it again. A [temporary chat](temporary-chat.md) knows no folders and notes nothing.

## New mails

Caboose looks for new mails of your open folders in the background, about every 15 minutes, also when **Watch for new mail** is off for the mailbox. It also looks when you open the folder, at most once in five minutes, and when you tap **Look now**. And it looks before it answers a question about the folder. What fits goes in by itself and is read. The rest waits under **Not sure about**. When a mail is from a known sender but does not say what it is about, your server gets its first lines to decide.

In Library and in the chat, the folder shows how many new mails you have not seen. Opening the page clears that.

When a mailbox cannot be reached, the page says so and stays as it was. **Mail checked** then keeps the time of the last look that worked, and the next one starts from there. When your server cannot be reached, new mails are read later. A closed folder is left alone.

## Reminders

| What | When |
|---|---|
| It is your turn and there is a last day | On the morning of the day before, and on the last day |
| An appointment | The evening before |
| No answer | The day after they promised one, or after seven days without news. Once more a week later, and then no more |
| A new date, amount or step for you | When Caboose sees it |

There is at most one notice a day for each folder, and none between 22:00 and 7:00. What you have seen on the page is not said again. On a locked phone the notice says only "Reminder". Tap it to come to the place on the page that it is about. Android may bring a notice up to an hour late.

| Button | What it does |
|---|---|
| **Done** | You did your part, and the page waits for the others. Also on the page, with **Undo** |
| **Later** | Asks again tomorrow. Also on the page |
| **Read it** | Opens the mail that asks for news |
| **Close folder** | Ends everything for this folder. **Open again** in its menu brings it back |

Before Caboose says that no answer came, it looks in your mailbox. It says nothing when it cannot, or when a mail of theirs waits under **Not sure about**.

Caboose asks once whether it may show notices, when there is the first thing to remind you of. If you say no, the page still shows everything. The switch **Reminders** at the end of the page turns them off for one folder.

## A mail that asks for news

When no answer came, your server writes a short mail from what is in the folder, in the language of the matter. **Read it** shows it. You can change the address, the subject and the text.

- It answers the last mail in the same thread, at the address you wrote to before, or at one whose mail you kept in the folder.
- It names the case number, and no day, number or amount that the folder does not have. When your server writes another one, that mail is not shown.
- **Send** shows the whole mail and asks before it goes out. **Save as draft** puts it in the drafts of your mailbox. When **Send** is off for the mailbox, only the draft is offered.
- Nothing is ever sent by itself. After you sent it, the folder waits for the answer again.

## When something is not right

Open the menu beside an entry and tap **Not right**. Write what is right and tap **Save**, or tap **Take it out**. **Undo** is there for a few seconds after something was taken out.

Your word stands, whatever a later mail says. A number you took out does not come back. When a later mail names another day, or says again what you took out, the folder asks under **You decide**: **Keep mine** or **Take theirs**.

A mail you took out with **Not this** does not come back either. When no other mail of its thread is in the folder, later replies in that thread stay out too.

## Two marks to look at

- **Compare**: the entry does not agree with its sentence in the mail. Tap it and read the mail.
- **New. Check it**: a mail asks for money, or brings a new phone number, account or address. Anybody can ask for that in a mail. Call them on a number you had before.

Neither counts for the first lines or the next step until you tap **This is right**.

## What is kept, and deleting

The words of the mails are copied to your phone, so the folder stays whole when a mail is deleted. Your server reads them. For a trip, the PDF files, pictures and passes in these mails are kept too. They are not sent to your server. Other attachments are not copied. Folders are in a [backup](backup-and-restore.md) only when it is locked with a passphrase, and the tickets are not in it.

**Close folder**, in the menu at the top, is for a matter that is over. You can still read it. It looks for no new mails, nothing more is read, and it moves below the open ones in Library. **Open again** brings it back and looks for what came since.

**Delete folder**, in the menu at the top, removes the folder and its copies, tickets too. What you added to your calendar stays. Your mailbox and your chats stay as they are. **Undo** is there until you leave the page.

## On iPhone

Your folders stand over the chats on the first page. Starting one, its page, the two marks and deleting work as above. These are not there yet:

- [Trips](#a-trip) and tickets.
- New mails: a folder has the mails that were there when you started it. To bring in later ones, delete the folder and start it again.
- **Not right**, **You decide** and **Since you last looked**. **Not this** is only under **Not sure about**.
- **Close folder**.
- The folder you have: asking for the same matter again makes a second one.
- Folders in a backup. After a restore the card in the chat says that the folder is no longer here.
- Looking for new mails in the background, reminders and the mail that asks for news.
- The line under an answer, **Ask about this**, the folder above the text box, and "Take that back".
