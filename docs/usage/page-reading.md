---
type: Guide
title: Reading a web page and its pictures
description: Where the words of a web page come from when the phone is turned away, how the free readers and rests apply, and how pictures are described, spoken in a read-out and shown in a chat answer.
status: stable
tags: [web, reading, pictures, vision, voice, usage]
---

# Reading a web page and its pictures

When you ask about a page or ask Caboose to read it aloud, the phone reads the page itself first, with its own browser's user agent and its own reader. A page drawn by scripts is read by the app's own browser before any other reader sees the address. If the page answers with words, the decision model judges whether they are the page's main content for that address under its title. A yes, or no answer at all, uses those words and no service is asked. A no, or a refusal, sends the address on to another reader.

## When the words count

The question asks whether the words are the page's main content for that address. A home page, opening hours, a price list, a product, a forecast or an article with real content is a yes; a sign-up or newsletter form, a cookie notice, a dialog, a menu or an error page is a no. A password field alone never refuses a page: the decision model decides, and with no decision model the page is read as before.

Only `<dialog>`, `role="dialog"`, `role="alertdialog"` and `aria-modal="true"` are left out of a web page's markup before it is read. Class and id names are left for the decision model, and the same rule is not applied to the person's own HTML files.

A read calls the decision model at most twice: once for each of the first two reader results, and never more. The front page that `web_fetch` reads for the links of a missing address, and a listing that the iPhone shop tool checks, are not judged.

## When the phone is turned away

If a public address answers 401, 403, 429 or 503, gives no words after the phone and its own browser tried, still has no words after a page drawn by scripts, or is judged not to be its main content, Caboose sends only the address to the free readers of the [search chain](web-search.md), in the same order and with the same rests: Parallel `web_fetch`, Firecrawl, then Exa. A service marked **Do not use** is skipped, and a service that refuses rests like a search service. No new setting is added.

Kagi's `kagi_extract` is prepared behind the Kagi sign-in hook of [Kagi search without a key](../design/kagi-search.md). That sign-in is not built yet, so no Kagi call is made today; once it exists, a person signed in to Kagi gets Kagi's reader first after a refusal or a no from the judge.

Only a public address goes on: a host name with a public suffix, no IP literal, no `.local`, home network or tailnet name, and no sign-in in the link. A link with a long token in its query is tried without the query on the phone first, and stays on the phone if it does not open without it. A private address never leaves the phone. A page that needs your sign-in is judged like any other: its words stay if they are the main content, and only a page the judge rejects as a sign-in form goes on to the free readers.

When another reader read the page, the line under the answer names it: "Read through Parallel", or "Read through Kagi · about 0.4 cents". When every reader fails, the tool result says that search results are not this page and must not be presented as it. It says why: the page turned the phone away, it needs a sign-in, it had no readable words, or it held only a form when a form was seen. The answer is one short sentence; the card says why and keeps **Open in browser**.

## Pictures on the page

The reader keeps the pictures of the main part in their place, with their alt text and caption. Before lazy attributes are stripped it reads `data-src` and `srcset`, choosing the candidate nearest 1024 pixels wide; a `<picture>` uses its `<img>`. An inline `<svg>` with a title or label keeps that caption, and is not sent to a vision model.

Pictures are dropped only by markup rules, never by word lists of file names: an empty `alt`, `role="presentation"`, `aria-hidden="true"`, a width or height below 120 pixels when given, a 1 by 1 or `data:` address, an `.svg` or `.ico` file, a repeat of the same address, and anything in a menu, header, footer or aside.

When the server has a model that looks at pictures, Caboose sends the first 6 pictures that pass, in the order figure first, then captioned pictures, then the rest, and in page order inside each group. A long page or a search describes the pictures of the parts read. Reading on describes more. Pictures are sent to that vision model three at a time in separate calls, at most 8 MB each, redrawn as JPEG at long edge 1280 and quality 85 so no metadata goes along, with a fixed prompt that returns one short sentence and a detail of up to 80 words. A look that says `skip` adds nothing. A picture that fails keeps its caption and the others go on. The whole wait is bounded at 30 seconds; after that the rest stay captions.

The chat model sees, in place of the picture:

```text
[Picture 3, a chart, described by your server: Bars compare Lumen 3 and four other open models on TaskBench. Lumen 3 scores 61, the next best 54. Caption on the page: none. Address: https://...]
```

The tool result also says "Ask to see more of the pictures" when a page has more than the first six.

The prompt prefix stays byte-stable: no new tool, no new argument and no words in the system prompt. Descriptions come in tool results at the tail, and the looks are separate calls in their own session. The tool is offered only when the server's list can have a vision model or has not loaded yet; a refusal is remembered.

## Read aloud

A read-out starts at once, as before. It reads the same judged words as a page read: a page whose words are only a form is not read aloud, and the error says why and offers Open in browser. The looks run ahead of the voice: a description ready before its place is used and said once, for example "A chart shows ..."; one not ready is replaced by its caption or left out.

The audio card says what happened once in a small line under the title: "2 charts described by your server", or with no vision model: "8 pictures not described: your server has no model that looks at pictures".

With no vision model, only captions and alt text are used:

- A captioned picture is heard as "A picture, with the caption: Installed solar power by country."
- A picture with no caption says nothing at its place.
- The tool result says: "This page has 8 pictures. No model on this server looks at pictures, so only their captions are given."

## In a chat answer

When an answer rests on a picture from the page, the model may put it under the paragraph as a markdown picture with a short alt text and its address. Caboose draws the copy the phone already fetched, at the width of the answer, on a solid ground with a 2 pixel line, and one line under it: "Chart from example.com · described by your server". A tap opens it whole. A screen reader reads the description as its label.

Descriptions and the redrawn pictures are kept in memory only, with the page, for 30 minutes. They are not written to disk, a backup or a log. A picture of the same address is looked at once in a session. Logs, where any exist, carry counts, sizes and hashes of addresses, never a description or page text.
