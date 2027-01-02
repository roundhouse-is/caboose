---
type: Guide
title: Cards, pictures, clips and research
description: What the chat shows beyond text, how to get it, and what is hidden when.
status: stable
tags: [chat, generative-ui, research, audio]
---

# Cards, pictures, clips and research

Design: [rich chat](../design/rich-chat.md) and [deeper research](../design/deep-research.md). Wire format: [generative UI](../architecture/generative-ui.md).

## What was looked up

After a lookup the app shows what it found on a card under the answer. Design: [answers you can use](../design/answer-cards.md).

| Ask, for example | On the card |
|---|---|
| "Remind me tomorrow at 6 to take the cake out" | The reminder, with **Undo** and **Change the time**. Say "No, at 5" and the same reminder moves |
| "What do I have on Tuesday?" | Each entry, and the free time between two. A tap opens the event or folder, and a tap on free time puts it into the text box |
| "When does my ferry leave?" | The booking from your folder, with its tickets |
| "What is Nadia's number?" | **Call**, **Write** and **Directions**. With several people you pick one first |
| "How far is the lighthouse?" | The address, with **Directions** |

A card never sends or changes something by itself. Entries of a locked folder say "An appointment" until you unlock them. Copy, share and PDF hold the rows as lines.

## Cards

The model can show one card with the `ui_show` tool (named "Show a card" in the app). The reply text always carries the answer; the card is extra. Six types draw: receipt, departures (pick one or several), table, code, card and chart.

| Rule | Behaviour |
|---|---|
| Checked in code | Arguments are repaired where safe and cut to fixed limits. A card that stays invalid after one retry becomes plain text with the line "Shown as text." |
| Per reply | At most 3 cards. The raw call is at most 6 KB, which also caps code text below 8,000 characters. |
| Picks | A tap sends one ordinary message, `Picked: ...` or `Chose: ...`, built by the app. The card locks and shows PICKED. The lock survives a restart. A pick never counts as consent: the normal approval card still asks. |
| Receipts | The lamp is green only when a tool call of the same name finished in the same turn. Otherwise it is hollow and reads REPORTED. |
| Links | Shown as host and path. Tapping asks first with the full address. Only http and https are kept. |
| Inert | Nothing in a card loads, runs or opens by itself. Cards are not sent back to the model as history. |
| Hidden | The tool is not offered when the server has no model that can call tools, and not in Live or scheduled runs. On iPhone a chat keeps it in Live, where a card is drawn in the chat and not read out. |

## Charts

Ask to see numbers: "visualize the prices", "compare the rents", "show me how it went up". Caboose draws a chart under the answer.

| What you do | What happens |
|---|---|
| Tap a bar, or drag over a chart | You read the value. With names you also see how much more it is than the lowest |
| **By value**, **By name** | Sorts. Tap again to turn the order round |
| Tap the name of a series | Hides it or brings it back |
| **Table** | The same numbers as a table |
| **Large** | Opens it on the whole screen. **Share** sends it as a picture |
| **Show as a chart**, under a table in an answer | Draws the numbers of that table |

When an answer speaks of a chart and there is none, Caboose draws the numbers of its table. Without a table the answer ends with "No chart was drawn for this answer." In a shared or saved chat a chart is a table.

On iPhone this happens after a chart that could not be drawn. An answer that only speaks of a chart stays as it is.

## Weather

Ask "What is the weather today?", or about a town by name. Caboose asks MET Norway for the forecast in one step and draws a card under a short answer: now, today's high and low, rain (both chance and amount when MET gives both), wind, and a row named **Hours and 6 days** that opens a **Temperature**, **Rain** and **Wind** switch with inline day timelines. In Live the card takes the place of the finished steps.

| Question | Answer |
|---|---|
| Which place | The one you name, else where you are, read roughly |
| Units | Those of your phone's region |
| A run on the timetable | Name the town: a run has no position |
| MET does not answer | Caboose searches the web for the forecast itself, with no card |
| What goes where | To MET Norway: the coordinates of the place, or your position to about a kilometre. The place name goes only to your phone's own address lookup |

The card ends with "Data from MET Norway"; a tap there shows the step. In an older chat the card says the day it was made.

## Just write it

Write what you want. Caboose answers, searches, draws, makes a clip, plans a research job or uses the phone.

| You write | What happens |
|---|---|
| "Draw a fox", "Make me a logo", "Three versions of it" | Pictures, up to 4 at a time. See below |
| "Research the health effects of fasting" | A [plan](#research) that you start. Nothing is searched before |
| "What is in the news?", "Search the web for" something | Caboose searches first. An answer with no finished search behind it says `No web search was run for this answer.` |
| "Make a clip that says good morning" | An audio clip with a player |
| "Read this page out to me" and a link, "Read the file to me", "I want to listen to your answer" | Caboose [reads it out](#read-this-to-me) and keeps the sound in the chat |
| "Set a timer for 10 minutes" | The tool on the phone, by [its own level](connections.md) |

When the model starts to answer in words although you asked for a picture, a report or a search, Caboose drops that answer and does it.

To be sure, press **+**. Below what you can attach are the things to do. A line above the text box shows the pick until you send or take it back, and it holds for one message. On iPhone, **Auto mode** and **Read answers aloud** are in the chat menu (three dots) instead.

| In the + menu | There when | What it does |
|---|---|---|
| Search the web | a model can call tools, and the tool is not off | Searches before it answers |
| Make a picture | the server has an image model | Draws your words as they are, 1 to 4 images. No chat model is called |
| Research a question | a model can call tools, and the chat is saved | Plans a research job, below |
| Make a clip of my words | the server has a speech model | Speaks your words, up to 2,000 characters. No chat model is called |
| Do something on this phone | a model can call tools, and a phone tool is not off | Uses the phone |

Drawing does not ask first, at any server. To be asked, set **Draw an image** to **Asks first** in Tools.

Clips live in the cache folder, are not backed up, and the oldest go first past 200 MB or 14 days. A missing clip shows "Audio no longer stored." with **Make it again**.

## Read this to me

Ask to hear a web page, a file or document in the chat, or an answer, and Caboose reads it out. It fetches the words itself, so the model types no summary, and there is no limit on the length.

| What you see | What it means |
|---|---|
| A card with the title, play, a bar and the length | The first words come after a few seconds. You can move in what is made |
| `Making audio · 2:10 so far` | The rest is still made while it plays. The length grows |
| **1x** | The speed: 1, 1.25, 1.5 or 2 times |
| **Share** | Sends the sound as an m4a file named after its title, such as `The Old Bridge.m4a`, once it is whole |
| `Audio no longer stored.` and **Make it again** | The file was cleared from the cache. It is read again from the page, the file or the answer |

- It goes on when you leave the app or lock the phone. The notice and the lock screen have the title, play and pause, and a headset's buttons work. Pulling out the headset pauses it. What is read from a chat about Your health or from your private notes stops when their lock shuts, 5 minutes after you leave. Only one sound plays at a time, and clips play the same way.
- Of a page only the main text is read, without menus, headers and footers. A page that wants a sign-in is not read.
- The server's voice reads it when it has one, else the phone's. With the phone's voice the words stay on the phone. See [Voice](voice.md#who-speaks).
- **Keep as audio** in the menu of an answer makes the same card from that answer. **Read aloud** keeps nothing, and it too goes on with the screen off, with play and pause on the lock screen.
- The sound is kept like clips, as m4a in the cache, and the oldest go first past 200 MB or 14 days. A minute takes about 0.4 MB.

On iPhone it is the same, and the iPhone makes clips too, with the server's voice. The lock screen and Control Center have play, pause, the place and a jump of 15 seconds, and a call or another app pauses it until iOS says it may go on. A backup keeps the words of a clip or the title of a reading, not the sound. A scheduled run makes no sound on either phone.

This works best with a [decision model](model-servers.md). Without one, Caboose goes by plain words such as "search the web for" or "draw", in about 20 languages, and leaves the rest to the model.

## Several images at once

Ask for a number, "draw three foxes", or pick **Make a picture** and set 1 to 4 under **Images** with minus and plus. One image shows alone. Two to four show as a grid, two to a row.

| State of an image | What you see |
|---|---|
| Being made | Amber lamp and, for example, `MAKING 2 OF 4`. Images appear as they finish. |
| Ready | The image with its number. Tap to open it full screen, then swipe between the images of that request. Share and Save act on the one shown. |
| Failed | Red lamp, `FAULT`, the reason and **Retry** for that image only. An image stopped by you or by the app closing also ends here. |

When every image fails, the grid is replaced by the usual error card, and **Try again** draws the same number again in its place. Pictures above it stay. Finished images are in Library under Files, except in a temporary chat.

On iPhone, **Make a picture** has minus and plus for 1 to 4 pictures, and the chat model takes a number too. While they are made one line says "Drawing 2 of 4", and each shows when it is there. When some fail, the others stay and a line above the text box says how many came and why. **Draw again** draws all of them again. Tap one to change, turn, share or delete it.

## Change an image

Say what to change, for example "make the hat red". It works in two ways:

- With **Make a picture**, the image that will be changed shows as a small chip above the text box. This is the newest image of the chat. Press **x** on the chip to draw something new instead.
- Press **Change** under any image, or in the full-screen viewer for one image of several. That image goes into the chip.

You can also ask in an ordinary message. The chat model then uses its draw tool on the newest image.

The line under the result says what was done. Press it to go to the image or photo it came from.

| Line | Meaning |
|---|---|
| Edited from image 2 | The server changed the picture itself. When it has a model named `image-edit`, that one does it, also when you chose another one to draw. The name of the model stands with the picture. |
| Drawn again from the new description | The server cannot edit images. A model that can see looks at the old image and writes a new description with your change, which is drawn anew. Small details can differ. |

When the app is not sure that you wanted a change, the result also has **New picture**. It draws your words alone. The first image always stays.

To start from your own photo, attach it, pick **Make a picture** and say what to make of it. You can also send a photo in an ordinary message or show something to the camera in Live, and ask for a picture of it.

| Your server | What happens |
|---|---|
| Edits photos | The photo itself is changed. The line under the result reads "Edited from your photo". |
| Does not edit photos | A model that can see puts the photo into words, and a new picture is drawn from them. People in it look different. |
| Does not edit photos, and no model can see | Only your words are drawn. |

With several photos on a server that does not edit photos, only the first is used.

In the last two cases a line says so: above the text box with **Make a picture**, again while the picture is made, and under the result. Live shows the same line while it draws. A likeness can only be kept by a server that edits photos. **Use another server** under the picture opens the models in Settings, where Images can have [its own server](model-servers.md) and its own path to change an image.

### Change a picture with a second one

Put a face, a thing or a style from your photo into a picture of the chat. With **Make a picture** and a photo attached, all pictures stand over the text box with a name under each:

| Name | Meaning |
|---|---|
| **Is changed** | This one is the start of the result. It is the picture of the chat, unless you tap another one. |
| Is used | The model looks at it for the change. |
| Not used | The model does not take so many pictures at once, and is not sent this one. |

Tap a picture to change that one instead. **x** takes one away. The same works with several photos and no picture of the chat. Say which person you mean by the place or the clothes, such as "the woman on the left".

The line under the result names what went in, such as "Edited from the earlier image, with your photo". **Draw again** and **Try again** use the same pictures in the same order.

How many pictures go at once depends on the model. When its server states a number, that counts, and no more photos can be attached. Without a number, only the model that the server names for changes, `image-edit`, gets several, and any other model gets one. The server may still refuse them. Then the chat says "The server did not take these pictures together. Both are kept." and nothing is drawn. **Change it without the photo** does what is possible, and **Try again** sends both once more. When a picture was deleted from the phone since, the chat says that, and nothing is drawn.

In an ordinary message your words decide: "Put this face on her" changes the picture of the chat, "Draw me as a cartoon" changes the photo, and a question about the photo is answered. When the words fit both, the answer asks which one you mean.

A face that is put into another picture is similar and not the same. Hair, glasses and beard come over well, fine features less, the more so in a drawing.

On iPhone the same happens, with these differences. **Change this image** stands under **More** below an image, and in the viewer. The chip says `Change this image`, and the line under the result names no number. **Use another server** opens the choice of the server for images.

**Make a picture** draws one unless you raise the number. It goes back to one after each message.

## Ask another model

A second opinion. Open **More** under the last answer and tap **Ask another model**. It asks [the model you set for this](#a-model-for-second-opinions), or opens a list. The list says how much is read again and lists chat models from all your servers. A tap on a name asks it the same question, once.

| Part | What it does |
|---|---|
| The list | The one you asked last time, then a few from each server: models that are loaded before those that are not. A name such as `sonnet` that your server gives to a model of its own is left out, because nobody would know who answers. **All 24 chat models** shows the rest, with a search field when there are many. The model that answered is not in it. |
| Under a name | The server when you have several, and `reads photos`, `uses tools`, `no tools` or `not loaded yet`, only when the server says so. |
| Your question has a photo | Models whose server says that they cannot read photos are left out. |
| The answer | Below the first, under a line and `ANOTHER ANSWER, BY` with the name. Both stay. Tools run again, with the same approvals. |
| A slow start | A home server may have to load the model. After 8 seconds without a word the line reads `Waiting for` the model, `It may still be starting.` |
| Stop | Keeps what has arrived, as for any answer. |
| It fails | The first answer stays. See [when another answer fails](#when-another-answer-fails). |
| After | Your next message goes to your usual model, and it reads both answers. A line under the new answer says so. |
| The last answer was an error | The line is there too, so another model can step in. |

You can ask several models, one after the other. It is not offered on a picture, a research report or an older answer, when no server has another chat model, or when the question is already part of a [summary](long-chats.md).

On iPhone the list has the chat models of all your servers in the order of each server, with the name of the server when there are several, with a search field when there are many. When no word came, the line that says so stands over the message box and nothing is added to the chat. **Regenerate** or **Try again** below an added answer asks the same model again, and the first answer stays.

### A model for second opinions

Settings, **Models**, **Second opinion** holds the model that **Ask another model** asks. It is a job like the others: any chat model, on any of your servers. Caboose never chooses one by itself, because no server says which model is better.

| Case | What Ask another model does |
|---|---|
| A model is set | Asks it straight away. Its name stands in the menu under the action, with the server when that is another one than your chats use. **Pick another model** below opens the list. |
| None is set | Opens the list. Under the first answer that you get this way a line offers to always ask that model. It is offered once. |
| The model was asked already, is not on its server any more, cannot read the photo in your question, or its server does not answer or needs its key | Opens the list, and the first line says why. |

On iPhone it is the same row, and it is not shown when the server has no other chat model. The offer to always ask the same model is not there.

When the chat is long, the line that shows who is asked also says how much is read again. Prices are not shown, because Caboose reads none from a server. What an answer did cost stands under it when the server says so.

### When another answer fails

Another answer [goes on when you leave](chat.md#leaving-while-an-answer-is-written), like any answer.

| What happened | What you see |
|---|---|
| No word came, and you were looking | A line names the model and the reason and ends with `Your first answer stands.` |
| No word came, and you were elsewhere | The same words on a card under the first answer, `DID NOT RUN`. |
| OpenRouter or a plan says why, for example that a limit is reached | A card with that reason, whether you were looking or not. It has the buttons for that service, such as **Change limit** or **Sign in again**. Part of an answer that came stays above it. |
| It was cut off | What came stays under the name of that model, with a `CUT OFF` card below it. If you were elsewhere, the notification says "Answer cut off". |

**Try again** on such a card asks the same model once more. The new answer takes the place of the card and of the part that came, and your first answer stays. There is no Go on, because your next message goes to your usual model, which did not write that part. To ask yet another model, use **More** on the card.

## Without a gateway

You can keep typing when the gateway cannot be reached. The line above the text box reads `OFFLINE. 2 queued.`, with **Try again**. With large text and the keyboard open it is only a button **Offline**, which tries again. The app also checks by itself every 15 seconds and when the network changes. With a computer at home the line reads `Your computer is not answering.`, see [when the computer is asleep or off](own-computer.md#when-the-computer-is-asleep-or-off).

| Rule | Behaviour |
|---|---|
| What waits | Text, Search and Phone messages, photos and files, and a pick on a card. Up to 5. |
| What does not | Image, Audio, Research, Ask another model, Live, dictation and Regenerate say `Needs the server.` |
| A waiting message | Shows `QUEUED` with **Edit** and **Cancel**. Edit changes the words and keeps its place. |
| Sending | In order, one at a time, only while the chat is on screen, because a message may need your approval. |
| Several chats | Each chat sends its own messages when it is open. Elsewhere the line reads `1 queued in another chat.` with **Open**. |
| Restart | Waiting messages are kept, and the app opens the chat that has them. |
| Older than a day | Shows `Old. Send anyway?` and waits for your answer. Newer messages go ahead of it. |
| Time | "In an hour" counts from when the message is sent. |
| Temporary chat | Waiting messages are held in memory and go with the chat. |
| Lost after sending | If the connection drops after part of the answer or a tool step arrived, the part that arrived stays, with a `CUT OFF` card and **Try again** under it. It is not queued again. |

On iPhone the rules are the same, with these differences. The line says `Cannot reach the server.` or `Your computer is not answering.`, with **Try again**. A waiting message has a dashed edge and the word `Waiting`. Text and Search messages wait, with their photo. Image, Live, another answer and dictation do not.

## Research

Research never searches before you approve a plan.

| Step | What you see |
|---|---|
| Check | One short call decides whether the question is vague. A gateway decision model makes the cheap first check when there is one; otherwise the model for short jobs decides. |
| Questions | At most 3, in one card with one answer box. **Continue** or **Skip**. Skipped when the question is clear. |
| Plan | A card with the sub-questions and perspectives that will be searched, and a depth choice (`Quick`, `Normal` or `Deep`) showing estimated minutes and maximum pages. The app picks Quick for 1 or 2 lines and Normal for longer plans; Deep is never picked by default. **Change** edits lines (up to 8); nothing searches yet. |
| Start | **Start research** is the approval. Up to 3 lines run side by side, moving on past empty pages and checking quotes against the pages read and looking for the other side. Each line has its own **Stop** button, while **Cancel** stops the run. |
| Result | The verdict summary arrives in the chat with the full report document: uncut title, verdict box, per-sub-question sections, comparison table (stacked cards on large accessibility text), charts where numbers fit, disagreements, what stayed unknown, dated sources with their kind (`official`, `independent`, `people`, `press`, `aggregator`), and **How this was checked**. If thin, a **Light report** callout offers **Run deeper** and **Choose a research model**. |

In Settings under **Models**, **Research** picks which model handles research (**Same as chat** by default). The row appears when a server has more than one chat-capable model and shows only models the server actually lists, including deep-research models when the server marks them as such.

Web search needs no account, and a [search service](web-search.md) of your own can answer instead. Without one, now and then the search engine turns a phone away, asks for a check that only a person can do, or gives no answer at all. Caboose does not answer that check and leaves the engine alone for five minutes. It searches Wikipedia instead, in English and in the language of the phone, and says so in the answer or under the report. In a chat it can also read a site it knows, such as the front page of a news site. When that finds nothing either, it says that the web search does not answer, not that there were no sources.

When the chosen service bills each search, the plan card names it and says how many paid searches the plan makes. **Start research** approves them. If the service gives no answer, the built-in search takes over and the report says why.

The job goes on when you leave the app or turn the screen off, with the notice "Researching". If Android ends it all the same, or the server goes away, the notice says how many questions are done and that it goes on by itself. It then goes on where it was: no page is read twice, and no search is made or paid twice. Only the time at work counts, so the card shows no clock while it waits. A server that is off is waited for up to 3 days.

A question that was not searched to its end, because the time was up or the research was stopped three times without getting on, stands in the report under **What stayed unknown**, and the card says `DONE, GAPS`.

### On iPhone

The same steps, with one card in the chat. Its lamp has a word: `PLANNING`, `NEEDS YOU`, `PLAN READY`, `WORKING`, `WRITING`, `WAITING`, `DONE`, `DONE, GAPS`, `STOPPED` or `FAILED`. Ask for research in your own words, or pick **Research a question** behind the plus. It takes words only, so it is not there while a photo or a file is attached, and not in a temporary chat.

| When | What happens |
|---|---|
| You leave the app | A Live Activity says "Researching" and which step it is at, and never what it is about |
| iOS ends it, or you end it there | The card reads `WAITING` and a notification says "Research paused". It goes on by itself when Caboose is open. What was searched and read is not asked for again, and only the time at work counts |
| iOS gives no Live Activity | It has half a minute after you leave, then it waits the same way |
| The server does not answer | It waits for the server |
| You ask for research in two chats | The second waits for the first. A chat has one at a time |
| It is done while you are elsewhere | "Report ready", with the number of sources and the minutes. The report is a [document](documents.md) under its first paragraph |
| Auto mode is on, or the tool is always allowed | The plan starts by itself and asks nothing back |

You can go on writing in the chat meanwhile. A report that is done waits until the answer being written is finished. **Cancel** before the start removes the card, and later it reads `STOPPED` with **Run again**.
