---
type: Design
title: Your computer
description: "What the phone does with Caboose on a computer at home: who owns what, how the two connect, the contract in short, the order of the work, what never happens and what is still open."
status: draft
tags: [design, desktop, contract, privacy, android, ios]
---

# Your computer

**Release builds on Android and iPhone include this feature:** the Settings row, the pairing camera, folders and folder tools, **All my files**, file opening, websites, AI services, chats with a computer, chat jobs, scheduled runs on the phone using computer tools, and the real encrypted line with its licence text. This is the approved design for both phones, written in the present tense only to be short. Planned tasks that run on the computer while the phone sleeps, the 7-day record page, external addresses, copying phone AI keys (**Copy it**), a lost-computer page, and any relay are not built yet. Debug builds also keep the debug door (`computer_door` / `CABOOSE_COMPUTER_DOOR`) for pretend and local test computers, see [debug flags](../reference/debug-flags.md#computer).

Caboose on a computer at home helps the phone. It answers with an AI that runs there, looks things up on websites, works with files, and does planned tasks while the phone sleeps. The phone stays the place where everything is kept and decided. The program for the computer is a project of its own, not part of this repository. This page describes the phone's part.

It replaces the first idea, the [paired desktop worker](desktop-worker.md). Programs such as Lemonade, Ollama and LM Studio are something else and work today, see [Use your own computer](../usage/own-computer.md).

## What the phone does with it

| Part | What a person gets |
|---|---|
| Ask | Chats can run on the computer's AI. When the computer is busy, paused, asleep or switched off, the app says which, and the question is kept |
| AI services | A service that was added at the computer can answer too. The phone shows who answers, and a person can say no to a service |
| Folders | Caboose's own folder at the computer, and folders a person added there |
| Any other file | "Get me the rental contract." The phone shows what was found, and the person picks. Face, finger or PIN opens the files for 5 minutes. The AI does not see that list, and reads the file only after a yes |
| Small jobs | Smaller copies of photos, joined PDFs, photos sorted into folders, with **Undo** for 7 days |
| Websites | Caboose looks things up on a website where the person signed in at the computer, and asks before it changes anything |
| Planned tasks | A task for 7 in the morning runs at 7, also when the phone sleeps and would be late |
| What it did | A list of what mattered in the last 7 days |

A row, a tool or a button is there only when the connected computer says that it can do it.

A person who already has an AI on the phone keeps it after connecting. The computer takes only the jobs that nobody does yet. A phone without an AI gets the computer for everything it can do.

## Connect and end

1. The computer shows a square. The person holds the phone's camera to it. There is no code to type: a typed one would not carry the computer's key, so the phone could not know which computer it talks to.
2. Both screens show the same three words. The person compares them and says yes at the computer.
3. The phone says **Connected**, or **Not connected** with the reason: somebody else used the code, it is too old, the computer cannot be reached, the computer could not be checked, somebody there said no, or one of the two has to be updated. Only a no that the computer reports is shown as one. What this phone itself refuses is a fault, with a new try. When the connection breaks off after the words and before a clear answer, somebody else may have been faster: then the phone says to look at the computer, and to say no if it asks about a phone.
4. A code works once, and for at most 15 minutes. Trying again needs a new one. As long as the app runs it does not read a square again that led it to a computer, so an old one that is still in view after a disconnect is passed over.

Without the camera there is no way to connect. The page says so and leads to the settings of the phone. A second computer is added in the same way.

Connecting never replaces a computer that this phone has:

| What answers | What happens |
|---|---|
| The same computer, connected again | It stays one entry, and the page says that before the yes |
| Another computer | It stands beside the first. After Connect again the page asks whether the old one goes, and only the person removes it |
| The known name of a computer with another key | It is refused. Nothing is stored, and the known one stays as it is |

A person can disconnect on the phone at any time. A phone can also be removed at the computer, which works at once, and can be put back there within 7 days. An open page on the phone shows that within seconds. Disconnecting deletes the phone's website sign-ins, tasks and copies at the computer. Files in Caboose's folder stay. If the computer cannot be reached, that happens when it is next online.

The phone always opens the line. A computer never reaches a phone that has not called it. So a result can wait at the computer until the phone calls, and a notice can come late, above all on an iPhone, where iOS decides when a closed app may run.

## Away from home

A computer that is in a tunnel of the person, such as Tailscale, can be reached from anywhere as long as the tunnel is on at both. There is no relay in between, and Caboose sets up no tunnel.

- The square holds the address at home and one of the tunnel. The phone tries both at once, and the first that answers with the key of the computer is taken. Somebody else at the other address does not end the try.
- The line looks for a new way when the phone changes from Wi-Fi to mobile data or back, also when the tunnel stays on.
- Addresses from `100.64.0.0` to `100.127.255.255` belong to such tunnels, but mobile providers give out the same ones. So the phone calls them only while it has a tunnel on. A public address is never called.
- When nothing answers, the page says what a person can do: be in the same Wi-Fi, or turn the tunnel on at both.
- A phone that was connected before the computer had a tunnel knows only its address at home. It needs the square once more.

## Its folders

The page of a computer says whether it is there, and leads to its folders. It also says whether the chats of this phone go to it.

| What is so | What the phone shows |
|---|---|
| Folders are shared | Caboose's own folder first, then each shared one with its number of files. A tap looks into it |
| None is shared | That Caboose sees nothing of the computer but what is added there |
| A person wants to add one | One line says to add it at the computer, and the way to it there. The phone has no button for it and asks nothing about it. What was added shows up here by itself |
| The computer asks the phone about a new folder, as its first versions do | That the computer waits for a yes, and to update Caboose there. The phone never says yes by itself |
| A folder is not there now, such as one on a disk that was pulled out | It keeps its place and says since when, without a number of files. It can still be taken off the list |
| This phone may not see a folder any more | The page of the folder says so |
| The computer cannot be reached | What it said last, with the time of it. Nothing can be changed |
| The computer could not be checked: a clock is wrong by more than 5 minutes, a stranger answered, or the computer has a new key | One sentence for all, because the line cannot tell which, and that the phone keeps trying. It is never shown as removed. After more than a day, or after the third try by hand, the page also offers to connect again with a new code. The old key is forgotten only when the new connection stands |
| This phone was removed there | That, and until when somebody can put it back. The phone looks each time the line opens, when the app comes to the front and when the page opens, and is connected again by itself. After that date it says to connect it again. The clock of the phone can be wrong, so the phone forgets its key only when the line says that the connection has ended for good, or when the person disconnects |
| The computer is paused, or paused for this phone | Until when. What is listed stays. What the pause refused comes by itself once it is over |
| It answers later | For how long about |
| The phone or the computer has an app that is too old | Which of the two has to be updated. The row in Settings says **Needs an update** |

A computer can be newer than the phone. Something that the phone does not know never makes it silent, and never makes all that the computer said unreadable:

| What the phone does not know | What it does |
|---|---|
| A voice, a website, a terminal or anything else it cannot use yet | Nothing of it shows, and the phone asks for none of it. The rest of what the computer said is read as always |
| A question that the computer waits with | It says so on the pages of the computer: update Caboose, or answer at the computer |
| A reason why a service ended | The service has ended, and no reason is shown |
| Another reason | It counts as "that did not work" |
| A kind of work | It is left out of the list |
| Any other kind of thing | The one that says and allows least |

All names come from the computer and are a stranger's words, so they are shortened and lose their control signs. The name of a file stays as it is otherwise, also with a dot in front, such as `.env`. Only its last part counts, so it never leads to another folder.

## A file of a folder

A tap on a file fetches it and shows it. Nothing is fetched before a tap, not even a small picture for the list.

A person who shares a folder shares all of it, so every file in it can be fetched, also one with passwords or keys. No file is hidden, refused or warned about for its name, its kind or its size, and the one question left is about the cost of mobile data. The only limit of the phone is its free space, and it says so before the first byte comes. Nothing of a file goes to an AI by itself.

| What is so | What the phone does |
|---|---|
| It is a picture, a PDF or a text | It is shown on the page. What is inside decides, not the ending of the name. A long text shows its beginning and says so |
| It is anything else | Its name and size, and that Caboose cannot show it |
| It comes | How much of it is here, and **Stop**. A large one says to keep Caboose open |
| The computer has to read it first | The phone waits up to half an hour for the first byte, because a large file on a slow disk takes minutes. A line that is lost ends the wait at once, and coming back to the app asks again |
| The computer refuses its size | That the limit is on the computer. Its first versions send at most 4 GB |
| It has more than 20 MB and the phone is on mobile data | It asks once, because that can cost money, and only when there is room for it. The app had no rule for files, only the same question for the download of the speech model |
| The connection breaks off | It says how much is here. It goes on from there by itself when the computer is reached again or the app is opened again, and **Try again** does it at once |
| The computer is paused in the middle | It says so. The part that came stays while the page is open, and the rest comes once the pause is over. Only a file that changed in the meantime begins anew |
| The file is gone | It says so. The list is read again, also the one of a search, so the way back shows what is there now |
| The file was changed there in the meantime | It is fetched anew. The computer names a checksum, and a part is used only for the same one |
| What came does not fit the checksum | The file arrived damaged. Nothing of it is shown |
| It could not be fetched | The reason: gone, its folder is not there, not allowed, not reached, paused, later, this phone was removed, no space there or here. It is never shown as empty |

Under a file stand a button to keep it, **Share** and **Ask about it**. The file lies in the cache and goes when the page is left. What was kept is the person's and stays after disconnecting. **Ask about it** opens a new chat with the file in it, as if another app had shared it, and sends nothing. A text or PDF whose name ends like something else goes there under a name with the right ending. What stands in the file is a stranger's text there too.

The two phones differ in these points:

| | Android | iPhone | Why |
|---|---|---|---|
| Keeping it | **Keep** puts a copy into Files of the app, with "From" and the name of the computer. It needs the room a second time, and says so when there is none | **Save to Files** opens the place chooser of iOS, and the page then says the name it was saved under. Closing the chooser says nothing | Files of the app holds files of its own on Android. On the iPhone it lists only what belongs to a chat, and of an attached file it keeps the words and not the file |
| A name with a dot in front, such as `.env` | Files of the app lists it | It is saved under that name, but the Files app of iOS does not list it, and the page of such a file says so. When one of that name lies there already, the place chooser goes on without an end until it is closed, seen on iOS 27.2 | iOS hides such names |
| A name that is taken | It gets a number | iOS asks | The place belongs to iOS |
| **Ask about it** | There for every kind that a chat takes | Not there without a server | Without a server nobody can answer |

## Its websites

Somebody signs in to a website at the computer, and Caboose looks there as that person. The row **Websites** on the page of the computer says how many there are, and its page says where. The row is there only for a computer that can say it. The pictures are in `design/computer-websites/`.

| On the page | What it says |
|---|---|
| A website | Its name and the day of the sign-in. A bank also says that Caboose only looks there |
| One that asked for a password since | It stands first, with the day, and with what to do: if Caboose does not get in there, sign in again at the computer |
| No website yet | That a sign-in at the computer brings one, and how |
| The computer cannot be reached | The list as it was, and when |

The computer knows when somebody signed in and when a page asked for a password since. It does not know whether a website still knows them. So nothing on the phone says that somebody is signed in, or that a sign-in is over.

The list is asked for after each greeting and after each news of a change. It stays in memory only. Nothing on the page is a button, because a website is added and signed in to at the computer alone.

When a page asks for a password in the middle of a question, one card comes, and never two:

| Where | What comes |
|---|---|
| The phone may type there | The card that takes the password. The name of the website is never cut without a sign: where it has no room it opens at its end, which says whose website it is, and the rest is scrolled to. It says when the person signed in there and that the page asks now |
| The phone only looks there, such as at a bank | A card under the answer: where to sign in again, and **Try again**. After a new sign-in it says so by itself. Nothing starts before the tap |
| A run of the timetable, a part of a job, or Live | The answer says it in words, with where to sign in. A run that asks for the password anyway is told at once that nobody was there, and it waits for nobody |

After the person typed a password, the model hears on every look that it is filled in and not sent yet. That holds only while the page has the same address and still has a password field, and every press that went out forgets it, also one whose end is not known here. It is forgotten before the press begins, so a run that is stopped in the middle does not keep it, and it comes back only for a press that never began or was said no to. Both apps test it with `computer/websites.json`, `filledStill`.

**Try again** makes that answer anew. When the chat went on since, it asks the same question at the end, and nothing of the chat is dropped.

A computer with no browser that works answers a page with `noBrowser`. For a public address, which is the check of `web_fetch` and never a private or local one, the phone then reads the page itself in the same step, as `web_fetch` does and under its limits: it has to be set to read without asking, and the text is marked as from outside. The first line says that it was read on the phone, not at the computer and not signed in, and the model is told that nothing can be pressed, filled in or signed in to, and that what shows only after a sign-in is not in the text. Nothing is read where the person signed in to that website at the computer, because the public page is not what they asked for there: the model hears that what they have there shows only after the sign-in, that `web_fetch` brings only the public page, and that it is never an answer about their own things. Nor is anything read of a page that came through an address that is not public. Where nothing was read, the words say so. Where the phone looked and the page did not come, they say that the phone could not read it either, and the model does not call `web_fetch` for it again. The card with the way to a browser stays in every case.

Both apps test the words with `computer/websites.json`.

## Any other file

The phone finds any file of the computer only while **All my files** is on for it. That is off until somebody switches it on at the computer.

| What is so | What the phone does |
|---|---|
| It is off | One sentence behind the way to add a folder, which is the smaller step: where the switch is. There is no button that could only fail |
| It is switched on there | **All my files** stands under the folders at once. It leads to a search by name. The computer does at most two searches at a time, so a tap on **Search** begins one, not each letter |
| Something was found | Name, place and size, the newest first, and whether there may be more. Only the person sees this list |
| The person taps a file | The phone asks for face, finger or PIN, and says which file comes from where. That holds for 5 minutes, as in [Your health](health-folder.md), for every file and every computer. The phone signs for each file by itself, with a key that opens only after that, and never sends the same signature twice. Each computer has a key of its own, which goes when the computer is disconnected. When the computer cannot be reached, only a tap asks again. After a pause the phone asks once by itself. Then the file comes like one of a folder |
| The person does not confirm it | Nothing is fetched, and **Try again** asks once more |
| The phone has no screen lock | It says that it needs one. There is no search |
| The list is older than 10 minutes, or has brought 200 files, or the file was replaced since then, or the phone has a new key since a new screen lock | The computer does not take the list or the key any more. The phone searches for the same words again, with its key of now, and takes the file of the same name in the same place, without a word. Where two are there, size and time tell them apart. When it is not there any more, the phone says that it is gone and reads the list again. When the computer could not look everywhere, it says to search again |
| It is switched off while the page is open | The page says so, with both ways to change it |

The words name the switch and its place as the app on the computer does. They stand in one place in the code of each phone.

Once after each start of the app, and with each search, the phone also says which words of the contract it can use, so the pages at the computer offer only those (`ComputerCan.uses`). The same call replaces the key of the phone there, so it always brings the key of now. When that cannot be read, the call waits for the next greeting.

## Chats with a computer

A computer is one more server. The person chooses it with **Use it for my chats** on its page, and only there. Nothing moves to it by itself, and nothing moves away from it by itself. **Stop using it for chats** gives the chats back to the server that had them. The page names that server, because a question that waits goes there too, and **Disconnect** says the same.

Today it does the chats, and the small jobs that go with them.

| While a computer has the chats | Who does it |
|---|---|
| Names of chats, summaries, memory, what to ask next | The computer |
| Decisions, such as whether a search is wanted | The computer once it can, else nobody. They would take words of the chat to the server of before |
| Pictures | The server that drew before. Its name stands on a card before the first picture, and after the yes the pictures are its job. A no draws nothing and says so |
| Listening, reading aloud, Live | The server or the phone that did it before. Settings names it |

A photo, a voice, a picture or a search is one more entry in the list of what the phone asks a computer for, and shows only when the computer says that it can. [Your health](health-folder.md) goes where the chats go, as with any server.

| What is so | What the phone does |
|---|---|
| The person asks something | The question has one id from the place where it leaves the phone, and keeps it however often it is sent. The computer answers an id once |
| The line breaks before the first byte or in the middle | The phone asks for the rest of the answer under that id. A line that comes and goes without a new byte is tried for 30 minutes |
| The computer cannot be reached, is paused, has no room or nobody answers there | Nobody had the question, so it stays in the queue. It goes when the computer is there again. The line above the message field says which of these it is |
| Nobody knows whether the computer had it, because the line never came back | The phone never sends it again by itself. It says that the line broke, and the person can ask again |
| Others are before it, or the AI gets ready | The chat says so until the answer begins |
| The person taps **Stop** | The computer hears it and stops |
| The app goes away in the middle | On Android the line stays until the answer is there. On the iPhone iOS closes it, and the answer is fetched when the app comes back, within 30 minutes |
| The app is ended in the middle | The answer is lost. The person asks again |
| Work in the background | It says that it is a task, and waits behind people. On the iPhone it waits for the app when the line is closed |
| The line breaks for good, or the answer is not kept any more | The chat says that the computer may have the question already, and only the person asks again |
| A pause cuts off a question before any word of an answer | At home it goes back into the queue. When a service on the internet answers, only the person asks again, because it may cost money |
| The person starts to type | The computer begins to read, when it answers itself or through a service at home. This is on Android only |
| The list of computers cannot be read, or was damaged | The chats stay with the computer, and wait |
| The computer is disconnected or removed for good | The chats go back to the server that had them |
| An answer is there | With it stands who wrote it: the name of the computer, "Answered by Home computer" to a screen reader. It is kept with the answer, so it stays when the chats move, the computer gets another name or is disconnected. A model that the computer names itself is shown as it is |
| A model would have its name there | The lists, Ask another model, "Your next message goes to Home computer" and an exported chat name the computer. The name of its row is for the machine and is never shown |
| A backup is made | The computer is not in it. Another phone has to be let in anew, and gets the server that had the chats before |

The beginning of a chat is the same to the byte with every question, so the AI of the computer can use it again.

## Who answers

The computer says whether it answers by itself or through one of its services. The rule for that is built on both phones, and so is the way of a question over the line. A yes is needed only for a service that is not at home. The line stands in a chat that runs on a computer.

| What is so | What the phone does |
|---|---|
| A service answers that runs on that computer or in its network | The question goes at once, also from work in the background. A quiet line says the name and where it runs, once for each service, with **Not this one** |
| A service answers that runs on the internet, or the computer does not say where, and the person has not said yes to it here | The question waits. A line above the message field says the name and, when the computer said it, where the service runs. **Go on** sends the question |
| The person says **Not this one** | The computer hears it, and says who answers instead. Another new name brings the line again. The page of the computer has the way back, **Use it again** |
| Work in the background has a question for such a service | It waits until the person has said yes |
| The person said yes before | The question goes. The phone remembers the service by its id, also over a restart. The quiet line is no yes, so a service that moves to the internet is asked about |
| The phone was started again and the computer is off | The phone says that the computer cannot be reached, never that nobody answers there. Work in the background waits for it |
| Somebody else answers by the time the question arrives | Each question names the one that was shown, so the computer refuses it. The phone asks again who answers, and sends the same question only to somebody at home or with a yes |
| The service is removed before the first word | One sentence says that it has ended, and that the person can ask again |
| The line breaks in the middle | The rest is fetched from where it stopped. Nothing is asked twice |

The line never says that a question stays at home. A service in the network can hand it on, and the computer cannot know that.

The computer also says under which addresses it can be found from outside. The phone keeps them and calls none of them yet.

## Who owns what

| | Phone | Computer |
|---|---|---|
| Chats | All of them | None on disk. A question and its answer are in memory while they are worked on, and at most 30 minutes after |
| Memory and instructions | All | Only what the phone put into a request or a task |
| Keys and sign-ins of AI services | Its own | Those that were added there. A copy of the phone's own only after the person says **Copy it** |
| Website sign-ins | The list of the computer, not written down: which websites, the day of each sign-in, and the last day a page asked for a password | The sign-in itself, kept apart for each phone |
| Mail and calendar | Its accounts, as today | A sign-in of its own, only for tasks |
| Files | What was fetched | Everything else |
| Tasks | The timetable and all results | The next 14 times of a task it holds. A result waits there until the phone has it, at most 7 days |
| Permission to change something | All of it | None of its own. It asks the phone. A task carries what the phone allowed for it |
| What a phone may use there at all | Shows it | Decides it: the AI and its own things, or only the AI, and whether the phone may fetch any file |
| Record of what was done | 7 days, with names and places | 7 days, without names of files or websites |

If the two disagree about what is allowed, the stricter one holds.

## Jobs from a chat

A chat asks a connected computer for something with five tools. They stand in the block only when a computer of the phone can do them, whoever answers the chats, and never in a temporary chat, because their card has to stay. What a chat had at its first message it keeps, so the block has the same bytes to its end. Only connecting or disconnecting a computer makes it anew.

| Tool | What it does | It asks |
|---|---|---|
| `computer_files` | The computers, the shared folders, Caboose's folder with the names of its newest things, and the files and folders in all of them, by name | No, looking is free |
| `computer_job` | Photos smaller, turned, as JPEG or PNG. PDFs joined or split. Zip and unzip. `put` moves what came out into a folder | Only `put`. The others make new files in Caboose's own folder |
| `computer_sort` | The loose files of a folder into folders by day, month, year or kind. Of a folder inside another one, or in Caboose's folder, only where the computer says `sortInside` | Yes, with the list |
| `computer_website` | Opens and reads a website, and follows its links. A bank, a payment service or a device at home only after somebody added it at the computer | No |
| `computer_act` | Types, chooses, ticks or presses on that page, and asks the person for a password or a code | Before each press, and for each password |

The tools name a file as `folder/path`, and the phone finds the folder. What comes from the computer reaches the model as text that is not from the person. With several computers the one that can do it is taken, then the only one that shares the folder, then the one that answers the chats, and else the assistant asks which. Two of the same name get a number, as on their page.

Two shared folders of one name, such as two "Photos", are never taken by the first: a look, a job and a sort answer with one short question that shows both, each by what it holds ("one with 120 files and one with 8 files, not there now"). The contract gives no place of a folder, so the count and the state are what tells them apart, and where two hold the same, up to two of their files are named. The model names the one that the person picks by its id. Only the model hears the id: every list for a person says the name, and the id stands in a line that the steps never show. A call that names a folder by its id also finds the computer that has it. Both apps test it with `computer/jobs.json`, `twice`.

The own folder is called "Caboose's folder" everywhere, in the answers of the tools as on the page. Its word in the contract, `own`, is understood from older chats and never shown. Nothing syncs, and the tools say so: a folder that is not in the list is not there. After a job, "that folder" is the one that the person spoke of, then the one with the new files. When both fit, the assistant asks.

Models often take one of the two without asking. So where a sort right after a job is about one of them, and the words of the person name neither, the card has one more button for the other: "Sort Holiday instead". A tap does nothing in the first folder and shows the card of the second, with its own list. Only a computer with `sortInside` gets it. At large text the card says the folder once more above its buttons, because the title is out of sight there.

| What shall be sorted | A computer with `sortInside` | One without it |
|---|---|---|
| A whole shared folder | It sorts it | The same |
| A folder inside a shared one | It sorts only that one, and the card names both: "in Best, inside Holiday" | Nothing goes out. The assistant says that this computer sorts only a whole folder that was added to it |
| Caboose's folder, or one in it | It sorts it | Nothing goes out. The assistant offers to put the new files into a folder of the person |

A folder inside is never replaced by the one around it. An older computer leaves out a word that it does not know and would sort the whole shared folder, so the phone sends `inside` only where the computer can do it. New files are never put into Caboose's folder, because they are there already.

One card in the chat stands for each job, from its start to its end. It takes its state from the computer and its words from the phone. Both apps test them with `computer/jobs.json`.

| Where the job is | The card says | It offers |
|---|---|---|
| On its way | Whether it waits or runs, and what the new files will not have, such as the short film of a photo | **Stop it** |
| It asks | How many files go into which folders, or what will be pressed on which website and what the page shows to pay | **Not now** and a yes in words of its own, such as **Move them**. **Show the whole list**. "Always" for all but a press |
| Done | What came out, how large it is now, what did not work and why, and that it was allowed without asking when it was | **Undo** for 7 days where something was moved. **Try again** for what did not work |
| Stopped, by the person or at the computer | How far it came | **Go on** with the rest, **Undo** |
| Failed | Why, and that nothing was changed | **Try again**, or **Start without them** when single files are in the way |
| No answer to the start | That nobody knows whether it began | **Try again** asks with the same id, so it never begins twice |

A page that has changed between the card and the press is not pressed, also after a tap. The same card then asks again and says that something changed. A press that leads to another website names both.

| A password or a code on a page | What holds |
|---|---|
| Who types it | The person, on the phone, on a card that names the website, the field and the computer, and the day of the last sign-in there. A yes of auto mode or of a notice does nothing |
| Where it goes | To that one field. It is not kept, not logged, and not in the chat. The assistant hears only that it was typed |
| Which fields | Fields for a password or a code. The page would show another field to the assistant afterwards |
| A card number | Only at the computer |
| A computer that is too old for it | The assistant says that the person can sign in there |

A bank or a payment service that somebody added is only read. The contract has no number for how far a job is, so the card says that the computer works on it. The chat waits up to a minute for a job that asks nothing, and a run of the timetable up to five. Then the assistant says that it goes on, and the card follows it.

| What happens in the middle | What comes of it |
|---|---|
| The computer cannot be reached | The job goes on there. The card says so, and has the end when the computer is back |
| The app is closed | The same. The end comes onto the card when the phone hears of it, also in a chat that is not open |
| The answer is cut off, made anew, or asked for again | The card stays with its **Undo**. The job that is there goes on. One that has ended in between is told to the assistant as done, and is not started again |
| No answer comes to the start | The card says that it is not known whether it began. **Try again**, and the assistant too, ask with the same id, so it never runs twice while the computer has not restarted. Desktop contract gap: the desktop keeps `State.works` and `Start` ids in memory only, does not record `Start` in `begun.rs`, and sends no boot or instance id in `Hello` or `State`, so a phone cannot tell a start lost before arrival from a desktop restart after arrival. Closing that gap needs the desktop to persist `Start` ids or `State.works`, record `Start` in `begun.rs`, or send a boot or instance id |
| An in-flight work disappears after the computer's state loads, or `Allow` with `yes` returns `unclear` | The card records or shows `Failed(unclear)` with action-specific wording and **Try again (may run twice)** for file jobs, puts, and sorts. The assistant is told not to start it again without the user's say-so |
| No answer comes to a yes | The assistant is told that it is not known whether it was done |
| The person taps **Undo** | The next message tells the assistant, at its end. The phone waits up to half an hour for the answer, because each file is moved back first |
| Android stops a run of the timetable | The run goes on in its chat and finds its jobs, presses and cards there |
| A run of the timetable meets a question | The card stays open for as long as the computer keeps it, the run ends as waiting, and a notice says so |
| Many jobs end while nobody looks | The phone takes the ends and tells the computer, which takes no new job while 20 wait for that |

## Asking first

Looking and reading need no question. Sending, booking, renewing, submitting and fetching do, and so do putting, moving, changing and deleting files in a folder of the person. In Caboose's own folder at the computer it does not ask.

Caboose never buys or pays at the computer. It fills the basket, says the sum and stops, and the person finishes the order. An unknown payment page counts as one where it stops.

The question always comes on the phone, as an amber card with facts: what, how many, where, and a sum that stands on it, such as that of a bill. The phone writes the sentence, so that no website can speak as Caboose. A yes holds for exactly what the card shows. If the page has changed since, a new card comes. A task that meets a question at night stops there and waits for the person, who gets the notice. That nobody is there never counts as yes.

Asking is the default, as for every other tool, see [Approvals are the user's to set](../adr/0003-approvals-are-the-users-to-set.md). Auto mode answers every question of a computer too, and none of them is about paying. The rule is `JobYes` on both phones. "Always for this tool" is a yes of the same kind for that tool.

A job of the timetable starts without a tap when auto mode is on, like one that was asked for in a chat. Auto mode counts as it is when the job starts, not when the entry was made. Without it the job asks.

| With auto mode on | What the phone does |
|---|---|
| A card comes, such as that of a website | It answers at once with `yes: rule` |
| The card has a control without a name, or a sum | It sends nothing and waits for a tap |
| The same job asks a fourth time after three such answers, because its files keep changing | It waits for a tap |
| A command for the real terminal of the computer | It waits for a tap, also in a job of the timetable. In the small computer of the phone it needs none |
| The computer says `notAllowed` to that | It shows the card and waits for a tap, without an error. A computer up to `1f12b752` does so for every website card. A later one takes the rule, but not for a control without a name or of a kind it does not know, for the mouse, for a card with a sum, and for a press that leads to another website |

The question of a job is on every way that other approvals have: Your turn, a notice while the app is away, and Live. How a lasting yes for one place works is [still open](#still-open).

## The contract in short

The two programs share one contract. It is written in one place, see [The contract with a computer is written once](../adr/0007-the-contract-with-a-computer-is-written-once.md).

| Layer | What it is |
|---|---|
| Line | A locked connection between one phone and one computer, made by Tendril. It carries several requests side by side, see [The line to a computer](../contribution/computer-line.md) |
| HTTP | One HTTP/1.1 request in each stream. Answers can be streamed |
| Contract | Paths under `/caboose/` for everything that is Caboose's own, and the usual paths of an AI server under `/v1/` |

| Rule | Why |
|---|---|
| To the apps the computer is one more [server](../architecture/model-servers.md). It passes the services added there through | Chats, the queue and the choice of model work as with any server |
| An answer reaches the phone byte for byte. In a request the computer changes only the model name and the key | The beginning of a chat stays the same, so it can be used again |
| Files, websites and tasks have calls of their own. The computer is no MCP server | A card needs facts in fields, and a list of files must go past the AI |
| After a change the computer sends its whole state again, and numbers what happened | A phone is away most of the time and must not miss anything |
| Each side says which versions of the contract it speaks. The newer one leaves out what the older one does not know | The phone and the computer are updated at different times |

## What the phone says of itself

The computer can get ready what the phone has no service for, such as a voice. Only the phone knows that, so it says so with each greeting that is new to the computer, with each search for a file, and once after each change while it is connected. Only a computer that has let the phone in hears it.

| Field | Holds |
|---|---|
| `lacks` | For what no service is set up on the phone: chats, photos, hearing, speaking, quick decisions, search by meaning. Always the whole list |
| `ownVoice` | Whether the phone itself hears or speaks. It takes no word out of `lacks` |
| `language` | The language of the person: the setting, else that of the phone |

| Case | Then |
|---|---|
| The list of models of a server with a job has not loaded, or the list came empty, or a computer is being asked which services it shares | `lacks` is left out, because the phone does not know |
| A service does not answer, has no credit or refuses its key | It is there, so nothing is lacking |
| The computer answers with its own AI | That is no service, so the word stays |
| A service was added at a computer and is shared with the phone | It counts, so the word goes |
| Another computer is off | What it shared last counts. The phone keeps that with the pairing |
| Another computer is off, and the phone has not kept what it shared | `lacks` is left out for 7 days from when it was last heard. After that it does not count |
| It is not known whether the chat model reads photos | Photos are not lacking |
| A server without a job could do it | It counts when its list is known. Nobody waits for that list |
| The line broke before the computer had it | The next greeting brings it |

Caboose searches by meaning, and on iPhone makes quick decisions, only at the server of the chats, and searches at no paid service. So only that server counts for these. The rule is `PhoneLacks` on both phones, held by `computer/lacks.json`.

## What never happens

| Never | Instead |
|---|---|
| Chats, memory or permissions that live on the computer | They live on the phone. The computer gets one request or one task at a time |
| A chat window at the computer | The phone is where you talk to Caboose |
| A terminal, or commands of any kind from the phone | Fixed jobs, such as smaller photos or a joined PDF |
| Moving money on the website of a bank | Reading there, when somebody added it at the computer. Your bank's own app for the rest |
| The last step of an order, or any payment | A full basket and its sum. The person places the order |
| The computer asks the phone for chats, memory, contacts, position or health data | There is no such call. It gets what a question holds, as any server does, and a task that needs a tool of the phone runs on the phone |
| A key, a password or a sign-in that is copied without a question | **Copy it**, or the task runs when the phone wakes up |
| An account with us, or a copy of the chats anywhere | |

## What it does not protect against

- Whoever unlocks the phone, or uses the same account at the computer, can do what that person can do there.
- Results that wait at the computer have no second lock. Somebody who uses the same account there could read them.
- Without a locked disk, a thief can read what is on a stolen computer. The phone has a page that helps to disconnect it and to end what was signed in there.

## The order of the work

Most steps are built for both phones against a pretend computer first, a program for developers.

| Step | What |
|---|---|
| 1 | The contract and the pretend computer |
| 2 | Connect, see the computer in Settings, disconnect. Then ask it |
| 3 | The real line between a phone and a computer. A phone calls the computer at its address in the home network, or in a tunnel of the person, see [Away from home](#away-from-home). Shipped builds include this line with no relay |
| 4 | The square, AI services, an answer that is kept although you left, cards and the record |
| 5 | Folders, any other file, small jobs, websites |
| 6 | Tasks while the phone sleeps, then mail and calendar for them. How late runs start today is measured before |
| 7 | A lost computer, a second computer, and services used through the phone without a copy of the key |

Steps that do not need each other can go on side by side.

Later, and not in the first version: full use of the computer, a small computer of its own for the AI (see [Agent's computer](agent-computer.md)), and notices that arrive the moment something happens.

## Still open

| Question | Why it matters |
|---|---|
| Can "always" cover one deed at one website or folder? | Today a permission is for a tool |
| Is there a relay for the way from outside without a tunnel, and whose? | A relay sees locked bytes only, but learns which addresses talk, when and how much |
| Which web address does the square lead to? | The camera app opens it, and it helps a person who does not have the app yet |
| Are three words enough, and from which list? | They guard against somebody in the middle |
| When do the phone apps speak German? | They speak only English today |
