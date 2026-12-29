---
type: Architecture
title: Folders
description: How a folder finds its mails, what belongs to it, how each entry is checked against its sentence, and what is asked of the model.
status: stable
tags: [folders, mail, android, ios]
---

# Folders

The [plan](../design/dossiers.md) has several steps. This page is what is built: all of them on Android, and all of them on iPhone too, without a paper from a bill and the Drive. [Folders](../usage/folders.md) says how it works for the user. The code on Android is in `folders/`, the page in `ui/FolderPage.kt`, with `ui/TripPage.kt` for a trip, and the card in `ui/FolderCard.kt`. The iPhone has its parts in `Folders/` and `UI/`, with the same rules and, for what is there, the same words for the model. [On iPhone](#on-iphone) says what differs.

## From a sentence to a page

1. The tool `folder` with the action `start` takes a name and up to four search words. Only a chat may call it, not a scheduled run.
2. `FolderWork.find` searches up to 20 mails for each word and looks at the 40 newest. The model sorts them by the first 500 characters each. A second search takes the numbers found that way, however old the mails are, up to the 200 newest for each number. A third takes the senders, up to 50 mails for each term, from 7 days before the oldest mail of the matter. Of the mails that a number finds, only those stay that hold it as a whole number, and one with fewer than five letters and digits finds 20 mails, not 200. A folder from before this rule gets the mails with its numbers at its next look. That search is asked for once a day, on three days at most (`FolderTold.backTries`), and when it fails the look for new mails goes on. The mails it brings are marked `FolderMail.OLD`: they are read like all others, but are no news, give no notice of a change, and do not make a trip of a folder whose journey is over. Where there were more than 200, the row **Is a mail missing?** says so (`FolderTold.backMore`).
3. The result is a folder in the state `offer` and a card in the chat. The answer to `start` holds the number of mails and none of their text. The message of the card holds only the id and the time of the folder.
4. **Keep this folder** is the consent. Only then are the mails read in full. An offer that nobody kept is deleted after a day, at the next start of the app.

Before an offer is made, `FolderFit.twin` holds the mails against the folders there are. A number in common makes it the same matter. Where one side has no number, more than half of the mails have to be the same. Then the card is that of the folder there is. The name counts only when no search could be made or nothing was found.

**Keep track of this** leads to the same card without the chat model:

| From | How |
|---|---|
| A mail | The mail is the known one. The model names the matter and its number, and a number counts only when it stands in the mail. A second search goes as above, from 180 days before. A mail with a failed sender check only waits, and no model reads it |
| A chat | The model names the matter and up to four search words from the whole chat, then step 2. Only lines of the person can become entries |
| The line under an answer | As from a mail, with what the person said in the chat |

### The line under an answer

`FolderOffers.think` runs after an answer in a saved chat is stored, also after one in Live, while nobody waits. It reads from the kept turns which mails the chat found and opened, and fetches the last 12 of them again. Nothing of it is in the prompt.

| Step | Rule (`FolderOffer`) |
|---|---|
| What is in common | A number of five signs or more from a subject, by the same sender. Else a thread. Else the sender, when the subjects name at most one number |
| Enough of it | Two mails, or three for a sender alone, with three days between the first and the last. One was opened in this chat, and the last answer was about one of them |
| Not counted | Own mails, newsletters (the order look in Your shopping reads them too, the model decides), a failed sender check, and mails that talk to an assistant |
| Nothing new | No folder has one of the mails or the number, whatever its state, and the matter was never offered before |
| Does it go on | The decision model says yes with 0.6 or more. When there is none, two of the mails have to be opened for two messages, and a sender alone is not enough. When it does not answer, there is no line |

What was offered is kept as hashes of the Message-IDs and the number in the preferences `folder_offers`, from the moment the line is there. So it comes once, whatever the person does with it. The line stands under the newest answer only, also after a restart, and goes with the next message.

## In any chat

`folder` has one fixed text and seven actions: `read`, `add`, `change`, `remove`, `note`, `start` and `undo`. Its descriptions and schema are fixed and name no folder, so the [prompt prefix](context-engine.md) stays the same. Both `folder` and `calendar_add` carry fixed routing text: requests to add something to a folder or a trip go to `folder`, and `calendar_add` is used as well only when the user names the calendar. `folder` is in the group `Email` while a mailbox can be read. Once there is a folder, each new chat carries it from its first turn, also without a mailbox. A chat that began before that gets it once. A temporary chat never does. When a model calls `start` for a folder that is already kept, the newest message of the person is read as a note first, because models choose `start` now and then for "I called them".

`FolderAsk.pick` takes a whole name, the label from the list (the name with open or closed and the day of its last mail, such as `Laptop repair (open), last mail 5 January 2027`), an old id such as `f3`, or a number that is in the folder, and in a folder chat (`about` only) deictic words such as "this trip" or "this folder" pick the active folder directly. A folder card in the chat, also one from a read result, never attaches the chat to a folder. An empty name lists the folders, even when there is only one. Anything else gives the model the real names and labels, to call again with a label or to ask the person. No part of a name is guessed from. A fence key is `folder-<id>`, so two folders with one name never share one; the model picks by label, never by that key.

- `read` looks for new mails first when that is due, for at most eight seconds. It gives the entries with their source (`m<id>` or `e<id>`) and marks, inside the fence for mails. Whether a mailbox could be reached, and how many mails wait, stands outside of it. In a small window the sentences go first, then the oldest entries. With search words it also gives lines of the copied mails, without lines that talk to an assistant. It works on closed folders.
- `add` takes up to five mail ids from `email_search` (`mail`), or a chat file/Library document (`paper`), adds them to the kept folder without an approval prompt, reads them (marking "reading when your server answers" if offline), and shows a receipt card with **Undo** and, for a dated booking or event with time, **Add to calendar**.
- `change` picks an entry by `entry` id (or fallback against the person's message) and updates its time, day, words or value from the user's own message in the chat (`words`), never from a value synthesized inside the call, preserving `was` and `fix = mine`. Shows a receipt with old/new values and **Undo**.
- `remove` takes out an entry (`entry`) or a mail/paper (`mail`) without an approval prompt, showing a receipt with **Undo**.
- `note` takes the words from the message of the person in the chat, never from the call, accepting plans (`type`, `words`, `day`/`value`, `at`/`address`) and paid expenses (`kind: money`, `label: paid`, `merchant`, `amount`, `paidWith`, `day`) in addition to steps, deadlines, appointments, numbers and people. The card lists what was noted with **Undo**.
- `undo` reverses the newest receipt or note card of the chat whose entries or mails are still there, replacing the tool result in the kept turn so replay stays accurate without changing the prefix.

### The card in a message

`FolderTail` adds the card of a folder to the [tail](context-engine.md) of the newest message, so the answer needs no call, also from a model without tools.

| Which folder | How |
|---|---|
| The one the chat is about | The **Message** box on the page begins a question of the folder, a chat whose `folder` column names it and that shows in the folder's Work, not in Chats (see [Questions fold into Work](../design/folder-work.md)). The preferences `folder_chats` keep the card by chat. Like `folder_offers`, they are in no backup |
| One that the message names | A number with four digits or more, or the whole name that the person sees, when it [is meant](#which-folder-is-meant). Two at most |
| One whose sender it names | Only when one open folder has that sender |
| One whose card is in the chat | Only after a change |

- `FolderAsk.card` holds whose turn it is, the two sentences, numbers, the last change, the newest entry and then the other entries that hold now, such as a price, in 1,200 characters, or 600 in a window up to 8,192 tokens. A line that does not fit is left out whole. Entries that are not sure are only counted.
- In a chat that has the tool, the card says that it is only a part of the folder, and that the model reads the folder before it says that something was not found.
- The card is inside the fence for mails. When the mailboxes were last searched, and what to do with the card, stand outside of it.
- Codes are blanked before it is sent, so the message has the same bytes when it is replayed.
- It is sent again only when the last card of the folder that the model still sees is another one. The time of the last search alone is no change.
- A folder that is meant or that the chat is about is looked at first when that is due and a new mail can matter, for eight seconds at most, or three in Live. The line says where: "Looking for new mails in Lisbon".
- The page and the card of a folder about health begin with `HealthFacts`: each medicine with its strength and how many a day, what the person said and the papers say about an allergy, word for word, and the diagnoses, each with its source and with NOT CONFIRMED where the person has not checked it. Without a word about an allergy it says that nothing in here tells either way. In a small window the quoted sentences go first, then whole lines with a mark. Shared cases are in `health-facts.json`.
- A question about one's own health seldom names a folder. While an open folder about the user's own health holds something, the tail of the first message of a chat that has the tool says that medicines, allergies, diagnoses and appointments are there (`HealthFacts.hint`). It goes out once and not beside the folder's own card. The hint alone is not enough, as many questions do not show that an allergy matters. So in every window the decision model says for each message whether it is about the user's own health, or whether they can have a certain food, drink or medicine (`own_health` in `Sensor`, yes from p 0.6). A small decision model says yes for the health of anybody, and with the card there a chat gave the user's own allergies to a friend. So a second question in the same request asks whether it is about somebody else (`other_health`), and the card comes only when the first is likelier. Where it does not answer, a few words count (`HealthFacts.asked`), and a medicine of the folder in the message always counts (`HealthFacts.names`). Then the card of the folder comes with the message, twice as long as other cards. Between 32k and 128k tokens, where the built-in tools can leave no room for the folder tool, this card is all that the chat gets.
- A question about a friend does not name the folder Your people either. A message that has a name of it as a name, with a capital and not only because a sentence begins, brings the lines of those people alone (`FolderAsk.named`), and nobody else's. "Will it rain" and "in May" name nobody, and a family name alone counts only after a title, since Koch and Keller are German words. For all else, such as "my niece", the first message of a chat says once that the folder is there (`People.hint`).
- When a chat is opened for a folder (`about`), `FolderTail` appends one fixed tail line naming the folder (`The user is in a chat about this folder. This trip, this folder and here mean it.`) to the newest user message only so the system prompt prefix stays byte-stable across turns. The line gives no id: the `folder` tool takes the folder of the chat when the call names none, or a name that fits no folder, so the model never has to name it.
- A temporary chat, a scheduled run and a chat with the tool switched off never get one.
- When the message came with a picture, one more line tells the model to put it into the folder first when it belongs there, such as a boarding pass (`ChatPictures.TAIL`), and to say that the folder has it only after that.

### Which folder is meant

"Lisbon" may be the trip, a vase, a street, a dish or a friend. So a name in a message is only a hint, and two closed questions go to the decision model in the one request that [asks about the tools](context-engine.md), for three folders at most (`FolderMeant`): whether the message is about the matter, with its name, kind and days, and whether a mail of today could change the answer.

| The decision model says | The card goes to the model | New mails are looked for first | The folder's card stands under the answer |
|---|---|---|---|
| It is meant, and a mail can matter | Yes | Yes | Yes |
| It is meant, and no mail matters, such as "Remember for Lisbon ..." | Yes | No | Yes |
| It is not meant | Only a change of a card that the chat has | No | No |
| Nothing: there is none, it was late, or the name stands only in a file | Yes | No | No |

- A number of the folder needs no question whether it is meant. Of a number, and in a chat that was begun about the folder, only the second question is asked. Without an answer new mails are looked for. Only in a chat that was begun about the folder a message with a picture or file of its own does not wait, as it most likely asks about that. In Live only a name is asked about, as its question is a request of its own there.
- A renamed folder is not found by its old name in a message.
- Your health is meant by its name and by its own question, as [above](#the-card-in-a-message).
- The model has the `folder` tool in every case, and a call of it brings the folder's card under the answer. A wrong no costs a step and not the answer.
- What was said is kept by chat with a hash of the message, so a second try asks nothing again. Shared cases are under `hints` in `folders.json`.

Measured with 80 invented messages in English and German, half of them about the folder, once with each of three decision models. The words were chosen with the first 40 messages, the limits with all of them.

| | Larger models: `decision`, `clef-flash` | Small model: `d1-omni-2b` |
|---|---|---|
| Meant, and seen as meant from p 0.25 | 80 of 80 | 39 of 40 |
| Not meant, and seen as meant | 14 of 80 | 22 of 40 |
| A mail matters, and seen so from p 0.25 | 30 of 30 | 15 of 15 |
| Not meant, and would still wait for mails | 2 of 80 | 9 of 40 |

The first limit is low because a wrong no takes the card away, and a wrong yes mostly adds some lines that the model can leave aside. At 0.3 four of the 120 that meant the folder were lost, at 0.25 one. The two questions alone took about 0.6 seconds. They go along with the question about the tools. Where that one is not asked, as in Live or in a chat that has all tools, they are a request of their own, three seconds at most.

A picture in a chat has no name. So `add` with a paper that is no attached file and no document of the Library means the picture of one of the last three messages of the person, whatever the model calls it. `start` puts the picture of the newest message into the folder that is there already. For a new folder the card says that the picture goes in too, and **Keep this folder** puts it in.

### In Live

The card and the tool are the same. What was noted stands on the Live screen with **Undo**. Picking mails needs a screen, so `start` says that the card is in the chat, and the screen leads there.

### What the person says in a chat

The model returns entries from the message, and `FolderRead.told` keeps only what agrees with it. Nothing is marked as doubtful, since there is nothing to look at but the person's own words:

- A weekday is the next one after the message. The same weekday as today says nothing for sure. "Today", "tomorrow" and "the day after tomorrow" are known in the same 13 languages as months.
- A day that does not agree is left out. The entry stays in the person's own words without it, and the chat model is told to ask for the date.
- A number, amount or name that does not agree is dropped.
- `done` is an event that ends the person's step. The page then waits for the others.

Such an entry has the source `said`, the id and time of the message, and `fix` set to `mine`. So it follows the table under [What the person says](#what-the-person-says).

## Looking again

`FolderDesk.look` runs when the page comes to the front and when the person asks. `FolderWork.due` lets one through every five minutes, and none for a closed folder. `FolderWork.look` searches since two days before the last look, by whole days: for each number, and for mail from and to each known sender. What is already known by its Message-ID is left out. The person's own answers in the threads of the folder come in the same look, from all mail or, where a mailbox has no such folder, from sent mail (`MailTalk.answers`). The rest goes through the table below together with the mails that wait, since a new mail can bring in its thread. The model is asked only about mails that end at the last row.

- A mail that the model called something else is kept by its id alone, without words, so it is asked about once.
- A look that finds nothing asks the model nothing. The sentences are written anew only when an entry changed.
- `checkedAt` moves only when every mailbox answered. So the time on the page is true, and the next look covers the gap.
- What the person decides is written at once, also while a look is running. Both read the tables again under one lock, which is never held during a request.

`seenAt` is the time of the newest thing the person had on the page. Mails with a later `news` are counted on the row and listed on the page. The page keeps the value it began with until it is left. Before the first visit nothing counts as new.

## In the background

`FolderWatch.pass` looks after all open folders. There is one poller: the [mail job](email.md#sync), which runs `MailWatch.pass` and then this. So does a push from an IDLE connection. `MailHub.job` plans the job while a mailbox is watched or a folder is open, and cancels it otherwise. The yes to the card covers the mailbox as far as the folder needs it, so the switch **Watch for new mail** does not stop it. **Read** does.

1. Each mailbox gives a mark, the `UIDVALIDITY` and `UIDNEXT` of all mail. `folder_watch` keeps the mark and since when it has been so.
2. A folder is searched only when a mark changed since its last look. Otherwise only `checkedAt` moves, and no server is asked.
3. Mails that could not be read before are tried again: for an hour with each pass, then once an hour.
4. What is due is said, and the next alarm is set.

One mail can never take the reading down. While the phone works on the answer for some mails, they carry the mark `reading`. An error of the app in them gives them the note `unreadable`: they count as read, nothing in the folder comes from them, and their page says so and points to the mail app. A mail that still carries the mark at the next reading took the app down with it, and gets the same note without being read again. A paper row is marked before it is read. On Android the mark also sets `lookedAt` to `-1`, and each cut-off reading counts down to `-3`; a row in `-2..-1` that no reading of this process holds is tried again at the next pass, in health folders too, and after three tries it stays without words as on main. A cancelled reading takes the mark back and does not count as a try. On iPhone the look checks the fresh row before it writes and drops a late look when the row was looked at or read as a paper meanwhile. A fault of the server is no error of the app: those mails lose the mark and are tried again.

`FolderDesk` does the work, so the page and the job never read one folder at the same time. `FolderWatch.watch` follows the table of folders while the app runs and keeps the job, the alarm and the notices in line. It also runs after a restart, an update and a restore.

### A look that stopped

`FolderTold.stop` keeps what stopped the last look of a folder, how often, and since when (`LookStop`, the same rule on both phones, cases under `stopCases` in `folder-shelf.json`). It ends when a look goes through. What stopped at the mailbox ends only with a look at the mailbox. Reading goes on where it stopped: found mails that are not read yet are still marked so, and a mailbox keeps how far its search came.

| What | Tried again | Asks the person |
|---|---|---|
| The app was closed | The mails that were not read are read next time. Nothing is noted | No |
| No network | At once when there is one. It counts as no try | No |
| The server or the mailbox does not answer, a limit, another fault | When the app is opened, unless the last try was less than a minute ago, and with each round. A server also when it answers again | After 3 tries over at least a day. Tries less than 3 hours apart are one, another fault begins a new count, and so does a clock that was set back |
| The server refuses the key, or a service ended the sign-in | The same | At once |
| A mailbox wants a sign-in | When it is signed in. Until then nothing is tried | At once |

`goOn` (`FolderWatch`, `FolderDesk.swift`) does this and never wakes the phone. `wake` lets it begin at most once a minute: what is asked meanwhile, by a network that comes and goes, is one more run (`OnceIn`). It does not run beside the usual round. When a folder is stopped by the server or by a mailbox, the others that wait for the same are noted and not tried, so opening the app with 30 of them costs one try.

A fault of a mailbox or the server is not one of a folder. `FolderShelfRules.faults` gives each once, from the folders that are open and not locked, and with how the mailboxes are at this moment. The folder keeps which mailboxes did not answer, and only those silent at every try are named. When the person has one mailbox it needs no name. When a look at all mailboxes went through since, a mailbox that did not answer one folder is a fault of that folder alone.

## Reminders

`FolderRemind` is pure: the entries, what was said before and the time give what is due, in which words, and when the next thing comes. `FolderCare` adds the rules around it, and `FolderWatch` shows the notice. The cases are under `reminders` in `folders.json`.

A day that the card of a [letter](letters.md#reminders) reminds of is left out, so a letter that was kept in the folder is announced once.

| Kind | From | Until |
|---|---|---|
| The person's step with a last day | 09:00 on the day before, and 09:00 on the last day | The day is over |
| A booking that was moved or cancelled, or a connection that got short | When the mail was read, if the page was not opened since | The booking begins |
| Silence, while the others still [owe something](#what-the-others-owe) | 09:00 on the day after each current promised day, also when a next step has a day. Without one that is still ahead, seven days after the last word. Again seven days after the first notice | Anything new comes, or the person says **Not needed** |
| A changed day or amount, a new step of the person | When the mail was read, if the page was not opened since | The day is over |

An appointment and a booking are not in this table. `Ahead` works out their [two notices](../design/on-the-ball.md#two-notices) from `MomentCard`, for the whole phone and not for one folder. The cases are in `ahead.json`.

| | Android | iPhone |
|---|---|---|
| The one place that plans | `AheadWatch.run`: posts, takes back and sets one alarm for the next look | `AheadBell`: `planned` for what comes, `stand` for what is on the screen |
| Runs when | A folder or a setting changes, its alarm rings, the phone starts, the app is updated, the clock, the time zone or the permission for exact alarms changes | The same changes while the app runs, and each start |
| What was said or swiped away | Preferences `ahead`, on this phone only | Defaults `ahead`, on this phone only |

Both remember the moments by kind, role and minute: `said` by the time to go, `named` by an evening notice that rang, `told` by a notice of the morning, and `gone`, which is not said any more because it was swiped away or had begun before anything was said. So the evening rings again only for what is new, and the night is quiet only for what was named.


- `AheadAsk` finds the [one question](../design/on-the-ball.md#one-question) of a card: a rental end, two times, two places or no time. The cases are in `ahead-ask.json`. It is worked out from the entries each time, so nothing remembers that it was asked: an answer is a correction, and a corrected entry is not asked about.
- `AheadLook` reads the folder's mails about a booking before that, within 48 hours. `FolderTold.looked` keeps the newest mail it has read for each entry, so the same mails are not read twice. After a server fault nothing is kept, and the next pass tries again.
- `Closing` keeps **Picked up** and the like as a `FolderEntry` of the kind `closed`, with the entries it closes in `plan`. No column is new. `FolderState` leaves it out, so it is in no timeline, count, prompt or PDF.
- The keys `booking:`, `appointment:` and `trip:eve:` in `folders.told` are from older versions. One said today stands for the evening notice of today.
- Only entries that are sure count. A mail that waits sets off nothing, but one from a known sender holds back the silence, because it may be the answer.
- A booking is named with its times in the clock of the place. The name of that clock is added when the phone shows another one. A single booking counts too, also when it makes no trip.
- A change of a booking that begins within 24 hours may speak up once more on the same day, with a sound. `FolderTold.more` keeps that day.
- A folder's own notice is one a day otherwise. What falls on the same day is in it. What comes later goes into the notice while it is still out, without a sound, or waits for the next morning. What the person moved to the evening with **Later** comes beside it, at 18:00. When the gathered morning notice names its turn, only those rows are marked said there, and with a turn its change that says the same; a change with words of its own, such as a fee, or any other notice the folder has comes on its own, also that day.
- The quiet hours are those of replies to messages, 22:00 to 07:00.
- A silence, a bill before its day and a medicine before the day to order it never ring (`Nudge.rings`). They count to [what can wait](scheduling.md#your-turn-and-morning-notices). After a look at every mailbox in the same pass, and when all mails of the others are read, `FolderCare.prepare` writes the mail that asks for news, once, so that it is ready on the page.
- An alarm starts an expedited job that looks first. Before Android 12 such a job may wait, so what needs no mailbox is said at once.
- The public version of the notice has neither the name of the folder nor the words.

`folders.told` holds the memory of it as JSON (`FolderTold`): what was said, what was put off, what the open notice says, the switch, the follow-up mail and the reply drafts for steps. So it goes with the folder, also into a backup that is locked.

`Place.Folder` has a part `at`, so a link leads to the next step, the silence, the news or one entry.

## What the others owe

The next step alone cannot say whether somebody has to answer. Whoever checked in for a flight did their part, and the page then says "Wait for" the airline, which answers nothing. And many real waits have no step, because a mail only says "we will let you know".

| Part | How |
|---|---|
| The question | `FolderOwed`: after a folder was read, the decision model says what is still to come from the others: money, an answer, something else, or nothing. It sees the last eight mails, what the person said, and as today the day of the last word. It is asked once for each newest mail, and once more when the person said something, such as **Done**. The answer is kept in `FolderTold.owed` |
| Nothing is owed | No silence, unless the person told of the wait, wrote it or confirmed it. The page, the shelf and a chat then name no turn either, so no "Wait for" the airline. A day of the others that is still ahead stays |
| An advert after a wait | With the same question the decision model says for each mail whether it is an advert. `Owed.since` is the last mail that is none, and the seven days and "No news since" count from it |
| Something is owed | The silence comes also with no step and no promise, seven days after the last word |
| No answer, or no decision model | As the steps and promises say |
| A folder read before this question existed | With a step of the others or a promise it is asked about. With neither it is asked about too, when its last mail is at most a year old, and when something is owed it gets a day of its own, `Owed.from`: the first one that no other folder has. So an update brings no pile of cards, and no wait is lost. The same holds for a new folder whose mails are older than 60 days |
| The person's own mail | "Could you send me a quote?" was read as a step of the person. The decision model says whether the sentence asks the others for something; then the step is theirs |
| **Not needed** | `FolderTold.unneeded` keeps the time of the last word. What came up to then is not waited for any more, and only later mails go to the question. So it comes back when they owe something new, and not for an advert. **Undo** puts the old time back |

The cases are in `folder-owed.json`, for both phones.

## The follow-up mail

The number of the matter in that mail also has to look like a number, see `NumberShape`: an age range such as "27-64 J.", a day or a price is not one. A short one that may be either, such as "B 417", counts when the subject of a mail names it. A number that the person wrote or confirmed always counts.

`FolderCare.draft` asks for it when a silence is due, and keeps it until the facts change. `FolderFollow.facts` gives the model the current entries with their sentences, which show the language, inside the fence for mails. Steps of the person are left out, since they are done.

- `FolderFollow.taken` drops a text with a day, number or amount that no entry has, with a link or address, or with a gap to fill in. It is asked for twice. After that the notice names no mail, and the page offers to write one.
- It goes to the newest mail from an address that the person answered, else from one whose mail they kept. Never to one that a rule let in, that waits or that failed the check.
- `FolderCare.call` makes the call of `email.send` or `email.draft`, with the mail it answers found by its Message-ID. The question is the one of every mail. The follow-up sheet keeps the usual gate and has no **Always**, and no other way out.
- The sent mail is put in the folder with its Message-ID, so the next look knows it.

## Reply from a mail

A `todo` that the person does by writing back carries `reply = true` and up to four `options`, each with short words in the person's language and the sentence of the mail it comes from (`quote`). The reading asks for both in the same request, so no second model call is made. The app then checks without a model: the step must be a sure step of the person, a paper has no thread and stays a plain step, each option's `quote` must stand in the mail, and with fewer than two options left there are none. A step marked **Compare** or **New. Check it**, taken out, or a question to somebody else is no reply. A question without choices still has `reply = true`, with only the box for the person's words.

The reply row is kind `folder_reply`, with the same group and order as a folder step, button **Reply** and menu **Done**, **Later**, **Open the folder**. Its sheet has three parts on one page: choose an option or write something else (both together are allowed), read the editable draft, and send it. The draft request (`FolderReply.ASK`) gets the mail being answered and the last two mails of its thread inside the fence for mails, the chosen option with its quote, and the person's words. It writes in the language and tone of the thread and uses no tools. The draft is checked like a follow-up mail (`FolderReply.taken`): a day, number or amount that neither the thread nor the person's words hold, a link, an address that is not in the thread, or a gap to fill in; it is asked once more, and a second failure leaves the box empty with "Your server wrote nothing that agrees with this mail. Write it yourself or try again." The draft is kept in `FolderTold.replies` until the step or the choice changes.

| Decision | Rule |
|---|---|
| Recipient | The sender of the mail that asked. Reply-To on another domain is never followed, and nobody in Cc is added; the person can add recipients in To before sending |
| Mailbox | The one that received the mail. Another mailbox is refused by the mail tool |
| Thread | `reply_to_id` of that mail, so `In-Reply-To` and `References` are set |
| Send | Through `email.send`; the sheet shows From, To, Subject and the whole text and is the one ask; **Always for this tool** and auto mode apply |
| Nothing can send | With Send off the sheet offers Save as draft in that mailbox, Open in mail app and Copy, with "Sending is off for this mailbox. Turn it on in Connections."; a signed-out or gone mailbox offers Open in mail app and Copy; with no mail app, Copy |
| After sending | `FolderCare.replySent` puts the sent mail in the folder with its Message-ID and records a `done` event (`quote` `Answered`) for that step. The step leaves the folder cards and Timetable, and the turn passes with "You answered. Wait for ...". A reply only answers the step whose mail it answers, not another open step |

An own mail in the thread ends a step only when it was sent through the reply sheet for that step, or when `FolderWork.read` asks the decision model (`FolderRead.ANSWERED_STEP`) and it confirms at 0.6 or more that the mail actually completes or answers the step (not just thanking, acknowledging or saying the person will look into it later). Without an answer from the decision model the step stays open. The confirmation is kept as a `done` event with `source` `mail`, the sent mail's id, `quote` `Answered` and `Done: <words>`, so moving or removing that mail moves or reopens the step. A Done on a card ends only the step with those words; a Done said in a chat still ends what the person says is done.

## What belongs

`FolderFit.place` decides, and the first line that fits counts. The model's word is used only where no number and no thread says more.

| The mail | Where it goes |
|---|---|
| It is in a thread that the person took out whole | Out |
| The person sent it | In, when it has the number or is in the thread. Otherwise out |
| The provider's check failed (DMARC, or SPF and DKIM) | Not sure about |
| Its sender is new to the folder | Not sure about, also with the right number |
| It has the number, or is in the thread | In |
| It has the number of another folder | Out |
| It has a different number | Not sure about, and once when its sender is in two folders, as below. Out when it is of a private person and says nothing of the matter |
| A newsletter, or the model says no | Out |
| Its sender is in another open folder too | Not sure about, once: in the folder that fits better. The other ones wait for the answer without a word |
| The model says yes or unsure | In, not sure about |

A sender is a domain, or the whole address where anybody can have one, such as `gmail.com`. At the start the sender of most fitting mails is the known one. A passed check proves nothing about the content, so only a fail is used. What the person decided is never changed by a rule.

A mail that is lost without a word is worse than a question too many, so a no is checked:

- The model sees the name of the folder, the newest eight mails in it and the first 500 characters of each new one. It is told that a sender proves little, and that a calendar invitation is about its own title. A mail with no subject and no words is not judged: it waits.
- Where another open folder has the sender, the mail has the number of this one, or a private person names any number in it, a no needs a second opinion. The decision model is asked whether the mail could be about the matter (`FolderRead.COULD`), and only below 0.3 is it out. Without a decision model, the small chat model answers with one word. No answer keeps the mail waiting, and so does a mail with no text, such as a scan.
- A private person is one with an address where anybody can have one, or with their own name in the address and the domain (`FolderFit.person`).
- The dots, a `+` part and `googlemail.com` of a Gmail address say nothing when two senders are compared (`FolderFit.sender`). A mailbox is searched for the address as it was written (`FolderFit.written`), since a mail server does not find `lena.muster@gmail.com` by `lenamuster@gmail.com`. One with a `+` part is searched without it too.

A mail that another folder asks about is kept as `out` with the reason `two`. When that folder says no, is closed or is deleted, the next look places it anew. Mails that waited since before this rule are placed the same way at the next look. They are no news. Bills, Your health, Your people and shopping never keep a question from another folder. Shared cases are in `folder-fit.json`.

## Entries are the truth

The model is asked for a `todo` and a `promise`, which the app keeps as a step and a deadline. On a real model the word deadline also took what the person had to do, and then nobody had the next turn. The instruction has a short example of another matter for the same reason. A question that a mail asks the owner, including one phrased with "we" or "us" such as asking to be told or confirmed, is always the owner's todo. A mail that asks the owner to come, attend or be somewhere on a day is also their todo with label `visit` and that day as `last_day`, beside its appointment. The appointment keeps `at`, `address` and `town` only when they stand in the mail, and a visit step needs an appointment of the same mail on its day, which gives it that day and place. A promise keeps label `travel` or `stay` when the others say that they book or send the travel or the room. After a reading, every step it put on the other side is checked once with the decision model (`FolderRead.OWNER`), whose list includes coming to a place or attending: at 0.6 or more that step is the owner's. With no answer the reading's `who` stands.

A newer step of the person takes the place of an older step of theirs only when it is the same task. The reading asks the decision model (`FolderRead.SAME`) whether two steps ask for the same thing; without an answer both stay open. A step of the other side takes the place of a step of the person, or the other way round, only when it is the same task. A step of the person also gives way to a later step of the other side when the person said **Done** since. Being newer alone is never enough. Appointments and deadlines follow the same rule, with code first: entries of the same kind, day, time and words are the same, settled without a question. When a mail or paper is read, each new appointment or deadline is held against every current entry of the same kind before the lock and before storing, and the decision model (`FolderRead.MOVED`) is asked whether the newer one is the same, told again or moved to another day or time. Without an answer both stay. A moved appointment or deadline shows its old day as a moved step does: the old row is struck through with **Now:** the day of the entry that holds after any chain, and a new row under **Since you last looked** has the old day struck through under it. A correction that changes an entry's words, value or kind drops its kept answers and the links that rest on them, and it is asked again only at the next read. A person's edit is stored and settled at once with the kept answers and makes no decision call. A step that the person set with **Not right** or added does not take the place of an older step of theirs unless it asks for the same words. A step they said in a chat keeps its precedence. So editing one open step changes only that entry, and an older open step of the folder stays current and in the folder. Every open step of a folder, the person's first and then the others, is its own card on the folder page with its own **Done**, and for a question from a mail **Reply**; every open person step is a row in **Your turn** on the Timetable, soonest first. **Where it stands** names the number of open steps when there are several.

The model reads the mails and returns entries: event, deadline, appointment, step, number, person, money or [booking](#trips), each with a sentence copied from its mail. `FolderCheck` holds each one against that sentence, without a model:

- The sentence stands in the mail. Spaces, line breaks, soft hyphens, hyphens and dashes do not count, and curly and low quotation marks count as straight ones (`FolderCheck.plain`), so a sentence that a paper breaks over two lines, or a word broken at the end of a line, is found all the same.
- A date is named in it, with the right weekday. `FolderDates` knows the names of months and days in 13 languages. A date that can be read two ways, such as 03.04., counts as doubtful, unless a full date elsewhere on the same paper (09.02.2027) settles whether the day or the month comes first. Dotted dates stay day first even when a full date elsewhere uses slashes month first.
- A mail of the person is read together with the mails that it answers, the newest two of the folder (`FolderRead.answered`), because "the 27th suits me" does not name its month. No entry is taken from them. The date is sure when the sentence picks exactly one day of all these offers (`FolderCheck.picked`, cases in `folder-answers.json`). A day without a year is the next one after its offer was written. The time is that of the newest offer of the day, and is left open when the day was offered at two times.
- A number is there sign by sign, and not as part of a longer one. An amount has the same value.
- The words hold no number that the sentence lacks.

When the words of a sentence stand in its paper in their order, with other lines between them (`FolderCheck.scattered`), the reading went across the columns of the paper. Such an entry keeps **Compare**, but its row says nothing: the page says once for the paper "Caboose read the columns of Terms.pdf out of order, so it could not check 2 entries against it." with **Open the paper**, and the paper says why the sentence is not marked. Papers read since the reading follows columns (see [Documents](documents.md)) rarely have this.

### The day of a calendar mail

An invitation, an answer to one or a cancellation ("Accepted: Tom visiting @ Tue 9 Feb 2027 - Fri 12 Feb 2027") has the day of the event in its calendar file and in its subject, and often nowhere in its words. The day on which it was sent is never that of the event. `Invites` reads it without a model, and it stands in front of what the model read in that mail:

| Step | Rule |
|---|---|
| 1. The file | `MailData` keeps the title, days and number of an invitation, answer or cancellation beside the bookings of the mail. A repeating event gives its next day. Outlook writes whole days as midnight to midnight |
| 2. The subject | What stands after the last " @ ", with English or German words in front, as Google writes them. A weekday that does not fit the date makes it no day. A time in the clock of another country, "9pm (EST)", becomes that of the phone, and of a clock that the app does not know only the day stays |
| 3. The model | Reads the mail as any other when both say nothing |

The entry is an appointment with its first day in `value` and the last one in `due`. An update takes the place of the event before it, by its number or by its title. A cancelled event leaves no day. An answer that says no adds nothing. A mail about one date of a series changes only that date.

An entry of the model goes only when it says the title of the event and nothing else, with no other day: "Tom is visiting" beside "Tom visiting". "Send Tom the address" and "Tom's train arrives" stay, and one word in common is no match. An appointment that has only the day of the mail, which no sentence gives, keeps its words and loses that day. Mails read before this rule get their day at the next look (`Invites.late`). The cases are in `invites.json`, for both apps.

"Where it stands" gives a thing no day but its own. The day on which a mail came counts only for what has no day of its own, and never for a calendar mail. A sentence of the model that sets the visit on the day of a mail, or on the day of another entry, is not taken (`FolderState.holds`), and the app's own words stand. Those say "Mail of 11 January" where only the day of the mail is known.

### Only numbers of the person's own matter

A number entry is one the person would call or write about for this matter: their booking, order, case, claim, account or parcel, or the phone or address for it. The reading asks only for those, and `label` is what the mail calls the number, else `other`; no kind is a default. Two questions to the decision model then keep the rest out (`FolderRead.own`):

- `FolderRead.GENERIC`, once for each paper: is it one that every customer gets alike, such as general terms and conditions? Nothing of the folder comes from such a paper, with 0.7 or more. Its terms still go to the [terms reader](../design/terms.md).
- `FolderRead.PERSONAL`, for each number, with the matter, the number, its words and its sentence: is it about the person's own matter? A number below 0.5, such as the register or tax number of a company, a general hotline or a penalty, is dropped.

Without an answer from the decision model the entry stays. An amount with its currency is never a number: the reading drops it before any question (`Amounts.money`). The cases, with an invented car hire mail and the two-column terms of the company, are in `folder-numbers.json`, read by `FolderNumbersTest` and `FolderNumbersTests`.

What fails is kept with the mark **Compare**, but a step whose sentence is not in its mail at all is not kept: there is nothing to hold it against, and it could never become the next step. A step whose sentence is there and whose day or number differs keeps **Compare**, since its mail opens at that sentence. A quote that is not in its paper or mail is checked again when an entry is kept, and booking data never copies a quote that failed its check: such an entry waits as **Compare** and sets no trip day or time. No model decides this: a second one would read the same text and add no fact. An entry from a line that talks to an assistant is dropped. `FolderState.settle` marks as **New. Check it** what a stranger may have asked for: a payment, a new phone number, account or address, and a step whose mail links to a site not seen before. An entry that is doubtful makes nothing known, replaces nothing and is not the next step. A late step stays open when a newer mail comes, until it is done or taken out. A visit step is done by the day: it is over from a mail after its date, also without a reply, and an answer alone does not end it. When only steps marked **New. Check it** are left, the page says to look at them and does not repeat what they ask.

A step that a later mail asks for again, in other words, may be the same step. Before the entries of a mail are kept, `FolderState.again` pairs each new step with the one it would take the place of: the newest current step of the same side, from an earlier mail, that the person did not write, when the words differ beyond case, spaces and marks, and the new mail asks for one thing of that side. The decision model is asked whether both ask for the same, with the two words as data. At 0.6 or more the new step keeps the words of the old one, so the page and **Done** stay with the words the person saw. Without an answer it keeps its own. On the page a struck line or a **Now:** line never says again what the row says: of a step in the same words it shows the other last day, or nothing.

An entry keeps the id of the one that took its place. Order comes from the date of the mail alone, so reading in another order gives the same folder. Each entry has a kind and a source, and the source need not be a mail. The card of a [letter](letters.md#next-steps) adds entries with the source `letter`. They have no mail to open, so a tap shows where they can be put right.

What the card says is done is an event with the source `letter` and the label `done`. It ends the step with the same sentence and words, or one that asks for the same in its place, and no other. `FolderWork.letter` sets these events anew after each change of the card, so **Not done after all** opens the step again.

### What the person says

An entry has `fix`: `mine` when the person wrote what it holds, `gone` when they took it out. Both stay in the table, with `was` for what the mail said and `fixedAt` for the time. Marks and replacements are worked out from all entries each time, so a later reading can only add entries, never change these.

| A later mail | What happens |
|---|---|
| Repeats a number or name that was corrected or taken out | Nothing is shown, whatever it calls it. A number or name that is known for sure is no doubt where it comes again |
| Asks for a step that the person said is done, in the same words | It stays done |
| Names the day the person wrote | Agrees, and theirs stays |
| Names another day, gives the person another task, or repeats what they took out | The entry is marked `asks`. It counts for nothing until **Take theirs** |
| Says what the others do next | Takes the place of the step, since it speaks against nothing |

Later means that the mail is newer and was read after the decision. A day that has passed, or a step that was marked done or answered by a confirmed reply mail, is history and asks nothing. A mail that is taken out keeps its entries in the table, where they count for nothing, so that **Undo** is exact.

The sentences at the top are written from the entries. When they hold a day, an amount or a number that no valid entry has, they are asked for once more. After that the page stands without them.

## Trips

A booking is an entry of the kind `plan`. `value` is its start, and `plan` holds the rest as JSON (`Leg`): type, number, name, booking number, from and to, end, gate times and travellers. `FolderTrip.of` makes the trip when at least two sure bookings that hold have a day and a place; a doubtful booking with `Compare` still stands in the folder, Next and the day lookup as doubtful instead of vanishing, but it makes no reminder, trip frame, mail search (including receipts), branch lookup, calendar export, `outsideTrip` or trip folder rule. A leg also keeps the sentence when its ticket says that the ticket is not valid for that part (`notCovered`, `coverQuote`): the day and Next say "This ticket does not cover the 18:09 train to Tindvik. You need another one.", with a full stop between the platform and that sentence in Next, and an open step asks for a ticket for that part until another ticket covers it or the person marks it done. Only a transport booking (flight, train, bus, boat) on that day with the same known from and to and another order number (or a booking number of its own) covers it, whether that ticket is added before or after and whether the newer ticket merges into the old leg or stands beside it; a mail of the same order, a cancelled ticket, a hotel, rental car or typed event never clears the note, and confirming a doubtful uncovered train adds its open step. Marking the cover step done ("I have one") clears the line on the day and in Next too. Two moments in Next on the same day, time and place are one line, so a pickup named by a booking and an appointment (also an `other` plan that names the company in `leg.name`) or two bookings counts once. Nothing is stored about the trip, so it is the same in any order of reading.

### The frame

`TripFrame.of` (`folders/TripFrame.kt`, `Folders/TripFrame.swift`) works out where and when a trip is, without a model, from what the person set, the bookings, the folder's line and the calendar. The rules are in [A trip folder](../design/trip-folder.md#stops); the cases are `frames` in `trips.json`, which `TripFrameTest` and `TripFrameTests` read.

### The kind

A folder is a trip (`kind` `trip`) by the first rule of `TripKind.of` that fits ([How a folder becomes a trip](../design/trip-folder.md#how-a-folder-becomes-a-trip)): a tap on **A trip** on step 1 or **This is a trip** in the menu; a line that names a place and a time and that the decision model reads as travel with 0.6 or more (`TripKind.ASK`, the line only); or two bookings that hold, as `FolderTrip.of` finds them. A table, an event or another appointment that the person wrote in or said does not count towards the two, unless a journey, a stay, a car or something over several days is among them (`FolderState.journey`). A folder that is a trip, or that the person said is none, keeps its day view as it was. The place of the line is the one the model names in `place` of the matter of `FolderWork.begin`, when it stands in the line sign by sign, else a run of names of the line without dates and numbers (`TripKind.candidates`), and the phone's geocoder must know it as a town, region or country (Android `Geocoder`, iPhone `MKGeocodingRequest`, 5 seconds). The geocoder gets the word only. A trip folder keeps the place as a stop from the line. The third rule runs at every start and after each change of the folders (`FolderWork.trips`), so folders that showed a trip before the update become trip folders. **Not a trip** sets `not` in `trip` and the kind back to blank, and no later reading changes it; a trip folder has a day view from a single booking. The cases are `kinds` in `trips.json`, read by `TripKindTest` and `TripKindTests`.

A new trip has two steps, or three when its line names no place (`TripSetup.steps`): the line, then **Where to look** with **Your calendar**, off until turned on (the system asks on that tap), then **Where to?** with **Not sure yet**. There is no **How far back**. What the person set there (`FolderStart.setup`: the place and the calendar switch) goes into the trip's data with the kind. After the first look, `TripSetup.card` puts a card on top of the page only for a part still open: **When?** with the days and **Not sure yet**, and after **Not sure yet** once more when a booking gives the days, with **Keep these** and **Change**. The calendar is read only with the folder's switch on, and only inside the days of the frame (`CalendarRead.trip`).

The mail search of a trip folder follows its frame (`TripSearch`): from 12 months before the first day to 30 days after the last, with only the place from 12 months back to today while no day is known. The words are each stop as written, then the towns, station or airport names and codes, and booking numbers of the bookings, without the town the trip leaves from. A frame whose span differs from `TripData.searched` is searched once over the new span. A mail or paper with a booking whose days lie wholly outside the frame and 3 days around it, at any place, waits under **Not sure about** with "Another trip to Munich, 2 Dec?" and **Start a folder for it**, which starts a new trip with that place and those days. Such a booking is not a day of the plan and does not extend the frame the person set. Receipts are looked for in the frame's days and the day after. The cases are `search` in `trips.json`, read by `TripSearchTest` and `TripSearchTests`.

| Part | From, first that holds |
|---|---|
| Stops | What the person or the line named, each taking the bookings of its town. Then a stay, a rental in a town without a stay, and a way after which nothing leaves that town that day. Bookings in one town whose nights touch are one stop, also a cancelled one and the booking in its place. A stop whose bookings are all cancelled leaves 7 days after the last of those mails, unless someone named it |
| First and last day | The person's; the span of the ways, stays and rentals that hold; a calendar event of a whole day or more at a stop; the days or the month in the line (`FolderDates.month`) |
| Who | The person's; the travellers of the bookings, joined by name |
| Compare | A night with two stays |
| A question | A booking outside the days the person set, asked once with **Yes** and **No** |

Each part says where it comes from ("From the rental's mail of 2 Dec", "From the folder name", "You set this", "From your calendar"). The page shows the frame on top of a folder whose bookings make a trip or whose trip was set, with **Change** for **Change the trip**: the stops with their days, **Add a stop**, the days of the trip and who travels. What the person sets is kept in `folders.trip` as JSON (`TripData`: `stops` with `place`, `from`, `to`, `source`; `from`, `to`, `who`, `hidden`, `dropped`, `seen`); the rest is worked out each time. A change has **Undo**, and a stop that a booking brought in since the last visit shows "Kornmark added, from Pension Lind's mail of 4 Dec" with **Undo**.

### Two ways to a booking

| Way | What it does |
|---|---|
| Data in the mail | `MailData` finds schema.org reservations in the HTML, as JSON-LD or microdata, and keeps them with the copy of the mail. `Bookings` reads them without a model |
| The words of the mail | The model returns a `plan` with the line that has the start time. `PlanCheck` holds it against the mail |

`Bookings.join` puts both together. The data wins for each field it has, and what it leaves open comes from the words when those passed their check. Both point to their mail, and the page of the mail says when it holds such data.

`PlanCheck` wants the start day and time, the number, the name and the places in the mail, each read like a [date of any entry](#entries-are-the-truth). In a table the day may stand above the line. The phone reads a PDF page from the boxes of its text, or asks where each line stands, so the cells of one table row stay on one line. A leg starts at the departure (ab, dep, departs) of its first stop and ends at the arrival (an, arr, arrives) of its last; a time from another row is never paired with a station. When a row cannot tell departure from arrival, the time is left out and the booking waits as **Compare**. A table read by column, with stop, day and time each on a line of its own, keeps the time only when its role (`ab`, `dep`, `departs` for the first stop; `an`, `arr`, `arrives` for the last) stands beside it; a time whose role is not printed beside it is left out and the booking waits as **Compare**. A booking that fails is marked **Compare** and shows as doubtful in the folder, Next and the day lookup. A terminal, gate, address, seat or booking number that does not stand there is left out, and the rest stays. An offer is not a booking.

Ticket terms under one order number are kept apart only for the ticket kinds (flight, train, bus, boat) when their validity or their journey differs (`AgreementTerms`), so the way out and the way back have their own cards, named from the validity start or the first leg ("Way out, Tue 9 Feb", "Way back, Sun 14 Feb") and only with a direction the paper prints; a much earlier cancellation deadline does not name a card, and a paper with no direction gets no guessed "Way back". Validity compares the printed date fields (start, end, until, window); without a journey on both papers it agrees where both give a value, so a start alone agrees with a start and end, and a summary wording is not compared. A window with one end missing is that one day, an end at `00:00` is the end of the day before, so day tickets for 9 and 10 Feb stay two cards, and an end never falls before its start: a start and end both at `00:00` on 10 Feb are 10 Feb. A paper joins one card or opens one; no card is taken away, so keys stay unique. A paper that stands twice after two folders were put together (the same mail, name and words) is one card, also when it was read differently. A ticket paper joins the first card with the same journey that fits (their validity windows overlap), so a ticket valid 9 to 10 Feb and its reservation for 9 Feb are one card while the same journey a week later stays a second. Only without a same journey that fits does it join the first card that fits while the journey is not known; it never joins a card whose journey is known to differ. The window of the card it joins grows from the earliest start to the latest end, so a reservation for 9 Feb, the ticket for 9 to 10 Feb and a reservation for 10 Feb are one card in that order, while with both reservations before the ticket the ticket joins the first and two cards stay. An undated paper with only a refund rule joins one card and leaves the others. Cancellation and a cancelled booking share one rule (`meant`): a card fits when a day is in its validity or one of its bookings or a train number is one of its bookings, only cards fitting both are marked when a day and a number are given and any card fits both, a ticket that has only the day or only the number of the two is a question and no mark (the last day of a refund is no such day), and bookings that are cancelled themselves or belong to a paper that cancels are no evidence. Some but not all fitting cards are marked, else all or none speak for the order; an empty-signature cancellation line with a day or leg stands on the first fitting card and with neither takes its paper's cancelled booking days and numbers, a cancelled booking fits by booking or train number only, skips only after its paper's decided line for that order, and cancels the order without day or number, a line that the reading gives the scope `leg` without saying which ("One of your journeys is cancelled") asks in an order of more than one ticket, a line taken out marks nothing, a paper with validity, journey or direction marks only its card, and a later ticket on its own card stays valid after an order cancellation. Journeys compare in one form whether given as legs or as journey text, without a language word list, with three answers: same, different and not known. Plain text (letters and digits, as `Leg.plain`) names a leg from A to B when it holds the plain name of A and, after it, that of B; a text holding A and then B is the same journey, one holding B and then A only is different, and one holding both orders ("A - B - A") is not known. Two texts are the same when their plain forms are equal and different only when one is the other turned round whole (the start of one is the end of the other and the reverse, covering both up to a few signs in the middle); otherwise the journey is not known, so "Ammerfeld Hbf to Nordhafen Hbf" and "Ammerfeld Hbf to Tindvik Hbf", and "Ammerfeld Hbf to Nordhafen Hbf" with and without "via Tindvik", are not known. Two papers whose legs do not agree are different. When the journey is not known, printed direction and validity decide, and an end printed as a day and an end printed with a time do not agree. A seat reservation for one leg joins its ticket of several legs. A paper whose effect is `replaces` matches by journey first; when its journey is not known it falls back the way one without a journey does, by printed direction, else the only card unless both that card and the replacement print a direction and they differ, else its own card; if several cards match its journey it joins none and is shown as its own card. A replacement takes the new day and validity, so the card is named from the new day and a later paper for that day joins it. The split does not touch other kinds, so a gym or insurance renewal with one number and new dates stays one agreement with its Before line. A term that names a departure day and time (`detail.departs`, with `leaves_from`) shows on the ticket card as "Leaves 12:12 at ...". When that day and time has no booking in the folder, replaced, doubtful and removed bookings count as read, and a doubtful reading that lost its time counts for the same paper; otherwise the paper is read once more for its bookings with that day and time as the hint: code only compares the day and time, the model reads the booking from the paper, only the booking at the hinted day and time and its cover step are kept (a doubtful day-only answer is kept too), and no booking is made from a term alone. The hinted reading tries an unparseable answer twice like the other readings and then counts it, setting `hintAt` so the paper is not asked again on every look; a failed server read leaves `hintAt` unset for a later look. If it is still missing, **Not booked yet** says "Your ticket names 12:12 on Tue 22 Dec, but the train could not be read", with the noun of the ticket's kind (flight, bus, boat or train), and **Add it** opens the booking form with that day, time and kind. The join cases are under `joins` in `tickets.json`, which also holds the ticketed pairs, with the invented tickets under `papers/`.

### Numbers by booking

The reading gives a number in a mail with more than one booking a `for`: the booking number, or the flight or train number, of the booking it belongs to, copied from the mail. It is kept in the `plan` of the number entry as `NumberFor` JSON (`{"for": "...", "day": true}`), the same on both phones. `TripNumbers.of` joins each number of a trip to a booking, the first rule that fits:

1. The value is the booking number of a booking.
2. Its mail holds one booking only.
3. `for` names a booking number or the flight or train number of a booking of its mail (`TripNumbers.joins`), or the booking number of any other booking.
4. It comes from the company of a booking: the words of the number name it, the sender goes by its name or its address, the sender also wrote a mail of that booking (not from an address where anybody can have one: a friend who sent a booking on is not its company), or the text names it (`Firm`). The bookings of its own mail are looked at first, then those of its conversation, then all. Two companies give no booking: a portal that sent two hotels says nothing about which.
5. Of several bookings of that company, the one nearest to the day of the mail. A number of a mail that made several bookings is about all of them and stands with the next one. A `for` with a number that is none of these, or a doubtful value of such a mail, joins none.
6. Else it goes under **Not tied to a booking**, the last group of the part, after the bookings that are over. When its rows come from more than one sender, each says from whom in its small line.

A mail and its papers count as one mail. An order or booking number has to look like one, by its form only (`NumberShape`): an amount, a day, an age range ("27-64 J.") or a card with its count ("2 BC25 5") is no row; a value in doubt (words, a year, a short code, fewer than four signs, a day with a year of two digits) waits behind **N more** under the word the reading gave, or "Detail", and is never called Order or Booking. What the person wrote or confirmed, and a booking number that the booking has too, holds as it is.

One rental that several mails tell in parts is one booking (`RentalSame`): the confirmation has the company and the days, the contract or the invoice the number. Two entries are one rental when their days overlap, their companies do not differ, something says that they are with one company, and their numbers agree, or only one has a number, or the mail of the one names the number of the other. Two of one mail are one only when each lacks what the other has. A part that fits two rentals joins neither. Two pick-up addresses, or two drivers with no name in common, are two rentals. A start that the person wrote does not part them. The joined rental keeps what each part knows: the telephone, the times and the numbers, all its sources on the card, and an address that was looked up only while no part has one of a mail or paper. A part with the day alone leaves the time of the others. A newer part that names a day still to come when its mail was sent moves the start and keeps the return; any other day without a return is the day of a paper. An address that was looked up counts only for a part in the same town, and another address leaves the telephone and the hours of the old desk behind. A mail that cancels the rental, or moves it to days that share none with the old ones, is about every part, also when it knows only the number or only the company. A reader of one entry, such as the day lookup, a chat or the printed folder, asks `FolderState.whole` for it. Two times or two desks that a mail and its paper tell at one time are not joined: the card shows both and asks. No link is stored, so **Take it out** takes out all parts of the rental (`FolderState.parts`) and Undo brings them all back. A town that the reading took for the company is no company. Two rentals that touch on one day, or with two numbers that no mail ties together, stay two. This, the joining and the form are worked out from the stored entries each time, so a folder that was read before comes out right without a new reading. What a reading left out, such as a company that no mail names, needs one.

A person who is the booking's company or the sender of its mail, and an amount, is no row. The rows shown by the day are a fixed table in code ([Numbers by booking](../design/trip-folder.md#numbers-by-booking)); at most three show (`TripNumbers.MOST`), and the rest are named in one **N more** row. A number of the label `other` tied to a booking is the only one the decision model is asked about, once at reading (`TripNumbers.asked`, question `TripNumbers.NEED`, the booking, the number and its sentence as data): at 0.6 or more `day` is set and it shows on the first day of its booking; without an answer it waits behind **N more**. Outside a trip `TripNumbers.plain` makes the same rows as one group. The cases are `trip-numbers.json`, read by `TripNumbersTest` and `TripNumbersTests`.

### Times

Times are kept as the place shows them. The zone comes from the data when it has one, else from `Zones`: a table of airports, and of countries with one zone. A hotel takes the zone of the town in its address when the trip lands there. All else is "local time". For the order of such times the zone of the last known place is used, and nowhere else. An offset in the data that does not agree with the airport makes the start doubtful when the words do not settle it. A time that does not exist on the day the clocks change is doubtful too.

### Changes

`Leg.follow` says which booking a later mail speaks about: the same number of a flight or train near the same day, the same booking number and way, or the same hotel. A new start takes the old arrival and gate times with it when the mail does not repeat them, because they are no longer known. Two bookings of one flight for two travellers become one row. A changed phone number, address or a cancellation from a sender that is new is marked **New. Check it**.

`FolderTrip.tight` looks at two ways that meet at one place within a day, for at least one shared traveller. It says so in two cases:

- The second leaves before the first arrives.
- The time between them is shorter than when it was first booked, and under two hours.

The sentence names both times and what was there before. Two hours is no promise that longer is enough. A short connection that was booked that way is not mentioned.

The calendar goes through the [calendar tool](calendar-events.md) with its one OK. What has no zone becomes an event of the whole day with the time in its title, so that nothing is guessed. Each trip day card shows full addresses with **Map**, **Open the mail** (or **Open the paper**), **Call**, and **Add** prefilled for that day, and every stop row opens the edit sheet (**What is right?**) for title, address, day/time or **Take it out**.

## Adding, editing and trip expenses

From any open folder page, **Add** in the bar opens `FolderAddSheet`. Its rows come from `FolderAdd.rows` (`folders/FolderAdd.kt`, `Folders/FolderAdd.swift`) for the kind of the folder, held against the same cases in `folder-add.json`, see [One Add](../design/dossiers.md#one-add). A row either goes on inside the sheet (a mail, a paper, the typed forms) or closes it and opens a sheet or page that exists already: the mail search of Your bills, the bank statement, several files, a medicine, a doctor, a person, a receipt, a watch and a gift idea. Typed forms create `added` entries offline with no model call and offer **Undo**. Every entry row on the page opens the edit sheet (`FolderFix`), including Compare resolution when two readings disagree.

`FolderExpenses` drives trip accounting without altering mail storage schemas:

- **Paid expenses**: `money` entries with `label = paid` store JSON metadata (`ExpenseInfo`: `merchant`, `day`, `paidWith`, `otherAmount`, `readings`) inside `plan`. Typed expenses count immediately; expenses parsed from a receipt photo or scanned file are verified against on-device OCR (`Amounts.of`) by `verifyPhotoAmount`. Only when both readings agree (within 0.005 and matching currency) does the amount count (`readings = 2`); otherwise `doubt` is set to **Compare** with the second reading in `otherAmount`, excluded from totals until the user resolves it.
- **Receipt mails from trip days**: after reading, `FolderWork` inspects non-folder mails dated across the trip's `days` and `stops` (`receiptWindow`) that match `looksLikeReceipt` and are not already in the folder or `rejectedReceipts`. They appear as offers on **Expenses** (**Add** / **Add both** / **Add all**, **Pick**, **Not these**) and are never added silently.
- **Deduplication and totals**: `FolderExpenses.items` merges duplicate receipts sharing normalized merchant, amount/currency and day (preferring both `isPaper` and `isMail` source labels), joins a typed payment with one from a mail or a receipt when the person said that they are one, sums confirmed amounts by currency (`totals`) and by day (`byDay`), and exports a multi-currency PDF (summary, daily table, numbered receipt pages) and CSV via **Share for an expense claim**.
- **A payment that was typed and read**: `FolderExpenses.twins` finds a typed or said payment and one that was read, of one sum, currency and seller and at most 3 days apart. Both count, and the page asks once whether they are the same payment. The answer is kept by the two entry ids in `FolderTold.movedSame`, so it stays through a backup and a join of two folders, and a changed entry is asked about again.

## Papers

A paper is a row of `folder_mails` with `paper` set to how it came in: with a mail, from the camera, from another app, from a bill, or from Library (`doc`, with words and no file). So its words are read, checked and shown like those of a mail, with the sentence they come from, and **Not this** works the same. The reading also gives a paper its short title in `title`, never its raw file name; a paper without one is called by the day it was added, as in "a paper you added on 12 Dec". `FolderPapers` has the rules and is free of Android. `FolderFiles` has the files.

| Step | Rule |
|---|---|
| Get | After the mails were read, the attachments of every mail are fetched: PDF files, pictures and `pkpass` files. A picture with a `Content-ID` that is not sent as an attachment is part of the mail's looks unless it has 100 KB or more, and one under 100 points on its longer side is a logo. The first bytes say what a file is. What fails is tried at the next visit |
| Same file | A file whose bytes the folder holds already gets a row that points to that file (`FolderPapers.twin`), marked done for facts, with no words and no kind, as on main. It is not stored, read or sent again. One function per phone (`FolderPapers.speaker`) gives, for a paper, the row of the same folder and file that was looked at or has the words (the paper itself when there is none). The list, the title, the page, the menu with **Read it again** and **Read it as a paper**, and what the model is told about a paper use that row's kind, sentence and words; so does the bill line. Nothing writes a look or words to more than one row. When the speaker row leaves because its mail is taken out, put away or moved and a copy stays, `FolderPapers.handOff` gives its words, kind, sentence, reader, title and done marks to one remaining row in the same step, clears its words and look, and keeps its done marks so no later pass sends or reads it again; Undo puts both back. The facts made from the paper go along with the corrections and removals of the person, so they stand once, on the row that has the words. Words that were not read for facts yet are read on the row that stays, and an answer that comes after the move goes to the row with the words or is dropped when they were read anew. The cases are in `paper-moves.json`. A file stays while any paper row inside points to it. The page groups rows by file, and files of the same name, kind and size that an older version kept twice (`FolderPapers.groups`) |
| Put in | Pages from the camera become one PDF. On Android, camera entry points go through `DocumentScanner` (`MlKitDocumentScanner`, `SCANNER_MODE_FULL`, gallery import off, JPEG pages plus a PDF for bills, folder papers and receipts), pre-installed in the background with `ModuleInstallClient` on opening a place that can scan. When `googleScanner` is off, Play services or the module is missing, or launch fails, `TakePicture` runs as before. A photo is written anew, without its place and device. The same file twice is refused, and so are the same words twice (`FolderPapers.hasWords`). From Library, `FolderThing` is the copy: a document as its plain words (`DocExport.text`, a table as written), a picture or kept PDF as its file |
| Read | The words come from the file when it has them. A picture is read by the best reader there is, see [Who reads a picture](#who-reads-a-picture). A pass is not read, since its mail has the same |
| Ask | The words go to the model like those of a mail. A paper that the person put in shares a request with nothing else |
| Join | What the mail of a paper says already is not noted twice. Another time for a booking that the mail has is marked **Compare** |
| Old papers | In a paper that the person put in, a step or promise whose day has passed is an event and asks for nothing. A bill in **Your bills** is the exception: it is still owed after its day, so it is a late bill, when the server's model called the paper an invoice, a reminder or another paper about a debt (`FolderBill.owed`). A letter that only the rules take for a bill stays history. A paper that version 0.18.1 or 0.19.0 made history of, or that was moved in from another folder, is a bill again without being sent a second time: its event still holds the bill (`FolderWork.billsBack`, at the start of the app and before a reading). It is matched with the papers that are there at once, by the rows that code decides. At the start of the app only its section is asked, so that the paper of a medical bill is under the lock. What the person touched and what is listed already with the same sum, day and account stay history and are not looked at again |

### Who reads a picture

A paper that is a picture, a camera page or a scan, is read in this order, decided only from what the model list states. The app never ranks models by name, size or price.

| Order | Reader | When |
|---|---|---|
| 1 | The server's model whose stated job is reading text from pictures | The list names the job `ocr` in its id, name or label, and says the model takes images (`RhModel.ocr`, `ServerModel.ocr`) |
| 2 | The chat model | The list says it reads images |
| 3 | The phone: Tesseract on Android, Vision on iPhone | No such model, no server set up, or the server did not answer in 90 seconds. A failed server read falls back at once and asks nobody |

That order is main's text request, still used for what the person named and for PDF pages (`PaperServer.ASK`: the text in reading order, one line per printed line, table rows on one line, nothing added). A picture of a mail is looked at first, by the fixed look question in [A picture of a thing is not a paper](../design/picture-look.md): the first line is its kind, which may carry a full stop, a colon or stars around it and nothing else (`**label**:` included). For that look the order is the chat model when the list says it reads images, and only when it does not, the reader in row 1; the picture is sent once to that one model. A plain answer from a text reader (including a chat model also listed as one) that is no document keeps its words as a label when there are enough words, so only its numbers can become entries and its menu has **Read it as a paper**; a chat model's plain answer that is no document stays unsure with no words as before round 9. For a paper or a screen every line after the kind is a printed line, with or without an empty line; for a label, a thing or an unsure picture the second line is one plain sentence. In a health folder a label, thing or unsure picture of the look is not read for health values and is not counted as unread, while a picture the person adds is still read. The order and receipt readers skip label, thing and unsure rows too, marking them read and storing no facts. The look is one function, and it runs only for a picture that has not been read yet, for a row on Android whose earlier reading was cut off (`lookedAt` in `-2..-1` and held by no reading of this process, up to three tries), or when the person asks with **Read it again** or **Read it as a paper**. A picture nobody has looked at yet says "Not looked at yet." on its page, not that no words were found. The health folder path (`readOne`, `readOnePaper`) uses the same read: it respects a rest, records a refusal and by itself looks only at a picture that was never read or was cut off; an older build's row (`lookedAt = 0`, no words) is looked at only when the person asks. One rule decides what of a picture counts, in `PictureLook.usesWords`/`keeps` on Android and `PhotoLook.usesWords`/`keeps` on iPhone: a thing's words and entries do not count, a label's only numbers count, a paper's and screen's all count, an older row with no kind counts as a paper, and an entry the person set, changed or confirmed always counts. `FolderState` and `FolderPapers.counted` apply it to every page, count, model card, search, day answer and reminder, and the page hides a thing's words. A background pass looks at up to three old paper pictures per pass, only when the server can look at pictures, skipping a locked health folder, a picture with a confirmed or changed entry and a picture whose entry a card, a reminder or a calendar event was made from; a refused file rests, a server away changes nothing, an ended app leaves its mark, and an unsure answer stays a paper. The line in the folder with **Undo** puts the old paper kind back and marks it as the person's kind in `photoBy`. The cases are in `picture-count.json`, read by both phones, with `OldPictureTest` and `OldPictureTests` from the real store.

The picture goes to the server only when a model is there and never when no server is set up. It is the upright picture, after the turn below. The paper keeps who read it (`reader`: `server`, `phone` or `poor`; Room column `reader` from version 26), and its page says it in one line, "Read by your server" or "Read on this phone".

**The turn.** A photo may lie on its side. The direction in its file (EXIF) is applied when it is loaded, on both phones. On Android, when the first read of a page is poor, the phone reads small grey copies (1500 points on the long side) in the other three turns and keeps the best, judged by the reader's own confidence and not by a word list: Tesseract's mean confidence and the share of words it is sure of. Only the chosen turn is read in full. On iPhone, Vision reads a page on its side as well as an upright one (confidence 1.0 in all four turns of the test page), so confidence cannot tell the turns apart. The turn is found from the direction of the lines that Vision reports, the longest ones deciding, on a small copy. A picture that is put into a folder is stored upright, so it opens upright, and the picture that goes to a server is upright too.

**A poor read.** A read counts as poor when the mean confidence is under 70 per cent or fewer than 60 per cent of the words (lines on iPhone) are sure. On the drawn test pages an upright page reads at mean 94 to 95 with 97 to 100 per cent sure; the same page on its side reads at 0 to 28 with at most 8 per cent sure; noise and a photo without words give no words. On iPhone Vision reads the test page at 1.0 with every line sure in all four turns, and noise and a photo without words give no lines. A poor read of the phone gives no words and makes no entries: the paper page says that the phone could not read the picture well and offers **Take it again**. Nothing of it is shown as words. A server read is not judged this way, since it gives no confidence.

**Read it again.** The menu of a paper with a file on the phone has **Read it again**. It resolves the speaker row, reads with the best reader of now, writes only that row, leaves the read and terms marks of every row alone, and holds the entries made from the paper against the new words, including entries of any other row of the same file. An entry whose sentence is no longer in them becomes a check for the person (`Compare`, as for a mail); none is deleted, and what the person set stays. While it reads, the paper says "Reading again". When the new read fails or is poor, or the look could not happen (no answer, a timeout, a server error, a cancelled look or a file that cannot be opened now), nothing changes at all: the old words, entries, kind and marks stay, and one line says "It could not be read again, so the words stay as they were." The write goes under the lock on the row as it is then, and stops if the row was taken out meanwhile or, on iPhone, was looked at or read as a paper meanwhile. On a picture that the person named a paper it uses main's text request, unchanged. In a health folder the new words are read for health values too: a value that was confirmed or taken out stays so, and one that waits is replaced by its new reading (`health-again.json`). A value is found again by its sentence, then by its name and strength, then by its name alone, and answers for one new value, so a second dose of a medicine is a value of its own. One that was taken out keeps only its own strength away (`HealthAgain`).

**A refused picture.** A new picture whose server refuses the look with 400, 413, 415 or 422 keeps no kind, sentence or words and rests with the folder in `FolderTold`: one minute, then two, four and so on, up to one day. The rest is kept by the file id on Android and by its unique file name on iPhone; rests kept under a file name by an older build are dropped. Folder reads inside the rest skip it without a request; a successful look clears the rest, and **Look now** ends all rests of that folder. On iPhone **Read it as a paper** and a bill's **Read it again** end only the rest of that file. Health folder reads of a picture use the same rules. A server that is known away, no model list yet, or a server with no seeing model follows the look rules above, never a false unsure.

**Take it again.** The page of a poor paper offers **Take it again**. It opens the camera for that paper, and when the new picture is kept the poor paper leaves the folder at once: it is taken out like **Not this**, with **Undo** for a few seconds, which puts it back and takes the new one out. Nothing was made from the poor paper, so no entry goes with it. A picture that comes in through **Add** replaces nothing.

**Where the same reader is used.** The rule above is one function on each phone (`PaperRead` on Android, `PageEye` and `BillEye.settled` on iPhone). A paper of a folder, a bill, a letter and a scanned file that is attached to a chat all go through it: the server's model first when the list states one, else the phone, and a page that the phone reads poorly gives no words but keeps its payment codes. A bill or letter card then says that the phone could not read the picture well and asks for a new photo. Two ways stay with the phone, for a reason: a scan opened from a mail by the model's mail tool, on iPhone, because that desk has no model list to find the server's reader in; and on Android a picture attached to a chat, which goes to the chat model as it is, so nothing is read at that moment. A person can have its words read later from the Library, through the same reader.

**A file of Library.** The original is kept so that it can be read again, in the app's own protected files on both phones: the PDF of an attached file that has pages read from a picture, and a picture that a person attached to a chat. It goes when its chat or the file is deleted, and it follows the backup rules of files of its kind: on Android it is among the files of its message, on iPhone it goes in a backup under the name of its words with the ending `.orig`. The words of a picture are stored beside it (`<file>.read` on both phones), and the first line of the words of a file carries who read them (`by:server` or `by:phone`), so that Library shows "Read by your server" or "Read on this phone". **Read it again** reads with the same reader and rules as a paper of a folder. It replaces the pages that were read from a picture and that read well, and keeps the old words of the others; when nothing reads better one line says so and the words stay. A picture has **Read it** until it was read once. What went out with a message never changes, so the prompt prefix stays as it was.

| Limit | Value |
|---|---|
| One file | 25 MB |
| All papers of a folder | 500 MB |
| Files of one mail | 20 |
| Pages read of one paper | 20, and 6 when they are pictures |

A file over a limit keeps a row with the reason in `why`, and the page says it in a sentence.

`tidy` deletes each file in `files/folders/` whose paper was taken out or whose folder is gone, whatever way that went, and also runs at the start of the app. A PDF, a picture and a pass open in the app without a connection. `Pass` reads the words and the code of a pass, and follows nothing in it.

Papers are not in the [card of a message](#the-card-in-a-message). The tool gives their names, their entries, and with search words the lines that have them.

### A paper that is a bill

`FolderBill` reads each paper as the [bill card](bills.md) does, by rule and without a model, once the model has read it. A picture whose look said `label` is not read as a bill, and it never replaces or deletes a bill read from its mail, also in Your bills. When it names an account and an amount to pay, its step and account take the place of what the model read for them:

| Entry | What it holds |
|---|---|
| Step of the person, label `pay` | "Pay Abrechnungsstelle Nord GmbH, 189.90 EUR", the pay-by day as its last day, the line that names that day as its sentence, and the bill as JSON in `plan` (`FolderBill.Info`). So it has the reminders of a step and a row in Your turn |
| Number, label `account` | The account in groups of four, from the line it stands on |

A paper the person put in is no stranger's ask, so neither is marked **New. Check it**. A folder of papers only, which reads no mailbox, is drawn as a bill:

| Part | Rule |
|---|---|
| Name | The payee, when the folder still has the app's first name "New folder" and the person gave none |
| Where it stands | Drawn by the app from the newest bill (`FolderBill.line`): "A bill from Abrechnungsstelle Nord GmbH, 189.90 EUR, to pay by Wed 30 Dec." The card in a chat carries it. On the page (`FolderBill.page`) it is left out while the bill's step is open, since **Your turn** under it says the same; only "The pay-by day is counted from the date of the bill." stays when it was. No model sentence is asked for, since one could promise an answer that no bill brings (`FolderBill.drawn`). A folder that also reads mail shows the model's sentence when there is one, and this sentence while there is none |
| Mail line | Neither **Look now** nor **Connect mail**: nothing is looked for |

An account is never one of the numbers on top, in any folder, see [Row kinds](#row-kinds). The cases are under `folders` in `bills.json`, read by `FolderBillTest` and `FolderBillTests` on the iPhone. See [Your bills](../design/bills-folder.md).

## Row kinds

`RowKinds` (Android `folders/RowKinds.kt`, iPhone `Folders/RowKinds.swift`) is the fixed list of row kinds of [generated folders](../design/generated-folders.md): `bill`, `subscription`, `order`, `medicine`, `appointment`, `booking`, `result`, `step`, `person` and `note`. Each field of a kind has a visibility, set in code and never by a model:

| Visibility | Where the field is shown |
|---|---|
| `row` | In the list |
| `warning` | In the row only when something is wrong, else as `open` |
| `open` | On the item's own page |
| `locked` | Only after the folder's lock |
| `never` | Nowhere, also not when opened |

`RowKinds.lower` lets a recipe move a field only down this list, and never a field that is `never`. The general folder draws its numbers as the kind `note`:

| Part | Rule |
|---|---|
| Numbers on top | `RowKinds.key`: sure numbers whose field is `row`, the case, then the order or booking, then the rest, two at most. A phone, an address or an account stays in **Numbers and people** |
| Warnings | `RowKinds.warnings`: an account read as **New. Check it** that is not the sure account before it, ignoring spaces, puts "New account. Check before paying." in amber under **Where it stands**, above the numbers. A first account, the same account written another way, or one the person said is right, says nothing |

The table and the cases are in `recipes.json`, read by `RowKindsTest` and `RowKindsTests` on the iPhone.

## Recipes

A folder may keep a **recipe**: which blocks it has, in order, and how each groups, sorts and shows its rows. `Recipes` (Android `folders/Recipes.kt`, iPhone `Folders/Recipes.swift`) holds the block catalogue and checks a recipe as data. It is kept as text in `recipe` on the folder and drawn the same way on every visit. A model may propose one; it never draws one.

| Check | Fails with |
|---|---|
| Text that is not JSON, or a key beside `v` and `blocks` | `not_json`, `setting` |
| `v` other than 1, no blocks, more than 20 | `version`, `empty`, `number` |
| A block not in the catalogue, or a setting it does not take: a colour, a title, markup | `block`, `setting` |
| A row kind or field not in [Row kinds](#row-kinds), fields without their kind | `kind`, `field` |
| A field moved towards more, or one that is `never` | `raised` |
| An action, grouping rule, sort, section, date field or period not in its fixed list | `action`, `group`, `sort`, `section`, `date`, `period` |
| A count outside 1 to 20, or 3 for `due`; a block other than `section`, `row` or `group` twice | `number`, `twice` |

| Block | Settings |
|---|---|
| `summary` | `keys` |
| `turn`, `steps`, `papers`, `mails`, `status` | none |
| `due` | `date`, `show` |
| `section` | `of` or `by`, `group`, `rows`, `sort`, `show`, `fields` |
| `row` | `rows`, `fields` |
| `group` | `rule` |
| `totals` | `period` |
| `details` | `fields` |
| `timeline` | `show` |
| `actions` | `actions`, each with its own gate in code |

A recipe holds no words: a section's heading is the app's, for one of the fixed sections. A recipe that fails, or a kept one that a later check refuses, draws the general folder. The catalogue, the lists, the built-in recipes and the cases are in `recipes.json`, read by `RecipesTest` and `RecipesTests` on the iPhone.

### Your people

The second built-in recipe, kind `people`: a `section` of what comes up and a `section` of people by name, both with rows of kind `person`. The recipe page asks `RecipeParts` for the parts of its kind and draws them, so the head, the bar and the way back are the same as in Your bills.

| Topic | How |
|---|---|
| Who an entry is about | `about` on `FolderEntry`, the id of the person's entry, 0 or nil for none. Restoring a backup on iPhone gives entries new ids, so `FolderCopy` changes `about` with them |
| Kinds | `person`, `date`, `like`, `next`, `owe`. A person with `about` is close to that person. No reading of a mail or paper may give the last four. Only `PeopleNote` reads into this folder, from the message that the person typed |
| Rules | `People` counts ages, finds the next birthday, orders the list and the page, searches, and says what a chat reads and in which order (`told`, `asked`). The cases are in `people.json`, read by `PeopleTest` and `PeopleTests` |
| Writing | `savePeople` changes, adds and takes out in one step and gives back what `undoPeople` needs. Undo of an added person also drops what was added about them since |
| From a chat | `PeopleNote` reads one message, checks each note against its words and the names of the folder, and says what is certain, what is asked and what is dropped. The chat keeps the card as a slip of its folder card (`PeopleCard`), a backup leaves it out. It runs beside the answer (`PeopleDesk.hear`, `ChatModel.peopleTail`): the tail of the message names only who of the folder it mentions, and what came of it goes to the tail of the next one, so nothing that was sent changes. The card keeps its message, what it wrote and what was there before, and `PeopleCard.back` takes back only entries that still stand as written. A message that is not read to its end is named in `PeopleWaits`, by its numbers alone and in no backup, and is read once more at the next opening. The cases are in `people-notes.json`, read by `PeopleNoteTest` and `PeopleNoteTests` |
| Private notes | `PrivateNotes`, in a table of their own (`people_private`, on iPhone `Folder.privates`) and never as entries, so nothing that reads the entries of a folder can show one. A chat begun from them has the person with a minus in `Conversation.folder` (`Chat.person` on iPhone), which keeps it out of every list, and a mark in `FolderChats` or `FolderLinks`, which puts it under `AppLock`. A backup has both in `privateNotes`, a key that older versions skip, and only when it is locked. The cases are under `private` in `people.json`, read by `PrivateNotesTest` and `PrivateNotesTests` |
| Brought in | `PeopleTake` finds whose birthday a yearly event is, drops who is there already and says what to write. `leftOut` in `FolderTold` keeps which were turned down. The cases are under `take` in `people.json` |
| Birthdays | `People.Book.birthdays` is the one list for Your turn, the notice (`Ahead.birthdays`) and the gift rows. `GiftDays.rows` joins it with the calendars by name and day, so a birthday is one row |
| Left out | Mail, papers, summary, tidy, move, join, filing and PDF. The writers themselves refuse this folder with the words of `People.ONLY`, so a new picker cannot get anything in |

### Your bills

The first built-in recipe, kind `bills`, started by a tap on step 1 of New folder: `due` by pay-by day, `totals` by month, a `section` of cases by category with rows of kind `bill`, a `section` of subscriptions, `papers` and `mails`. `RecipeParts` draws them as [the page of its design](../design/bills-folder.md#the-page): sections become one row for **All bills**, and papers and mails stand on the page of their bill. `BillsPage` works out what each part shows and in which words, held to `bills-page.json` on both phones. It has no `summary` and no `turn`, so nothing on it repeats a step. `BillCases` makes one case per bill of the folder (each step from [a paper that is a bill](#a-paper-that-is-a-bill)):

| Part | Rule |
|---|---|
| State | Open more than 3 days ahead: "To pay". 3 days or fewer: amber "Due Mon 21 Dec", "Due today". After the day: red "Late, 4 days". Its step done: green "Paid 18 Dec, you said" |
| Row | Name, amount, "Pay by Wed 30 Dec" or "No pay-by day", state. A screen reader reads it as one sentence, the state before the amount |
| Order | Open cases by pay-by day, those without one after them, then the paid ones, newest first |
| To pay next | Open cases with nothing missing, soonest first, late ones too, and last those the person said have no day. The first is a card, three stand on the page, the rest one tap away |
| Have a look | Open cases without an amount, a day or a name, that the person may have sent, with an amount that did not agree with its paper, or that wait for Compare, and the senders of mails that wait for the person |
| Old bills | Cases with the state "Paid? Not known", named on the card by `BillsPage.oldRows`. **All 5 paid** (`oldPaid`) marks those it showed as paid without a day, so they are in the sum of no month. **Not paid yet** (`notPaidYet`) makes one an open case with its day |
| Case page | Amount, state, one main way to pay (`BillsPage.ways`: a UPI app, the bank app, their page, the code, the paper), **I paid it** with **Undo**, the other ways, and the papers. A code whose sum differs from the bill is not offered. On iPhone a UPI bill offers **Show the code** first, since iOS does not say which app opens |
| What the person typed | `fillBill` writes the amount or the day, or that there is no day, and names it in `typed` of the bill, so its page says "you typed it". A typed sum is also the one on the payment card and in what goes to the bank app. When the PDF of the mail is read later, what was typed, **Not paid yet** and "paid" hold for its bill too (`FolderBill.carry`), but only for the one bill among its papers that has the number or the sum of the bill of the mail (`FolderBill.one`). Bills are counted, not papers: an invoice twice, or with its payment slip, is one bill (`twins`). A bill that is not that one keeps the sum that was read, also when the fitting paper comes later (`released`). When the mail was paid and none fits, or the papers add up to its sum, each of its open bills asks whether it was paid (`asks` in `PaidProof`), and is in no sum until the person says so. The question ends with the first word about the bill itself, or with a reminder that came after the word about the mail, which then asks again as after any payment (`earlier` in `BillCase`). A bill that the person said is not paid is never picked for a later payment of that mail. While it stands, the notices of the bill come on the same days and ask "Is this bill paid?" (`FolderState.askedBills`). They open its page and have no **Done**. It is not in **Waiting for you**, and the model and the export are told that nobody knows whether it is paid. The cases are in `bills-ways.json`, read by `BillLinksTest` and `BillLinksTests` |
| The question | The page of a bill under **Have a look** asks what its reason needs (`BillsPage.ask`). A credit note or a direct debit: "Do you have to pay this?", with **I have to pay it** and **Nothing to pay**, which takes the bill out, or **It is taken by itself**, which makes it a direct debit. Two accounts: "Which account is right?", with both to tap, and a code of the other account is not offered any more. The answer is kept with the bill (`Info.chosen`), so the payment card, which reads the paper again, does not ask a second time and looks up **New account** for the account that was taken; when neither account on the card is that one, it asks. Until the answer, and after it for the other account, the number entry of the paper is left out of the folder, its chats and its export (`FolderState.numbers`). Codes for several payments: "How much do you have to pay?". Any other doubt: "What is the total?", and the currency can be typed when it is the doubt. An answer ends its question, and what else is in doubt is asked next (`FolderBill.answered`). The cases are under `asks` and `answers` in `bills-check.json` |
| Whose bill it is | `BillSide`: after the reading, the server's model is asked once about each open bill (`looked`), and about a settled one without its name, sum or day, with the paper, the mail, its To and Cc and the addresses of the person last, so the words before them stay the same. `sideBills` asks about all that is new and five older ones at a time, and without an answer they wait. `BillSide.side` holds the answer against the addresses, the names and what the person said of others (`Info.side`), and only a company that they said yes for leads to an invoice that they sent. `filled` adds the fields that are blank, and calls a bill paid or a debit only with words that stand on the paper or in the mail. `spoken` is true for a bill that the person said something about, which the look leaves alone, and a bill without `Info.marked`, of an earlier version, is never closed by it. A paper that the person sent is an entry of kind `event` with the label `sent` that keeps the bill in its plan, so no rule for bills finds it, but `BillCases.sent` gives it to the lock of medical papers, with `Info.lock` for one that may have been medical; `sentBill` is the answer of the person and the way back. Held to `bills-side.json` on both phones |
| What a paper says against being paid | `BillUnpaid`, pure, by the cases `unpaid` of `bills-side.json` on both phones. Asked when a paper is read as paid, after the look, and for a mail that confirms a payment |
| What an answer does for the next bill | `BillVendor`, pure, by the cases of `bills-vendor.json` on both phones. An answer stays on its bill (`Info.told`, `noDay`), and a bill that has it from another one names it in `follows` and keeps what it said before in `was`. `follow` frees every follower and works all of them out anew after each change, so the order of bills and answers makes no difference and **Undo** needs no list. Joining, the look and the reading see the bills without the answers of others (`free`). What settles or hides a bill also needs `Info.money`, what the look found on that very paper |
| Not a bill, and its name | `notBill` puts `BillVendor.NO_BILL` in `Info.told` of every paper of the case and marks the steps as gone. `BillVendor.follow` does the same, as `follows`, to a free bill that is one of these once more (`BillJoin.again`, cases `again` of `bills-vendor.json`). A bill that stood beside it when the person answered gets `Info.beside`, so the answer never hides it. `BillCases.medical` keeps a medical one under the lock. `takeBack` brings the case back. `nameBill` writes `Info.named` to every paper of the case. Only what is shown reads it: `payee` stays what the paper says, for the payment, its check and the matching (`BillCase.read`). Two paid bills that may be one: `BillJoin.twice`, rule `TWICE`, cases `twice`. A no is kept on the later one, so nobody asks again |
| May be nothing to pay | When the model reads a bill to pay and the rules read a credit note or a direct debit (`BillRead.noPay`), the bill stands under **Have a look**. Its page, the payment code and **Copy details** say "This may be a credit note." or "This may be taken from your account by itself.", also after the sum was typed. The payment code and **Copy details** also say what the payment card says of a new account (`BillsPage.warn`): "New account. Last time it ended in 000. Call them on a number you already have.", from the kept payees or from the other papers of the bill |
| Paid | The entry names the bill that it closes (`step` in `PaidProof`), so of several bills with the same name and sum only that one is paid. An entry of an older version has no such number and closes the nearest earlier bill with its words that no other entry closes |
| Links between bills | A reminder names the bill it joined (`into`) or may belong to (`ask`), a payment its bill and its mail. These numbers change in an iPhone backup and when two folders become one, so they change along (`renumbered`). One without a new number is matched again, and one to a bill whose twin stays names the twin (`toTwins`). A backup from before that has no `links` mark: a restore drops a link to anything but a bill of the same payee or number, and one that a number made to anything but a bill of that number (`mended`) |

| Section | On the page **All bills**, one heading each: Medical, Power, phone, rent, One-off bills, Fines and fees, Taxes. A section with nothing in it is absent. Each shows its open bills first and two rows before "3 more" |
| Who picks it | `BillSections`: one `choice` question to the decision model for each new bill, sent plain facts read from the paper (the creditor, its first lines, whether it names a contract number, a period, a law or an authority, and its line items), never the picture. From 0.6 the top section stands. Below that the bill goes to One-off bills and its page says "Section not sure". With no answer nothing is kept, and the page draws the reading rules: a contract number or a period is a subscription, everything else a one-off bill. The pick is kept on the bill's step (`section`, `how`), so no migration |
| Move to another section | On the case page, with **Undo**. Later bills of that payee, matched by their letters and digits, follow the move |
| Medical | `BillVisit`: the doctor as printed and the treatment day are what the server's model answered in the reading of the paper (a `person` entry with label `doctor` and an `appointment` with label `treatment`, both held against the paper like every entry) and are kept on the step; no rule or word list finds them, and with no doctor or no day there is no visit line. Cases of the Medical section with the same day and the same doctor, letters only and case ignored, stand under one visit line, "Dr. Muster, treatment 14 October", also when a lab or a billing service sent them. Nothing is grouped by what the treatment was. The same doctor on the same day is also row 3 of the matching table, see Reminders join their invoice. The creditor is a second `choice` question in the same pass as the section, over the lines on top of the paper and the name beside the account; from 0.6 a line stands as the row's name, else the name beside the account does. The case page then says **Owed to** the creditor and **Pay to** the name beside the account. When Your health has exactly one appointment on the treatment day, the case page has **See the visit in Your health**, a link and no copy. The rows stay outside the lock; the paper of a medical case opens only after the lock of Your health |
| Reminders join their invoice | `BillJoin`: the reading asks the server's model for entries of kind `bill` (label invoice, reminder, final or collector with the paper's own word, then number, earlier, claim, fee, interest, costs), each held against the paper like every entry and kept on the bill's step, not as entries. The matching table of [Your bills](../design/bills-folder.md#which-papers-are-one-case) runs when a paper is read, oldest first: row 1 the same invoice number from the same payee or account (a collector's letter needs no payee), row 2 a number it names as the earlier one with a sum that holds, row 3 the same doctor and treatment day (a sum that holds joins, else Compare), row 4 a reminder, final notice or letter of a collector with no number whose sum holds (Compare), row 5 the decision model's `choice` over the open cases, from 0.6 (Compare, never joined), row 6 a plain bill with the sender, the sum and the pay-by day of a listed one, where not both have a number (Compare), row 7 a receipt or paid invoice that stands alone and a bill of the same sender and sum, where not both have a number and the money did not go 28 days or more before the pay-by day (Compare), row 8 a case of its own. Rows 1 to 3 join a bill only when its sum, its pay-by day and its account do not differ from those of the case (`BillJoin.agrees`), else Compare. A number that two bills with different days have already is that of a contract, and the next bill goes where the last one went (`BillJoin.repeats`). A reminder or a final notice with an account that the case does not name is Compare too. A late bill and a direct debit of the same sender and sum are no row, since only the day decides: `BillCases.of` finds the pair each time it draws (`BillJoin.collected`), the answer joins the debit to the bill or is kept on the bill (`Info.apart`), and no late notice is planned for it (`FolderState.collectedBills`). Numbers are compared sign by sign after spaces, amounts to the cent. A plain invoice fits only rows 1 and 6, so a bill that comes every month, each time with another day, stays a case each time. `BillJoin.Group.newest` is the last paper that took over the case, and a copy never does. The question stands on the bill that is still to pay, also when the receipt came later. While its other paper is paid, that bill is "Paid? Not known" after rows 6 and 7. The sum is the open amount plus fee, interest and costs, and the earlier amount that the paper names must be the open amount; else the case says "These do not add up: 187.40 + 2.50 is 189.90, the reminder asks for 192.40." Joined papers are one case under the newest paper: Reminder 1, Reminder 2, Final notice, With the collector, else Late. Older steps leave Your turn. **Same bill** and **Not the same** answer Compare, with Undo. `BillCases.of` finds the two papers of a question by the paper that asks (`Compare.step`), also when either has joined another case, and gives the question to both cases: `compare` on the one, `held` on the other when the accounts differ. `BillsPage.ways` is empty for both then, and `BillCard` looks up its bill by `keptIn` and `keptPaper` for the same. `BillJoin.told` says for which papers "I paid it" counts, and `BillCase.newAccount` names the account of before. A paper that arrives after Paid opens the case again with one line. Notices: 3 days ahead, on the day and once the day after ("A bill is due on 30 December", "A bill is late"), and "A reminder came with a fee of 2.50 EUR" at once. A part payment is not kept yet. The cases are under `join` in `bills.json`, read by `BillJoinTest` and `BillJoinWorkTest`, and `BillJoinTests` on the iPhone. What every pair of papers comes to, in both orders and with and without a number, is in `bills-pairs.json`, read by `BillPairsTest` and `BillPairsTests`. `BillThreeTest` and `BillThreeTests` make every row of three papers from the same file, with the answers in between, and hold rules over them: no paid bill asks for money without a question, no two papers of one number do, no question goes away without an answer, and no other account can be paid into before one |
| Month | A row for each currency (`BillTotals.coin` says which one a sum without any has, or that nobody knows), hidden until the first look is done: open cases due this month or before it (a late one is still owed), and cases marked paid this month, each once. A bill whose amount did not agree with its paper is not counted and the line below says so. A joined case counts its newest paper once, fees included. A paper that waits for Compare is not counted: the earlier case counts as usual, and the line says so |
| Subscriptions | `BillSubs`: the server's model answers the fields as keys of one entry of kind `subscription`, or each as an entry of its own, and `BillSubs.entries` makes one entry of each for the usual checks: provider, what it is for, billing month or year, start, term, notice, renewal, a printed cancel-by day and a cancel link. The provider and the link have to stand on the paper. Start, term, notice, renewal and the cancel-by day come only with a sentence of the paper (`terms`) that says them, so the month that a bill is for is none of them. What it is of a fixed list of kinds, and whether it is delicate, is on each `bill` entry too, since a bill often has no other; only the kind is kept (for [About me](../design/about-me.md#what-caboose-counts)). `FolderWork.kindsAgain` reads the newest two bills of each provider without a kind once more (`FolderTold.kinds`). Code counts the cancel-by day from start and term minus notice only when no day is printed, formats per month and per year with the currency on both and weekday dates, and keeps a cancel link only on the sender's domain. The page lists only what is taken by itself, one row for each provider. With no term or notice the page of the bill offers **Add the contract**. On the subscription card, **How to end it** shows how to cancel (notice, cancel link) when read, else "Not in the papers yet"; **Ends** is its own line when known. A yearly contract gets one Your turn row 14 days before its cancel-by day, with **Keep it** and **Write to cancel**; **Keep it** ends the row for that term. **Write to cancel** opens the provider's cancel page in the browser when the paper links one, with one line on what to do there and **Back to the bill**, else a cancellation mail drafted from the contract with the provider name, sent only through `email.send` and its ask. The section shows the total per month and per year above its rows. The cases are under `subscriptions` in `bills.json` |
| Mail and statements | `BillMail` and `BillStatement`: mailboxes start off in **Your bills** until the person turns them on in step 2 of starting or **Where to look**. How the mails are found is under [How the look works](#how-the-look-works). What a kept paper is, is also the model's word, in entries of kind `bill` read by `BillPaper`: a bill to pay, a direct debit, a paid invoice, a receipt or no bill, with its payee, amount, due day, paid day, account, number and reference, each with the sentence it stands in. Code keeps only what the paper says: the amount among its amounts, a day among its days, the account among its checked accounts, and every other value in its quote. No word list decides what a folder paper is; `BillRead` still reads the bill card in a chat. A bill to pay needs an amount, and a payee or a day. An account is one way to pay it, see [Ways to pay](#ways-to-pay). A direct debit, a paid invoice and a receipt need none. A mail that was read and gave no bill is listed under **Where to look**, "Read, but no bill", and offers **Read it again**, which drops its entries and reads it once more. Verified invoice mails stay open (never auto-closed by later mails or own replies); forged (`failed`) mails are marked doubtful and excluded from bill cases. An attached PDF bill replaces the preliminary bill step read from the mail body by dropping it rather than marking it gone, and a mail whose PDF is the bill still shows the bill's line, so **Read it again** is not offered on it. The chat card still uses `BillRead`'s word rules, including the direct debit warning of **Pay a bill**; folder papers use the model's word. Payment confirmations (`paid`, `paid_day`, `settled` entries checked by `FolderCheck`) close a matching open case with `PaidProof` stored in `FolderEntry.plan` on the `DONE` event, showing "Paid 21 Dec, by mail" (or "Paid 21 Dec, by mail from <Name>" when a different sender confirmed it), "Paid 21 Dec, in your statement" or "Paid, <Name>'s <title>" without ever showing an email address as a source. A receipt or a paid invoice with no bill to join is a paid case of its own, with its day, and a direct debit is a case collected on its day, with no Pay button. A `PaidProof` `DONE` event only matches its own step, never other bills. When a reminder arrives after Paid, the case page offers **I paid, write to them** (sending only after approval through `email_send` / `email.send`) and **Not paid after all**. A shared bank statement is read once in memory (any temp file deleted in `finally`/`defer`), never persisted to `folder_files` or `folder_mails`, and marks confirmed matches paid with `how = statement`. Shared cases live in `bills-mail.json`, read by `BillMailTest`, `BillStatementTest`, `BillsPaidTest` and `BillMailWorkTest` (and the iPhone twins) |

#### How the look works

`BillLook` goes over the whole chosen span of each mailbox that is on, on one connection for each pass (`MailSpan`), and waits like every other reader when a mailbox refuses its password.

| Step | What happens | What is kept |
|---|---|---|
| Headers | All mails of the span, newest first, up to 25 at a time with a short pause. No mail body | One row for each mail: sender, subject, day, whether it has a list header |
| Senders | Ten senders for each question to the decision model: may bills come from here? It sees the name, the domain, up to 12 different subjects and the list header as a fact, never the address of the sender: without a name, or with an address as the name, the domain stands in its place, here and in the question about a mail (`BillMail.who`). Subjects that differ only in numbers or dates are one. A sender that got a no is asked about again with its next subjects, until all were shown | The chance for each sender. Below 0.25 the mails whose subject was shown are not fetched |
| Mails | Only those of the other senders are fetched, ten at a time, and judged one by one as `bill`, `paid` or `other`, from 0.6 | In the folder, bare as `other`, or waiting for the person with its words when the model is not sure |
| A sender looked at again | After **It is a bill**, or a mail that the person found, the mailbox is asked for the other mails of that sender, and those that were left out are judged once more (`senderAgain`). It waits when the mailbox is away | The same |
| New mails | Once the span is done, every new mail is judged by itself, whoever sent it | The same |

A list header is no reason to leave a mail out, since many companies send their bills with one. Talk with a help desk is `other`, also when it names an invoice. The subject of a mail that speaks to the model is not shown to it. The last three answers of the person of each kind go along with the question about a mail as `person_said`: the name or domain of the sender and the subject, both cut short (`BillMail.examples`). They are examples and block no sender; where the model is not sure, the last answer about that very sender decides. Without a decision model the small chat model answers the same questions with one word. A mail that got a yes takes a second word, whether it only confirms a payment, and is `paid` after a clear yes and else a `bill` (`BillMail.SETTLED`). The first question says that a payment that failed, a rest and a thank you beside a new bill count too: without it two models said no to such bills, or answered "receipt" in place of yes, and the mail waited.

| When | Then |
|---|---|
| A question about senders gets no answer in 60 seconds | It is asked again with half as many, down to one |
| One mail or one sender gets no answer, and a harmless question does | It goes last. After three tries the mail waits for the person as not sure, and the mails of the sender are judged one by one |
| The harmless question gets no answer either | The server is away. Nothing is decided, and what is left waits for the next look |
| The mailbox numbers its mails anew (`UIDVALIDITY`) | The headers are fetched once more. When it does so again before the span is done, no header is fetched, the mailbox waits longer each time and the folder says why |

A look that breaks off goes on where it was, and no mail is fetched twice. A mailbox counts as looked at only when nothing of its span is left, and the folder says so only when all of them are. After an update from a version without this look, the whole span is looked at once more, and what the person decided stays.

On Android the rows are in `mail_heads` and `mail_senders`, on the iPhone in `MailHead`, `MailSenderSaid` and `MailBoxSpan`. The words of a row go when its mail is judged, and its name and subject when the model saw the subject and expects no bill. Once a mailbox is looked through, all its rows are without words, and its senders are gone too, also when another mailbox is not done: only the number and the day of each mail stay. A sender that also wrote to a mailbox that is not done stays until that one is. The rows go with the folder and are in no backup: after a restore the span is looked at again, and mails that the folder has are not judged again. The cases are in `BillLookTest`, and in `BillLookTests` on the iPhone, with a mailbox of 3,000 mails. Estimated from the length of the questions, before the bills are read:

| Mailbox | Questions | Tokens |
|---|---|---|
| 3,000 mails of 70 senders, ten of which send bills | 157, of them 7 about senders | About 35,000 |
| One shop with 198 different adverts and two bills | 207, of them 7 about the sender | About 38,000 |
| One shop with 200 different adverts and no bill | 17, all about the sender | No mail is fetched |

#### Ways to pay

| Way | Where it comes from |
|---|---|
| Account | The paper, when its check sum is right |
| Code | The payment codes on the pages of a PDF or a picture, read on the phone, and a `upi://` link in the mail. A code that asks for another sum than the paper marks the bill for a look, and so do two codes that ask for different things |
| When the sum is asked about | `FolderBill.reason`, only for a reason that the page names (`BillsPage.checkWhy`): the rules and the server read two sums or two currencies; something was paid or taken off already and the sum is what stood there before that; the server read none and the paper has a sum that the one to pay does not explain; the words speak of a credit note or a direct debit; the codes ask for different payments, or name another account than the print. Two readings that agree are enough, unless the paper prints a larger sum at words of the total of the same rank: then only the largest passes, or what is left when something was taken off. The smaller one can be a sum before tax. The sum of the rules alone is enough only when `BillSums` explains each other sum on the paper: the same again, net and tax or lines before it that add up to it, the price of one on the line of its sum, or what was taken off. Words such as Nachzahlung, amount due or reste à payer name what is to pay, and Abschlag, deposit or already paid what is taken off, unless the lines above a total add up to it with a payment in part that no word calls paid. A rest is to pay only when something was taken off. The reason is kept as `why` next to `check` in the plan of the step. A bill of version 0.18.1 or earlier has `check` without `why`: `FolderBill.rechecked` looks at it once, at the start of the app or when a backup is restored, from its kept paper and without the server. Nobody knows whether the server read it, so other sums on the paper are no reason there. Only bills with a check and no reason are looked at, and only their papers are loaded. Each one then has a reason or no check, so it is not looked at again. Without its paper it is not asked about, unless its words spoke against paying. A typed sum stays. Shared cases: `bills-check.json` |
| Link | The model names it, and it counts only on the domain of the sender |
| Paper | Always |

A code and a link are shown, never opened and never paid by the app. A bill without an account says "No account on the paper." and the best other way. An amount or a day that is not on the paper is missing and never guessed. A bill without an amount needs a payee, and a day or a way to pay.

A bill that is found more than 30 days past its day, with no reminder, has the state "Paid? Not known": it is not late, not under To pay next, not in Your turn, not in the sum of the month, and gives no notice. The month line says how many there are, and the model and the export are told that nobody knows whether it is paid (`FolderState.unknownBills`). A paper that the person puts in is no old mail, so it is late when its day is over. When its day passed the day before, the notice "A bill is late" comes as for any bill; for an older day none comes, since the person has the paper in hand. The cases are under `late`. The person can say of such a bill that it is paid (`FolderCare.done`) or that it is not paid yet (`FolderWork.notPaidYet`, kept as `owed` on the bill): then it is an open bill with its day, in Your turn and in the sum. Both have Undo. The cases are in `bills-ways.json`, read by `BillWaysTest`, and by `BillWaysTests` on the iPhone.

#### From a chat

A bill scanned or shared in a chat goes into Your bills by itself once there is one, with **Undo** and **Not a bill** on its card; before that the card offers **Start Your bills**. The cases are under `cases`, `sections`, `totals`, `medical`, `join` and `subscriptions` in `bills.json`, read by `BillCasesTest`, `BillSectionsTest`, `BillTotalsTest`, `BillVisitTest`, `BillJoinTest`, `BillJoinWorkTest` and `BillSubsTest`, and `BillCasesTests`, `BillSectionsTests`, `BillTotalsTests`, `BillVisitTests`, `BillJoinTests`, `BillJoinWorkTests` and `BillSubsTests` on the iPhone. See [Your bills](../design/bills-folder.md).

## Many mails

[Folders with many mails](../design/folder-many.md) is the design. On Android `ui/FolderMany.kt` has the page parts, `ui/FolderStart.kt` the guided start.

| Part | Rule |
|---|---|
| Conversations | `Conversations.of` joins mails that share a Message-ID through `In-Reply-To` or `References`, also of a parent that is not in the folder. A mail without them, whose subject has a reply mark, joins the one with its subject. The subject is shown without the marks; what is stored and read stays |
| Automatic replies | `auto` on `folder_mails`, from `Auto-Submitted` other than `no` (RFC 3834) or `X-Autoreply`. Counted apart, never the latest mail |
| No word of the others | That a program sent a mail is not enough: a clinic, a ticket system and a biller send that way too, and their steps, days and bills stay. The reading marks such a mail `auto="true"`; for an absence it gives only an event with label `away` and the person to go to instead. `FolderState.absent` then leaves out what only says the same: in an automatic mail that names the mail it answers (`FolderMail.answer`) and has an `away` event, a step without a day, and a step of the others or a promise on the day of the absence. In doubt the entry stays: a step of the person with a day, a bill, and what the person corrected or confirmed are never left out |
| Without an `away` event | Nothing is left out: a ticket system's "we will look into it" stays a step of the others, with its **No news since**. A folder read before the label existed gets the step of the person back, and the old step of an absence stays as a card of the others below it |
| Links of an old rule | `FolderWork.read` starts with `FolderState.misplaced`, also with no new mail: a step that had given way to a step of the other side, or to one that is left out, gets the link that holds now. Only those rows are written, and the sentences are written anew only when the page shows other steps. Every other link stays, since the answer that joined two steps when folders were [put together](../usage/folders.md) is kept nowhere else |
| News and replies | A mail that asks for news leaves out only mails with an `away` event. **Reply** is there for every step that the page shows |
| Absence | `FolderState.away` is the line after the sentences of the page, from the `away` events, one per person and day, soonest first, and the page shows the first. It ends when its day has passed, or when a real mail of the same sender comes later |
| Not this | On a conversation, `FolderWork.decide` takes all its mails at once, so the rest of the thread follows as for one mail |
| Quoted text | `MailBody.split`: a run of `>` lines to the end with the paragraph before it that ends in a colon, or where the words of an earlier mail of the conversation start, with a header block or a rule line before it. HTML `blockquote` becomes `>` lines in `MailText.htmlToText` |
| Lines | `format=flowed` is joined in `Mime` (`MailBody.flowed`). Plain text is reflowed on the screen only (`MailBody.reflow`) |
| Library | The row says whose turn it is and by when, else the day of the last mail (`FolderWords.stands`) |
| Guided start | `FolderStart` in `FolderDesk.start` outlives the screen, so the person can connect a mailbox and come back. `FolderWork.begin` asks the model for a name and search words from the line, as for a chat, and searches only the chosen mailboxes from the chosen day (`Reach`). The folder is kept at once. `FolderSpan` reads the time from the line |
| A mail by hand | `FolderWork.put` puts an opened mail into a folder, as the person's word |

The cases are in `mail-threads.json`, and those of automatic replies in `auto-reply.json`, which both apps read.

## Share as PDF

`FolderBook` turns the folder into pieces: headings, texts and tables. It is free of Android and tested. `FolderPdf` draws them with `ChatPdf`, the writer for [shared chats](../usage/chat.md), and puts the chosen papers behind them as pictures of their pages, 60 at most.

- Each line has the number of its source, and the list of sources stands at the end.
- Entries that are not checked are left out, and the document says how many.
- A pass is never put in, because who has its code can use it.
- The file is made on the phone. The sheet shows its pages before **Save** and **Share** can be tapped.

## Filed in the drive

`FolderFiler` copies the papers, the mails as PDFs and an overview into readable files. `folders.filed` holds the place that the person said yes to, so a yes counts for one place only. `folder_filed` holds each copy with what the place calls it.

| Place | How |
|---|---|
| Google Drive | The sign-in and the rules of the [Drive backup](drive-backup.md#papers-of-folders) |
| The folder picked for backups | The system's file access, in `Caboose folders` inside it |

| Rule | Why |
|---|---|
| Files go one way and nothing is read back | What somebody changes there cannot change the page |
| A copy that somebody deleted there does not come again | It is in the table, so it counts as filed |
| A copy is deleted there only when the person says so | `gone` marks it. The mark outlives the folder, until the place was reached |
| A name that is taken gets a number | The same file, left from before a restore, is taken over instead. In a picked folder an `Overview.pdf` that is already there is never taken over, since it can be that of an older folder with the same name |
| The overview is made again only when its content changed | Its date alone is no reason |
| An empty folder stays there | Others may have put something in, and the app cannot see it |

`FolderFiling` runs it as a job of Android. For Google Drive it waits for a connection, and what passes by itself is tried again. Each step is written down at once, so a break costs one file at most. The page counts what is not there yet. A full or ended sign-in stands on the page.

The offer on the page comes once for the app, not once for each folder, and only while there is a place. After that each folder has its switch.

## The person's name

`FolderName` on Android (`folders/FolderName.kt`) and iPhone (`Folders/FolderName.swift`) holds the rules for a name the person gives: control signs are removed, runs of spaces and line breaks become one space, the trimmed name is at most 60 signs, and it is refused when empty or when another open or closed folder has the same name without case and accents. `canSave` is true when the trimmed name is valid and differs from `Folder.shown`. The sheet uses the same rules on both apps.

A folder keeps two names: `name` is the app's own, written when the folder is made and by a later reading, and `given` is what the person typed, empty when they use the app's name. `Folder.shown` returns `given` when it is not blank, else `name`. Every screen, search, model tool result, reminder and share reads `shown`. `FolderFit.twin` tries both names where a name decides, and `FolderAsk.pick` accepts either name or the id. A later reading can change `name` but never writes `given`. **Use Caboose's name** writes empty to `given`, and undo restores the earlier `given`. A backup carries both; an older one reads `given` as empty.

## Requests

All go out without tools and say that mails are data. Each ends with the line that asks for [the person's language](context-engine.md#the-persons-language), whatever language the mails are in; names, numbers, addresses and quotes stay as written. Mails of two senders never share a request for entries, so one sender cannot write about the mails of another. They may share the sorting, which is only a proposal to the rules above. A request takes what the window of the model allows, and a long mail is cut in up to six pieces of at most 8,000 characters. Ten mails at a window of 8,192 tokens took four requests in the unit test: two to sort, one to read, one for the sentences.

A mail goes in with a line `files:` that names the files that came with it, from the mail fetched again or from its papers. A paper of a mail goes in marked `file="attached"`, from the one who sent it and under its own name, so that neither reads as something still to send.

After the mails, at the end of the request, stands what the folder knows: the numbers and people that hold, what the person corrected, took out or did, one JSON line each in the order of the entries. So the model gives a known number its known label, and the system prompt stays the same for every folder and every request ([context engine](context-engine.md)). It is made once for each reading. What the model makes of it is held by the rules above all the same.

A request that failed leaves its mails unread. The page says so and offers to try again, and the rest is kept.

## Storage

Tables `folders`, `folder_mails`, `folder_entries` and `folder_files` in `caboose.db`, the last three deleted with their folder. They hold the plain words of mails and [papers](#papers), booking data and the names of files. A folder also has a `kind`: blank for an ordinary folder, `health` for **Your health**, `trip` for a [trip](#the-kind). Medicines, diagnoses and the practice are entries of the health folder with their own JSON in `plan` (`MedicineInfo`, `DiagnosisInfo`, `PracticeInfo`), read only by its parts; `FolderState` leaves them out of the timeline, the next step, the numbers and the sentences. An entry read from a paper waits with `doubt = awaits` until the person taps **Keep**, and `FolderTold.health` names the papers already read for them. `HealthOrders` counts the day a medicine runs out, its order day and its two reminders; `HealthRead` holds the fixed reading instructions and the checks of what a paper says. A locked health folder shows nothing on a page before the screen lock unlocks it, and asks again after five minutes away. A chat reads it without the unlock and changes nothing in it (`AppLock.toolChanges`). `folder_filed` holds the copies in the [drive](#filed-in-the-drive) and no words. Version 16 of the database added `seenAt`, `foundAt`, `fix`, `fixedAt` and `was`, version 17 `told`, version 18 `data`, `filesAt`, `plan` and the table of files, version 19 `paper`, `part`, `file`, `filed` and the table of copies, version 20 `auto` on `folder_mails`, version 21 `given` on `folders`, version 22 `kind` on `folders`, version 24 `reply` and `options` on `folder_entries`, version 26 `place` on `folder_entries`, version 31 `trip`, version 32 `recipe` on `folders`, version 34 `title` on `folder_mails`, version 42 `hintAt` on `folder_mails`, version 43 `photoKind`, `shows` and `lookedAt` on `folder_mails`, and version 44 `photoBy` on `folder_mails`, who set the picture kind (`old` for the background look at an old picture, `person` for the person's kind, blank for an ordinary look). They are in a backup only when it is locked, with closed folders and without offers. The files that the person put in are in it as well. Those of mails are fetched from the mailbox again and not read twice. A restore puts them in place of those on the phone with the same ids, because a card in a chat names its folder by one. A deleted folder is marked and then removed when its page is left, or at the next start.

## On iPhone

| Part | What differs |
|---|---|
| What is not there | Filing in a Drive, and a paper from another app or a bill |
| The line under an answer | The same rules in `FolderOffer.swift`. `FolderOffers` keeps the hashes and the line of each chat in `folder-links.json` in the folder of the store, which is in no backup of the iPhone, and `MailDesk.listed` fetches the mails again with one search by their numbers in each mailbox. It does not look after **Ask another model** or a scheduled run |
| The folder of a chat | `FolderChats` keeps it by chat in the same file, `folder-links.json`, so it is in no backup of the iPhone, as the chats are. Values that earlier versions kept in the settings are moved there at the first start. It is ids only, no words of a mail |
| In Live | New mails are looked for up to eight seconds, as in a chat. When the answer is done, `LiveFolder` shows the newest card of a folder: what was noted with **Undo**, **End and open the chat** for an offer, or **End and open the folder** |
| Storage | One SwiftData model, `Folder`. Its mails and entries are data inside it, so they cannot outlive it. It is in the database of the app, which is in no backup of the iPhone. A folder also has a number, `code`, which the chat model knows it by, and `given` for the person's own name. `toldText` is the `FolderTold` of Android, and `bellData` the notices that iOS was given and that have not come yet |
| Reminders | `FolderRemind` and `FolderCare.swift` are the same rules. iOS starts no app at a time, so `FolderRemind.ahead` plans the next notices, each with the words of its day, as if nothing came in between. Their keys count as said once their time has passed, which `FolderWork.caughtUp` writes when the app runs next. A silence is not planned. What the background finds is said by `FolderDesk.pass` as on Android, a change in the list only, without a sound. The open notice is not changed, so the rest waits for the next morning. Bookings are the same rules too: a change of a booking is found against the trip without the mails that came since the page was last seen. A second notice of a day is never planned, because it would take the place of the first under the same name, so the one more for a booking that changed in its last day comes only from `FolderCare.notice` |
| 64 notices | iOS keeps 64 waiting notices for each app. `PlannedNotices` gathers those of the timetable, bills, letters and folders, plans the nearest that fit beside the place alerts, and takes back the rest. It runs whenever a folder, a card or the timetable changes, when the app opens and when iOS starts the background task. `FolderDesk.planned` keeps what iOS took. Every call goes through `Notices.center` from a queue of its own, and an answer that has not come within 10 s counts as none, because the service of iOS can stall for minutes: a reminder is kept at once and comes with the next plan, and no screen or save waits for iOS |
| A notice | Its id is `folder:<id>:<day>`, one a day. What to do is its title, and what only changed stands under the name of the folder. A locked iPhone hides both, unless its previews are always shown, which is the person's word. The placeholder of the category is "Reminder"; the simulator writes "Notification" where the title is hidden. Only a medicine is named by the rule of `Bell.content`. **Done**, **Later** and **Close folder** need the iPhone unlocked. The tap looks in the mailboxes and opens the page at the step, the silence or the news. The panel about the silence shows only after a look that ended after its time |
| In the background | No new task: `Timetable.serve` runs `FolderDesk.pass` beside the runs, and the wish to be started is at most 15 minutes ahead while a folder is open and a mailbox can be read. There is no mark of `UIDNEXT`, so each start searches every open folder that was not looked at in the last five minutes. When iOS ends the time, the work stops and goes on at the next start |
| The follow-up mail | Written when the person taps **Write the mail**, not with the notice, because a planned notice cannot write. The sheet is the one ask: it shows From, To, the subject and the text, and **Send it** sends without a second question. **Send it** and **Save as draft** are hidden when the mailbox or the level of the tool does not allow them |
| Reply to a question | The same fields and checks in `FolderReply.swift` and the sheet in `UI/FolderReplySheet.swift`. The draft is kept in `FolderTold.replies`. The folder card and the Timetable row lead to it, and the send goes through `MailDesk.settled` and `MailDesk.send` |
| The card | Its message holds the id of the folder, what was noted, and the id of the call, so that **Undo** finds the result to replace |
| A backup | The same fields as on Android, only in a locked one. The number of a folder is its id there, and the card of a chat names that number and the time of the folder, as on Android. A restore from a file without folders leaves those on the phone. What a letter said names the message of its card, as on Android. Papers come along as on Android: those of mails without their files, and with files those that the person put in, named `folder-<id>.<end>`. Bookings and the booking data of a mail come along |
| Papers | The same rules and limits in `FolderPapers` and `FolderFiles`, with the files in `folders/` of the app, closed while the phone is locked unless one is open. The words are read by `FileReader`, which uses PDFKit and Vision, from at most 20 pages, and 6 when they are pictures, as on Android. Two scans of the same pages are not caught, since each makes a new PDF. The page lists the papers in `UI/FolderPapersView.swift`. A pass opens in `UI/PaperOpen.swift` with its code drawn by Core Image, a PDF or a picture in the viewer of iOS. `FolderTrip.papers` gives a booking the papers it comes from and those of its mails, as on Android |
| Share as PDF | `FolderBook` and `FolderPdf`, which writes with `DocPaper`, as a shared document does. The pages of a paper are drawn, not copied as pictures, and a pass cannot be added |
| A letter | What its card adds counts like what a mail says, also for corrections and **You decide**. A tap opens the card. **Done** and **Not done after all** on the card write the step into the folder as on Android, through `LetterBook.change` and `Folder.letter`. A day that the card has a notice for is left out of the reminders of the folder |
| A trip | The same reading, checks and rules, `Bookings`, `PlanCheck`, `FolderTrip` and `Zones`, held against the same shared cases, plus day addresses/**Map**/source links, unified **Add** (`FolderAddSheet`), edit sheet (`FolderFix`), and trip expenses (`FolderExpenses`, `FolderExpensesView`) with receipt offers, two-reading photo verification, multi-currency/day totals and PDF/CSV claim export. **Add to your calendar** makes a call of `calendar_add` with the offset of the place, shows it on the card of the tool and writes after one yes. The menu at the top does it for the whole trip |
| The frame of a trip | The same `TripFrame` rules and cases. What the person set is `Folder.tripData`, the same JSON as on Android, and goes in a locked backup as `trip` on the folder row |
| Receipt cross-offers | Calendar receipts in a folder chat (`AddEventsSlip` / `Phone`) offer **Also add to ...** when the added event fits the chat's active folder; folder receipts offer **Add to calendar** when the added entry has a date and clock time and `calendar_add` is enabled |
| **Keep track of this** on a mail | No page shows a mail of the mailbox, so it stands below the step of an answer that read the mail |
| When it looks | The same five minutes, and by pulling the page down |
| While mails are read | What the person decides counts at once. What it brings in is read when the current reading is done |
| After leaving the app | The reading has the half minute that iOS gives, and goes on when the page is opened again |
| A small window | An answer may take half of the window, because the list of entries is long |
| The tool | The same text. `start` needs a mailbox that may be read. With a folder on the phone every chat has the tool from its next question on, and a temporary chat never has it |
| Your health | `Folder.kindName` (`"health"`) and `Folder.locked` travel in `FolderCopy.Row` (`kind`, `locked`). Medicines (`MedicineInfo`) and diagnoses (`DiagnosisInfo`) live as `FolderEntry` rows (`medicine`, `diagnosis`) with `Doubt.awaits`. `HealthOrders` computes repeat order days, Your turn rows (`ActionsDesk`) and two 09:00 medicine reminders (`FolderRemind`, `FolderBell`, plain text only when locked). `HealthRead` and `HealthCheck` read health papers once more against `health.json` rules into **Check these** and **Diagnoses**. `ExplainTail` sends the exact guide once at the tail of the first message of an Explain chat (stored separately in `ExplainChats` inside `folder-links.json`), with the fixed **Whom to call** card in `UI/HealthViews.swift`. `HealthLock` gates locked folders and Explain chats with `LocalAuthentication` (`.deviceOwnerAuthentication`) and a 5-minute away timer; health papers use `.completeFileProtection`, a chat reads a locked folder and `FolderTool` changes nothing in it (`AppLock.toolChanges`) |

## Known limits

- With several mailboxes, nothing is said about a silence while one of them cannot be asked.
- The alarm of a reminder needs no permission, so Android may bring it up to an hour late.
- A change that is read at night and is about a booking before 7:00 is never said, because of the quiet hours.
- The words of a photo can be misread. An entry from it is checked against those words, not against the photo.
- A letter that is kept in a folder adds what it says and not its file. The file can be put in as a paper.
- A folder that was read before there were trips keeps its entries as they are. Only mails that come later can bring bookings into it.
- A pass in a link instead of an attachment is not fetched.
- `Zones` knows the larger airports. For others the time is "local time" unless the data has a zone.
- A look takes the newest 50 mails for each sender and number in each mailbox. More than that since the last look are not seen. Your bills has no such limit, see [How the look works](#how-the-look-works).
- A folder is not found by meaning: "my broken notebook" names no folder called Laptop repair. The model then has to call the tool.
- Papers in a chat do not lead to the line under an answer, only mails do.
- Asking to keep track of a matter that has a folder shows that folder. What the person wrote in the chat before is not added to it.
- Taking out a step does not say that it is done, so an older step without a last day can come back.
- Sent mails are found only where the mailbox has a folder for all mail.
- Older mail quoted below a reply is cut at lines with `>` and at dividers. Other ways of quoting stay in.
- A regular expression on a phone is ICU, not the one of the JVM: a set that begins with a colon and a later `:]` is an error there, and the JVM takes it. `RegexSetsTest` looks for such a set in the sources of both phones, since a test of the pattern on the JVM cannot show it. In 0.12.0 one in `PlanCheck` took the app down at every booking that was read.

`folders.json` holds cases that both apps have to pass. `meant` and `hints` say which folder a message brings up and what follows. `said` is what a person writes in a chat, what is kept of it, and what later mails do to it. `decisions` are corrections followed by later mails from `follow`, and `twins` says which finds are the same matter. `trips` has mails with and without booking data, what each gives, whole journeys with what is next at a given moment, and the reminders of bookings. `papers` says what is kept of the words of a paper beside those of its mail. `edit` covers folder-edit routing (`sprind-summit` and tool description routing against `calendar_add`), adding mails and typed entries, `change` and `remove` rules, undo, tail line, photo two-reading agreement vs **Compare**, receipt offers, dedup, per-currency/day totals, and CSV/claim output. `reminders` has the cases of one moment, and `ahead` the notices that follow each other when nothing else happens, which is what the iPhone plans. `FolderCasesTest`, `TripCasesTest` and `FolderEditTest` read all of it, `FolderTests`, `TripTests` and `FolderEditTests` on the iPhone do the same. `reminders` and `followup` are read by `FolderRemindTest`, and by `FolderRemindTests` on the iPhone, `offers` and `meant` by `FolderChatTest`, `papers` by `PapersTest`. `replies` and `replyDrafts` hold the reading, choices and draft checks of a reply, `visits` holds invitations that become a visit step with their place, and `turns.open` holds two open steps where a later question does not take the place of an older contract step.
