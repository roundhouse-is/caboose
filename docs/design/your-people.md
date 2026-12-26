---
type: Design
title: Your people
description: "One folder with a page for each person: who is close to them and how old they are now, dates, likes, what to ask next time and what is open between you. How a chat, the contacts and the calendar bring something in, how birthdays are told, and what a chat reads of it."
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
| **Put away** keeps the page and leaves the list, Coming up, Your turn and chats | For a time that is over |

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
| Is it private? | The model or the decision model. Illness, faith or a quarrel is noted only after one tap. When such a thing does not fit a note, the card asks about the person's own sentence. An allergy, no coffee and what is owed are private for the decision model alone, and it is not asked about those |

| Said | What happens |
|---|---|
| About somebody of the folder, for sure | Noted, with **Undo** |
| About one of two people of that name | "Which Anna?" |
| About somebody who is not there | "Nora is not in Your people", with **Add Nora** |
| A question, perhaps irony or a film, something private, a quoted sentence of somebody else, something for next time that nobody asked to note, or no decision model to ask | "Note this about Ada?" with one tap |
| What somebody likes, where the words of the model leave out the "not" of the sentence, or are not those of the message | The person's own sentence, after one tap |
| The age of a child or partner who is listed already | Their birthday. A day that is known stays, with the year that follows from the age |
| What somebody likes, in a sentence with "I" | The decision model says whether the person or the user is meant. In doubt one tap |
| Lent, owed or promised | The person's own sentence, whole. Other words easily turn round who promised it to whom. |
| A meal, a visit, a call, who comes when | Nothing |
| About oneself, somebody famous, a joke, a message to write | Nothing |

**Undo** takes back what the card wrote and nothing else. What the person changed since stays, and somebody who came in with the card stays when there is more on their page by now. The card then says so in one line.

An answer that is made anew does not read the message anew: its card stays, also when the note was taken back. When the app is closed or no server answers before the message is read, it is read once more at the next opening, and the card comes into the same chat.

The model that answers cannot know yet what comes of the message, so it reads only that a card will show it. With the next message it reads what was noted, asked or taken back. The part of a chat that was sent before stays as it was. The `folder` tool can write a note as well when the person asks for it in other words, by the same rules. A message of more than 600 characters is not read for this, and neither is a file or a pasted text: that is seldom the person telling about a friend.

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

A fact that is not a date, a taste or an open matter has no place of its own, so "Ada moved to Bern" is not noted from a chat. Private notes behind the lock are not built.
