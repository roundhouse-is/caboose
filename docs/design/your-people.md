---
type: Design
title: Your people
description: "One folder with a page for each person, written by hand: who is close to them and how old they are now, dates, likes, what to ask next time and what is open between you, and what a chat reads of it."
status: stable
tags: [design, folders, people, recipes, privacy]
---

# Your people

One folder of the kind `people`, with a page for each person, as each bill has a page in Your bills. It holds what a person writes about the people in their life. How the pages are used is in [Folders](../usage/folders.md#your-people), how they are kept in [Folders, architecture](../architecture/folders.md#your-people). The wider idea is in [People](people.md).

## The list

| Part | What stands there |
|---|---|
| Nobody yet | One sentence, **Add a person**, and where the words go: "What you write in Your people is kept on your phone. When you ask from that folder, name it in a chat, or the assistant looks into it, your server gets what is written there. People you put away are left out. Only a backup that you lock with a passphrase contains Your people." |
| Search | On top with more than eight people or someone is put away. It looks in names, close people and everything written |
| **Coming up** | 14 days: birthdays with the age they turn, also of close people, and dates |
| **A to Z** | Everybody, with their people and ages, or who they are to the person |
| **Put away** | At the end, with the number |

There is no order by closeness, no score and no sign of who was not called.

## The page of a person

Only parts with something in them show. The order is what helps right before a meeting: who they are, the next date, **For next time**, **Open between you**, **Close to** them, **Dates**, **Likes**, **Done**. When nothing but the birthday is known, the page offers four things to write. In every form the first field is ready to type in.

| Rule | Why |
|---|---|
| An age is counted from the birthday. From an age that was typed, it is counted from the day it was typed, and shows both ages when either can be true | "5" typed in March is "5 or 6" in December. The proof line says what was typed and when |
| Someone born on 29 February has their birthday on 28 February in other years | No year goes without one |
| On the day of the birth it says "Born today" | Nobody turns 0 |
| A tick moves the line to **Done**, with the day | It can be read again and taken back |
| Only a line with a day comes to Your turn | What has no day would stand there for good |
| Taking a person out takes all that is about them, in one step with one **Undo**. **Undo** of a new person takes what was added about them since | Nothing about them stays behind |
| No mail, paper or reading goes in, and no list of folders for one names it | It holds only what the person writes |
| **Put away** keeps the page and leaves the list, Coming up, Your turn and chats | For a time that is over |

## In a chat

A question from the folder gets its text at the tail of the message, as every folder: the person whose page it was asked from comes first, then those that the question names, themselves or somebody close to them. What does not fit is said to be missing. It is marked as written by the person. People who are put away are not in it. The `folder` tool reads the folder on demand, those first that its search words find. It refuses to write into it, to move anything in or out, and tells the person where **Add** is.

## Not here

Contacts, birthdays of the calendar, gifts, private notes behind the lock, notices for birthdays and notes from a chat are not built, and no page offers them.
