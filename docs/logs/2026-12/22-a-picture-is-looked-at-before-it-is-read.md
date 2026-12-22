---
type: Log Entry
title: "A picture is looked at before it is read"
description: "Both phones classify a picture as paper, screen, label, thing or unsure before using its words, show a picture as itself, gate picture entries strictly, let refused pictures rest, qualify chat answers and fix the add-sheet line."
tags: [log, folders, pictures, vision, android, iphone]
kind: Update
status: stable
---

A picture attached to a mail is no longer kept as a paper by its file kind. Caboose asks the server's seeing model once for its kind, sentence and printed lines, or reads it on the phone and asks the decision model whether the words come from a document. Restraint wins when neither can tell.

## Changes

| Area | What changed |
|---|---|
| Look rules | `PictureLook` on Android and `PhotoLook` on iPhone parse the one answer and gate entries by kind. Shared vectors in `picture-look.json` |
| Papers of folders | Picture reading, health code covering before sending, person-added pictures declared paper, stricter entry gate and the column line only on papers with columns |
| Showing a picture | Thing and unsure open as **Picture** with the picture, sentence and mail, and no phone-read words; the sentence names the row; papers that came as pictures show the picture above their words; unsure offers **Read it as a paper** |
| Old pictures | A picture read by an older build keeps its words and is never looked at by itself; the look runs only for a new picture or when the person asks |
| Refused pictures | A picture the server refuses keeps no false words and rests one minute, then longer each time up to a day; a server away is could not look |
| Decision fallback | With no decision model the small chat model answers the document question; only a clear yes is a paper, else unsure, and only a silent or absent server is could not look |
| Plain text lines | Paper and screen answers keep every line after the kind, with or without an empty line; the first printed line is never lost |
| Copies and backup | A new copy of a file takes the kind, sentence and words of the first; **Read it as a paper** applies to every copy; the look travels in a backup |
| Repairs | A leaving row keeps its done marks so no later pass sends or reads it again; an Android reading cut off three times stays without words and a cancelled one does not count; a label is not read as a bill and never deletes its mail's bill; a picture nobody has looked at yet says "Not looked at yet." |
| Chat | Folder context marks what a picture seems to show as not a fact of the folder |
| Add sheet | The line under A photo or file follows whether the server has a model that reads pictures |
| Measure tool | Debug-only picture look measure on both phones and `design/picture-look/gen.py` for 60 invented pictures |
| Docs | `docs/design/picture-look.md`, usage text and debug flags |
