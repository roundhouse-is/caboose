---
type: Design
title: Your turn, in one place
description: One list of what the person has to do or say yes to, from folders, letters, mail, reminders, chats and scheduled runs, with three options for where it lives, how Done and an OK stay in step on both apps, the order by day, the empty list, notices, the widget, a screen reader and the largest text.
status: stable
tags: [design, ux, folder, reminders, approvals, timetable]
---

# Your turn, in one place

**Recommendation: option A.** The Timetable opens on **Your turn**, a list of everything the person has to do or say yes to, ordered by day, with the runs below it. The Timetable tab gets a count. On iPhone the same list stands at the top of Chats, and an empty new chat shows one line with the count. No new tab, no new setting, no new kind of notice: one morning notice takes the place of several on the same day.

Since 26 December 2026 the bookings of the day stand in the same list, and **Your turn** has lost its heading: the list is the day. [Order](#order) has the rule.

Mock: `design/mocks/actions.html`, light and dark, at the normal and the largest text size.

## The problem

What the person has to do is kept where it was found. Nothing gathers it, so a day can pass unseen.

| Kind | Kept in | Seen only when |
|---|---|---|
| A folder's **Your turn**, "E-sign the contract by 31 December" | The [folder](../usage/folders.md#what-the-page-shows) | The folder is opened, or its notice comes |
| A step of a letter, "Proof of income by 9 January" | The card of the [letter](../architecture/letters.md#reminders) in its chat | The chat is opened, or its reminder comes |
| A reminder, "Call the dentist at nine" | [Reminders](../usage/timetable.md#reminders) in the Timetable | The Timetable is opened |
| No reply to a mail | The mail account screen, see [Email](email.md) | Its notice comes |
| A step that waits for an OK | Its chat, or the heads-up of a [run](../usage/timetable.md#notifications) | The chat is open, or within five minutes of the heads-up |

## What counts

An item is something the person, and only the person, can move forward. Each one is a pointer to the place that holds it, never a copy.

| Group | Item | From | Its one button | In the menu |
|---|---|---|---|---|
| Waiting for you | A step that asks first, while it still waits | A chat, also one left open in the background | The gate itself: **Allow once**, **Not now**, **Always for this tool** | **Open the chat** |
| Waiting for you | A run that stopped for an OK nobody gave in time | A scheduled run | **Go on**, which opens its chat and asks again | **Open the run** |
| Waiting for you | A run whose [answer only asks](../usage/timetable.md#what-a-run-is-told) | A scheduled run | **Reply**, which opens its chat to write in. The row stays until you write there | **Open the run** |
| Your turn | Open steps of a folder, soonest first | A folder | **Done** | **Later**, **Open the folder** |
| Your turn | A dated step of a letter | A letter in a chat, or kept in a folder | **Done** | **Later**, **Open the letter** |
| Your turn | A bill to pay, with its last day | [Pay a bill](pay-a-bill.md) | **Open**, the filled-in bill. **Pay** from its last day on | **Done**, **Later** |
| Reminder | A reminder that is due, or due today | Timetable | **Done** | **Later** |
| Reminder | No reply came | A mail reply reminder, or a folder waiting for news | **Check the mail** when the draft is ready, else **Write the mail** | **Done**, **Later**. For a folder **Not needed**, **Later** |
| Your turn | A folder asks **You decide**: keep yours or take theirs | A folder | **Open** | |

**Bookings** stand in the list beside these: the next one of today as the card of [On the ball](on-the-ball.md), the others as one line each. A booking is no task, so it adds nothing to the count. A step and a booking about the same thing show once, as the step. A booking of Your health says only "An appointment", and a closed folder, a closed booking or a planned stop of a trip has no line.

**Not on the list**

| What | Why |
|---|---|
| **Their turn** | There is nothing for the person to do |
| **Not sure about** in a folder | Mails that may not belong. A long, doubtful list would bury the real steps. The folder's own card shows them |
| A safety-net warning, daily dose, self-care routine, short-course medicine (unless opted in), or finding/diagnosis of [Your health](health-folder.md#ux-redesign-approved-1-january-2027) | Only dated actionable items enter the list (ongoing repeat orders due or ready with **Order now** / **Picked up**, and dated follow-ups or bookings with **Mark booked**, never ambiguous **Done**) |
| A trip whose days are only planned | Nothing is booked yet, so nothing has a time |
| Drafts of the [message assistant](messages.md) | They come and go within minutes and have their own notice and undo window |
| Runs that are on, and reminders days ahead | They are the Timetable's own board, below the list. A reminder joins the list on its day |
| A closed folder, a deleted chat | What they held is gone. A letter in a deleted chat that was kept in a folder stays, through the folder |
| A temporary chat | Its OK shows while it waits, as in any chat, and nothing else, since it keeps nothing |

## Order

By day, never by a guess of what matters most. `DayList` has the rule in both apps, and Chats, the Timetable, the widget and Live read it, so the first thing is the same everywhere. Both apps read its cases from `daylist.json`. A group with nothing in it is not shown.

A letter that was scanned in a chat and then put into a folder is read twice. When both say the same words for the same day and it is the same letter, it is one row, that of the folder. The same letter means the same text, or the same sentence and the same long numbers: two invoices can ask for the same thing on one day, and **Done** must not end the one that is open. **Done** ends both, and **Undo** opens both.

| Group | Holds | Order inside |
|---|---|---|
| **Cancelled** | A booking that was cancelled, from the mail that says so until its old time or **Done**. It is the only red card | The soonest first |
| **Today**, on now | A booking whose time to leave has come, until it is over or the time to leave for the next one has come | The soonest first |
| **Today** | The other bookings of today, and what is due today | By time, then without a time. A booking that gave way to the next one comes last |
| **Earlier today** | A booking that is over and that nobody closed, in grey with its one button | By time |
| **Waiting for you** | OKs, stopped runs and runs that asked something | Oldest first, since it waits longest |
| **Overdue** | Its last day has passed | Longest overdue first |
| **Tomorrow** | Booked or due tomorrow | By time |
| **Later** | Any later day, then what has no day. One folded row: "4. Next: Sat, Return the car. 2 without a day" | By day, then when it was found |

A train whose mail names no arrival has no end before midnight, and nobody says that a car is picked up. So what has begun gives way at the notice of the next booking, and it does not come back on top after that one.

**The evening before.** From 18:00 a flight, the return of a car and a check-out of the next day are up, as on [the page of the folder](on-the-ball.md). When nothing of today is left, the first of them is the card, and it says "Tomorrow" over its time.

**Chats** shows the first three of cancelled, today, waiting, overdue and what is up for tomorrow, above everything else, on both phones. One of the three places is always kept for the next booking. **See all** opens the Timetable. At the largest text the buttons of the card come before its details, so that the first one is on the screen.

While the lock of [Your health](health-folder.md) is shut, all that is to do today or late in one health folder, or from a chat on it, is one row on Chats and the Timetable: "1 thing today", the name of the folder and **Unlock**. On the Timetable "1 thing tomorrow" and "1 thing later" stand for what comes after, each at the day of its first. It takes the place of the first of them and has neither a day nor **Done**, as nobody can say done to what is not named. A tap asks for the screen lock, and the rows are there with their buttons. The count stays. The question of such a chat keeps its own words, "Your health is locked". `DayList.shut` has the rule in both apps, and its cases are in `daylist.json`, key `shut`.

What the folders have is worked out once for each folder and again when the folder changes, beside the main thread. In a search it is not drawn at all.

The order holds still while the screen is looked at: what is done goes, and what is new comes in at its place, but nothing else moves under a finger. Coming back to the screen, or a new day, puts the list in its order.

**Overdue** is said in words on each row, "Was due Tue 15 Dec", in the red text colour and with a red lamp. The colour is never the only sign. **Later** hides an item until the next morning, or until 18:00 when it ends today, then it comes back to its group.

**Folders on Chats** follow [On the ball](on-the-ball.md): a folder with something today comes first, before one with a missed step, and its line says how many things are today.

## Where it lives

The bottom bar on Android has three tabs: Chats, Live and Timetable. The iPhone has [no tab bar](iphone.md#screens): Chats is the root, with Folders and the Timetable on it.

| | A. Top of Timetable | B. A tab of its own | C. In Chat |
|---|---|---|---|
| Android | Timetable opens on **Your turn**, then the runs. The tab has a count | **Your turn** takes the place of Tools, which moves into Settings | The first three items stand on an empty new chat, above the box, with **See all** |
| iPhone | **Your turn** at the top of Chats, three rows and **See all**. One line on an empty new chat: "Your turn: 4, 1 overdue" | The same as A, since there is no tab bar | The same three rows on an empty new chat |
| Fits what is there | Reminders and runs already live in the Timetable. A day to keep is a timetable thing | A new place, and Tools moves | Chat is for talking. An item there pushes the box up |
| Seen without looking for it | The count on the tab, from every screen | The count on the tab | Only on an empty new chat, which is where the app opens |
| Largest text | Long list, scrolls like the board | Same as A. The bar's labels crowd: "Timetable" and "Your turn" touch | Three rows fill the screen above the box; the chat has no room left |
| On a quiet day | The runs fill the screen, as today | A tab that is empty most days | Nothing shows, as today |
| What moves | Nothing | Tools | Nothing |
| Cost to build | One list, one count | One list, one count, one tab, Tools moved | One list, a block on the chat |

**Why A.** It moves nothing and adds no tab, and reminders are already there, so a person who knows the Timetable finds the rest beside them. The count on the tab is the cue that something waits, seen from every screen. B buys a label at the cost of moving Tools, which holds permission and should stay one tap away, and of a tab that is empty on most days. C puts the list where the person comes to talk, and at the largest text it leaves no room for the chat. The one good part of C, being seen where the app opens, is taken into A on iPhone as a single line, because the iPhone has no tab to carry a count.

## One item

| Line | Example | Rule |
|---|---|---|
| What | "E-sign the flat contract" | The words of the step as its place holds them. At most three lines, the rest on its page |
| When | "By Thu 31 Dec", "Was due Tue 15 Dec", "Today 09:00" | Weekday and date. "Today" and "Tomorrow" in words. A day from a letter or a mail is the earlier day, as its page counts it |
| From | "Folder Flat on Elm Street", "Letter from Elm Water", "Chat Laptop repair", "Run Morning mail", "Reminder" | The kind in a word, then the name the person sees there |
| The button | **Done**, **Allow once**, **Go on**, **Check the mail**, **Write the mail**, **Open** | One. The rest is in the menu (three dots) |
| A tap on the row | Opens the place, at the item | The folder at its card, the chat at its gate or card, the reminder in the board |

An OK shows the whole gate in the list: what it does, where, what it sends, and the same three choices as in the chat. The gate is drawn by the app, as always, and cannot be styled by the model. There is no **Allow all**: [auto mode](../adr/0003-approvals-are-the-users-to-set.md) is the one switch for that.

## In step with the folder and the chat

The list keeps nothing of its own. Each row reads its place, and each button calls the same change that the place calls. So there is nothing to keep in step: one change shows in both.

| Done here | What changes | Seen there |
|---|---|---|
| **Done** on a folder step | The step of the folder, as **Done** on its page | The folder shows it done, with **Undo** |
| **Done** on a letter step | The step of the card, through the one way to change a card | The card in the chat, and the folder that holds the letter |
| **Done** on a reminder | The reminder is gone | The board |
| **Allow once** or **Not now** | The waiting step gets its answer by its id, as from the chat or the heads-up | The chat shows the receipt or "Not now". The heads-up goes away |
| **Always for this tool** | The level of that tool | Tools, and every chat |
| **Later** | The step is quiet until tomorrow morning, or until 18:00 when it ends today, as **Later** on a notice | The page shows it as before; no notice before then |
| Anything done on its page, its card or its notice | The same store | The row leaves the list at once |

| Case | What happens |
|---|---|
| **Undo** | The bar at the bottom offers it for a few seconds. The row stays struck through until then, so a screen reader finds it |
| The OK was answered elsewhere, or its time ran out, while the list was open | The row changes in place: gone, or a run that stopped with **Go on**. A tap on a button that came too late does nothing and says "Already answered" |
| A letter kept in a folder | One row, from the letter, which names the folder. The folder is already quiet about a day the card reminds of |
| A later mail asks again for a step marked **Done** in the same words | It stays done, as on the folder page |
| The server cannot be reached | The list is still there: it is read from the phone. **Done**, **Later** and **Not now** work. **Allow once** on a chat whose answer needs the server waits in the chat, as it does today |

Both apps follow the same rules from one set of cases in `actions.json`, which both read: which items show, their group, their order, the count, and what each button changes. There is no sync between two phones; each keeps its own.

## The count

| Counts | Does not count |
|---|---|
| Waiting for you, Overdue, Today | Tomorrow, Later, No day |

So the number means "something wants you today" and is gone when it is done, instead of standing there for a contract due in two weeks. It is on the Timetable tab on Android, and on the line of an empty new chat on iPhone, which shows only when the count is more than nothing and leaves when the first message is sent. The app icon shows it as well, where the launcher or iOS shows counts and notices are allowed.

## Notices

No new kind of notice for the list. The ones there are stay, with their limits: one a day for each folder, none between 22:00 and 7:00, an OK as a heads-up.

**One notice in the morning, and it rings only when waiting longer would cost something.** What else is there stands in the list. The table of what rings is in [The notice of the morning](../usage/timetable.md#the-notice-of-the-morning).

| | Example | Rule |
|---|---|---|
| Title | "Send the signed form today" | The most urgent thing itself, with its day |
| Closed | "Garden, and 1 more for tomorrow" | Its place, and how many others |
| Open | "Garden", "Water works, 84.20 EUR, due tomorrow · Your bills", "4 more can wait" | Its place, a line for each other thing that is close, and the number of those that can wait |
| Buttons | **Done** and **Later**, for several only **Later** | A button never acts on more than the person can tell from the title. No button writes a mail: a wait for an answer does not ring |
| **Later** | 18:00 the same day for what ends today, else tomorrow morning | Tomorrow is too late for what ends today |
| On a locked phone | "Reminder" | An OK keeps its rule |
| A step already marked **Done** in the list | Nothing | As one done on its page |

**A bill is named in every notice**, with who it is to, the sum and the day. The lock screen is what keeps it from others: it says "Reminder" until the phone is unlocked. A person who set the phone to show everything while it is locked sees it there too. A medical bill, or one of Your health while its lock is on, says only "A bill is due today".

Reminders with their own time, such as "Call the dentist at 09:00", still come at their time, and so do the [two notices of what is booked](on-the-ball.md#two-notices). A notice about a booking opens the folder [at that booking](on-the-ball.md#chats-and-notices).

## Widget

The widget shows the booking that is the card, as its kind and its time: "11:30 Pick-up", and the evening before "Tomorrow 06:00 Flight". Never a name, a place or a number, and no minutes that count down, because it is not drawn each minute. `DayList.glances` says what stands from when until when. Above the next run stands one line with the count, "Your turn: 4, 1 overdue", with the red lamp when something is overdue. With a count of nothing the line is not there. A tap opens the list, where the booking stands first. The widget names no step and no bill, unlike a notice: it stands on the home screen all day, and nothing hides it from who looks along. See [Home-screen widget](../usage/home-widget.md).

## Live

A question about today or what is next is answered from the calendar tool, and its answer ends with this list in its order. So Live names first what stands first. It also names what the display hides of Your health while the lock is on, because the answer is for the person. Nothing is added to the prompt.

## The empty list

| State | What shows |
|---|---|
| Nothing to do, Timetable has runs | "Nothing for you now." and one line: "Days from your folders, letters and reminders, and what waits for your OK or your answer, come here." Then the runs |
| Nothing at all | The same lines, then the Timetable as it is today with nothing on it |
| No server, no mail | The same. Reminders and kept steps need neither, so nothing is greyed out and there is no button that cannot work |

The list is always there on the Timetable, also when empty, so it does not jump in and out. On iPhone's Chats the section is not shown when it is empty, and the new chat has no line.

## Screen reader and the largest text

| Rule | How |
|---|---|
| Groups | Each group name is a heading, so a screen reader jumps from Overdue to Today |
| A row | Read as one: title, second line, then the button. For example "Ask Kestrel Laptops for news. No news since 16 December · Laptop repair. Check the mail." The button and the menu are actions of the row |
| An OK | Read as the gate is read in a chat. It does not take the focus in the list: the person came to look, not to be stopped |
| Changes | A row that leaves says so once, politely: "Water bill, done. Undo is in the bar" |
| Largest text | A row puts its button under the words, as wide as the words, and its menu beside the button. The lamp stays beside the first line. A long address breaks where it must. Nothing is cut except the step after three lines, whose whole text is on its page |
| Touch | Every button and row 48 dp on Android, 44 pt on iPhone, or more |
| Colours | Only the theme's own, as measured by `ContrastTest` and `InkTests`. Overdue is red text with 4.5 to 1 and the word, never the colour alone |
| Light and dark | Solid grounds. The gate keeps its amber edge and its ground in both |

## Decided

- Option A (17 December 2026): Timetable opens on the **Your turn** list (Waiting for you, Overdue, Today, Tomorrow, Later, No day), with the runs below it and a count on the Timetable tab. On iPhone, the same list stands at the top of Chats, plus one line in an empty new chat.
- One morning notice (17 December 2026): gather the day's reminders into one morning notice, not one notice each. A reminder with its own time keeps it.
- The morning notice leads with the most urgent thing (28 December 2026): it takes the place of "3 things for you". It rings only when waiting longer would cost something, and **Later** on what ends today means 18:00 the same day.
- Bills with their details (28 December 2026): a notice names who a bill is to, the sum and the day. The locked screen hides it, unless the person set the phone to show all.
- Count-only widget (17 December 2026): the home screen widget shows the count only, never what an item says.
- An item is a pointer to its place. The list stores nothing and adds nothing to the prompt of a chat.
- Order is by day. Nothing is ranked by a guess of what matters.
- A bill to pay is a step with a day like any other, and is on the list.
- One list by day (26 December 2026, #137): bookings and steps together, the same first thing on Chats, the Timetable, the widget and in Live. Only the heading **Your turn** went; no step, button or count did.
- There is no **Allow all**. Auto mode stays the one way to let everything through.
