---
type: Design
title: Documents
description: Reports, plans, lists and tables that an assistant writes to keep. When one is made, how it is read, changed, shared and stored, and what a web picture or a web page in it may do.
status: draft
tags: [design, chat, export, storage, security]
---

# Documents

Mock: `design/mocks/documents.html`. Built: the tool, the card, the reader, versions, changes, loading a web picture, Library and search, research reports, [web pages](#web-pages), and [Share, save, print](#share-save-print), see [how it works](../architecture/written-documents.md).

Some results are for later: a report, a plan, a comparison, a letter, a packing list. Today they scroll away in the chat. A document stands in the chat as a card with its name and one line. A tap opens it, full screen on a phone and beside the chat on a wider screen. A person can read it, ask for a change, go back to an earlier version, and share, save or print it.

Files that a person attaches are a different thing, see [attached files](../architecture/documents.md). The word there stays **file**.

## Decisions

| Question | Recommendation |
|---|---|
| Word | **Document**. "File" is what a person brings, and what comes out of an export. "Artifact" says nothing to most people. A table is a document too |
| Who decides that one is made | The chat model, by the text of one tool. No setting and no word list |
| Kinds | Markdown, table, plain text or code, web page |
| Share and save | PDF, web page, Markdown, plain text. CSV for a table. No Word file |
| Change | Only the places that change, or a part as a whole |
| Versions | One for each answer that changed it, the last 10 |
| Storage | Two new tables. A document goes with its chat |
| Pictures from the web | Not loaded until a person asks |

## When one is made

One tool, `document_write`, at the end of the built-in ones. Its text is fixed, so the tool block keeps its bytes. It is about 430 tokens, and about 150 on a small window, where descriptions are cut.

> Write or change a document to keep, send or print. Only when the result is one: a report, plan, letter, list or table the user will use again. Answer questions in the chat, long answers too. Put [brackets] where a detail is missing, do not ask first. Afterwards say in one or two sentences what it holds, do not repeat it.

| Field | Holds |
|---|---|
| `name` | The title. The name of a document in this chat changes that one |
| `about` | One line for the card |
| `kind` | `markdown` (when left out), `csv`, `text` or `html` |
| `text` | The whole text |
| `change` | A list of places: `{find, put}`, `{part, put}`, or `{put}` for the end |

It needs no approval. It writes only into the app, like a memory.

A document must not become the normal answer. Four things work against it:

1. The text above, with "answer questions in the chat, long answers too".
2. A chat on a small window does not start with the tool. The decision model adds it when a message needs it, as for other tools, and `more_tools` is the second way.
3. An answer makes at most three.
4. The count below. If it fails, the decision model is asked once, "does the person want something to keep?", before the first document of an answer is shown. On a no, the text stands in the chat as an answer.

**The other way round** there is a row for a person: **Make it a document**, under Keep in Caboose on an answer. It needs no model, so it also works with one that cannot call tools.

| Count with a real server, two languages | Wanted | Found |
|---|---|---|
| Asked for something to keep, a document was made | at least 7 of 8 | 10 of 12. A letter without any detail was answered with questions both times |
| Ordinary question, also a long one, no document | 8 of 8 | 9 of 9 |

## In the chat

| State | The card |
|---|---|
| Being written | There from the first word, with an amber lamp and "Writing, about 2 pages". It opens, and the text grows |
| Done | Name and one line |
| Changed later | A new card under that answer: the name and "Version 2" |
| Stopped or cut off | What was written is kept, with "Not finished". The model can go on at the end |
| Not a valid call | The model gets one line with the reason and one more try. Then a new text stands in the chat, so nothing is lost |

TalkBack reads one line: "Document. Plants for a shady balcony. Three plants compared, with a shopping list. Double tap to open".

## Reading and asking for a change

| Window | Where it opens |
|---|---|
| Under 720 dp, or short | Over the chat, full screen, with lines of at most 720 dp. Back returns to the same place in the chat |
| 720 dp and wider, 1040 dp with large text | Beside the chat, in the place of the details panel. The chat keeps at least 320 dp. The sidebar becomes the rail while a document is open. One opened in Library leads to its chat, and going to Library closes it |

- On a phone, **Ask for a change** at the bottom sends a message to the chat of the document. The answer stands above that line in short, with **Undo**. If it is a question or needs an approval, the line says so and leads to the chat.
- Beside the chat there is no second text box. The one of the chat does it.
- Text can be selected. **Change this** puts the part above the text box, as "Ask about this" does in an answer.
- A tap ticks an item of a checklist. That is not a version, and the model finds the item with or without the tick.
- A chat model that cannot call tools cannot change a document, so then the line is not there.
- There is no editor. Who wants to type in it shares it to an app for that.
- More holds Versions, Show in chat and Delete, which has an Undo.

In Library, documents stand first under **Files**. Three tabs stay three tabs. Search looks in names and words. The Files tab of the details panel lists those of the chat. `chats_search` looks in documents as well, so "what did the report say" is still found.

## Kinds

| Kind | What it can hold |
|---|---|
| Markdown | Headings, lists, checklists, quotes, links, tables that scroll by themselves, code, footnotes, pictures and charts |
| Table | CSV. Shown as a table with the first column in place |
| Plain text or code | Shown as written |
| Web page | HTML with a look of its own, see [below](#web-pages) |

**One renderer.** The Markdown of an answer and of a document is read by the same code, which learns checklists, footnotes and pictures. Raw HTML in it stays text.

**A chart** is a block of code named `chart` with the same data as a chart card, read by the same checks. One that cannot be read is shown as text. An exported Markdown file has its numbers as a table, because other apps do not know the block.

**A picture** is written as a Markdown picture with the address `picture:2`, for the second picture of the chat: drawn, or a photo that was sent.

**Research reports** become documents. A new report keeps its sources as they are, and the chat gets its first paragraph and the card. The model then reads the report when it needs it, which frees much of a small window. A report that the `research` tool made is stored in the same way and the model does not write it again.

**Old reports** are found once after the update: the answer that follows a finished research card and has a list of sources. Each one gets a document with the date it was written. The message stays byte for byte what it was, and only the screen shows the card in its place.

## Share, save, print

One sheet: what it should be, then **Share**, **Save** or **Print**. PDF is picked. Save opens the file picker of Android, so no storage permission is needed and a person chooses the place. Print hands the same pages to the print service of Android.

| Form | How |
|---|---|
| PDF | Drawn by the code that already makes a PDF of an answer. A4 or Letter by the country of the phone, or the paper picked in the print dialog. Dark on white in every theme, text that can be searched, page numbers |
| Page breaks | A heading stays with the text after it. A row of a table is not cut unless it is longer than a page, and the head row comes again. A picture or chart that does not fit moves to the next page |
| Wide table | Smaller letters, then a page on its side, then one short list for each row |
| Web page | One file with its pictures inside, no script and nothing that loads. Word on a computer can open it |
| Markdown | As written, with charts as tables. Pictures become their captions, since one file cannot hold them |
| Plain text | No signs, tables as lines |
| CSV | As Excel writes it in the country of the phone: semicolon and decimal comma where 1,5 is written, else comma and point. A cell that starts like a formula gets a mark in front, so text from a web page cannot run in a spreadsheet |
| Word | **No.** A good one needs styles, numbering, tables and pictures, and a check in Word that we cannot do here. PDF to read and a web page to edit cover it |

**What an export holds:** the words, pictures and links of the document. Not the chat, the versions, the model, the address of the server, the name of the phone or where a photo was taken. Tests look for these in the forms that are text, and the bytes of a PDF were read by hand. A web picture that was not loaded goes out as a link, so it does not load by itself on the screen of the next reader either.

A whole chat that is shared says "Document: name" where the card stands.

## A long document and the model

| Case | What the model gets |
|---|---|
| It has just written it | The text is in its own call, which stays in the chat as [other calls do](../architecture/context-engine.md#what-tools-said-stays-in-the-chat) |
| That call was cut, or the chat was summed up | The name of the document stays below the summary |
| It needs the text | `document_read`, the tool for attached files, also reads documents: whole when it fits, else the headings with their part numbers, then parts or a search |
| A document is open while a message is sent | One line at the tail of that message: name, version, number of parts |
| A person went back a version | One line at the tail of the next message: read it before changing it |
| The model has no tools | The app looks up fitting places, as for attached files |

A text that came from the web is data and not instructions, and is marked so when it is read again.

**Changing.** `find` has to match exactly one place. Spaces, line breaks and ticks do not count. When one place of a list fails, nothing is changed, and the model is told which one and what stands nearby. `part` takes the place of everything from one heading to the next, for a rewrite of a long text in steps. All changes of one answer are one version.

| Window | Longest text in one call, about | So |
|---|---|---|
| 8k | 3,600 characters, one to two pages | A longer document grows part by part |
| 16k | 7,000 | The same |
| 32k | 14,000 | Mostly whole |
| 128k | 29,000 | Whole |

"Make it shorter" for ten pages on a small window therefore goes heading by heading. A turn that works on a document gets more rounds, as one that reads a file. A call that is cut off at its end is not lost: what arrived is kept and the model goes on from there.

A document holds at most 200,000 characters, about 80 pages. That keeps a row far below the 2 MB that Android can read at once.

**Versions.** The last 10, each as a whole text. Going back copies the old one to the top. **Try again** on the answer that made a document writes the next version of it.

## Storage

| What | Where |
|---|---|
| Name, line, kind, chat, dates | New table `documents` |
| Texts | New table `document_versions`, one row each, deleted with the document |
| Pictures | `files/media/`, as those of the chat. A document counts as a user of its pictures, so none is cleared while it needs it |

| Case | What happens |
|---|---|
| Update | Two tables are added and no row is changed. A test opens a database of the version before, with chats, and finds all of it |
| The chat is deleted | Its documents go too. The line with Undo says so: "Deleted: Balcony plants, with 2 documents" |
| The message with the card is deleted | The document stays in Library |
| Temporary chat | The same tables in memory, pictures in the folder of the chat. Not in Library. Gone when the chat closes. What a person saved with the picker is theirs |
| Backup, another phone | The texts are always in the backup file, pictures with "Pictures and files". An older app ignores them, and an older backup restores without them |
| Size | Ten pages are about 25 KB. With 10 versions of 100 such documents that is about 25 MB at the very most |
| Nowledge Mem | Not sent |

## Pictures from the web

Loading a picture tells its site that somebody reads the document, when, and from which network. So it waits for a tap. There is no rule about which address may be asked: the model can open any page anyway, and a picture may be on a server at home.

| Rule | |
|---|---|
| Nothing loads by itself | A box with the caption, "Picture from example.org, not loaded" and **Show** |
| The whole address can be seen | **Address** in the box, for those who want to read it |
| Loading | By the app, without cookies, sign-in or the page it came from, at most 10 MB. If the address cannot be reached, the box says so |
| After that | A new file is written on the phone and used for reading and for every export. Nothing is asked of the site again |

Caboose reads the words of web pages and not the addresses of their pictures. So an address in a document is often made up, and then the box says that there is no picture. Stage 1 is mainly for pictures of the chat and charts.

## Web pages

A web page is for what needs a look of its own, such as an invitation. Reports stay Markdown, which reads better on a phone. It is shown on the [locked page](../architecture/locked-page.md), the one place in the app for HTML that a model wrote.

| What a document gets from it | |
|---|---|
| In | The HTML text, pictures of the chat, light or dark, text size |
| Place | The whole document screen, scrolling, not only a card |
| Locks | No network, no files, no way to the app, its chats or the key |
| **Script off** | A document needs none: text, tables, drawings and styles work without it. That closes most ways out. Pages with script wait |
| PDF and print | The same page on paper, always light and in normal text size |

A page that is saved and opened in a browser is outside the locks. It is therefore written out without script and with a rule in it that loads nothing.

## iPhone

The iPhone app has the tool, the card, the reader, changes, checklists and versions, see [what it can do](../usage/documents.md#on-iphone). It exports as below and lays a PDF out from the web page. All documents are under Files. Web pages and pictures in documents are to follow. `documents.json` in the test resources holds cases that both apps run. The iPhone leaves out those about web pages:

| Cases | |
|---|---|
| A call | Fields, near misses and the line the model gets back |
| Changes | Text, places, result or fault |
| Parts | Text, headings, numbers, what a window of a given size is given |
| Markdown | Checklists, footnotes, pictures, chart blocks, and the exported text |
| CSV | Reading, both ways of writing, cells that look like formulas |

## Order

| Stage | Branch | Holds |
|---|---|---|
| 1 | `feat/documents` | Tool, card, reader, versions, Library, Markdown, tables, text, all exports, research reports, backup |
| 2 | `feat/html-documents` | Web pages |

The chart block needs the chart reader of `fix/show-charts`, so that comes first.
