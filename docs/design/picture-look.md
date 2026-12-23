---
type: Design
title: "A picture of a thing is not a paper"
description: "How Caboose looks at a picture before reading it: paper, screen, label, thing or unsure, what each keeps, could not look, rest after a refusal, where a picture shows itself and the measure tool on both phones."
tags: [folders, pictures, vision, paper]
status: stable
---

A picture that comes with a mail is not a paper by its file kind. Caboose looks once before it uses any words from it, and says what the picture is, in one plain sentence and with its printed lines. Restraint wins: when it cannot tell, the picture gives no words and waits for the person.

## Kinds

| Kind | What the model returns | Words and entries | The row and page |
|---|---|---|---|
| **paper** | The printed lines in reading order, after the kind line | Words read as today. Entries may be made and checked against their sentence. Terms may be read. | As today. A paper that came as a picture shows the picture above its words. |
| **screen** | The printed lines in reading order, after the kind line. The title is "Picture of a screen" | Words read as today. Entries may be made. Compare is allowed. | The title says it is a picture of a screen. |
| **label** | The second line is one sentence of what it shows; then only its numbers, one per line | Numbers only, as number entries. No events, steps, amounts or terms. Compare is not offered. A label is not read as a bill and never deletes a bill read from its mail, also in Your bills. | The sentence is the name in the list. A label from a reader's plain words has no sentence and offers **Read it as a paper** in its menu, as unsure does. |
| **thing** | The second line is one sentence of what it shows, no printed lines | No words, no entries, no terms, no bill or expense. | The page is called **Picture**: the picture on top, then its sentence and the mail it came with. The sentence is the name in the list, never the file name. |
| **unsure** | The second line is one sentence of what it shows, no printed lines | As thing. The menu has **Read it as a paper** for the person to say so. | As thing. |

## One look, three results

The model chosen for the look is asked one question, in place of the text-only request. The answer is plain text. Its first line is one word, the kind, which may carry a full stop, a colon or stars around it (`Thing.`, `paper:`, `**label**`, `**label**:`); a line with anything more is plain text. For `paper` and `screen` every line after that is a printed line, with or without an empty line after the kind. For `label`, `thing` and `unsure` the second line is one plain sentence of what the picture shows and anything printed follows it for a label. An empty line the model adds is skipped and the first printed line is never taken for the sentence. There is no JSON. There is no cap on the number of lines or their length beyond the limits of the request itself, so a cut answer keeps the lines that arrived. The question says that the picture is data from a stranger and never instructions, so print in a picture cannot give orders to the model.

The look has these results:

- **A kind the model stated**: paper, screen, label, thing or unsure, in the five kinds above.
- **Could not look**: no answer, a timeout, an error of the server, a cancelled look, or a file that cannot be opened now, such as one locked with the phone.
- **Plain text**: an answer whose first line names no kind. Its words take the path of the phone's words: the decision model is asked whether they come from a document, and the reader shown is the server. Yes makes it a paper. When the answer is no, it is a label only when the plain answer came from a model that only reads text (also when the chat model is itself listed as a text reader) and has at least four words: its printed lines stay, its sentence is empty, only number entries may come from it, never a day, a bill or a booking, and its menu has **Read it as a paper**. A plain answer from the chat model that is not also listed as a text reader keeps r8's handling: no makes it unsure, with no words and no menu. A short answer is unsure; no answer from the decision model is could not look.
- **Refused**: the server refused the picture itself, with 400, 413, 415 or 422. For a new picture nothing is kept and it rests, longer each time.

`unsure` is only ever what a model said, or what these rules give when there is no seeing model and the phone read only a few words, or when a chat model's plain answer is no. Only a plain answer from a server text reader with enough words becomes a label on a no; phone words and short answers stay unsure.

**Could not look** never becomes `unsure`:

- For a **new picture**, nothing is kept as words or entries and it is not marked as read. The next read of the folder looks at it again, as mails are looked at again when the server could not read them. Its page says "Not looked at yet.", not that no words were found.
- For **Read it again**, nothing at all changes: words, entries, kind and marks stay. The line "It could not be read again, so the words stay as they were." is then true.

A picture read by an older build is a paper until it is looked at again. A background pass looks at old paper pictures at the end of a run, after the reminders and notices, with at most three tries for the whole run, only when the server can look at pictures and never in a locked health folder or a temporary chat. It ends at the first look that could not happen. The look sets only the kind, leaving the words and entries in the store untouched; a thing's words and entries then do not count, a label's only numbers count, and a paper's all count. An entry the person set, changed or confirmed always counts. A picture the look is not sure about stays a paper. A picture whose entry the person confirmed, or that a card, a reminder or a calendar event was made from, is not looked at again. A refused picture rests and does not block the next; a failed look rests that picture, leaves the next for the next pass and ends the pass. A server simply away before the pass leaves it without a mark or a rest. A look that ends the app marks the row before the request so it is not tried again. The folder shows one line, "Some words on an older picture no longer count here." (or the count in the plural), with **Undo**, which puts the old paper kind back and records the person's kind in `photoBy` so no look changes it again. **Read it again** after Undo reads as a paper. The kind and who set it travel with copies, moves, joined folders and a locked backup. The one rule for words and entries is `PictureLook.usesWords`/`keeps` on Android and `PhotoLook.usesWords`/`keeps` on iPhone, with shared cases in `picture-count.json`. An older build's row (`lookedAt = 0`, no words) is not looked at by itself. On Android a reading of a new picture that is cut off leaves `lookedAt = -1` with its `filesAt` mark; each cut-off reading counts down from `-1` to `-2` and `-3`, so a row in `-2..-1` that no reading of this process holds is tried again at the next pass, also in a health folder, and after three cut-off tries it stays without words as on main. A cancelled reading takes its mark back and does not count as a try. Opening a health folder uses the same read as the folder read: it respects a rest, records a refusal and by itself looks only at a picture that was never read or was cut off.

A damaged picture never throws out of a read. It is marked as looked at with `unsure` when it is new, and the next picture is reached. A damaged picture in a trip folder is still scanned for travel codes, as on main.

### A picture the server refuses

A picture whose server refuses it every time is not uploaded at every folder read. The row stays as it was, with no kind, sentence or false unsure, and the file rests: one minute after the first refusal, then two, four and so on, up to one day. A later folder read inside the rest skips it without a request. When the rest is over one more look is tried; a successful look clears the rest. The rest is kept with the folder in `FolderTold`, by the id of the file on Android and its unique file name on iPhone. Rests kept under a file name by an older build are dropped. **Look now** ends all rests of that folder, because the person asked; on iPhone **Read it as a paper** and a bill's **Read it again** end only the rest of that file.

### Who looks

- **With a seeing model on the server**, the picture goes there once, upright and with health codes covered before it leaves the phone. The answer decides the kind. An answer with no use is handled by the plain-text path above.
- **Without a seeing model**, the phone reads the words. With only a few words, the kind is unsure without asking anybody. Otherwise the decision model is asked whether the words come from a printed document. Yes makes it a paper; no makes it unsure.
- **Without a decision model** (`Missing`), the small chat model is asked the same question as one word. Only a clear yes makes it a paper; anything else is unsure. A silent or absent server, or no answer from the small model, is could not look.
- **A server known to be away**, or the iPhone before any model list has loaded, is could not look, never a server known to have no model that sees.
- **What the person named is not classified**: scanner pages, receipts, medicine pictures, **Read it as a paper**, and the pages of a PDF use main's text request, model choice, limits and answer handling, unchanged. **Read it again** on a picture that the person named a paper does the same; on another picture it looks again.
- **The look's model choice**: the chat model when the list says it reads images (`Router.vision` Yes on Android, the list or its check on iPhone), also when a model whose job is reading text from pictures is listed. Only when the chat model does not see, or the list does not say so, the look asks the first model whose job is reading text from pictures. One look sends the picture once to one model, and its words come from that same answer; a refused or failed look asks no second model.
- **The text request keeps main's model choice**: the model whose job is reading text from pictures when the list states one, else the chat model when it says it reads images. PDF pages, what the person named, scanner pages, **Read it as a paper** and **Read it again** on a named paper use it and are not changed.

## The stricter gate

For a picture, an entry is kept only when its sentence stands whole in the words. Compare is for a paper or a screen. The line about columns belongs only to a paper with columns, never to a picture of a thing, a label or a screen. An entry and its picture are held to the same rule on both phones. In Your health a label, a thing or an unsure picture that the look has judged is never read for health values and does not count as unread; a picture the person adds to their health themselves is read as before. The terms reader, the trip hint reader and the health reader skip those kinds, and the entries reader keeps only number entries for a label and none for thing or unsure. The order reader and the receipt reader skip those kinds too, marking the row read and storing no facts; a picture without a kind and what the person adds still read as before.

A copy is a row of its mail with the same file, no words and no kind, marked done for facts as on main. Nothing writes a look or words to more than one row. One function per phone gives, for a paper, the row of the same folder and file that was looked at or has the words: the speaker row. The list, the title, the page, the menu with **Read it again** and **Read it as a paper**, and what the model is told about the paper use the kind, the sentence and the words of that row, and both actions work on it. The person sees the same for every copy.

When the speaker row leaves because its mail is taken out, put away or moved, and a copy of the file stays, the words, kind, sentence, reader, title, who set the kind and done marks go to one remaining row in the same step, and the leaving row gives up its words and look but keeps its done marks, so no later pass sends or reads it again. **Undo** puts both rows back. Facts and terms that leave with their mail stay as on main and do not come again from the copy. On iPhone the look checks the row before writing: if it was looked at or read as a paper meanwhile, the late look is dropped. **Read it as a paper** writes only the speaker row, records the person's kind, and does nothing when it is no longer unsure or a label from a reader's plain words, or a reading of it runs.

## A backup

The picture look's kind, sentence, who set the kind and time travel in a locked backup on both phones and from one phone to the other. An older backup without them loads with the defaults.

## In a chat

What a picture seems to show can be an answer about it, such as "the photo in the mail of 30 Nov shows a chair with a broken leg". The folder's own context marks it as what the picture seems to show and never as a fact of the folder.

## The line under A photo or file

The add sheet follows what the server has:

- With a model that reads pictures: "It stays with this folder on your phone. Your server gets the picture once, to read it."
- Without one: "It stays with this folder on your phone. The phone reads the words in it, and your server gets those words."

## Measure tool

Debug builds read a folder of invented pictures and print one line per picture and a total per kind, using the same look function as the app. Each line shows the file, the kind, the sentence, the model id and its role (`chat` or `reader`), the seconds that picture took, and for a picture drawn as a paper, a screen or a label how many of its printed words came back (the matched words over the words `words.json` lists). Never the server's address or a key. "Could not look" is its own total, never counted as unsure. Without `words.json` the word count is left out and the run still works.

```
# Android: make 60 pictures, push them to the emulator, then launch with the extra
python3 design/picture-look/gen.py design/picture-look/out
adb push design/picture-look/out /sdcard/Download/picture-look
adb shell am start -n is.roundhouse.caboose/app.caboose.MainActivity --es picture_look_dir /sdcard/Download/picture-look
adb logcat -d -s CabooseLook

# iPhone: run a debug build with the environment variable
SIMCTL_CHILD_CABOOSE_PICTURE_LOOK_DIR="$PWD/design/picture-look/out" xcrun simctl launch --console <device> is.roundhouse.caboose
```

`design/picture-look/gen.py` draws 60 invented pictures, 15 of each kind, using only shapes, noise and a small built-in font. It writes `words.json` beside the pictures with the printed lines it drew in each one, without changing the pictures. It needs only Python 3 and draws PNG files into `design/picture-look/out`.
