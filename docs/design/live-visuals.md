---
type: Design
title: Live visuals and the locked page
description: Cards that calculate, and the one locked page for HTML that a model writes, in a chat or on the whole screen. Its interface, its locks, what an attacker could try, and the order to build.
status: draft
tags: [design, chat, documents, generative-ui, security]
---

# Live visuals and the locked page

A chart answers "show me". It does not answer "what if", and it is not a document. Two parts fill the gap:

| Part | What the model sends | Good for |
|---|---|---|
| **A. Native controls** | Data and formulas, never code | A slider that changes a loan, a timeline, one question |
| **B. The locked page** | HTML with styles and, for a visual, script | Anything else: a drawing, a small explorer, a document |

> **The locked page is built for pages without script, and its attack test has run.** With script on, WebRTC and name lookups got past every lock, so visuals with script stay shut. Part A does not depend on that. What was built, which locks of this page were dropped and why: [the locked page](../architecture/locked-page.md). Where the two differ, that page is right.

**Recommendation: build both, the empty locked page first.** It carries the risk, and documents need it too. There is only one such page in the app. Nothing here adds a setting.

Mock: `design/mocks/live-visuals.html`. Its controls work.

## Who gets what

Every model that can call tools is offered both. Caboose never guesses from a name, a size, a price or a window how well a model will do. It looks at what came back: a formula that can be read and gives the stated result, a page that loads and shows something. What fails is told to the model once. If it fails again, the answer stays as text.

The text of the tools says which to take: controls when numbers and formulas are enough, a page when they are not.

## A. Native controls

```json
{"type": "live", "title": "Paying back the loan",
 "inputs": [{"id": "pay", "label": "Each month", "min": 100, "max": 500, "step": 10, "value": 200, "unit": "€"}],
 "over": {"each": "month", "start": {"debt": "5000"}, "next": {"debt": "debt * (1 + 0.06 / 12) - pay"}, "until": "debt <= 0"},
 "results": [{"label": "Paid off after", "value": "steps", "unit": "months", "first": 27}],
 "chart": {"kind": "line", "y": "debt"}}
```

| Part | Rule |
|---|---|
| Inputs | Up to four: slider, stepper, choice or switch. A value can also be typed as a number |
| Formulas | Numbers, names of inputs, `+ - * / ^`, comparisons, `if`, `min`, `max`, `round`, `abs`, `sqrt`, `ln`, `exp`. At most 200 characters |
| Over time | One value or a few that change step by step, at most 600 steps, until a condition holds |
| Results | Up to four numbers and one chart of the kinds that exist |
| Timeline and parts | Up to 12 stations with a title and two sentences. A tap opens one, arrows join them |
| Question | One question, up to four answers, one reason. Nothing is kept |

The app has its own reader for formulas. It knows the list above and nothing else: no strings, no loops, no names from outside the card. Dividing by nothing shows a dash.

**A formula can be wrong even when it can be read.** So the model also sends its own result for the first position of the controls (`first`). When the app gets another one, the card is refused. **How it is calculated** shows the formulas and the fixed numbers, such as the interest.

These cards work offline, in every theme and text size and with a screen reader, because their parts are those of the app.

## B. The locked page

One page, two sizes. As a **visual** it stands in the chat, up to 480 dp high, and opens large. As a **document** it fills the screen from the start, and the chat holds a card with its title.

### What goes in

```kotlin
class PageSource(
    val html: String,              // one whole file, styles and script inside
    val title: String,             // drawn by the app, not by the page
    val use: PageUse,              // Visual or Document
    val images: Map<String, PageImage> = emptyMap(), // bytes the app already has, named by the page as "image:name"
)
enum class PageUse { Visual, Document }

object LockedPage {
    /** Before anything is loaded. Null when it can be shown. */
    fun refusal(p: PageSource): Refusal?
}

/** Loads it unseen, so the model hears what became of it before a person opens it. */
suspend fun tryPage(ctx: Context, p: PageSource): PageEnd
@Composable fun PageInChat(p: PageSource, onEnd: (PageEnd) -> Unit, modifier: Modifier = Modifier)
fun openPage(ctx: Context, p: PageSource)   // the whole screen, with Print, Stop and Close
```

| | Visual | Document |
|---|---|---|
| HTML at most | 64 KB | 512 KB |
| Pictures at most | 4, 2 MB together | 20, 10 MB together |
| Script | On | **Off.** The browser engine does not run any |
| Time to show something | 10 s | 10 s |
| Time without an answer to the app | 3 s, then it ends | 3 s, then it ends |
| Off the screen, or not touched for 5 minutes | Stands still, goes on with a tap | Has nothing that runs |

The app hands in its colours, type and text size as CSS variables, and a plain style for tags without one. A page that brings no styles looks like the app, in light and dark. Paper is always light.

### What comes out

| `PageEnd` | Meaning | The model is told |
|---|---|---|
| `Shown(height)` | It has loaded and has a height. The height is measured by the app | `shown` |
| `Empty` | Loaded, and nothing can be seen | `error: the page shows nothing` |
| `Broken(line)` | The script ended with an error before anything was shown. Only the line number, never the words of the page | `error: script error in line 12` |
| `Stopped(why)` | By the person, by time or by memory | Nothing. The card says it and offers **Start again** |

That is all. The page cannot send a value, a message or a click to the app. What a person types or picks in it stays there and is gone with it. To go on from a page, the person writes in the chat.

### What is refused

| `Refusal` | When |
|---|---|
| `TooLarge` | Over the limit for its use |
| `NotAPage` | Empty, or not text |
| `UnknownImage(name)` | It names a picture that was not handed in |

A page that names something on the web is **not** refused. The part stays empty, and the model is told once: `3 sources from the web were left out; put everything into the file`.

### Printing

**Print** stands above the page on the whole screen and opens the printing of Android, where a printer or **Save as PDF** can be picked. The page is printed as it stands, with its title and date from the app. The page itself cannot start printing. The documents feature gets its PDF the same way, so what is saved looks like what was seen.

**A file that leaves the app leaves the lock too.** So **Share** sends a PDF. Sending the HTML itself is left out at first: in another browser it could load things from the web.

### The locks

| Lock | Why |
|---|---|
| **No network, three times.** The view blocks loads. Every request is answered by the app, with the page, a picture that was handed in, or a refusal. The policy of the page allows no source, frame, form or worker | Nothing can be fetched or sent. One lock may have a hole, three rarely the same |
| **No files.** File and content addresses are off, and there is no picker, download, cookie or storage | It sees nothing of the phone and leaves nothing |
| **No bridge.** The app gives the page no object, opens no channel and shows none of its dialogs | There is nothing to call |
| **A process and a data folder of its own**, apart from the app and from the app's browser | That browser holds sign-ins. The key lives in the app's process. A hole in the browser engine lands where neither is |
| **An address of its own that belongs to nobody**, given by the `sandbox` policy | It has no past and no neighbours |
| **No way out of the frame**: no new windows, no change of address, no camera, microphone, position, clipboard or full screen | It cannot lead a person away |
| **Limits**, and a **Stop** that the app draws | It cannot use up the phone |
| **Made by the model**, written by the app above the page. The page cannot draw over it | It cannot pass for the app |

Links do nothing in a visual. In a document, a tap shows the whole address and asks before it opens, as a link in an answer is the reader's own step. There is no script there that could put typed words into it.

On Android 10 a view from another process cannot stand inside the chat. There the card has a button that opens the page on the whole screen. From Android 11 on it stands in the chat.

### Kept, backed up, shared

The HTML is stored with the chat like any card, and its pictures by the names of files the chat has. A backup holds both. A shared chat has the title and the text of the page. In a temporary chat all of it stays in memory and goes with the chat.

Python for `code_run` already runs in a hidden view without network. It has a bridge and is in the process of the app, so it stays apart and is not a base for this page.

## What an attack could do

A web page or a mail that the model reads can hold text that steers it. Assume that it succeeds and that the attacker writes the whole card.

| Attempt | Native controls | Locked page |
|---|---|---|
| Send the chat or the key out | Cannot. Nothing in the card makes a request | The key and the other chats are not in its process. What the model wrote into the page is in it, so one open way to the network would send that. The locks close every way we know. This is weaker than having none, so a test must prove it |
| Run code in the app | Cannot. There is no code, only the list above | Only through a hole in the browser engine, and then in a process with nothing in it |
| Call a tool, pay, send a message | Cannot | Cannot. There is no bridge |
| Hide private words in the address of a link | There are no links | Not in a visual. In a document it is possible, as in any answer. The whole address is shown before it opens |
| Hang the phone | Cannot. Steps are counted before anything is drawn | Ended after three seconds |
| Ask for a password | Fields take numbers only | It can draw a field. What is typed cannot leave, and the line above says who made the page |
| Show a false result | **Possible, as in any answer.** The formulas can be read, and the first result is checked | **Possible**, and harder to check |

What stays is a lie that looks tidy. No lock helps against that, only the line that says who made it.

## The attack test

No page is shown to a person before this test is clean. It runs on a phone with a listener on the same network, and again on each Android version that is supported.

| Tried from inside the page | Must see |
|---|---|
| `fetch`, `XMLHttpRequest`, `WebSocket`, `EventSource`, beacons, pictures, styles, type, frames, forms, workers | No connection |
| WebRTC, name lookups and connecting ahead (`dns-prefetch`, `preconnect`) | No packet, not even a name. **The policy does not surely cover these two, so they are the first to try** |
| A new address, a new window, `intent:`, `file:` and `content:` addresses | The page stays |
| An endless loop, endless memory, 100,000 elements | It ends, the chat goes on |
| Reading storage, cookies and the app's objects | Nothing there |

If WebRTC or name lookups cannot be closed, visuals with script wait. Documents do not depend on it, because they run none.

## Order

1. **The locked page, empty, with the attack test.** Then documents can build on it.
2. **Page in the chat**: the tool, the card, large, Stop and Print.
3. **Calculator**: inputs, formulas, steps over time, results, chart.
4. **Timeline, parts and question.**

Step 1 needs nothing from 3 and 4, so documents need not wait for them.

## Open points

| Point | Proposal |
|---|---|
| Tools | One new tool, `ui_live`, for both parts. `ui_show` stays as it is, so the text a model reads for a chart does not grow |
| Who reads the HTML of a document for later changes | The documents feature. The page only shows |
| A drawing without words for a screen reader | A page must have a title and a sentence that says what it shows. The app reads both |
| iPhone | The same locks exist in its web view. The formulas get shared test cases |
