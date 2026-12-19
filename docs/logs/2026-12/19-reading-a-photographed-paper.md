---
type: Log Entry
title: "Reading a photographed paper"
description: "Papers are turned upright, read by the server first, shown only when the read is good, and can be read again."
tags: [log, folders, papers, ocr, android, iphone]
kind: Fixed
status: stable
---

A carrier's customer receipt photographed sideways was read as garbage and shown as the paper's words, with nothing to say the read had failed. Both phones now turn the picture before reading it, honour the picture's own orientation, and store it upright. Android finds the turn by trying the four turns on a small grey copy and keeping the one Tesseract is most sure of. On iPhone Vision reads a sideways page with full confidence in every turn, so the turn comes from the direction of the lines it reports.

A read counts as poor when its mean confidence is under 70 percent or fewer than 60 percent of its words are sure. Measured on invented pages: upright 94 to 95 mean with 97 to 100 percent sure words, wrong turns 0 to 28 mean with at most 3 of 37 words sure, noise and a picture with no text no words at all. A poor read is not shown and nothing is made from it. The page says the phone could not read the picture well and offers **Take it again**.

A paper is read by the server first when the model list states a model for text reading that takes pictures, else by the chat model when it reads pictures, else on the phone. The page says which: **Read by your server** or **Read on this phone**. A failed or slow server read falls back to the phone. No picture is sent when no server is set up. **Read it again** in a paper's menu reads it with the best reader now, replaces the words and marks entries whose quote is gone as checks for the person. Room moves to version 26 with `MIGRATION_25_26`. The `paper_turned`, `paper_server` and `paper_poor` debug seeds show the pages. Read it again for a Library file is not done yet. See [Folders](../../architecture/folders.md#who-reads-a-picture).
