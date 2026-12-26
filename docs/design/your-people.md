---
type: Design
title: Your people
description: "One folder with a page for each person: who is close to them and how old they are now, dates, likes, what to ask next time and what is open between you, and private notes behind the screen lock. How a chat, the contacts and the calendar bring something in, how birthdays are told, and what a chat reads of it."
status: stable
tags: [design, folders, people, recipes, privacy]
---

# Your people

One folder of the kind `people`, with a page for each person, as each bill has a page in Your bills. It holds what a person writes about the people in their life. How the pages are used is in [Folders](../usage/folders.md#your-people), how they are kept in [Folders, architecture](../architecture/folders.md#your-people). The wider idea is in [People](people.md).

## The list

| Part | What stands there |
|---|---|
| Nobody yet | One sentence, **Add a person**, **From your contacts**, **Birthdays from your calendar**, and where the words go: "What you write in Your people is kept on your phone. When you ask from that folder, name it in a chat, or the assistant looks into it, your server gets what is written there. People you put away are left out. Only a backup that you lock with a passphrase contains Your people." |
| Search | On top with more than eight people or someone is put away. It looks in names, close people and everything written |
| **Coming up** | 14 days: birthdays with the age they turn, also of close people, and dates |
| **A to Z** | Everybody, with their people and ages, or who they are to the person |
| **Put away** | After them, with the number |
| **Reminders** | At the end once there is a birthday: "The evening before a birthday, with whose it is." It is the switch of the folder |

There is no order by closeness, no score and no sign of who was not called.

## The page of a person

Only parts with something in them show. The order is what helps right before a meeting: who they are, the next date, **For next time**, **Open between you**, **Close to** them, **Dates**, **Likes**, **Done**. When nothing but the birthday is known, the page offers four things to write, and the birthday where that is missing. With a birthday or something they like, **Gift ideas** opens a chat for a gift. In every form the first field is ready to type in.

| Rule | Why |
|---|---|
| An age is counted from the birthday. From an age that was typed, it is counted from the day it was typed, and shows both ages when either can be true | "5" typed in March is "5 or 6" in December. The proof line says what was typed and when |
| Someone born on 29 February has their birthday on 28 February in other years | No year goes without one |
| On the day of the birth it says "Born today" | Nobody turns 0 |
| A tick moves the line to **Done**, with the day | It can be read again and taken back |
| Only a line with a day comes to Your turn | What has no day would stand there for good |
| Taking a person out takes all that is about them, in one step with one **Undo**. **Undo** of a new person takes what was added about them since | Nothing about them stays behind |
| No mail or paper goes in, and no list of folders for one names it | It holds what the person writes or says in a chat, and whom they pick |
| **Put away** keeps the page and leaves the list, Coming up, Your turn and chats. Its private notes are hidden too | For a time that is over |
| **Private notes** is the last row of every page, without a number | It does not tell of whom something is written |

## In a chat

A question from the folder gets its text at the tail of the message, as every folder: the person whose page it was asked from comes first, then those that the question names, themselves or somebody close to them. What does not fit is said to be missing. It is marked as written by the person. People who are put away are not in it. In any other chat, a message with the name of somebody in the folder gets the lines of that person alone, see [the folders](../architecture/folders.md). The `folder` tool reads the folder on demand, those first that its search words find. It refuses to move anything in or out.

## Noted from a chat

"Ada likes tulips", "Sam's son is called Tobi" or "remind me to ask Lea about the interview" goes to the page of that person. A card under the message says what was noted and about whom, with **Undo** and **Open**. The answer does not wait for it: the message is read beside it, and the card comes when that is done, a few seconds later as a rule. The aim is no note at the wrong person: a note that is missed costs one line of typing, a wrong one may never be found.

| Step | What decides |
|---|---|
| Is it about somebody at all? | The decision model, before anything is read. Without one, only a message that names somebody of the folder goes on |
| What is said, and of whom? | The fast chat model reads that one message. It may name only a person, a kind, words, a name and a day |
| Is it true to the message? | Code. Person, name, day and words must stand in the message, or the note is dropped |
| Which person? | Code, by the names of the folder. Two people of one name, or nobody: one question with a button for each choice |
| Is it meant so? | The model and the decision model. What may be irony, or of a film or a book, is asked first |
| Is it private? | The model or the decision model. Illness, faith, money, a separation or a quarrel never goes to the page. The card offers the person's own sentence as a [private note](#private-notes). An allergy, no coffee and what is owed are private for the decision model alone, and it is not asked about those. A debt to somebody else, such as a bank, is private |

| Said | What happens |
|---|---|
| About somebody of the folder, for sure | Noted, with **Undo** |
| About one of two people of that name | "Which Anna?" |
| About somebody who is not there | "Nora is not in Your people", with **Add Nora** |
| Something private | "Keep this as a private note about Ada?" with **Keep as a private note**. Nothing is kept before the tap |
| A question, perhaps irony or a film, a quoted sentence of somebody else, something for next time that nobody asked to note, or no decision model to ask | "Note this about Ada?" with one tap |
| What somebody likes, where the words of the model leave out the "not" of the sentence, or are not those of the message | The person's own sentence, after one tap |
| The age of a child or partner who is listed already | Their birthday. A day that is known stays, with the year that follows from the age |
| What somebody likes, in a sentence with "I" | The decision model says whether the person or the user is meant. In doubt one tap |
| Lent, owed or promised | The person's own sentence, whole. Other words easily turn round who promised it to whom. |
| A meal, a visit, a call, who comes when | Nothing |
| About oneself, somebody famous, a joke, a message to write | Nothing |

**Undo** takes back what the card wrote and nothing else. What the person changed since stays, and somebody who came in with the card stays when there is more on their page by now. The card then says so in one line.

An answer that is made anew does not read the message anew: its card stays, also when the note was taken back. When the app is closed or no server answers before the message is read, it is read once more at the next opening, and the card comes into the same chat.

The model that answers cannot know yet what comes of the message, so it reads only that a card will show it. With the next message it reads what was noted, asked or taken back. The part of a chat that was sent before stays as it was. The `folder` tool can write a note as well when the person asks for it in other words, by the same rules. A message of more than 600 characters is not read for this, and neither is a file or a pasted text: that is seldom the person telling about a friend.

## Private notes

What only the person should read about somebody, such as an illness or a separation. The row **Private notes** on their page opens a page of its own, behind the lock of [Your health](health-folder.md). One unlock opens both, and it shuts 5 minutes after the person left. There is one field for as many words as they want. A line says when it was written, and is changed or taken out by a tap, with **Undo**.

| Where | While the lock is shut | While it is open |
|---|---|---|
| Their page | "Private notes are locked", with **Unlock** | The notes and the chats begun there |
| A form that was open | It is covered. What was typed is there again after the unlock | As every form |
| Search, Your turn, notices, gift ideas, the list | Nothing | Nothing |
| The app switcher | Nothing | Nothing |
| A chat begun from the notes | Covered whole. It is in no list of chats, and a voice that reads from it stops | It reads the notes, and stands on their page |
| Every other chat | It reads nothing of them. Asked what was noted about somebody, it says that private notes, if there are any, open on their page. It says so of everybody, and to no other question, such as for a birthday: the decision model tells them apart, and without one the chat model has to | The same |
| Files, pictures and documents of such a chat | Only in that chat | Only in that chat |
| The card in the chat where it was said | "Kept as a private note about Ada", without the words | The same. The message itself stays in that chat, which is not locked, and the card says so |

A chat from the notes keeps nothing by itself: a new note, whatever it is about, waits for a tap. **About me** learns nothing from it, no other chat searches it but one about the same person, and it does not go to Nowledge Mem.

They are only in a backup that is locked with a passphrase, in a part of their own. Version 0.20.0 leaves that part out. Restoring an open file keeps the notes of the phone. The chats begun from them are replaced, as all chats are. **Backup** says what is left out as soon as the lock of the backup is turned off.

| The phone has no screen lock, or **Ask for the screen lock** is off | What Caboose does |
|---|---|
| The page | Opens, and says in one line that anybody who opens the phone can read it |
| The card in a chat | Says it before the tap |

## From the contacts and the calendar

| | From your contacts | Birthdays from your calendar |
|---|---|---|
| How | The contact picker of the phone. Android gives one person at a time, iPhone several at once | A list of those who are not here yet, all ticked. **Add** takes the ticked ones |
| Permission | None. Caboose sees only whom the person picks | The calendar, asked for at the tap |
| What comes in | The name, and on iPhone the birthday. Android 15 gives the birthday only when Caboose may read the contacts already, which it does not ask for here | The name, and the day without the year, since the year of an event is seldom that of the birth |
| Offered by itself | Never | In the list, only where Caboose may read the calendar already. **No thanks** and unticked names are not offered again |

Whose birthday an event is stands in its title, in English or German. A contact that is written "Sommer, Lea" comes in as Lea Sommer. Somebody who is on the list already, also close to somebody or put away, does not come in twice. Only a birthday that is missing is added to their page.

## Birthdays and gifts

| Where | What |
|---|---|
| Your turn | One row for each birthday, on the day before and on the day, with **Done**. A birthday that is in the folder and in one or more calendars is one, also where one calendar says "Anna's birthday" and another "Geburtstag von Anna Keller" |
| Notice | One, at 18:00 on the evening before, as for an appointment. On a locked phone: "Tomorrow: a birthday". Off with **Reminders** of the folder |
| Gift row | With gift reminders on, 14 days before, also for people of the folder. It ends when the birthday row begins. Stopped or skipped for one source holds for all |
| Gift ideas | What the person wrote that they like, or do not, goes along with the question. Nothing else of the page does. From a birthday of the calendar only when name and day are those of the person, since another Anna can have a birthday too |

## Not here

A fact that is not a date, a taste or an open matter has no place of its own, so "Ada moved to Bern" is not noted from a chat.
