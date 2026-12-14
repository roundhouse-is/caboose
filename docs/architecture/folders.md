---
type: Architecture
title: Folders
description: How a folder finds its mails, what belongs to it, how each entry is checked against its sentence, and what is asked of the model.
status: stable
tags: [folders, mail, android]
---

# Folders

The [plan](../design/dossiers.md) has several steps. This page is what is built, the first one, on Android. [Folders](../usage/folders.md) says how it works for the user. The code is in `folders/`, the page in `ui/FolderPage.kt` and the card in `ui/FolderCard.kt`.

## From a sentence to a page

1. The tool `folder` takes a name and up to four search words. It is in the group `Email` while a mailbox can be read, and only a chat may call it, not a scheduled run. Its text is fixed, so the [prompt prefix](context-engine.md) stays the same.
2. `FolderWork.find` searches up to 20 mails for each word and looks at the 40 newest. The model sorts them by the first 500 characters each. A second search takes the number and the sender found that way.
3. The result is a folder in the state `offer` and a card in the chat. The answer of the tool holds the number of mails and none of their text. The message of the card holds only the id and the time of the folder.
4. **Keep this folder** is the consent. Only then are the mails read in full. An offer that nobody kept is deleted after a day, at the next start of the app.

## What belongs

`FolderFit.place` decides, and the first line that fits counts. The model's word is used only where no number and no thread says more.

| The mail | Where it goes |
|---|---|
| The person sent it | In, when it has the number or is in the thread. Otherwise out |
| The provider's check failed (DMARC, or SPF and DKIM) | Not sure about |
| Its sender is new to the folder | Not sure about, also with the right number |
| It has the number, or is in the thread | In |
| It has the number of another folder | Out |
| It has a different number | Not sure about |
| A newsletter | Out |
| Its sender is in two folders | Not sure about |
| The model says yes, no or unsure | In, out, not sure about |

A sender is a domain, or the whole address where anybody can have one, such as `gmail.com`. At the start the sender of most fitting mails is the known one. A passed check proves nothing about the content, so only a fail is used. What the person decided is never changed by a rule.

## Entries are the truth

The model is asked for a `todo` and a `promise`, which the app keeps as a step and a deadline. On a real model the word deadline also took what the person had to do, and then nobody had the next turn. The instruction has a short example of another matter for the same reason.

The model reads the mails and returns entries: event, deadline, appointment, step, number, person or money, each with a sentence copied from its mail. `FolderCheck` holds each one against that sentence, without a model:

- The sentence stands in the mail.
- A date is named in it, with the right weekday. `FolderDates` knows the names of months and days in 13 languages. A date that can be read two ways, such as 03.04., counts as doubtful.
- A number is there sign by sign, and not as part of a longer one. An amount has the same value.
- The words hold no number that the sentence lacks.

What fails is kept with the mark **Compare**. An entry from a line that talks to an assistant is dropped. `FolderState.settle` marks as **New. Check it** what a stranger may have asked for: a payment, a new phone number, account or address, and a step whose mail links to a site not seen before. An entry that is doubtful makes nothing known, replaces nothing and is not the next step. A step whose last day had passed when a newer mail came is over. When only steps marked **New. Check it** are left, the page says to look at them and does not repeat what they ask.

An entry keeps the id of the one that took its place. Order comes from the date of the mail alone, so reading in another order gives the same folder. Each entry has a kind and a source, and the source need not be a mail.

The sentences at the top are written from the entries. When they hold a day, an amount or a number that no valid entry has, they are asked for once more. After that the page stands without them.

## Requests

All go out without tools and say that mails are data. Mails of two senders never share a request for entries, so one sender cannot write about the mails of another. They may share the sorting, which is only a proposal to the rules above. A request takes what the window of the model allows, and a long mail is cut in up to six pieces of at most 8,000 characters. Ten mails at a window of 8,192 tokens took four requests in the unit test: two to sort, one to read, one for the sentences.

A request that failed leaves its mails unread. The page says so and offers to try again, and the rest is kept.

## Storage

Tables `folders`, `folder_mails` and `folder_entries` in `caboose.db`, the last two deleted with their folder. They hold the plain words of mails, without attachments. They are not in a backup yet. A deleted folder is marked and then removed when its page is left, or at the next start.

## Known limits

- New mails are not looked for after the start.
- Sent mails are found only where the mailbox has a folder for all mail.
- Older mail quoted below a reply is cut at lines with `>` and at dividers. Other ways of quoting stay in.
- A regular expression on Android is not the one of the JVM: a set that begins with a colon is an error there, and no unit test shows it.

`folders.json` holds cases that both apps have to pass. `FolderCasesTest` reads it.
