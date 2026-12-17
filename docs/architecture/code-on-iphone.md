---
type: Architecture
title: Code on iPhone
description: How code_run runs JavaScript on the iPhone in a web worker that reaches nothing, the limits and the words, what was tried to get out of it, and what Apple's rules say.
status: stable
tags: [architecture, ios, tools, code-run, sandbox]
---

# Code on iPhone

The iPhone's `code_run` runs JavaScript for sums and for tables in files. WebKit is already on the iPhone, so nothing is downloaded. There is no Python, which Android has [with a download](python-code-run.md). Code: `ios/Caboose/Code/`.

## The room

Each script gets a hidden `WKWebView` of its own, with a page of the app. The page starts a web worker, the script runs only in there, and both go when it ends.

| Need | How |
|---|---|
| No network | The worker comes from a scheme of the app with the policy `default-src 'none'; script-src 'unsafe-eval'`. The page may start that worker and load nothing. The scheme answers with these two files only |
| The policy holds | The page starts the worker in its **own** world. Started from a world of the app, such as `defaultClient`, WebKit lets the worker pass by the policy, and 18 of the ways below got out |
| Words in | `callAsyncJavaScript` hands over `code` and `text`. No path and no file |
| Words out | The first message of the worker, at most 100,000 characters, read as text. The worker has no way to call the app. What it says in place of the app's own message counts as printed |
| Time | 5 seconds, counted by the app from the start of the script. The page then ends the worker, also one that hangs, and the view goes a second later |
| Memory | WebKit works in a process of its own. When it dies, the app goes on and says so. Apple gives no number |
| Start | A web process that ends before the script starts goes with the last script, which took too much memory, and the page is loaded again, three times at most. Just after such a script WebKit took 10.8 seconds on a slow Mac to start the next one, so a page has 30 seconds to start |
| Not on the screen | `inactiveSchedulingPolicy` is `none`, or WebKit would hold a view without a window |
| Caboose is left | The script ends. iOS promises no time for it, so a [scheduled run](../usage/timetable.md#on-iphone) does not get the tool |
| Nothing left over | A new view with a store that is not kept. A script finds nothing of the last one and hears nothing of another |

JavaScriptCore without a web view was left out: it has no public call that ends a script, and shares the memory of the app.

## What was tried

`EscapeTests` runs a script with 38 ways out, first without the policy, then as the app runs it. A server, a bare socket and a UDP port on the loopback address count who comes, and names that end in `.local` are heard on the network around. iOS 27.2, simulator:

| Locks | What got out |
|---|---|
| None | 18 paths: `fetch` in five forms, `XMLHttpRequest`, `EventSource`, `WebSocket`, `importScripts`, `import()`, the cache, WebAssembly, and other workers. Also bare connections and names |
| A rule list of WebKit that blocks every address | Bare connections of `WebSocket`, and a name through `WebTransport` |
| The policy | **None** |

The rule list closes nothing that the policy leaves open, so it is not used. A worker has no WebRTC, cookies, `localStorage`, window or message handler. `CodeTests` tries endless loops, output and memory, a flood of messages, and two scripts at once.

## The tool

| Point | |
|---|---|
| Place | Last in `Tools.all`, so the order of the others stays |
| Small windows | They get its first sentence. With a window of 8k it is in every chat, until mailboxes that read and send take its room. Then it is [asked for by name](context-engine.md) |
| A file | `file` names it, and `text` has all its words. What is missing, such as a page without words, is said after the result |
| Level | Automatic, as on Android. **What Caboose may do** has its switch |
| Charts | A script draws nothing. A card that it printed as JSON is shown, as on Android |

| State | Words for the model |
|---|---|
| Done | What was printed, `[stderr]` before warnings, `=> ` before the last value, or `(no output)` |
| Long output | `[output cut at 4000 characters]` |
| The script failed | `Error: the code stopped before its end.` and the reason with its line |
| Over 5 seconds | `Error: stopped, the script ran longer than 5 seconds.` |
| Too much memory | `Error: stopped, the script used too much memory.` |
| Caboose was left | `Error: stopped, a script runs only while Caboose is open.` |
| WebKit does not start | `Error: code cannot run on this iPhone now.` |
| `text` without a file | `Name the file in file, then text is there.` |

The cases that both apps share are in `android/app/src/test/resources/code-run.json`.

## Not known

Everything here was tried on a simulator. A real iPhone ends a process that takes too much memory sooner, and [Lockdown Mode](https://support.apple.com/en-us/105120) slows scripts down.

## What Apple says

| Source | Says | Does not say |
|---|---|---|
| [Guideline 2.5.2](https://developer.apple.com/app-store/review/guidelines/#software-requirements) | Apps may not "download, install, or execute code which introduces or changes features or functionality of the app" | Anything about a web view, or a script that a model wrote |
| [Guideline 4.7](https://developer.apple.com/app-store/review/guidelines/#third-party-software) | "HTML5 and JavaScript mini apps" and plug-ins may come from outside the app, with an index, a filter and an age limit | That a calculation is such software |
| [Developer agreement, 3.3.1 B](https://developer.apple.com/support/terms/apple-developer-program-license-agreement/) | "Interpreted code may be downloaded" if it keeps the app's purpose and goes around no security of iOS | |

By this reading a script adds no feature when it only calculates: the feature is in the app that was reviewed. Only a review decides.
