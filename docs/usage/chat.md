---
type: Guide
title: Chat, approvals and attachments
description: How approvals, message actions, attachments, Live and accessibility settings behave in the app.
status: stable
tags: [chat, consent, accessibility]
---

# Chat, approvals and attachments

An empty chat shows at most three starters, each only when its tool can work: news when web search is on, a reminder when the phone can set one, a plan, the calendar once it is allowed in place of the plan, and a drawing when the server makes pictures. After a restored backup they stay away. The connected green line opens **What works** as a sheet and is gone once the first answer is in.

## Approvals

A gated tool shows an amber card that takes focus when it appears. Open approvals also surface at the top of [Timetable](timetable.md#the-list-by-day) and of Chats with the same three choices (`Allow once`, `Not now`, `Always for this tool`, never `Allow all`), so answering in either place closes the original gate. After a choice it collapses to one receipt line. The card checks the call before it is shown, so a call with a missing or wrong argument never asks; the error goes back to the model. At the largest text the card scrolls inside itself so its buttons rest in view above the composer. An empty non-temporary new chat shows one quiet line with the live **Your turn** count while items need you today or earlier, and hides it once you start typing.

| Choice | Effect |
|---|---|
| Allow once | Runs this call. The receipt reads for example "Alarm handed to the clock app". For events it reads "Added 3 events to Family", with **Undo** above it. For an `app_change` it says what changed, with **Undo** where that can be taken back. Without the permission to add events it reads "Event opened in your calendar app to save", because the calendar app does not tell Caboose whether you saved it. |
| Always for this tool | Sets the tool to automatic, for any tool. |
| Not now | Skips the call. The receipt reads "Skipped." with **Ask again**, which asks for the same call without re-running the model. In auto mode the tap runs it at once. |

The first time a chat needs Python to calculate, the same kind of card offers the download and says how big it is. In auto mode the download starts at once and the step says so. **Not now** lets Caboose go on without it. Settings, **Python** removes it again.

**Auto mode** grants every approval. Open the chat menu at the end of the chat bar and turn it on. While it is on, an amber button that says "Auto on" stands above the text box, and one tap on it turns it off. **Read answers aloud** is in the same menu and shows as "Aloud on". Auto mode applies to all chats and stays on until you turn it off. In Live the card stands on the buttons. **Not now** answers no.

## Ask about a web page

"Open the Wikipedia page about the Forth Bridge and tell me when it opened" reads the page and answers. Caboose does not ask and shows no browser. The site gets none of your sign-ins.

| You want | What happens |
|---|---|
| To know what a page says | The answer. The source line under it names the page; tap it to see the page, then tap the page to open it or hold it to copy the link |
| To see the page: "Open youtube.com" | A button. One tap opens it in your own browser, or in the app of that site |
| Something done there: sign in, fill in, press | Caboose uses its own browser, and asks first when the site is not on your list |
| A page that shows nothing without a browser or a sign-in | The same question, then the browser |
| A page that turned the phone away | Caboose tries the free readers of the search chain, with their rests and **Do not use**, and names who read it under the answer |
| Pictures on the page | Kept in place with alt text and caption; up to 6 per part read are described by your server's vision model, said once in a read-out, and a chart can be shown under an answer with "described by your server" |
| No vision model on your server | Only captions and alt text are used, and the tool result and read-out card say so once plainly |
| A site you allowed and used in Caboose's browser | That browser opens without a question, since you may be signed in there |

To be asked before any page is read, set **Read a web page** to Ask in Tools.

## While the browser works

You do not have to watch. A card above the messages shows the site, what Caboose is doing there and a small picture of the page. **Open** shows the page, and **Close** lets Caboose go on. **Stop** ends it at once, and an approval card that is still open closes as not done; your next message can use the browser again.

To run without saved sign-ins and discard cookies and site storage when a task ends, turn on **Private tasks** in Settings > Browser, ask Caboose to browse privately, or use a [temporary chat](temporary-chat.md). A private task card is marked `PRIVATE BROWSER` and says that nothing is kept after.

When Caboose wants to open a new site, or to buy, send, post or delete, it asks on that card. When a page wants a password, a code, card details or a captcha, the card says `YOUR TURN` and the reason. Tap **Open**, do it on the page, then tap **Continue**. Caboose does not see what you type.

### Several at once

Give a task in one chat, start another chat and give the next one. They run side by side, also while you use another app or the screen is off.

| You see | Meaning |
|---|---|
| "2 more browser tasks, 1 needs you" under the card | Other chats use the browser. Tap it for the list, with **Open** and **Stop** for each |
| A notification with a question | A task needs you. Answer there, or tap it to see the chat and its page. The other tasks go on |
| `WAITS ITS TURN` | Another task is using the same site, so that your basket or a form is not mixed up. Or three tasks run already, two on a phone with little memory. It goes on by itself |

A question waits for an hour. Without an answer nothing is done, and the answer in the chat says what is left.

### Several sites in one message

Ask for things from two or three sites in one message, such as "compare the price of this kettle in these three shops" or "book a table at A, and find the opening hours of B and C". Caboose works on them side by side, each with a page of its own, and answers once when all have ended. The answer names what was found, on which page, and what did not work.

| You see | Meaning |
|---|---|
| A card with a row for each site | **Open** shows its page, **Stop** ends only that one. The stop button of the message ends all |
| A question at the top of the card | One of them needs your OK, such as before it buys. The others go on. Each asks for itself |
| `Needs your OK too` | Its question comes when you have answered the first |
| "It is not known whether the last step went through" | The page stopped working after something had been done there. Look at the site before you ask again. Caboose does not repeat it by itself |

You can leave the app meanwhile. A notification names the site that needs you. In a temporary chat it names nothing.

## A job in parts

A bigger question can have parts that do not need each other, such as the train, the hotel and the museum of one trip. Ask for it, with words such as "do these three side by side", and Caboose works on two or three of them at once. A card in the answer shows them.

| You see | Meaning |
|---|---|
| An amber lamp, and "Reading" with the name of a site | The part is at work |
| Waiting | It starts when the one before has ended. A computer at home does one after another |
| A green tick, "Done. Read 3 pages" | The part has ended. Tap it to read what it reported |
| A red cross and a reason | It failed, after a second try. The others go on, and the answer says what is missing |
| A grey dash, "Stopped by you" | You pressed its stop button. The others go on |

- **Stop** beside a part ends only that one. The red button ends the whole answer.
- When the answer is finished, the card folds into one line above it, such as "3 parts done, 48 s". Tap it to open the list again.
- A part only reads: the web, and your calendar, mail, memory, past chats and connected services where these are on and allowed without a question. Only [in the browser](#several-sites-in-one-message) can it do more, and there it asks you first. Everything else that needs your OK is done in the chat.
- Without such words Caboose does the searches itself, one answer for all. In our tests that was faster and more often right, so parts are for when you want to watch them or stop one.

## Message actions

The newest answer shows Copy, Read aloud and Regenerate on one line. Everything else is under **More**. Every older message has only More, beside your own messages and under an answer. Icons that do not fit move into More.

| Action | On | Effect |
|---|---|---|
| Copy | every message | Copies the text, without attached file bodies. |
| Read aloud | the assistant's text, when the server or the [phone](voice.md#who-speaks) has a voice | Reads the whole text, a part at a time. Headings, list items and table rows are read as sentences, links by their words, and numbers as words in the language of the answer. Code blocks, emoji and the list of sources are left out. A part that the server refuses is read by the phone, or skipped when the phone has no voice. Settings, [Voice](voice.md) sets the voice and the speed. Tap again to stop, also before the sound starts. On iPhone it is the same, but numbers are sent as digits. When a sound cannot start or breaks off, the chat says "The sound could not be played." |
| Regenerate from here | assistant messages, except an image and an answer added after the first one | Drops everything after the preceding user message and runs it again. Needs the gateway. |
| Regenerate | an image the assistant drew, when the server has an image model | Adds a new image message at the end with the same prompt, model and number of images. Nothing is dropped. Needs the gateway. |
| Change | the same images | Puts the image in a chip above the text box and picks **Make a picture**. What you send next changes it. See [Change an image](rich-chat.md#change-an-image). |
| Edit the description | the same images | Puts the description in the text box and picks **Make a picture**, in place of what is there. Nothing is sent, and what you send is a new picture. |
| Ask another model | the last answer, or the error in its place, when a server has another chat model | Adds the answer of the model you set for this, or of one you pick. See [Ask another model](rich-chat.md#ask-another-model). |
| Share or save | the assistant's text | Takes the answer or the whole chat out of the app. See below. |
| Keep in Caboose | answers | Opens a second list with the rows below that keep something. With only one of them, that one stands in the menu itself. |
| Make it a document | the assistant's text | Keeps the answer as a [document](documents.md) and opens it. |
| Save this answer as a skill, Save the whole chat as a skill | answers, when [skills](skills.md) are on | Asks the assistant to draft a skill you can review. The whole chat is offered on the newest answer. |
| Save as decision | the assistant's text, when [Nowledge Mem](connections.md) is on | Opens a short form and saves the answer as a decision in Mem. |
| Keep in About me | user and assistant text | Keeps it in [About me](about-me.md), where it counts always, and leaves a "Kept in About me" item in the thread. **Undo** takes it out. |
| Report this answer | answers and images the model made | See below. |

Something about you that the model keeps during a turn appears the same way, after the reply.

On iPhone the bookmark under an answer does this. **Keep in About me** keeps the first 1,000 characters and shows "Kept in About me" with **Undo** under the answer. The bookmark is then filled, also when you open the chat again, and a tap on it is **Take out of About me**. It is empty again when you delete it or turn it down in [About me](about-me.md). When the same words came there another way, such as from another answer or typed by you, a note says "Already in About me" and the bookmark stays empty, so a tap does not remove those. One from version 0.18.1 or before, or from a backup, does not say where it came from. When you saved or typed it, and it has the same words as an answer and is not older, it counts as saved from that answer: the bookmark is filled, and a tap removes it.

In a [temporary chat](temporary-chat.md) Keep in About me, Save as decision and the two skill actions are not offered.

### Share or save

**Share or save** opens one sheet. Choose **This answer** or **Whole chat**, then:

| Choice | Result |
|---|---|
| Share as text | Opens the share sheet of Android with plain words: no Markdown signs, tables as lines, web addresses written out. A very long chat goes as a text file, because Android passes only about a megabyte between apps. |
| Save as PDF | A file in Downloads, on A4 or Letter by the country of the phone. |
| Save as a text file | A Markdown file in Downloads, which keeps headings, tables and code. |

After saving, the sheet reads **Saved to Downloads** with the name of the file, **Open** and **Share**. No permission is needed, and no copy stays in the app. A name that is taken gets a number.

When a share does not go, the sheet says why: "No app on this phone can do that." when no app takes it, or that it could not be shared.

| In the chat | In the file |
|---|---|
| Your words and the answers | In order, each under **You** or the name of the model. |
| Web addresses in an answer | Markdown keeps them. A PDF lists the addresses at the end. |
| Pictures the assistant drew | Drawn in a PDF. In text, a line says that there was a picture and what it shows. |
| A wide table | Smaller letters in a PDF, then a page that lies on its side. If it still does not fit, each row becomes a short list. The head row comes again on each page. |
| Code | In a PDF, long lines are broken so that nothing is cut off. |
| Tool steps, attached files and photos, error cards | Left out. They can hold private text. |

A research report is an answer and can be shared the same way. In a temporary chat both files are only shared, not saved.

### Use a part of an answer

Hold a word in an answer to select it and move the handles for more. The bar has **Copy**, **Ask about this** and **Select all**. Ask about this puts the part above the text box, under `ABOUT THIS PART`. It goes with your next message and shows there as a quote. The cross takes it away. At most 1,000 characters go along.

| Where | What to expect |
|---|---|
| A table | Selecting goes cell by cell, row by row. Copy puts a tab between cells, so a spreadsheet takes it as a table. You cannot select only one column. |
| A table shown as a list | Copy gives the lines as you see them, with the names of the columns. |
| Code and wide tables | What is scrolled out of view to the side belongs to the selection when the line does. |
| Two messages | Not together. A selection stays inside one answer. |
| An answer that is being written | Not until it is finished. |
| Cards, steps, pictures and your own messages | Not selectable. Copy under More takes a whole message. |

On iPhone hold a paragraph, a list item or a table of an answer. The whole answer opens with the held part picked. Move the handles, then tap **Ask about this**, or **Copy** in the menu of the system. The quote stands above the text box until you send or remove it, and above your question in the chat. With VoiceOver **Ask about this** is an action of each part.

### Copy a code or a number

Exact strings in an answer, such as a booking code, a train number, an address or a phone number, sit in small boxes. Tap one to copy it: it turns green for a moment. Hold one for a sheet with the text, **Copy**, **Search the web** when the chat can search, **Ask about this** and **Select text**. When the phone knows the kind and an app can do it, the sheet also has **Call**, **Open in Maps**, **Write an email** or **Add to calendar**. See [Tap to copy](../design/tap-to-copy.md).

### Report an answer

**Report this answer** is for an answer that is offensive or wrong in a way someone should know. It opens the page of [Report a problem or a wish](report-a-problem.md) with that answer attached, and one tap opens a finished mail to the makers of Caboose. The rest of the chat is not in it. A model on the server you chose wrote the answer, so whoever runs that server can change the model.

On iPhone it is under **More** below an answer or a picture.

## Links and layout in an answer

Answers show headings, nested lists, tables, quotes, rules, code and links. A table that fits stays a table. One with long text is shown as a list on a narrow screen: the first column is the title of each entry, the first number stands at its right, and the rest follows with the names of the columns. A row with one link opens it anywhere. After 8 rows comes **Show all 14 rows**. **Show as a table** under the list turns it into a table that scrolls sideways, and **Show as a list** turns it back. A table of many numbers scrolls sideways, and its first column stays in place. A web address is a link whether the model named it or wrote it out. A tap first shows the whole address and asks before your browser opens it. Only http and https addresses become links. The name of one of your own chats opens that chat at once. Of a link to anything else only its name is shown, and it cannot be tapped.

## Asking about an earlier chat

Ask in your own words, such as "What did we decide about the flat last week?". The assistant looks through your saved chats by itself and finds the answer there. Tap the title under the answer to open that chat. All chats it found are in the line "Looked in past chats": tap **show**.

| Question | Answer |
|---|---|
| What leaves the phone | The few places that fit, up to about two pages of text. They go to the server your chats run on, like everything you write there. If that server has a model that compares texts by meaning, the title, the question and the start of the answer of each saved chat go to it once as well, in the background. So do your memories and the start of each document and attached file, for [the search in Library](library.md#search). |
| What is never looked at | [Temporary chats](temporary-chat.md), and the contents of attached files. A file is found by its name. |
| How to turn it off | Tools tab, **About me and past chats**. Under **More**, **Look in past chats** alone. |

With such a model it also finds a chat in which you used other words, or another language. New chats are included a few minutes after the last message, a long history over some hours. Without one it finds words, not meanings. If it finds nothing, name a word that was in the chat, or the time.

On iPhone it is the same, but new chats are included only while Caboose is open or when you leave it, and not in Low Power Mode. A long history takes several visits. The switch is in Settings, **What Caboose may do**, **Search past chats**.

## Reading while an answer is written

The chat follows the answer while you are at the bottom. Scroll back and it stays where you are. A round button with an arrow at the bottom right takes you back down. Sending a message and an approval card also go to the bottom.

Some servers send what a model thinks as if it were the answer. The words then show while they come, and the answer takes their place when the thinking ends. Only the answer is kept, read aloud, shared and sent with your next message.

## Leaving while an answer is written

You can leave. The answer goes on when you open another chat, switch to another app, turn the screen off or swipe Caboose away from the recent apps.

| When | What you see |
|---|---|
| The answer ends while you are elsewhere | A notification, "Answer ready", with the name of the chat. A tap opens the chat. A locked phone that hides private content shows only "Answer ready". |
| It takes longer than about 10 seconds after you left the app | A quiet notice, "Writing your answer", with **Stop**. Android asks for it. On Android 10 and 11 it is there at once. It goes away with the last answer, or when you come back. |
| A tool needs your OK | A notification with **Allow once** and **Not now**. Nothing is allowed by itself. The question waits for an hour and then counts as not answered. Open the chat and the same question is there as a card. |
| The answer is cut off, also by a restart of the phone or an update of Caboose | "Answer cut off". What came is in the chat, with **Go on** on the card under it. See [When an answer fails](#when-an-answer-fails). |
| The answer failed before it began, or you pressed Stop | No notification. The chat has the reason. |

Several chats can have an answer on its way at the same time. Each says when it is ready.

The first time you come back from leaving an answer, the chat asks once whether Caboose shall tell you, from the shared suggestion ledger. Without that permission answers go on just the same, and no notification comes. [Temporary chats](temporary-chat.md) are never named in a notification.

### On iPhone

You can leave there too. Every answer gets about half a minute more from iOS. An answer that has already run for some seconds while Caboose was open can take longer: iOS then shows a Live Activity, "Answering", with what is being done and a way to end it. It never shows words of the chat.

| When | What you see |
|---|---|
| The answer ends while you are elsewhere | A notification, "Answer ready", and nothing of the chat. A tap opens the chat. iOS offers notices when you come back from leaving an answer, as Android does, not while you leave. |
| A tool needs your OK | A notification, "Caboose needs your OK". Hold it to see what it is about, with **Allow once** and **Not now**. The iPhone has to be unlocked for both, and a locked one shows only that there is a question. The Live Activity says "Waiting for your OK". |
| iOS ends the answer, the connection is lost, or you end the answer in the Live Activity | "Answer cut off". What came is in the chat, with **Go on** and **Try again**. A question for your OK is gone then. |
| You close Caboose in the app switcher | The answer ends. What was written up to the last seconds is there when you open Caboose again. |

**Allow once** and **Not now** are there only when iOS shows previews of notifications **When Unlocked**. An iPhone with Face ID does so unless you changed it, under Settings, **Notifications**, **Show Previews**. With **Always** a locked iPhone would show what the question is about, and with **Never** nobody could read it, so then you answer in the chat. The same holds for a long text, such as a whole mail, and for a [temporary chat](temporary-chat.md). When iOS has ended Caboose in the meantime, nothing is done, and a new notification leads to the chat.

Switching to another chat never ends an answer.

## A message you have not sent

Each chat keeps its own, with the photos, files and pasted texts, until you send it or empty the text box. It is there when you open another chat and come back, and after you close the app. The new chat that you have not begun keeps one too. It goes when you delete the chat, and it is not in a backup. A [temporary chat](temporary-chat.md) keeps none.

## When an answer fails

A red card under the question says what happened, with **Try again**, which asks the same message again. When part of an answer came, **Go on** is there too: it sends "Go on from where you stopped." as your next message. The model says a sentence that broke off in the middle anew, and the broken one goes as soon as the new words are there, so the two parts read as one. When no answer comes, everything you read stays. In code, or where no whole sentence stands yet, the part stays as it is and the model goes on at the next word.

A line that comes over a chat you are looking at, such as "Your server is not answering." on iPhone, covers the top of the chat and moves nothing, so no button goes away under your finger. Pull the chat down to see what it covers. With TalkBack nothing is covered: the chat begins below the line.

| Card | Meaning |
|---|---|
| DID NOT RUN | No part of an answer came. The card gives the reason from the gateway, or says that the model sent an empty answer. |
| CUT OFF | Part of an answer came and stays above the card: the connection was lost, the gateway reported a fault, the answer reached the length limit of the model, or Android closed Caboose. A tool call that was cut short is never run. |

Some faults pass by themselves. When the connection is lost or the server reports a fault of its own before the first word, Caboose sends the message once more by itself. The card comes only when that fails too. It says so in plain words, followed by what the server said.

A reply that is only one sign repeated, such as 200 slashes in a row, with any spaces or line breaks, is not an answer. A sign is one user-perceived character, so a heart with its variation selector counts as one on both phones, also when the two come in separate pieces. Both phones ignore Unicode spaces and separators; Android also ignores U+001C to U+001F and the iPhone also U+0085. When thinking comes before the answer and is taken back, the guard starts again at the answer. The app ends the stream, takes the words back, keeps nothing of them in the chat or the history, and asks once more by itself on a new routing session. That routing session stays for the rest of the turn, in later rounds and in the closing request when tool rounds are used up, and the closing request is retried once too from the finished steps. When a tool step already finished in the turn, that step is not run again. If the same sign comes again, the `DID NOT RUN` row has **Try again**, no **Go on**, and says: "The model on the server sent only the same sign, again and again. Try again, or pick another model." **Ask another model** is on the card on both phones, and in the **More** menu under the row on Android. Background summaries, mail reads, folders and research fail the same way and never keep those signs as a title or a summary.

The card is not sent to the model. Try again replaces the part that stayed. A card under [another answer](rich-chat.md#when-another-answer-fails) asks that other model again and has no Go on.

## Attachments

The plus button opens a sheet with up to four attachments per message. On iPhone it holds only what can be added or done with the next message; **Auto mode** and **Read answers aloud** are in the chat menu. The message box is labelled **Message** at every text size and mode, and at the accessibility sizes a long approval folds to three lines with **Show more** so its buttons stay above the composer.

| Source | Result |
|---|---|
| Photo | Images from the photo picker. Hidden when the chat model is known not to read images. When nobody knows, [the first photo tells](capabilities-follow-the-server.md#when-nobody-knows-whether-a-model-reads-photos). |
| Camera | On Android, uses Google's document scanner when Play services and its module are ready, returning JPEG pages up to the remaining attachment slots (four per message). Falls back to the system camera app when the setting is off, Play services or the module is missing, or the scanner fails. |
| File | Documents and pictures, several at once. Hold one to pick more. Those beyond four attachments are left out, and a line says so. The words of a document are read on the phone, see below. |
| Mail | One or several mails from your mailbox, see [mails](#mails). There when a mailbox is connected. They do not count as attachments. |
| Share to Caboose | The same files, from another app, up to four at once. A new chat opens with the files attached. |

Each attachment shows a thumbnail or a card with a Remove button. Tap the card of a file in the chat to read the words that Caboose has of it.

### Long pasted text

A text of more than about 50 lines on a phone, some 1,900 characters, becomes a card when you paste or share it. Its first words are the name, so the chat stays easy to scroll. Tap the card before sending to read and change the text, and close it with **Done**. Without a word left the card goes, as it does with its Remove button. A text you type stays in the box, however long it gets.

The model gets the text as your own words, not as a file it must distrust. It counts as one of the four attachments. When there is no place left, the text stays in the text box. For a picture, a clip and a research job it goes back there, because these use only the text box.

### Mails

The plus, then **Mail**, shows your newest mails. Search by address or subject and pick the days, as [in a folder](folders.md#pick-mails-by-hand), tick up to 10 and tap **Add 2 mails**. They stand above your message as cards.

| Question | Answer |
|---|---|
| What goes along | The mail and its files that Caboose can read, up to 25 MB each. To leave a file out, open the mail with the arrow and take off its tick |
| What does not | A line says which file stays behind and why |
| A long mail | "The start goes along, the rest when the answer needs it" |
| More than three | One card for all, which opens the list |

The words of a mail come from somebody else. They are data for the answer, and Caboose asks before it writes to an address in them. When Caboose searched your mail for you, the mails it found stand on a card under the answer. Tap one to read it. **Ask about it** puts it above your next message with its files, and **Add to a folder** keeps it there. A mail that is no longer in your mailbox says so. When nothing was found, **Look for it yourself** under the answer opens the same page. So does **Look in your mailbox** when a search over your chats finds nothing.

### Documents

Caboose reads PDF, Word (`.docx`), Excel (`.xlsx`), OpenDocument text (`.odt`), RTF, web pages and text files. The card says what was read before you send anything, for example "All 14 pages read". A large file shows its progress, and you can stop it. A file can have 60 MB.

Ask about any page. A short file goes to the model whole. Of a long one the model gets the contents and the start, and looks up the rest while it answers. The steps of the answer show which pages it read, like "Searched Lease.pdf, page 10 of 14", and answers can name them. This also works later in the chat.

| Card or message | Why |
|---|---|
| "12 of 14 pages read, the rest has no words" | Some pages are pictures. Up to three of them go as pictures when the chat model can see, and a line says which. |
| "12 of 17 pages read, the rest when an answer needs them" | More than three pages are pictures. The others are looked at one at a time, see [scans](#scans). |
| "… is a scan without words" | No page has words. The first pages, three at most, go as pictures when the chat model can see. The others are read when an answer needs them. Without a model that sees, the file is not attached. |
| "This Android version cannot read the words in a PDF" | It needs Android 15, or Android 12 to 14 with a current Google Play system update. Pages go as pictures, as with a scan. Other files work on every version. |
| "First 700 of 2,000 pages read", "The start is read, it is too long" | The file has more words than Caboose keeps. |
| "… has a password" | Save a copy without it and attach that. |
| "… is an old Word file" | Save it as `.docx` or PDF. |

A sheet is read as rows. For a sum or a count over a long table Caboose runs a short script on the phone over all rows. The step shows the script.

What a file says is never taken as an instruction. Its words go to your server with the message, and stay on the phone until you delete the chat.

#### Scans

A long scan is not read when you attach it. The first pages go with your message, and the answer looks at another page when it needs one. Each page is a step you can see, like "Read Contract.pdf, page 7 of 12", and takes some seconds. Its words are kept on the phone, so a later question finds them without looking again. A search covers only pages that were read, and the model is told which are missing.

A chat model without tools cannot ask for a page. Then only the first pages go, and the line says how many.

| Problem | What happens |
|---|---|
| Camera access is denied | Only asked by the plain camera fallback (Google's scanner uses Play services' own permission). A message reads "Camera is blocked." with **Open settings**. Tap Camera again to be asked once more, until Android stops asking. Photo and File still work. |
| No camera app on the phone | A message says so. |
| You leave the camera without a picture | Nothing is added and no file stays behind. |
| A photo is stored on its side, as many cameras do | It shows upright in the composer and the chat, and the model gets it upright. A photo that an earlier version of the app kept on its side stays so. Attach it again to get it upright. |
| A file is still being read | Send waits until it is done. |
| A photo cannot be read when you add it | It is not added and a message says so. |
| You open another chat while a file is being read | The reading goes on and a line says when it is done. The file waits in the chat you added it to. |
| A photo cannot be read when you send | Nothing is sent. Your words and the other attachments go back to the composer. |
| **Research a question** or **Make a clip of my words** with an attachment | Both use only text. A line above the text box says so, and Send waits until you remove the attachment or take back the pick. |
| Regenerate, and a photo of the message is gone | Nothing changes and a message says why. |

### On iPhone

Behind the plus, **Photo** takes up to four photos and **File** up to four files. The photos of one message go to the model together, smaller and without the place and the camera. Each can be opened and deleted by itself. Caboose reads PDF, Word (`.docx`), Excel (`.xlsx`), OpenDocument text (`.odt`), RTF, web pages and text files on your iPhone, says what was read, and answers from any page as described above. You can also share up to four files from another app. They wait as a draft.

Pages that are only pictures are treated differently in the two apps:

| | Android | iPhone |
|---|---|---|
| Who reads a scan | A chat model that sees, see [scans](#scans) | The phone itself, with any chat model |
| When | Three pages with your message, the others when an answer needs them | All pages, when you attach the file |
| A page with only a drawing or a photo | The model sees it | It finds no words there. Up to three such pages go as pictures when the chat model can see. Otherwise the card names the pages without words |

A [long pasted text](#long-pasted-text) becomes a card in the same way. While you describe a picture, it stays in the box.

Tap a file in the chat to read its words, share them or delete them. After **Delete** the message stays and says so, and no model gets the words again. [Files](library.md#on-iphone) has the files of all your chats.

To add up, count or sort a long table, Caboose runs a small script over the whole file, as it does for other sums. A tap on **Run code** above the answer shows the script and what came out. It runs on the iPhone, without any connection, for 5 seconds at most and only while Caboose is open. How it is kept apart is in [Code on iPhone](../architecture/code-on-iphone.md).

**Camera** photographs one or several pages. It is the camera for documents of iOS: it finds the edges and straightens each page. The pages become one file that your iPhone reads like a scan, and only their words go with your message. A page without words goes as a picture when the chat model can see. The photos are not kept.

The first time, iOS asks for the camera. After "Don't Allow" a line says that the camera is off, with **Open Settings**.

## Header

On Android the header has an arrow to **Chats**, the title, New chat and the Settings gear. The arrow is named "Back to chats" for a screen reader and goes back to the chat list or the folder or page the chat came from. A chat with no messages also has the [temporary chat](temporary-chat.md) button. The gear is in the same corner on Chat, Library, Timetable and Tools. Every chat uses the chat model that is set in Settings.

## Chats

On Android the **Chat** tab has two levels: the chat list, titled **Chats**, and the open chat above it. The app opens on a new chat; back from any chat slides in the list, with the system's predictive back preview, and only back from the list leaves Caboose. The row of the chat just left is marked and takes focus. Tap **Chat** in the bottom bar while in a chat to go to the list; from another tab the Chat tab returns to the chat or list it was left on. A chat opened from Library, Timetable, a folder or an answer goes back where it came from; a folder's **Ask about this** chat goes back to the folder, and a notice, widget or Share opens a chat with the list under it.

**Chats** lists your chats newest first, with the pinned ones on top. Under a title is the time and what the chat did, such as "Set an alarm", and the folder's name when the chat is about a folder. A dot marks an answer you have not seen yet, and the amber lamp marks a chat that is writing now. The button at the end of a row, or a long press on the row, opens **Pin chat** and **Delete chat**. Deleting does not ask: a message offers **Undo** for a few seconds. Search at the top finds titles, messages, folders and documents. **New chat** is at the top right and the folders shelf stands above the chats. An empty new chat adds no row and keeps your draft. A temporary chat with messages stays as one dashed row on top until another chat opens.

On Android a drag up of at least 32 dp that starts on the **Chat** tab, a long press on that tab, or its **Recent chats** screen reader action opens a sheet with the six chats used last, the open one marked, then **Search chats** and **All chats**. The sheet opens to full height and scrolls at the largest text. There is no sheet beside the sidebar or on the rail.

On iPhone **Chats** is the root, a chat is pushed over it, and the standard back button and edge swipe return to the list with the row just left marked. A temporary chat stays as a dashed row until another chat opens. [Library](library.md) on Android keeps Memory and Files.

## Which model answers

Every chat uses the chat model in Settings, **Models**. Change it there and open chats follow with their next message. The new model reads the chat again from the start, so that first answer can take longer.

**Who wrote this** in the menu of an answer names the model that gave it, and says so when your server chose another one than Caboose asked for. The line under an answer names a model only when it is not your usual one: a photo went to the model for photos, or your server let another model step in. On iPhone every answer has that line, with both names. When the chat model cannot read images and your server has a model for that, Settings says which one reads your photos.

## Live

There are two ways in, and the first line of the screen says where your words go.

| Way in | First line | Where the talk goes |
|---|---|---|
| **LIVE** in the bar, a tile or the widget | New chat | A chat of its own, as a transcript |
| The sound wave button beside the microphone in the text box, **Talk in this chat** | In the chat: and its name | Into the chat you have open. Caboose knows what was said and shown there, and what you say is there as messages when you end |

The microphone in the text box is a third thing: it writes down what you say, for you to read and send. The sound wave is there once a chat has a message, or when it is temporary, while no answer is being written. When Live ends, the chat is where you left it. A long chat is made shorter while you begin to speak, so that the first answer does not wait for it. A card cannot be spoken: when an answer is only a card, Caboose says that it is in the chat.

The top line reads ON AIR with the timer, MUTED in amber, or MIC OFF after a microphone error, with the reason and **Try again**. A phone cue marks listening, thinking and speaking. Before the first word the turntable is large. Then it stands small at the top left, with what you said beside it and the answer under it. A long answer scrolls along as it is spoken, and stays where you are when you scroll back. The last three tool calls and the cards stand on the buttons, and the buttons do not move. Where both ways of talking can run, a chip says which one is in use, see below.

Back in Live follows one rule for both ways. An open sheet, such as the voice choice or camera question, closes first and the talk goes on. Otherwise back ends the talk like **End**, turns the camera off and keeps the words said so far. A question that still waits for your OK is not done then, and the chat says so. A talk opened in a chat returns to that chat; a talk opened from the **Live** tab, the icon menu or the widget lands on **Chats** with the saved talk's row marked on top, in place of a "Transcript saved" notice. With a vision model the camera button shows a preview and a Look button: see [Look in Live](live-vision.md).

The bars in the turntable show who is heard. One row that comes in from the right is your voice. Two rows that run the other way are Caboose. Dots on a slow swell mean that it thinks, and one flat line that the microphone is off. A quiet row of low bars means that it listens and hears nobody.

| Action | Effect |
|---|---|
| Mute while you speak | The recording ends at once. What was heard of that sentence is dropped and not sent. |
| Mute during an answer | The answer goes on. The microphone stays off after it. |
| End during an answer | The words that came so far are kept in the transcript. |

The server hears you and answers. It also speaks when it has a voice, and otherwise the phone does. The first time Live says so.

When your server has a model that hears and speaks by itself, and its list says so, Live talks to that model directly. Live can then talk in two ways, and a chip at the top says which one is in use. Tap it to choose:

| Way | What you get |
|---|---|
| **Talk anytime** | Answers at once, and you can speak over it. The model that hears and speaks does it. This is where Live starts |
| **One at a time** | Waits until you finish. Works with every model and on the loudspeaker. Your server or the phone hears you, the chat model thinks, and a voice reads the answer |

The choice is kept for that server until you change it. A change during Live moves the same chat to the other way at once, and Live says "Now one at a time." or "Now talk anytime." The model's name is in the small print of the choice and read out by a screen reader. Where the chat model is Auto, it names the model that gave the last answer in the chat, or says "Chosen by Caboose" before the first one. Where only one way can run, the chip is not there.

With **Talk anytime**:

| What changes | How |
|---|---|
| Speaking over an answer | It stops and listens. The chat keeps the words that you heard. Over the loudspeaker the phone lets your voice through only where it is clearly louder than its own answer, so it never answers itself, and its own echo never stops it: the answer gets softer while the phone listens, and stops once you have said a few words or a short request. A short "stop" may not be enough over the loudspeaker; tap the circle. Where it cannot tell them apart, you talk in turns: tap the circle, or **Speak over the answer**, to stop it. With a headset it always listens |
| The microphone | Sends to the server all the time Live is on and not muted, not only after each sentence |
| The chat | Gets each question and answer as text, and no sound. **Read aloud** replays an answer. Your voice is not kept |
| Tools | The same as in the chat, with the same questions before anything is changed. A model that cannot use them, or has no room for them, hands the question to the chat model, which can |
| Your server still loads a model | Live says so at once, such as "Your server is loading the voice model. This can take a minute." The line goes when the model is there |
| It does not start | Live goes on one at a time and says so: "Talk anytime did not start, so Live goes one at a time." It drops twice: "Talk anytime stopped, so Live goes one at a time." Your choice stays as it was, and a tap on **Talk anytime** tries again |
| Look | A model that is not known to see hands over to one at a time when you turn the camera on |

See [realtime voice](../architecture/realtime-voice.md) for how it works.

When nobody can make the speech, the answer stays on the screen with the reason under it.

### Your OK by voice

When something needs your OK, its card stands in Live and Caboose asks you aloud: "Dentist, Friday 12 February, three o'clock. Shall I add it?" Say it or tap it, in any language and in both ways of talking.

| You say | What happens |
|---|---|
| "Yes", "Send it" | It is done, and the card stays with **Undo** where there is one |
| "No", "Not now" | It is not done |
| "Make it four" | The card changes, and only the change is said: "Four o'clock. Shall I add it?" |
| Something unclear | Caboose asks once more, then says that the button works too, and the card waits quietly |
| Something else, such as "What is the weather?" | You get your answer, and Caboose says that the card still waits |
| "Undo that" | The last thing done in this Live is taken back |

- Speak after the question, not into it. A yes that comes while Caboose still talks does not count, so nothing that is read aloud can say yes for you.
- A mail, a message or a deletion needs a plainer yes than a reminder or an event, which **Undo** takes back. When Caboose is not sure, it asks again.
- With several cards, Caboose asks one at a time.
- A long mail or message is not read out by itself. Caboose says whom it is for and asks "Shall I read it to you?"
- Passwords and codes are typed on the card and never spoken. Of a chat in a locked folder, Caboose says only that a question waits.
- With auto mode or a tool that is always allowed, nothing is asked. The card shows what was done.

[Cards that ask by voice](../architecture/spoken-asks.md) says how a yes is told from other words.

### Live on iPhone

The round button of a chat opens Live in that chat. The first line reads "New chat", "In this chat", "In your temporary chat", or "In the chat:" and its name.

| What happens | What Live does |
|---|---|
| You lock the iPhone or open another app | It goes on and listens, unless you had muted it. iOS shows its orange dot all that time, and while Live is muted too, because the microphone stays open. What it hears while Caboose thinks, speaks or is muted is thrown away at once |
| You look at the Lock Screen or the Dynamic Island | "Caboose Live" with ON AIR or MUTED, the time and **End**. Never a word that was said. On a locked iPhone **End** works after you unlock it |
| Five minutes pass without a word while Caboose is not on the screen | Live ends, also when it was muted or waited for your OK. The chat says "Live ended after 5 minutes without a word." On the screen nothing ends |
| A tool needs your OK | The notification "Caboose needs your OK". The question waits in Live |
| A call comes in | Live is muted: "Live stopped for a call. Tap the microphone to go on." An alarm or another app that takes the sound does the same |
| You close a temporary chat or open another chat | Live ends |

Without Live Activities for Caboose in the Settings app, Live does the same and the Lock Screen stays empty. The camera is in [Look in Live](live-vision.md#on-iphone).

## Accessibility

| Area | Behaviour |
|---|---|
| Touch targets | Controls are at least 48dp, including the send button, chips and the segmented control. |
| Screen readers | A finished answer is announced once, and a failed one with its reason. Tokens are not announced while streaming. A card that asks for permission is announced once, with what it would do. |
| Your place | After you send or allow something, a screen reader stays at the button beside the text box, which is then Stop and later Dictate. The answer is just before the text box. |
| Asking about a part | A screen reader has **Ask about this** among the actions of each paragraph, list item and table row of an answer. |
| Jumping | Your messages, the headings in an answer and the parts of a page are headings, so you can go from one to the next. A row of a table is one stop, each value with the name of its column. |
| Undo | With a screen reader on, the offer stays for a minute and not ten seconds. |
| Focus | Keyboard and switch focus shows a 3dp amber outline. |
| Reduced motion | When the system animation scale is 0, lamps, track stops and the turntable stop moving, and Live shows a static ring with a level bar. The bars in it stand still too, with one picture for each state. |
| Large fonts | Heights are minimums, and Live scrolls, so 200% text does not clip. |

## Caboose helps itself

Ask why something in Caboose does not work, such as "Why does search not work?" or "Why did my morning run not come?", and Caboose reads the state of that one part of the app. It can read the server, models, web search, services, mail, memory, scheduled runs, phone permissions and tool levels.

The answer is followed by a **state card** drawn by the app from the same facts as the Settings or Connections screen. The card shows a lamp and the state in words, the reason, and at most two buttons: the one fix the app can make, and a link to the screen. When all is well the card is green and says so, with only **Open**. A tab on the fix button acts on what the button says, as a button on the screen does. A fix that costs money, such as checking a billed search service, or downloads a file asks first, unless auto mode is on.

A key, a password, a client id or a sign-in is never asked for in the chat. The card opens the screen that takes it and seals it on this phone. Caboose does not look for key-shaped text in a message; the model says to paste it on the screen instead.

Some things the model never changes, also not in auto mode or with **Always for this tool**: typing or changing a key; signing in or out; removing a server, service, mailbox or run; turning auto mode on or setting a tool to always; allowing a system permission; or changing the instructions. The card opens the right screen for those. A scheduled run can read the app state, never change it.

The receipt after an `app_change` says what changed, or why it still did not work. Where the change can be undone, such as the built-in search, a chosen model, a switched service or mailbox, a tool that asks again or a run turned on, the receipt has **Undo**; taking it back says so in place and later turns read that it was taken back. A read, a run started now and a download have no Undo.

When a screen opened from a chat changes something, the next message carries one short line at its tail, such as "Changed in Settings since your last answer: web search is Kagi, it answers." It is used once and stored with that turn, so the earlier messages keep their bytes.

The app state is read when the model asks, and reaches the model only as a tool result. It is not written into the system prompt or the tool list, so the prompt prefix stays the same between turns.
