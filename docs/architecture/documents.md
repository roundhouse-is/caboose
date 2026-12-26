---
type: Architecture
title: Documents
description: How words are taken from attached files, how a long file reaches a model with little room, what is stored, and which Android versions can read a PDF.
status: stable
tags: [attachments, pdf, word, context]
---

# Documents

Code: `docs/`. What the user sees is in [Attachments](../usage/chat.md#attachments).

| File | Holds |
|---|---|
| `DocText.kt` | The pages of one file, how it rides in a message, and the search in it |
| `DocParse.kt` | Word, OpenDocument, Excel and RTF, with the zip and XML parsers of the platform |
| `DocReader.kt` | PDF, size limits, and the line for a file that cannot be read |
| `DocScan.kt` | Pages that are pictures: drawing one, having it read, keeping its words |
| `DocTool.kt` | `document_read`, and what the app looks up for a model that does not |

## PDF

| Way | Works on | Cost | Choice |
|---|---|---|---|
| `PdfRenderer.Page.getTextContents` | Android 15 | none | **Used** |
| `PdfRendererPreV`, the same code | Android 12 to 14 with SDK extension 13, which Google Play system updates bring | none | **Used** |
| Pages as pictures | every version | A model that sees. Three pages with the message, the others [when they are asked for](#pages-that-are-pictures) | Used for a scan, for pages without words beside pages with words, and where neither of the above exists. Empty pages are left out. The iPhone app reads the words of a scan itself, see [On iPhone](#on-iphone) |
| `androidx.pdf` | Reads words through the two classes above | Beta. Needs compile SDK 36 and a newer Android plugin | Not used. It adds nothing for words |
| PdfBox-Android 2.0.27 | every version | Apache 2.0. A 3.3 MB library and 11 MB of Bouncy Castle before packing. No release since January 2023 | Not used. It would only serve Android 10 and 11, and phones that get no system updates |

Android gives the words of a page in reading order, without fonts, so a PDF has no headings or tables. `PdfRows` puts the runs of text back in order by where they stand on the page, on both phones: runs on one line make one row, so the cells of a table row stay together, and a page set in two columns of running text, such as terms and conditions, is read down the left column and then the right one, between the lines that run across both. Columns count as such only when both have at least three lines of four words or more that fill most of their width, so a table or labels with their values stay in rows. The cases are `columns` in `folder-numbers.json`. A page with fewer than three letters, or with letters that no font table explains, counts as one without words.

## Other files

| Kind | Read | Not read |
|---|---|---|
| `.docx` | Headings, lists with their real numbers, tables, text boxes, notes, and the top and bottom of the pages once | Comments, pictures, deleted text of tracked changes |
| `.odt` | Headings, lists, tables, notes | Numbers of lists |
| `.xlsx` | Each sheet, row by row with the row number, saved results of formulas, dates | Charts, sheets hidden from the menu |
| `.rtf`, `.html` | Paragraphs, cells, links as words | Pictures |
| `.csv` and other text | As it is, in UTF-8, UTF-16 or Windows-1252 | |

Word stores the pattern of a clause number and not the number, so `Numbering` counts as Word does. Otherwise "see 4.2" could not be found.

| Danger | Guard |
|---|---|
| A zip that unpacks to gigabytes | Bytes are counted over all parts as they come out. 200 MB ends the reading |
| A small file that grows while it is read, such as repeated cells in nested tables | Open rows, cells and paragraphs count towards the 2,000,000 characters before they are made. At the limit the start is kept |
| External entities, entities that multiply | A document type declaration ends the reading. Office files never have one |
| Very large files | 60 MB a file, 8 MB for plain text, 2,000,000 characters of words. The chip says when only the start was read |
| Another chat is opened while a file is read | `ui/FileDesk.kt` keeps the file for the chat it was added to. Only that chat shows the line and waits with sending |
| Reading for a temporary chat that closed | What was read is dropped, and the copy in the cache is deleted |

Files without pages are cut into parts of about 2,500 characters, between lines and before a heading where one is near.

## In a message

What goes to the model is stored in the message and never changes, so the prompt prefix stays the same bytes.

| File | The message holds |
|---|---|
| Fits in the part of the window that files may take, with the other files of the message | All pages, each with its number |
| Longer | The first line of pages spread over the file, then its start, 1,000 to 5,000 characters in all |

The size follows the window of the chat model, see [Context engine](context-engine.md). The part is about 5,000 characters for a window of 8k and 54,000 for 128k.

| Has more pages without words than go as pictures | The words of the other pages as above, which pages are pictures, and which of those are in this message |

The text stands between `attached_file` tags marked `untrusted`, with the rule that it is data and not instructions. A tag or a file header inside the text is changed, so a file can neither close its fence nor name another file.

A long pasted text is cut, kept and searched like a file without pages (`ui/Paste.kt`). It is marked `user` in place of `untrusted`, and the rule says that these are words of the user. The first line of its stored text says `pasted`, so that this holds for every later reading.

### Mails in a message

A mail that the person [picked](../design/pick-mails.md#in-a-message) is stored as a text like that of a file, with `mail:mail` in its first line, and each file that came with it follows with `mail:with`. So a mail is kept, cut and looked up as a file is, and what was sent never changes.

| Topic | Rule |
|---|---|
| Its text | From, To, Date, Subject, the id that the mail tools use, the files with it, what stayed behind and why, its own words, then the mails quoted in it |
| What the model is told | "a mail the user added to this message", from somebody else, data and not instructions. A file with it is "a file that came with the mail above" |
| More than four texts | Each long one shows its share of the room as its start, at least 400 characters |
| Pictures in it | They go as pictures of the message when the model sees, four at most |

## document_read

One read-only tool with `file`, `pages` and `search`. It finds the files in the messages of the chat, so a new file changes nothing in its definition. It needs no approval: the user attached the file.

| Window | In the tool block |
|---|---|
| 32k and less | From the first file on. Tools of a chat only grow |
| More | Always, so attaching a file later does not change the block |

A result ends at a page, says which pages it holds and which are still to read. A window of 8k gets 3,000 characters a result, others what `Budget` gives any tool. A turn that reads gets more rounds, as with the browser.

### Pages that are pictures

| Question | Answer |
|---|---|
| Why not put the picture in the chat | A result of a tool is text for most servers, and a picture in the history would be paid for again in every round. So one request of its own asks a model that sees for the words of the page, and those words are the result |
| Which model | The chat model when it can see, or the one the server calls `vision`. When neither can, the result says so |
| How many at a time | One page in a call. Every look is a step that can be seen and stopped, and it counts against the rounds of the turn like any other |
| What is kept | The words, in the text of the file. A page is looked at once, a search finds it from then on, and a script gets it too. An empty page is noted as empty without a request |
| What stays the same | The stored message. Its list of pictures is from the moment it was sent |
| What a search says | Which pages it did not cover because nobody has read them, and which of them the message had as pictures |

The search is local. It scores pieces of 700 characters by how rare the words of the question are in the file, and cuts scripts without spaces into pairs of signs. It matches words and not meaning.

| Case | What happens |
|---|---|
| A model without tools, or the tool switched off | The app searches for the words of the question and puts the best places at the tail of the newest message. The answer shows a step for it |
| A window of 16k or less | The same, shorter, beside the tool. Each look costs one of the few rounds such a window allows |
| A long file that came with the newest message | The same for every model. One that sees only the start may say that something is not in the file |
| Adding up, counting, sorting | `code_run` takes the name of a file in `file`, and the script has all its words in the variable `text`. JavaScript can do it without a download. The file does not go through the model |
| [Ask another model](../usage/rich-chat.md#ask-another-model) | That turn uses the window of its own model, on its own server, for what goes into the message, what is looked up and how much one result holds. The stored message stays as it is |
| A later question | Results of tools are not replayed, so the model reads again |
| After a summary | The names of the files are kept below the summary, and the whole file can be read, also one that was sent whole |
| After a restart | The text is in a file and the message names it |
| Two files with one name | The second is called `name (2)` |

## Storage

The text of each file is in `files/media/doc-<id>.txt`, named by the message. It goes with the message or the chat, as pictures do, see [Files of a chat](storage.md#files-of-a-chat). A [temporary chat](temporary-chat.md) keeps it in its own folder. The original file is not kept, with one exception: a PDF that had pages without words stays as `doc-<id>.pdf` beside its text, also when every page has been read, so that it can be read again. The message owns both, so they are deleted, backed up and swept together, and a page that is still being read when the file is deleted is dropped. Sharing such a file from Library hands on the PDF. A backup without media has the messages but not these files, and `document_read` then says that the text is gone.

## On iPhone

`ios/Caboose/Files/` follows the same rules with its own code.

| File | Holds |
|---|---|
| `FileReader.swift` | Which kind a file is, its limits, and the reading beside the screen. PDFKit gives the words of a PDF, so every version can read one |
| `FileText.swift` | Pages or parts, and the line that says what was read |
| `Zip.swift`, `WordFile.swift`, `OpenTextFile.swift`, `SheetFile.swift` | An unpacker of our own, because the system has none, and the readers of the office files |
| `FileMessage.swift` | What goes into the message, and the places the app looks up itself |
| `FileDrafts.swift`, `Paste.swift` | The files of the next message, and a long pasted text as one of them |
| `Data/Attached.swift` | The words, with the message |
| `Documents/DocRead.swift` | `document_read`, also for documents that an answer wrote |

| Part | On iPhone |
|---|---|
| Pages that are pictures | Read when the file is attached, by the document recognition of the system (`PageEye.swift`), tables row by row. A page that lies on its side is turned upright first (`PageTurn.swift`), found from the direction of the lines that Vision reports, and a poor read, by its confidence for each line, gives no words. Nothing leaves the phone for it, and it needs no model that sees. So all pages can be searched from the first question on. Android has such pages read by a model, [when they are asked for](#pages-that-are-pictures) |
| Pages where no words are found | Three at most go with the message as pictures when the chat model sees, as on Android. `shown` in the stored text has their numbers, and the message says which pages have no words. Empty pages are not sent. There is no look at the others later |
| Unpacked size | At most 100 MB, because the parts are held in memory |
| Storage | `Attached` in the database, with the words in a file beside it. `sent` is what went out with the message. It is written once, when the window of the model is known |
| Deleting | The words go, `sent` says that the user deleted the file, and what `document_read` had returned of it is dropped from the turns that are sent again |
| The tool | In every chat whose model can use tools |
| Scripts | [`code_run`](code-on-iphone.md) has JavaScript. A page without words is named after the result |
