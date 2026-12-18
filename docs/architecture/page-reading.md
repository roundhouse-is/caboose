---
type: Architecture
title: Page reading and pictures
description: How the phone reader, its browser, public fallback readers with shared rests, the Kagi hook, picture extraction and vision looks, read-out lookahead and chat answer pictures work on both apps, with shared vectors.
status: stable
tags: [web, pages, pictures, vision, architecture, privacy]
---

# Page reading and pictures

Both apps read a page with the phone first, then its own browser for a page drawn by scripts, then, only for a public address that did not give words, the free readers of the [web search chain](web-search.md) and the Kagi hook. Pictures of the main part are kept as markdown pictures in place, described by the server's vision model in separate calls, spoken once in a read-out and shown in a chat answer. See [the usage page](../usage/page-reading.md).

## Where the words come from

| Step | Android | iPhone |
|---|---|---|
| Phone reader | `agent/Web.kt` `Web.page` and `HtmlText` | `Agent/Web.swift` `Web.page` and `Web.text` |
| Phone browser for script pages | `agent/PageReading.kt` calls `browser/PageBrowser.kt`, a hidden `WebView` with JavaScript | `Web.page` calls `Page/DrawnPage.swift` |
| Rule and fallback chain | `agent/PageReading.kt` | `Agent/PageReading.swift` |
| Free readers | `agent/PageReaders.kt`: Parallel MCP `web_fetch`, Firecrawl `POST /v2/scrape`, Exa MCP `web_fetch_exa` | `Agent/PageReaders.swift`, the same |
| Kagi hook | `PageReading.KagiExtract`: `signedIn` false and `read` null until the Kagi MCP sign-in exists | `PageReading.KagiExtract`, the same |
| Settings | Reuses `searchOff`, `searchRests` and `searchLast`; no new setting | Reuses `searchOff`, `searchRests` and `searchLast`; no new setting |

The chain accepts only a public address: a host with a public suffix and at least two labels, no IP literal or IPv6 address, no `.local`, `.localhost`, `.home`, `.lan`, `.internal`, `.home.arpa`, no username or password, and no numeric-only top-level label. A query parameter with a value of 24 or more characters is treated as a token; the phone tries the address without the query first, and if that does not open the page the address stays on the phone.

A refusal is 401, 403, 429 or 503. A page that got words from the phone, even cut, is never sent on. A page that needs a sign-in stays on the phone. Free readers are tried in `SearchTable.order` filtered to Parallel, Firecrawl and Exa, skipping `searchOff` rows and rests whose `until` is in the future. Rests use the search table times: `Retry-After` or 60 seconds for too many, 15 minutes for no credit, turned away or another fault. Offline stops the chain. The service that answered is kept in `Page.readBy`; `SearchSourceLine` renders `Read through Kagi · about 0.4 cents` or `Read through Parallel` from the step's `readNote`, and research uses the same page fetch closure.

Kagi's MCP sign-in described in [Kagi search without a key](../design/kagi-search.md) is not built in the code yet, only a search API key exists for web search. `KagiExtract` is the single hook: when that sign-in exists, make `signedIn` true and call `kagi_extract` in `read`. Until then, a public refusal goes straight to the free readers.

## Pictures

`HtmlText.convert` / `Web.text` keep `<img>` as a normalized marker during cleaning, before `data-` attributes would be stripped. It reads `srcset` and chooses the candidate near 1024 pixels wide, then `data-src`, then `src`. `alt=""` (attribute present and empty), `role="presentation"` or `"none"`, hidden attributes, width or height below 120, `data:` addresses and `.svg` or `.ico` paths are left out. A `<figure>` with an `<img>` takes its `<figcaption>` as the picture's caption and markdown alt text; duplicate addresses in one page keep the first. `nav`, `header`, `footer`, `aside` and `form` stay in the cleaned markup so the chrome pass can drop their text and pictures while links are still read. An inline `<svg>` keeps `aria-label`, or a non-tiny `<title>`, as a caption line and is not a picture to look at.

`Web.Picture` / `HtmlText.Picture` stores address, alt, caption and whether it was in a figure. `PageReading.chosen` orders figure pictures first, captioned pictures next, the rest last, preserving page order inside a group, takes at most 6, and selects pictures of the parts being read for a long page, `parts` or `search`.

## Looks

| Part | Rule |
|---|---|
| When offered | `Caps` vision is not a known no; an unknown list tries the look anyway. A known no uses captions only and makes no model call |
| Model | The chat model when it sees, else the server's `vision` model where one exists; a refusal is recorded as a no for the vision model |
| Calls | One model call per picture, session `page-picture`, fixed JSON system prompt, separate from the chat, at most 3 at once and 6 per part read |
| Image | Fetched with no cookies, skipped above 8 MB, decoded and drawn again as JPEG long edge 1280 quality 85 |
| Prompt | Page title, caption, alt text, the 300 characters before it, and the image |
| Answer | `{kind, say, detail}`; `kind == skip` drops it; an unreadable answer keeps the caption |
| Bound | 30 seconds for the batch; unfinished pictures stay captions |
| Kept | In memory only, by address, for 30 minutes, with the page; a repeat address is reused without a new look |
| Tool text | A skip removes the line; a described picture becomes `[Picture N, a kind, described by your server: detail. Caption on the page: caption or none. Address: url]`; others keep their words; no vision adds `This page has N pictures. No model on this server looks at pictures, so only their captions are given.`; more than six adds `Ask to see more of the pictures.` |
| Prefix | No new tool, no new argument, no prompt words; descriptions only in tool results; invariant 1 holds |

## Read-out and chat answer

`ReadOut.words` / ChatAudio `pagePlan` start the looks for the page without waiting. The spoken text is cut into chunks at picture lines. Before each chunk is made into sound, a looked-up sentence is used only if its task is already done; otherwise the caption phrase `A picture, with the caption: ...` or nothing is used, so the voice starts at once and the looks run ahead of it. Android `ReadAloud.keepChunks` and `Listen.start` and iPhone `AudioDesk.makeChunks` append parts to the same growing file. The audio note carries the card line: `N charts/pictures described by your server`, or the no-vision line.

A chat answer's markdown picture with an `http` address points into the in-memory picture store. `ui/AnswerPicture.kt` and `UI/AnswerPicture.swift` draw the kept JPEG with a 2 pixel border, a source line `Chart from host · described by your server`, a tap to open whole, and the description as the accessibility label.

## Tests and logs

`android/app/src/test/resources/read-pictures.json` is shared by both apps: nine invented HTML cases for kept and dropped pictures, look tool and spoken lines, `skip`, caption speech, card lines, the 6 limit and ordering, and fallback cases with Kagi, free order, rests, `Do not use`, a private refusal, no words and the browser. `ReadPicturesVectorsTest` and `ReadPicturesTests` run them, plus model-server tests for six at most three at once, an unknown list, a refused picture, `skip`, no vision, and read-out chunks. No test makes a real search, fetches a real page or stores a third-party page copy. Logs carry no page text, description or picture bytes; nothing new is written to disk.
