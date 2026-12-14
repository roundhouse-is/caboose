---
type: Design
title: Code on iPhone
description: How the assistant runs a script on the iPhone for sums, tables and charts, why it is JavaScript without a download, what Python would need, what Apple's rules say and leave open, the states with their words, and the tests.
status: draft
tags: [design, ios, tools, code-run, sandbox]
---

# Code on iPhone

The iPhone's `code_run`. Android has JavaScript and [Python](../architecture/python-code-run.md). Nothing here was measured or tried on an iPhone. Sources were read on 14 December 2026.

**Recommendation: JavaScript only, without a download.** Reason: WebKit is already on the iPhone and does sums, tables and the numbers of a chart, so no engine is downloaded and rule 2.5.2 has less to object to.

## What a person gets

| Asked | What happens |
|---|---|
| "What is 3.9 percent on 240,000 over 25 years?" | A script calculates, the answer has the number |
| "Add up this table by month", with a file | The script gets all words of the file, not only what fits into the chat |
| "Draw that" | The script gives the numbers, `ui_show` draws the app's own chart. A script draws nothing |

There is no new screen. The step in the thread is **Run code**, and a tap on it shows the script and what came out.

| State | Words | From |
|---|---|---|
| Running | **Run code**, amber lamp | Android |
| Set to ask | The approval card with **Run code**, **Not now**, **Allow once**, **Always for this tool** | Android |
| Done | Green lamp, the output, `=> ` before the last value, or `(no output)` | Android |
| Long output | `[output cut at 4000 characters]` | Android |
| The script failed | `Error: the code stopped before its end.` and the reason, red lamp | Android |
| Over 5 seconds | `Error: stopped, the script ran longer than 5 seconds.` | Android |
| Too much memory | `Error: stopped, the script used too much memory.` | Android |
| **Stop** tapped | `Stopped.` | iPhone, as for every step |
| No file was named | `Name the file in file, then text is there.` | Android |
| Unknown file | `no file with that name. Attached: …` | Android |
| Python asked for | `Unknown language "python". Use js.` | Android, shorter |
| Caboose was left | `Error: stopped, a script runs only while Caboose is open.` | New |
| The engine does not start | `Error: code cannot run on this iPhone now.` | New |

The words after `Error:` are for the model, which answers in its own. It is allowed without asking by default, as on Android, and **What Caboose may do** has its switch.

## What the rules say

| Source | Says | Does not say |
|---|---|---|
| [Guideline 2.5.2](https://developer.apple.com/app-store/review/guidelines/#software-requirements) | Apps may not "download, install, or execute code which introduces or changes features or functionality of the app" | Anything about a web view, Python, or a script that a model wrote. The exception is for apps that teach programming |
| [Guideline 4.7](https://developer.apple.com/app-store/review/guidelines/#third-party-software) | "HTML5 and JavaScript mini apps", chatbots and plug-ins may come from outside the app, with an index of them, a filter and an age limit. Native functions may not be opened to them without permission | That a calculation is such software. Caboose offers none, so this design does not lean on 4.7 |
| [Developer agreement, 3.3.1 B](https://developer.apple.com/support/terms/apple-developer-program-license-agreement/) | "Interpreted code may be downloaded" if it keeps the app's purpose and goes around no security of iOS | Whether WebAssembly counts as interpreted |

A script that the model wrote also comes from outside, with or without Python. By this reading it adds no feature when it only calculates: the feature is in the app that was reviewed. Only a review decides.

## The room for a script

One hidden `WKWebView` holds a page of the app. The page starts a **web worker**, and the script runs only in there. This is not the [locked page](../architecture/locked-page.md#on-iphone), whose own script stays off. It shares its scheme handler and its attack test. A worker has no document, so the `link` tag and WebRTC, which keep [pages with script](../architecture/locked-page.md#pages-with-script) shut, should not exist there. The [standard](https://www.w3.org/TR/webrtc/#rtcpeerconnection-interface) gives WebRTC connections to windows only. The test has to prove it before the tool is offered.

| Need | How | Not promised |
|---|---|---|
| Runs while not on screen | [`inactiveSchedulingPolicy`](https://developer.apple.com/documentation/webkit/wkpreferences/inactiveschedulingpolicy-swift.property) is `none`. `suspend` stops a view without a window | Work after the app is left |
| End a script that hangs | The page calls [`terminate()`](https://developer.mozilla.org/en-US/docs/Web/API/Worker/terminate), which ends a worker at once. The app counts the 5 seconds. No answer from the page within 1 more: the view is dropped and made anew | Apple names no call that ends a web process |
| Memory | WebKit works in [a process of its own](https://docs.webkit.org/Deep%20Dive/Architecture/WebKit2.html). When it dies, [the app is told](https://developer.apple.com/documentation/webkit/wknavigationdelegate/webviewwebcontentprocessdidterminate(_:)) and goes on | A number. Apple gives no limit |
| Speed | WebKit compiles [JavaScript and WebAssembly](https://webkit.org/blog/7691/webassembly/) while they run | That this holds in an app, or in [Lockdown Mode](https://support.apple.com/en-us/105120), which blocks "certain complex web technologies" |
| Words in | The app hands over `code` and `text` with [`callAsyncJavaScript`](https://developer.apple.com/documentation/webkit/wkwebview/callasyncjavascript(_:arguments:in:contentworld:)). No path and no file | |
| Words out | One message of at most 40,000 characters, read as text. The worker has no way to call the app | |
| No network | The app's scheme answers with the page and the worker, else nothing. Both carry the policy `default-src 'none'`, with their own script allowed and `unsafe-eval` for the worker only. Storage is not kept | That WebKit applies the policy to a worker from an app's scheme. To be tested first |
| Nothing left over | A new worker for each script. The view goes after 90 seconds | |

JavaScriptCore without a web view was left out: it has no public call that ends a script, and shares the memory of the app.

## If Python comes too

It fits in the same room. Pyodide is the build pinned for Android, without packages.

| Point | Finding |
|---|---|
| Works in Safari | Pyodide [tests Safari 16.4](https://pyodide.org/en/stable/usage/index.html) and recommends that or newer. It does not name WKWebView |
| Worker | It needs [a module worker](https://pyodide.org/en/stable/usage/webworker.html). Its own [interrupt](https://pyodide.org/en/stable/usage/keyboard-interrupts.html) needs shared memory and special headers, so `terminate()` ends it. The next start is cold, about 3 seconds on the Android emulator |
| Gaps | [No threads and no sockets](https://pyodide.org/en/stable/usage/wasm-constraints.html), and time zones need a package |
| Policy | `wasm-unsafe-eval` and `connect-src` for the app's scheme. The app's scheme hands over the five files |
| Files | `EarFiles` and `EarLine` with the sums of `PyPins`. Each file is asked for whole: the server packs them, and a part of a packed file is not a part of the file. The line about free space needs its own words |

| State | Words |
|---|---|
| Offer in the chat | `Download Python for this?` `Caboose needs it to calculate here. It is 6.4 MB to download and takes 13.5 MB on this iPhone. You can remove it in Settings.` **Download**, **Not now** |
| Loading | `Downloading Python, 6.4 MB`, a bar, **Stop** |
| A wrong sum | `The download is not the file Caboose expects, so it was deleted. Try again.` |
| Settings, **Python** | `Installed. Scripts run on this iPhone, with no network and no access to your files.` **Delete** |

As with the [speech model](../architecture/speech.md#the-iphone-listens), only a tap starts it, also in auto mode.

## Files and tests

| File in `ios/` | Holds |
|---|---|
| `Caboose/Code/CodeRun.swift` | Arguments, limits and the shape of the output, as in `CodeRun.kt` |
| `Caboose/Code/CodeRoom.swift` | The view, the page, the worker, time and Stop |
| `Caboose/Agent/Tools.swift` | `code_run` at the end of the list, so the order of the others stays. Its first sentence is all that small models get: "Run JavaScript for sums and for tables in files; it cannot draw a chart." |
| `Caboose/Agent/CardNet.swift` | `printed`: a card that a script printed is shown, as on Android |
| `Caboose/Documents/DocRead.swift` | `whole`: all words of one file, and what is missing of it |
| `CabooseTests/CodeTests.swift` | The shared cases, the 5 seconds, Stop, memory, two scripts that cannot see each other |
| `CabooseTests/EscapeTests.swift` | The ways out from a worker: `fetch`, `XMLHttpRequest`, `WebSocket`, `EventSource`, `WebTransport`, `importScripts`, `import()`, another worker, WebRTC. Without locks first |
| `CabooseUITests/CodeUITests.swift` | A sum, a file, a chart and an endless script, against the stand-in server |

Cases for both apps go into `android/app/src/test/resources/code-run.json`, taken from `CodeRunTest.kt`:

| Case | Expect |
|---|---|
| No language, `" JavaScript "` | js |
| `ruby` | Refused |
| No code, 20,000 and 20,001 characters | Refused, runs, refused |
| Output `a`, warning `warn`, value `3` | `a`, `[stderr]`, `warn`, `=> 3` |
| Nothing | `(no output)` |
| 4,000 and 4,001 characters | Whole, cut with the note |
| `console.log(1, 2, 3, 4); print(5)` | `1 2 3 4`, `5` |
| `4 + 4` | `=> 8` |
| `text` without a file | The line about `file`. WebKit says `Can't find variable: text` where Android says `"text" is not defined`, so both are known |

## Left out

| | Why |
|---|---|
| Charts drawn by a script, pandas, matplotlib | The app's charts follow the theme and VoiceOver |
| Files as a result | [Documents](documents.md) has tables and CSV |
| Scripts of skills | Their own step, after this one |
| Going on after Caboose is left | iOS promises no time for it |

## The privacy page

With JavaScript only, no sentence of `site/privacy/index.html` becomes wrong. One would be added under "What leaves your phone": "To calculate, Caboose can run a small script on your phone. The script has no connection. Its result goes to your AI server with the chat."

With Python, the heading "A download you start, on Android" loses "on Android". The text under it, about jsDelivr, then holds for both.

## Questions for the owner

| Question | Recommendation |
|---|---|
| Is JavaScript enough, or does Python come too? | JavaScript. Add Python only if answers are wrong or missing without it |
| Ask Apple in writing about 2.5.2 before the store, or let the review decide? | Ask, together with the [open questions on sign-in](../reference/app-store-policy.md#open-before-a-release). TestFlight need not wait |
