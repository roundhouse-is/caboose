---
type: Design
title: Reading a web page, and its pictures
description: Where the words of a web page come from when the model reads it or reads it out, with the built-in reader first, the decision model judging whether the words are the page's main content for its address, Kagi's reader for a signed-in Kagi person and free readers only when the page is judged not its main content or the phone is turned away; and how charts, diagrams and photos that carry meaning are put into words by the server's vision model, said once in a read-out and shown in a chat answer.
status: stable
tags: [design, web, reading, images, vision, voice, kagi]
---

# Reading a web page, and its pictures

**Recommendation, the source.** The phone reads the page itself, as today, with the built-in reader once [backlog #23](#what-was-measured) is fixed. The decision model judges whether the words it got are the page's main content for that address. Only a refusal, a page with no words after the phone's own browser ran to its end, or a no from that judge lets another reader get the address: Kagi's `kagi_extract` for a person signed in to Kagi, who already agreed that Kagi bills, then the free readers of the [search chain](search-providers.md) in the same order and with the same rests. A browser that did not run stops an empty page with "The page needs a browser, and the phone could not open it just now." One page read asks the judge at most twice, once per reader result for the first two readers. No setting. Kagi's MCP server was set aside a little early: not as the reader for every page, but as the reader of last resort it earns its place.

**Recommendation, the pictures.** The reader keeps the pictures of the page's main part, in their place, with their alt text and caption. When the server has a model that looks at pictures, the app asks it about the first 6 that are not decoration, in page order, and the model that answers gets one short description each. A read-out says it once, briefly: "A chart shows ...". A chat answer can show the chart itself under the paragraph that uses it. With no such model, the captions are used and the card and the answer say so plainly. The prompt prefix does not change: no new tool, no new argument, descriptions only in tool results.

Built on both apps as described in [Reading a web page and its pictures](../../usage/page-reading.md) and [Page reading and pictures](../../architecture/page-reading.md). Mock: `design/mocks/page-reading.html`, light and dark, at the normal and the largest text size.

## The owner's questions

17 December 2026:

1. "Assess trade offs and ask a UX designer what the best option there is", about whether Kagi's MCP server was discounted too early, since it reads pages (`kagi_extract`) and once summarised them. The coordinator suggested reading pages through `kagi_extract` for a person signed in to Kagi, with the built-in reader as fallback.
2. "Also for reading a page agent should use image understanding if possible to communicate images."

| Question | Answer |
|---|---|
| Kagi first for a signed-in person | No: second, after the phone. The phone is free, fast, sends the address to nobody but the site, and keeps the pictures, which Part 2 needs |
| Kagi at all | Yes, for pages that turn the phone away. Billed at $4 for 1,000 pages [K3], covered by the consent of the Kagi sign-in, said on the Kagi page |
| Summaries from Kagi | Not needed: the server's model summarises what the reader gives. `kagi_summarizer` is gone from Kagi's server [K4] |
| Pictures | Described by the server's own vision model, never by a reader service |

## Who it is for

Someone who sends a link and says "what does this say", "sum it up" or "read it to me". They do not know what a reader is. They expect the app to see what they would see on the page, charts included, and to hear it in a voice that does not stumble over code or say nothing where a chart was.

## What exists today

| Part | Android | iPhone |
|---|---|---|
| The tool | `agent/WebPages.kt`, `web_fetch`: a page that fits is returned whole; a long one as parts, with `search` and `parts` to read on. Kept 30 minutes in memory | `Agent/WebPages.swift`, the same |
| The reader | `agent/Web.kt`, `Web.page` and `HtmlText.convert`: one GET with a phone browser's User-Agent, the first `article` or the `main` with 200 or more characters, else the smallest part with the title and most of the running text, always without menus and forms (`agent/MainPart.kt`); PDF through `PdfWords` | `Agent/Web.swift`, `Web.page` and `Web.text`, and `Agent/MainPart.swift`, the same rules |
| The main-content judge | `agent/PageReading.kt`: after reader words, the decision model says whether they are the page's main content for the address and title. At most one call per reader result, at most two per read; a timeout or missing model counts as yes. Not used for the front page links of `WebPages.missing` | `Agent/PageReading.swift`, the same question and limits; `ShopTool` reads a listing without the judge |
| A page drawn by its scripts | `browser/QuietRead.kt` reads first without the browser; `browser_read` opens the in-app browser and asks where needed; `PageReading.read` asks the app's browser before any service sees the address | `Page/DrawnPage.swift`: a web view reads a page whose markup has no words or whose words were judged not the main content, before outside readers |
| Turned away or rejected | 401, 403, 429, 503 say "If you have browser_open, it can read this page"; a judge no or no reader gives one line that search results are not this page, a reason (refused, sign-in, nothing readable, or only a form when a form was seen), and the card keeps Open in browser | "The page could not be opened (403).", the same one line, reason and card |
| Read-out | `agent/ReadOut.kt`, `read_out`: `ReadOut.page` takes `WebPages.page`, then `Speakable` | `Voice/ReadOut.swift`, `App/ChatAudio.swift`, `UI/AudioCard.swift` |
| Pictures in the reader | Dropped. `<img>` goes with the last tag pass, its alt text too. `<figcaption>` stays as a line; inline `<svg>` is removed whole. `data-` attributes are stripped first, so a lazy `data-src` is lost | The same |
| Pictures in speech | `audio/Speakable.kt` says a markdown picture's alt text as a sentence (`Block.Picture`) | `Voice/Speakable.swift`, `.picture(alt, _)`, the same |
| A model that looks | `agent/Caps.kt` `vision` and `visionKnown`; `agent/Router.kt` `looker` picks the chat model when it sees, else the server's `vision` model | `Net/Models.swift` `vision`, `visionKnown`; `Files/FileDrafts.swift` `seen` |
| Pictures put into words today | `docs/DocScan.kt`: a scanned page or a photo in a chat is shown to `looker` with a fixed prompt, at 1280 px JPEG (`vision/Photo.kt`), outside the chat's session | Scanned pages through `FileDrafts` |

So the pieces exist: a reader, a model that looks, a way to send one picture outside the chat, and speech that already says a picture's alt text. Nothing joins them for a web page.

## What was measured

Six public pages fetched once each with `curl` and the phone's User-Agent on 17 December 2026, read with a line-by-line port of `HtmlText.convert`. One page was also read once through Jina's keyless reader. No search was made, no Kagi or paid service was called.

| Page | Region | Words | Pictures in the main part | With alt text | With a caption | Decoration by size, empty alt or name |
|---|---|---|---|---|---|---|
| mistral.ai, Mistral 5 news (backlog #23) | `main` | 2,072 | 14 | 0 | 2 | 2 |
| en.wikipedia.org, Solar power | `main` | 10,583 | 38 | 18 | 13 | 15 |
| ourworldindata.org, energy production | `article` | 1,304 | 8 | 1 | 0 | 1 |
| A news topic page | `main` | 313 | 18 | 9 | 0 | 0 |
| github.blog, Octoverse 2024 | `main` | 6,874 | 21 | 20 | 0 | 1 |
| react.dev, Learn | `main` | 2,035 | 10 | 8 | 4 | 2 |
| A newspaper article | | | Refused: 403 to the phone's request | | | |

What it shows:

| Finding | Evidence |
|---|---|
| The built-in reader finds the right part | All six chose `main` or `article` |
| #23 is a parsing fault, not a choice of reader | The Mistral text has the line `div:last-child_.hidden]:flex max-lg:bg-surface-brand-secondary ...`: a class with a `>` inside it (`[&>div:last-child...]`) ends the tag early. Jina's reader gave 1,854 clean words for the same page in 0.7 s |
| Code is read as text | react.dev gave 192 lines that look like code. `<pre>` becomes plain lines, so `Speakable`, which skips fenced code, cannot tell |
| Charts carry the news and have no words | 12 of Mistral's 14 pictures are benchmark charts with an empty alt; Our World in Data's charts are `GrapherImage` PNGs with no alt |
| Readers lose pictures too | Jina's output for Mistral kept 1 picture of 14 |
| Pictures are small to fetch | Two Mistral charts 24 and 28 KB, an Our World in Data chart 70 KB |
| Raw markup is many times the text | Mistral: 364 KB of HTML for about 13 KB of text; Wikipedia 857 KB for 10,583 words |

## Part 1. Where the words come from

### Options

| | A. Built-in reader (fixed, #23) | B. Kagi `kagi_extract` | C. Free readers of the search chain | D. Jina reader, keyless | E. The server's model reads raw HTML |
|---|---|---|---|---|---|
| What it is | The phone fetches and reads the page | Kagi fetches and returns markdown, over the MCP sign-in | Parallel `web_fetch` [S1], Firecrawl scrape [S5], Exa `web_fetch_exa` [S7], keyless | `r.jina.ai/<address>` [J1] | The phone fetches; the markup goes to the chat model |
| Framework sites | Good once #23 is fixed; script-drawn pages go to the phone's browser | Likely good, not measured | Firecrawl says JavaScript pages work [S5]; others not stated | Clean on Mistral | Sees everything, understands little of 360 KB |
| Paywalls, cookie walls, bot checks | Turned away (403 measured). The phone's browser holds the person's own sign-ins | Kagi's crawler; no sign-in of the person | Their crawlers; Jina says it does not get past bot checks [J1] | The same | The same as A |
| Pictures | Kept, in place, with alt and caption (Part 2) | Not known | Not stated | Lost most (1 of 14) unless asked; captions it makes with its own model [J1] | Kept, but costly |
| Cost to the person | None | $4 for 1,000 pages, billed by Kagi apart from the plan [K3] | None, at a free rate limit | None, 20 a minute [J1] | Window: about 100,000 tokens for one page |
| Speed | One request to the site | One MCP call; Kagi fetches | One MCP or REST call | 0.7 s measured | Slow: the whole page through the model |
| What leaves the phone, to whom | The address to the site, as a browser would | The address to Kagi, a service the person chose and trusts with searches | The address to the service; Parallel and Exa may train on what is sent [S2] [S8] | The address to Jina; not used for training [J1]; cached 5 minutes | The page text to the person's server |
| Offline and faults | No connection: says so | Not signed in, 429 at a limit, Kagi down | Rests as in search | 429 above 20 a minute | As A |
| Levers | None | None beyond the Kagi sign-in | None; **Do not use** on each row already exists | A new row | None |
| Terms | The page's own | API terms allow use by an app [K7] | As in [search providers](search-providers.md#the-services) | Its models are CC-BY-NC; production use wants a licence [J1] | |

**Why A first.** It is free, it is the fastest, the address goes only to the site, and it is the only one that keeps the pictures. After the #23 fix it matches a reader service on the pages measured.

**Why B second, for a Kagi person only.** It is the one reader the person already pays for and agreed to. A page that turns a phone away is exactly where a crawler with its own standing helps. A few cents a month at most: a refusal is rare.

**Why C after B, not D or E.** C is already wired for search: the same MCP client, the same rests, the same rows. D adds a new service with a licence question for little gain over A. E spends a window on markup and is no better on a refusal.

### The rule

```mermaid
flowchart TD
  U[An address] --> P[The phone reads it]
  P -->|words| J{Decision model: the page's main content?}
  J -->|yes| OK[Use them]
  J -->|no, first or second judge call| BR[The phone's own browser reads it]
  P -->|no words, scripts draw it| BR
  BR -->|words| J2{Decision model: main content?}
  J2 -->|yes| OK
  J -->|no twice| SAY
  J2 -->|no| PUB{A public address?}
  P -->|turned away: 401, 403, 429, 503| PUB
  BR -->|still nothing| PUB
  PUB -->|no: home network, tailnet, an IP, a sign-in in the link| SAY[Say why it could not be read; offer the browser]
  PUB -->|yes| K{Signed in to Kagi?}
  K -->|yes| KX[kagi_extract]
  K -->|no| FR[Free readers in search order]
  KX -->|fails or judged no| FR
  FR -->|words judged yes| OK2[Use them, say who read it]
  FR -->|all fail or two judge calls spent| SAY
```

| Step | Rule |
|---|---|
| 1 | The phone reads every page first, with its own reader, then its own browser for a page drawn by scripts. The front page read for the links of a missing address is not judged |
| 2 | Before reader words count, the decision model says whether they are the page's main content for that address and title. A home page, opening hours, a price list, a product, a forecast or an article with real content is a yes. A sign-up or newsletter form, cookie notice, dialog, menu or error page is a no. A password field alone never refuses a page: the judge decides, and with no decision model the page is read as before |
| 2a | The judge sees the part with the running text, not the first characters. When it says no to 1,000 or more characters of running text and nothing better is found, the words go to the model with a note that they may not be the main part. Read aloud says so first. Shorter words it says no to are not used |
| 3 | At most one judge call per reader result, and at most two judge calls per page read. A timeout, a missing decision model or an unreadable answer counts as yes. The iPhone shop tool reads a listing without the judge |
| 4 | Only a refusal, no words, or a decision-model no on the page's main content sends the address on. A page the decision model accepts as its main content is never sent to a service |
| 5 | Only a public address goes on: a host name with a public suffix, no IP literal, no `.local`, no home or tailnet range, no login in the link. A link with a long token in its query goes without the query only if the page still opens; else it stays on the phone |
| 6 | A person signed in to Kagi: `kagi_extract` next. Its price is on the Kagi page from the start, so no new question |
| 7 | Everyone: the free readers next, in the order of the search chain, with its rests. A service the person turned off with **Do not use** is skipped |
| 8 | The answer says who read it when it was not the phone: "Read through Kagi" or "Read through Parallel", in the source line of the answer |
| 9 | A read-out and research use the same rule. Research counts Kagi extracts on its plan line, as it counts Kagi searches |

### Where the cost is said

| Place | Words |
|---|---|
| The Kagi page, **What it costs** | "$12 for 1,000 searches. When a site turns the phone away, Kagi reads the page for about 0.4 cents." |
| The source line of an answer | "Read through Kagi · about 0.4 cents" |
| A research plan | "Searches with Kagi: 16, and pages Kagi reads when a site turns the phone away, about 0.4 cents each." |

## Part 2. Pictures in a page

### Options

| | A. Captions only | B. The server's vision model describes (recommended) | C. Send the pictures to the chat model in the tool result | D. A reader service makes the captions | E. Describe every picture |
|---|---|---|---|---|---|
| Quality | Most charts have no alt (Mistral 0 of 14) | Reads the chart; numbers as the picture shows them | Best when the chat model sees | Jina's own model; not measured | As B |
| Works without a seeing chat model | Yes | Yes, through the server's `vision` model when the chat model cannot see | No | Yes | As B |
| Speed | None added | A few seconds for up to 6, three at a time | One large request | One call | A minute on Wikipedia |
| Window | None | About 60 words a picture | About 1,000 tokens a picture, kept in the chat | Small | Large |
| Privacy | Nothing new | The pictures go to the person's server only | The same | The pictures go to the reader service | As B |
| Prefix | Stable | Stable: separate calls, results at the tail | Tool results with pictures are not in every server's API | Stable | Stable |

### What is kept from the page

The reader keeps each picture of the main part as a markdown picture in its place, with the alt text or caption as its words and the picture's address. Before `data-` attributes are stripped, it reads `data-src` and `srcset` and takes the candidate nearest 1024 px wide. `<picture>` takes its `<img>`. An inline `<svg>` with a `<title>` or `aria-label` keeps that text as a caption.

| Left out, from the markup only | How it is known |
|---|---|
| Decoration | `alt=""`, `role="presentation"`, `aria-hidden="true"` |
| Icons, logos, avatars, tracking pixels | Width or height below 120 px when given; 1 by 1; `data:` addresses; `.svg` and `.ico` files |
| Repeats | The same address twice: the first stays |
| Outside the main part | Pictures in `nav`, `header`, `footer`, `aside` never enter |

No word lists of file names decide what carries meaning. What is left after these rules goes to the model that looks, and it answers `skip` for a picture that says nothing, such as a stock photo of a laptop.

### Which pictures are described

| Rule | Value |
|---|---|
| How many | The first 6 that pass, in page order, in the part being read. Reading on with `parts` or `search` describes the pictures of those parts |
| First | A picture in a `<figure>`, then one with a caption, then the rest, all in page order inside each group |
| Size sent | Long edge 1280 px, JPEG at 85, drawn again so no metadata goes along, as `vision/Photo.kt` does |
| Largest fetched | 8 MB; larger is skipped and its caption kept |
| At once | 3 fetches and 3 looks |
| How long | `web_fetch` returns when every picture it waits for is described or failed. A failure bound of 30 s turns the rest into captions, said as such |
| Kept | With the page in `WebPages`, 30 minutes, in memory only. A read-out and the next question use the same words |
| Who looks | `Router.looker`: the chat model when it sees, else the server's `vision` model. The fixed prompt below, its own session, as `DocScan` |

### The look

One call a picture, outside the chat:

| Part | Content |
|---|---|
| System, fixed | Look at one picture from a web page. Answer in JSON: `kind` (chart, diagram, photo, screenshot, table, map, other, skip), `say` (one sentence, at most 25 words, in the language of the page, that starts by naming the kind, for a listener), `detail` (up to 80 words for a reader: what it shows, axis and units, the values the picture states). Give only numbers that the picture shows. `skip` for a picture that adds nothing to the text |
| User | The page title, the caption and alt text, the 300 characters before the picture, then the picture |

The chat model gets, in place of the picture:

```text
[Picture 3, a chart, described by your server: Bars compare Mistral 5 Nano and four other open models on AutomationBench; Nano scores 61, the next best 54. Caption on the page: none. Address: https://...]
```

### How it sounds

| Case | Said in the read-out |
|---|---|
| A described chart | "A chart shows Nano ahead of four other open models on one test, 61 to 54." Once, where the picture stands |
| A picture with a caption and no model that looks | "A picture, with the caption: Installed solar power by country, 2025." |
| No caption, no model that looks | Nothing at its place |
| `skip` | Nothing |
| Code on the page | Nothing: code goes in fenced blocks, which `Speakable` already leaves out (part of the #23 fix) |

The card says what it did, once, in small text under the title: "2 charts described by your server" or "8 pictures not described: your server has no model that looks at pictures". Nothing of this is spoken at the start.

The read-out does not wait for the pictures. It starts at once, as today. The looks run ahead of the voice: a description ready before its place is said; one not ready is replaced by the caption, or nothing.

### How it looks in a chat answer

The model answers from the text and the descriptions. When an answer rests on a picture, it may put the picture, as a markdown picture with a short alt text and its address, under the paragraph. The app draws it from the copy the phone already fetched, at the width of the answer, with one line under it: "Chart from mistral.ai · described by your server". A tap opens it whole. A screen reader reads the description as its label.

### With no model that looks

| State | What happens |
|---|---|
| The list says no model looks | Captions and alt text only. The tool result says: "This page has 8 pictures. No model on this server looks at pictures, so only their captions are given." The model says it once, plainly: "The page has charts I cannot see; their captions say ..." |
| The list has not loaded | Nothing is hidden: the look is tried. A refusal is remembered as `Router.vision` does, and the captions are used |
| The model refuses one picture | That picture keeps its caption; the others go on |

## Rules kept

| Invariant | How |
|---|---|
| 1. Prefix stable | No new tool, no new argument, no words in the system prompt. Descriptions and the reader's name come in tool results at the tail. The looks are separate calls in their own session |
| 2. Only offer what the server has | Looks only when `Caps.vision` is not a known no; Kagi only when signed in; nothing new on any screen without it |
| 3. No secrets in logs | Logs carry the count of pictures, their sizes and hashes of addresses, never a description or page text |
| 4. Consent | Reading is in **Search and read the web**, which runs by itself. Kagi's extract is covered by the Kagi sign-in's agreement to its price |

## Edge cases

| Case | What happens |
|---|---|
| Offline | The phone's read fails at once with "No connection". No service is tried |
| Every reader fails | One line for the model that search results are not this page and must not be presented as it, with the reason: the page turned the phone away, it needs a sign-in, it had no readable words, it had words that do not look like the main content, it held only a form when a form was seen and little running text, or the page needs a browser and the phone could not open it just now. The card keeps **Open in browser** and the answer is one short sentence |
| A paywall that lets the text in only partly | The part that came is judged; if it is the main content it is used. When the page tells search engines that it is not free (`isAccessibleForFree`), the model gets a note that this may be only the start, and Read aloud says so first. No service is tried |
| A page that needs the person's sign-in | Judged like any page; a password field alone never refuses it. Words that are its main content stay on the phone. A page the judge rejects as a sign-in form stays on the phone with the sign-in or form reason; sign-in and form are read from drawn markup too, and a sign-in seen by any step stops the chain |
| A dialog, or a form asked to sign up | `<dialog>`, `role="dialog"`, `role="alertdialog"` and `aria-modal="true"` are left out of a web page's markup before it is read; class and id names are left for the judge, and the person's own HTML files keep all of it |
| A form that no `<form>` marks | Fields in several parts, one for an address or a password, few words and an article elsewhere: the block is left out. Lists of choices are never words of a page. A form that holds the whole page is kept |
| An element that is never closed | A hidden part or an icon ends with the element around it, as in a browser, so it cannot take the rest of the page with it |
| A list of choices | Up to 20 choices are read as a list, such as the sizes of a coat. A longer one, such as countries, is left out |
| A booking or a questionnaire | A form that holds half of the words of a page without an article, or the choices of a product, is read as part of the page |
| What stands beside the main part | Phone, mail and hours, with two lines around them, come after the text under "Also on this page". Read aloud leaves them out. Other words, such as comments, are named in one line and found by `search`. A table of six or more cells is never left outside |
| Readers that look for facts (a practice, a doctor, a rental, a shop) | They get the whole page without menus and forms, not only its article |
| A list of stories, or a thread | When the other `article` elements beside the first hold more running text, all of them are read |
| A password field on a short notice | The judge decides; with no decision model the page is read as before, and a timeout or missing model counts as yes |
| A private address (home network, tailnet) | Never leaves the phone |
| Kagi signed out or at its limit | The free readers take over, as in search; the Kagi page shows the usual line |
| A picture that is text (a table as an image) | The look gives a table in `detail`; the read-out says "A table lists ..." in one sentence |
| A chart in inline SVG or canvas | No picture to send: its title or label is the caption. Not drawn on the phone for now |
| Animated GIF or video poster | The first frame; a video is named only by its caption |
| The same picture on many pages | Looked at once a session, by its address |
| 38 pictures (Wikipedia) | 6 described in the part that is read; the rest as captions, with "Ask to see more of the pictures" in the tool result |
| A temporary chat | Descriptions are not kept past the chat |
| Screen reader | The picture in an answer is one element labelled with its description and "from" its site. The card line about pictures is part of the card's label |
| Largest text | The picture takes the full width, its line wraps under it; the card line wraps. Checked in the mock |
| Light and dark | Solid card grounds, the picture on `--surface` with a 2 px line so a white chart does not melt into the light theme |

## Order to build

| Step | What | Both apps |
|---|---|---|
| 1 | Backlog #23: tags with `>` in attributes, `<pre>` and `<code>` as fenced blocks (a worker is on it) | Yes |
| 2 | The reader keeps pictures: markdown picture, alt, caption, `data-src`, `srcset`, the leave-out rules, with the shared cases below | Yes |
| 3 | `Speakable` says "A picture, with the caption: ..." for a captioned picture with no description | Yes |
| 4 | Looks in `web_fetch`: up to 6, 3 at once, kept with the page, the line in the tool result | Yes |
| 5 | Read-out looks ahead of the voice; the card line | Yes |
| 6 | The picture in a chat answer with its source line | Yes |
| 7 | Free readers after a refusal, through the search chain's clients and rests | Yes |
| 8 | `kagi_extract` after a refusal, once the Kagi sign-in spike is done | Yes |

## Shared test cases

Stored as files in both test suites, the same input and the same expected lines.

| Case | Input | Expected |
|---|---|---|
| Class with `>` | `<div class="[&>div]:flex">Hello</div>` | `Hello`, nothing else |
| Code block | `<pre><code>const a = 1;</code></pre>` | A fenced block; `Speakable` says nothing for it |
| Empty alt | `<img src="a.png" alt="">` | Left out |
| Icon by size | `<img src="x.png" width="24" height="24" alt="menu">` | Left out |
| Lazy picture | `<img data-src="c.webp" alt="Sales by year">` | A picture: alt `Sales by year`, address `c.webp` |
| `srcset` | Candidates 400w, 768w, 1600w | The 768w one |
| Figure with caption | `<figure><img src="c.png"><figcaption>Prices, 2026</figcaption></figure>` | A picture: alt `Prices, 2026`, address `c.png`, first in line to be described |
| Repeat | The same `src` twice | Once |
| In the menu | `<nav><img src="logo.png" alt="Home"></nav>` | Left out |
| Inline SVG chart | `<svg aria-label="Rainfall by month">...</svg>` | Caption "Rainfall by month", no look |
| Described | A look answers `{"kind":"chart","say":"A chart shows ...","detail":"..."}` | The tool line and the spoken sentence as above |
| `skip` | A look answers `{"kind":"skip"}` | Nothing in the text, nothing said |
| No vision | `Caps.vision` a known no, 3 pictures, 1 captioned | One caption line and the count line, no look made |
| Unknown vision | Empty list | The look is tried |
| Private address | `http://192.168.1.20/page`, 403 | No service called |
| Public refusal, Kagi signed in | 403 | `kagi_extract` called once, then the answer names Kagi |

## Decisions

Approved by the owner on 18 December 2026 (17 December evening), with the designer's answers to the open questions:

| Decision | Choice |
|---|---|
| Kagi's extract only after the phone is turned away, not first | Yes. First would cost on every page, send every address to Kagi and lose the pictures, for no gain on the pages that already read well |
| Free readers after a refusal for everyone, without asking | Yes. They are the same services that already take the search words, and only a public address goes. **Do not use** on their rows also turns off reading |
| Up to 6 pictures described in each part read, without asking | Yes. They go to the person's own server; no cap or question about usage, and reading on describes more |
| Show the chart itself in a chat answer | Yes, when the model points to it; the phone already has it, and a person trusts a chart they can see more than a sentence about it |
| Draw inline SVG and canvas charts on the phone to look at them | Not now. They are rare in the pages measured, and their labels already say what they are |

## Sources

Read on 17 December 2026.

[K3] [Kagi API pricing](https://kagi.com/api/pricing). [K4] [Kagi MCP server README](https://github.com/kagisearch/kagimcp). [K7] [Kagi API terms](https://kagi.com/privacy/api). [S1] [Parallel search MCP](https://docs.parallel.ai/integrations/mcp/search-mcp): `web_search` and `web_fetch`, keyless, excerpts by default, about 25,000 characters a call. [S2] [Parallel customer terms](https://parallel.ai/customer-terms). [S5] [Firecrawl keyless launch](https://www.firecrawl.dev/blog/firecrawl-keyless-launch): search, scrape and interact without a key, capped per address each day. [S7] [Exa MCP](https://docs.exa.ai/reference/exa-mcp): `web_fetch_exa` keyless at a free rate limit, IPv4 only. [S8] [Exa terms](https://exa.ai/terms-of-service). [J1] [Jina Reader](https://jina.ai/reader/): 20 a minute without a key, cached 5 minutes, not used for training, `X-With-Generated-Alt` captions, models under CC-BY-NC.

Related: [Kagi search without a key](kagi-search.md), [Web search with several services](search-providers.md), [Read this to me](read-to-me.md), [speech](../architecture/speech.md).
