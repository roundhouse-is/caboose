---
type: Architecture
title: Where an address may come from
description: "An address that the assistant writes counts only when a real source of the chat gave it: a search, a page, a mail, a file, a connected server or the person. Checked by code on both phones."
status: stable
tags: [tools, search, architecture, android, ios]
---

# Where an address may come from

A model without a real page may write an address that looks right. `FoundLinks` tells such an address from a real one, by code and not by words to the model. It needs no table of its own: it reads what the chat holds already. What a helper found is kept with the step or the card that sent it, and a link of an answer with the last step of that answer (`finds`), so both stay when a long chat loses the results of its tools. Backups and branches carry the steps.

**The rule**: what a source of the chat holds as an address counts in every form in which an answer writes it. `Addresses` is the one way to find an address in a text, for sources, for answers and for what the screen makes a link, and the one way to tell whether two name the same page. `link-forms.json` has the forms of sources, the forms of answers and the spellings of addresses, and a test on both phones tries every combination.

One sentence in the system prompt tells the model to look an address up first. It only saves the person a link that goes missing; the check does not rely on it.

| Source | Read from |
|---|---|
| `person` | The person's messages, the texts they pasted and their own instructions in the settings. Also the words of a scheduled run, see below |
| `search` | The sources of a `web_search` step that went well, and its kept result. A link inside the words of a result counts as `page` |
| `page` | The page of a step that read one, and the links in the results of `web_fetch` and the browser tools |
| `search`, `page` of a helper | What the searches of a part of `delegate` gave and which pages it opened (`finds` on the step), and the pages that `research` opened (`opened` on its card or step) |
| `mail` | Links in the results of `email_search` and `email_read`. Those give most links only as the name of their host, so few count |
| `paper` | The words of an attached file, and the results of `document_read` for a file that the person attached |
| `tool` | Results of connected servers, and of the app's own tools that read something else, such as `calendar_read`, `folder`, `weather`, `doctors` and `skill`. Memories and what else went to the model with a message or the system prompt. An address in a memory was checked when it was kept, or the person said it |

- **What is compared**: the address without its scheme, `www.`, the usual port, a slash at the end, the place on the page and marks of advertisers and newsletters such as `utm_`, `gclid` and `fbclid`. The address as its source wrote it is used, not the one the model wrote.
- **Spellings that are the same**: `%c3%a4`, `%C3%A4` and `ä`, `%27` and an apostrophe, `&amp;` and `&`, a name with an umlaut and its `xn--` form.
- **Where an address ends** cannot always be told from the text: `|12` behind it may be the next cell of a table, and an apostrophe, a comma or a dash may belong to it. A reader's usual end is tried first, then a few longer and shorter ones, and what a source gave decides. Between two words `|` belongs to the address, as in `?family=a|b`, unless a `|` stands before it in the line of an answer or a source: then it is a row of a table. The screen splits a table into cells first. An end that only a source's text allows counts for an answer with exactly that address.
- **What stays in the comparison**: every part that can choose another product, so also `ref`, `variant` and unknown names. Names like `qid` and a last path piece like `ref=sr_1_3` go only where they say no more than the way to the page.
- **What does not count**: an address that a result only repeats from the call, a call that failed, a page in the browser whose site said it is not there (`status` in the page's mark), a document that the assistant wrote, and the written answer of a helper.
- **A page that moved**: both addresses count, the one that was asked for and the one that answered. The one that was asked for does not count when its page ended on the home page, a sign-in, search results or another site (`FoundLinks.answered`).
- **Advertisements** among the results, such as `duckduckgo.com/y.js` or `google.com/aclk`, are no source, and the search leaves them out (`PageKinds.isAd`).
- **Search sites**: a page of results of Google, Bing and the like is no source and neither is what it lists, also when the browser opened it. `web_fetch` refuses it, so it is no way round a search that failed (`PageKinds.isResults`).
- **An address without `https://`** in the words of the person, a paper, a mail or a tool counts too, also `192.168.1.5:3000/x`, `nas:8080/admin` and `localhost:3000`.
- **Status in the browser**: 400 and up, but not 401, 403, 429 and 503. Those can be a check or a sign-in that lets the person through. A page that says "not found" with status 200 cannot be told.
- **Scheduled runs**: the assistant may draft the words of a run, but nothing runs until the person saw all of them in a field they can change, and saved them. So its addresses count as the person's. Nothing kept says which words the assistant drafted. On Android a run saves few of its steps; what the others found goes with them. The iPhone saves all of them.
- **With a price**: a find says whether its source gave a price with it: the entry of a search, or a page that names one to three amounts. A product page may carry `?q=` or `_nkw`, so with a price that alone does not make it a page of search results.
- **What may not be kept**: codes and sign-in links are blanked before a result is stored ([Context engine](context-engine.md#what-is-not-kept)). The turn that got them judges by the full results, which stay in memory only. In a later turn such a link is a source only when it stood as a link in an answer: the words of the answer hold it anyway, so the step keeps it too (`answered` on the find).
- **Nothing remembered**: no address counts. Results of tools leave a long chat with time ([Context engine](context-engine.md)), the sources of its searches stay.

## The answer

`AnswerLinks` judges the words of an answer as they come from the model, before anybody sees them.

| In the answer | With a source | Without |
|---|---|---|
| A link with words | Stays | Its words only. Its words and the plain address in brackets when a source of the chat is gone, was cut or cannot be read (`Known.unsure`): a long result, one that is not kept, a photo |
| A bare address | Stays | Written without `https://` and `www.`, which no part of the app makes a link |
| The home page of a site whose other page was found | Stays | |
| An address without `https://`, such as `annas-tea.example/book?table=4` | Becomes a link when its site and its path or question are those of the source. `main.py` or a site alone stays words | Untouched |
| One address, and nothing else, as code in a line | A link without its back quotes. Models mark a found address like that, and code cannot be tapped | Untouched |
| Other code in a line, and code in a block, with back quotes or `~~~` | Untouched | Untouched |

- **While it is written**: a link waits until it is whole, so nothing that was shown is taken back. A bracket that never closes holds back 300 characters at most. The address of a link may be long. A word waits for the sign behind it, because it can be the name of a site; one of an alphabet without blanks does not.
- **One text**: what is shown is also what is kept, copied, shared, printed, spoken, notified and sent to the model again. Nothing has to be judged twice, and an address that was dropped is not kept anywhere.
- **The same check** goes over reports of research, documents and the words of a Live, before they are saved. In a web page that the assistant wrote, a link loses its `href`; its scripts, comments and shown code stay as they are. A text that could not be stored as a document goes into the chat and is judged as an answer. A document keeps the addresses it had before.
- **Answers from before** this was checked stay as they are.

## Tools

`LinkFields` says for every tool what an address in its call is worth. A test on both phones walks all tools and fails for one that has not been decided.

| Rule | Tools |
|---|---|
| Tried: the page is opened, and counts once it answered | `web_fetch`, `browser_open`, `read_out`, `delegate`. `open_url` shows its button only for an address with a source or a page that answered |
| Given: taken only with a source | `shop`, `set_up_from_link`, the button of a `ui_show` card |
| Site: only the host, and only a known one | `not_for_me` |
| Plain: the words stay, an address without a source loses its link before the person is asked | Mail, messages, calendar, reminders, memories, notes of a folder, skills, documents, the question of a research |

What is kept or acted on (`ShopLinks.given`) needs more than an answer: `tool` does not count there, and neither does a page of search results (`ShopLinks.isSearch`) unless the person gave it. Gift ideas and price watches use it ([Your shopping](../design/shopping.md)).

An idea kept before links were checked does not say who gave its link. `GiftPage.typedBefore` tells it once, at the start of the app or after a backup came back: a link that a card of ideas names for this idea is the assistant's, any other the person's. When that chat was deleted, the link counts as the person's.

What the chat had before is read once in a turn and away from the screen, when the first address comes. Each round of calls adds only what it found. Both phones run the cases of `found-links.json`, `answer-links.json` and `link-forms.json`.
