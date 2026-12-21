---
type: Guide
title: The agent's browser
description: "Let Caboose read, click and type in a web page of its own, watch the panel, sign in yourself, approve sends, purchases and posts, and stop."
status: stable
tags: [browser, safety, tools]
---

# The agent's browser

Caboose has a browser of its own. The agent asks it to open a page, read its words, click a button or fill a field, while you can watch the page in a panel over the chat. It does not share sign-ins with Safari, Chrome or Firefox, and it is not a replacement for them.

## Asking for a page

Ask in chat for something that needs acting on a site, such as "open the ticket page, fill in two adult tickets and show me the total before you pay". A page that only needs reading is still [read as text](page-reading.md) first and costs no browser step.

The browser tools are offered only when the connected server has a model that can call tools. A `web_fetch` read needs no sign-in and no browser. A script page is drawn by the app's own web view out of sight before another reader is asked.

## Watching and taking over

While a reply uses the browser, its chat shows a card with the site, the step and two buttons: **Open** opens the panel, **Stop** ends the task. The panel never opens by itself.

| On the panel | What it does |
|---|---|
| Address at the top | Read-only while the agent drives. It shows the site and the page address |
| State strip | Lamp, state and step: **WORKING**, **NEEDS OK**, **YOUR TURN**, **STOPPED** or **Done** |
| Page | The live page. Touching it while the agent drives pauses the agent and makes the page yours |
| Trace | The last steps with their state, such as Open, Read page, Click and Type |
| Take over | Makes the page yours. **Hand back** goes on from the page as it is now |
| STOP | Red fill, at least 56 points tall, on the panel while the task is active. Ends the step at once, cancels a waiting question and keeps the page open |

If the window is too short for a large approval card, the question scrolls and **STOP** keeps its place. The same controls work in the largest text size and in light and dark.

## Approvals

Reading, scrolling, following a link and typing in a field do not ask. Before a control submits a form, buys, sends, posts, deletes, or when Caboose cannot tell what it does, the app draws an approval card from the real control. The card shows the site, the button and form text, and what pressing it will do. **Not now** ends the step. **Allow once** runs it once. **Always for this site** remembers the site. Auto mode answers these cards as well.

A new site is asked about once before the browser opens it. If the page changes while the card waits, the approval is cancelled and asked again once with the new values. Caboose asks the gateway's decision model what a button does, in any language; without a decision model a fixed word list decides, and anything it does not know asks.

## Sign-ins and passwords

The browser has its own jar for cookies and site storage, kept apart from other apps and out of device backups. The first time a task needs a sign-in the page stops and the panel says **YOUR TURN: SIGN IN**.

Sign in yourself in the panel. Caboose never reads a password, one-time code or card field and never types into one. The agent sees only that a password field is there, with the label hidden. When you are done, tap **Continue** and Caboose reads the page again. A code or card field gives the same turn; a captcha waits for you too.

On the iPhone, Settings has a Browser section with **Private tasks** and the sites whose sign-ins the browser holds, with **Sign out** per site and **Clear all sign-ins**. A private task starts with no saved sign-ins and keeps nothing after: "No saved sign-ins. Nothing is kept after." You can also ask for a private page with the `private` option on `browser_open`, or use a temporary chat.

When a page is only read, it joins the source line under the answer: "Read railnorth.example", or "Searched with Brave · 6 results · read 2 pages" after a search. Tap the line to see the pages read for the answer first, then what else was found. Tap a page to open it in Caboose's browser, or hold it for **Open in browser** and **Copy link**. Only a page that could not be read, with nothing else to go on, gets a card with the reason.

## What is not built yet

- On the iPhone, a browser part of a delegated job cannot use the browser.
- Screenshots of each step and the animated red target ring are not built; the element gets a short outline before a click or type.
