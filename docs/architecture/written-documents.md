---
type: Architecture
title: Documents the model writes
description: One tool that writes and changes documents, how a text arrives while it is written, how changes find their place, and what the model is told in later turns.
status: stable
tags: [documents, tools, context, storage]
---

# Documents the model writes

Code: `documents/`, the reader in `ui/DocumentReader.kt`. Why it is so is in the [design](../design/documents.md). Files that a person attaches are in [Documents](documents.md).

| File | Holds |
|---|---|
| `data/Documents.kt` | Tables `documents` and `document_versions`, and the step from schema 9 to 10 |
| `DocWrite.kt` | The tool, the card, and `DocTurn`: the documents of one answer |
| `DocCall.kt` | Reads a call, also one that is still arriving or was cut off |
| `DocEdit.kt` | Parts of a text, changes, ticks |
| `DocWeb.kt` | Words, headings and title of a web page, and what the model is told about what it left out |
| `DocContext.kt` | What the model is told about the documents of a chat |
| `DocKeep.kt` | What a backup carries, and what is stored after Android closed the app |
| `DocPictures.kt`, `Csv.kt` | Pictures of the chat in a text, reading a table |
| `DocExport.kt`, `DocHtml.kt` | The text of each form that a document can leave in |
| `WebPicture.kt` | Loads one picture from the web after a tap |
| `share/ChatPdf.kt`, `share/DocFiles.kt` | The pages of a PDF, and the files and the print job |
| `share/PdfMore.kt` | Headings, links and the title behind a finished PDF |
| `share/ChartPaper.kt` | Draws a chart for a PDF and for a web page |
| `Reports.kt` | Research reports as documents, also those from before |
| `ui/LibraryFiles.kt` | Documents, pictures and files in Library |
| `ui/DocDesk.kt` | The open document: which version, versions, ticks, delete and undo |

## One answer

1. The arguments of `document_write` arrive in pieces. `DocTurn.write` reads what is there and the card and the reader show it.
2. When the call is whole, it is checked and stored. Calls of one answer to one document are one version. An answer writes at most three documents.
3. A call that cannot be used gets one line with the reason. After the second one a new text is put into the chat, so nothing is lost, unless a later call stores it. A change that does not fit leaves the document as it was and can be tried again.
4. When the answer ends, however it ends, a text that was still arriving is stored as "Not finished".
5. Each document leaves one message of the kind `document` after the answer. Its text is the card and not the document, and it is not sent to the model.

If Android closes the app while a document is written, the next start stores it the same way. The file that keeps the words of an unfinished answer (`turns/Journal.kt`) also holds the new documents it is writing, at most a second behind. `DocKeep.rescue` stores them and gives a card to each document that the answer had already stored. A change to an existing document that was still arriving is lost, and the document stays as it was.

After a stop or a restart the next message tells the model that the document is not finished and how its text ends, so that "Go on" adds the rest.

### While nothing has arrived

Some servers hand on a tool call only when it is whole. On the measured Roundhouse that was so for both models, and the document stayed away for 5 to 14 seconds. The app cannot show a text that it does not have, and does not know whether the model writes yet.

It does know what was asked for. The request to the decision model that goes out with the first round, see [no modes](../design/no-modes.md#how-a-wish-is-found), also asks whether a document is to be written or changed, and says whether the chat has one. On a yes of 0.5 or more the line says "Thinking about the document" instead of "Thinking". It is said again after each step until the document arrives, and not at all when the message also needs a picture, a report or the web, because that comes first.

Tried with 25 sentences in four languages: 9 of 10 that want a document got 0.6 or more, and the tenth, "Mach den zweiten Absatz kürzer", 0.45. The other 15 got 0.17 at most. A wrong no leaves "Thinking". Without a decision model nothing is guessed from words.

## Changes

`find` has to match exactly one place. Spaces, line breaks and ticks do not count. All places are looked for in the text as it was, and if one fails nothing is changed. The line back says which one failed and what stands nearby. The same words given once for each of their places mean all of them. A text that goes on at the end may repeat the last sentence, which is then taken once. `part` takes the place of everything from one heading to the next one of its level. With nothing to put, the part goes with its heading.

Two tables keep the last 10 versions as whole texts. A text has at most 200,000 characters, because Android reads at most 2 MB of a row.

## Web pages

The kind `html` holds one whole HTML file. It is shown on the [locked page](locked-page.md) and nowhere else.

| Step | Rule |
|---|---|
| Kind | A text that begins like a page is one, also when the call leaves the kind out |
| Check | `PageSource.refusal` before it is stored, also after a change. The line back tells the model that script does not run, that forms and buttons do nothing, and how many things from the web stay empty |
| Change | `find` and `put`. `part` is refused, because a heading does not say where a part of a page ends. An addition goes before the end of the body |
| Reader | The words while the text arrives, and when the phone has no browser engine. Then the page |
| Search, past chats, length | The words, not the tags |

## What the model is told

The tool stands last in the tool block and its text is fixed, so the [prefix](context-engine.md) keeps its bytes. On a small window a chat does not start with it, and it comes in the way other tools do.

| When | What | Where |
|---|---|---|
| The call is still in the chat | Nothing more. The text is in the call | |
| The call was cut | The names of such documents | Tail of the newest message, and the summary |
| A document is open | Name, version, number of parts | Tail |
| A person went back to a version | One line, once | Tail |
| The chat has pictures | How a document shows one | Tail |

`document_read` reads these documents too: whole when it fits, else the parts with their numbers, then parts or a search. Its text is marked as untrusted, because it may come from a web page.

## Reports

A research run stores its report as a document, and the chat gets the first paragraph and the card. The `research` tool stores it the same way and tells the model so, and that it should not write it again.

Once after the update, and after a backup without documents is restored, `Reports.adopt` looks for old reports: an answer in the fixed shape, after a finished research card that ended within a minute of it. Its document has the same time as the message. The message is not changed, and the screen shows a card in its place as long as there is a document with that time.

## Deleting

`ChatFiles.deleteDocument` removes the document and, from the [kept turns](context-engine.md#what-tools-said-stays-in-the-chat) of the chat, the text in calls that wrote or read it. An old report is cut to its first paragraph. A picture, a clip or an attached file goes out of its message the same way (`ChatFiles.without`): the place says `deleted`, so it is in no replay and no backup. The server reads such a chat again from there, once.

## Exports

`DocForm.of` says which forms a kind of document has. Every form starts from the stored text, so an export never asks the model.

Android draws a PDF with text in it, but has no way to say what is a heading or a link. `ChatPdf` notes where they stand and `PdfMore` puts an outline, links and a title behind the file as an update, as the PDF format allows. It leaves a file alone that does not look as expected. A PDF from Android has no tags, so a screen reader gets the words in order and the headings only in the outline.

| On the page | Rule |
|---|---|
| Sizes | Text 12 points, tables 11 to 9, code and chart labels 9.5 or more |
| Heading | Stays with the first lines after it, or with the whole chart or picture |
| Too many columns | A page on its side, if the table fits there. Not for a printer, which may shrink such a page |
| Still too many | One list for each row, kept on one page |

A web page has a policy that allows no script and nothing from outside. Its pictures are written again from their pixels, which leaves out the place and the camera, and stand in the file.

A document that is a web page goes out through `PageSource.alone`: no script, no handlers, no tag that loads or moves on, the same policy, its pictures inside. Its PDF comes from the engine (`pagePdf`) at normal text size. The print window gets that PDF as for the other kinds.

A picture from the web is asked for without cookies and may have 10 MB. The new file takes the place of the address in the newest version.

## On iPhone

`ios/Caboose/Documents/` follows the same rules with its own code.

| File | Holds |
|---|---|
| `DocCall.swift`, `DocEdit.swift`, `Csv.swift` | Reading a call, changes, parts, ticks, tables |
| `DocWrite.swift` | The tool, the card and `DocTurn` |
| `DocRead.swift` | `document_read`, also for [attached files](documents.md#on-iphone), and the line at the end of the newest message |
| `Data/Document.swift` | `Document` and `DocVersion`, which go with their chat |
| `DocPictures.swift`, `UI/DocumentPicture.swift` | Pictures of the chat in a text, and one from the web after a tap |
| `DocWeb.swift` | Words, headings and title of a web page, and what the model is told about what it left out |
| `DocExport.swift`, `DocHtml.swift`, `DocPaper.swift` | The forms that leave the app. The PDF is the web page, laid out by WebKit without scripts and drawn on pages. A second pass adds headings and links, once their places are known |
| `UI/DocumentView.swift`, `UI/DocumentShare.swift` | The card, the reader and the sheet to share |
| `Data/Filed.swift`, `UI/FilesView.swift` | Documents, attached files and pictures of all chats, and the search in them |

- A [web page](#web-pages) has the same rules and is shown on [the locked page of the iPhone](locked-page.md#on-iphone).
- [Pictures](../usage/documents.md#pictures) are stored in a text with the name of their file, as on Android. One that was loaded from the web is in no message, so its name begins with the id of the chat, and it is deleted when no document of the chat shows it.
- The two tools are in every chat whose model can use tools, also on a small window, because the iPhone gives every chat the same short list.
- Nothing is written to the disk while a text arrives.

## Tests

`documents.json` in the test resources holds cases for calls, changes and parts in a form that the iPhone app can run too.
