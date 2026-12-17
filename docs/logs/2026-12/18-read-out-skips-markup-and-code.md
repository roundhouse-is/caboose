---
type: Log Entry
title: "Read-out drops markup, hidden parts and code"
description: "Both page readers now keep only the article body without scripts, JSON islands, hidden parts, menus or footers, and both voices name code once instead of reading it symbol by symbol."
tags: [log, voice, pages]
kind: Update
status: stable
---

The owner read `https://mistral.ai/news/mistral-5/` aloud and heard HTML attributes and framework controls from the page. Both apps now clean a page with the same rules, also for the text that `web_fetch` gives the model:

- Script, style, template, noscript and SVG or canvas frames are dropped, including JSON islands. Hidden elements are dropped by `hidden`, `inert`, `aria-hidden="true"`, `display: none`, `visibility: hidden` or the `hidden`, `sr-only` and `invisible` classes. Tags with `>` inside quoted attributes no longer leak their class or attribute text.
- Menus, headers, footers, asides, forms and buttons are dropped, and `article` wins over `main` and the rest of the page. Tables become markdown rows. Images are not loaded and alt text is not read.
- In `Speakable` on both apps, a code block or inline code is not read symbol by symbol: the voice says once "A code example is shown on the page." and goes on. A fenced chart card is still not spoken. Tables read as rows in words.
- The saved fixture is an invented product page at `android/app/src/test/resources/read-page-framework.html`, with shared cases in `read-pages.json` for the fixture, a code block, a script tag in the body, a JSON island, hidden parts, table rows and article preference. Android `ReadPagesVectorsTest` and iPhone `ReadPagesTests` compare title, text, links and spoken words.
- Checks: Android `make lint test` passed for both flavors. On the Mac the touched suites passed, then full `CabooseTests` passed (1361 tests in 143 suites). Removing `script` from the drop list on purpose made `ReadPagesVectorsTest` fail on Android and `ReadPagesTests` fail with 6 issues on iPhone; restored, they passed.
- Docs: updated [Read this to me](../../design/read-to-me.md) and [Speech](../../architecture/speech.md).
