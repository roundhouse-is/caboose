---
type: Architecture
title: "Python in code_run"
description: "How code_run runs Python: Pyodide in a hidden WebView with no network and no files, the pinned opt-in download, limits, timing numbers, and why Chaquopy was not chosen."
status: draft
tags: [tools, code-run, python, sandbox, security]
---

# Python in code_run

`code_run` runs JavaScript in Rhino (ES5) or Python 3. The choice is the `language` parameter, `js` (the default) or `python`. There is one tool and its text is fixed, so the tool block does not change between turns ([context engine](context-engine.md)). The gate is the one `code_run` always had: risk `local`, default `auto`, and the user can turn the tool off or ask for approval in Tools. Skill scripts stay ES5 and run through the JavaScript path.

The code is `agent/CodeRun.kt` (argument handling, output shaping, the pins) and `agent/PyRuntime.kt` (download and WebView).

## How the Python path works

| Part | What it does |
|---|---|
| Runtime | Pyodide 314.0.8 (CPython 3.14 built for WebAssembly), standard library only. No pip, no extra packages. |
| Host | One hidden `WebView`, no window, JavaScript on, file and content access off, DOM storage off, `blockNetworkLoads` on. |
| Files | The page and the five runtime files are answered by `shouldInterceptRequest` from the pinned files. Every other request gets a 403. A page CSP of `default-src 'none'` also stops images, frames and workers before they reach the interceptor, and `connect-src 'self'` covers sockets. |
| Network | After Pyodide loads, the page sets `fetch`, `XMLHttpRequest`, `WebSocket`, `EventSource`, `RTCPeerConnection` and workers to undefined. |
| An attached file | Named in `file`, its words are in the variable `text`, in both languages. The app hands them over, the script opens nothing |
| App files | Python sees only Pyodide's in-memory file system (`/tmp`, `/home`, `/dev`, `/proc`, `/lib`). The WebView has no route to the app's data folders. |
| Bridge | One object, `CabooseBridge`, with `ready`, `fail` and `done`. The page keeps the reference in a closure and clears the global before user code runs. `done` carries one JSON string of at most 40000 characters. |
| Result | stdout, stderr and the value of the last expression, joined by `CodeRun.shape`: stdout, then `[stderr]` and its text, then `=> value`. Each stream keeps 4001 characters, the reply is cut at 4000 with a visible `[output cut at 4000 characters]` note. Tracebacks are trimmed to the user's frames. A script that raised starts with `Error:`, so its step has the failed lamp, and a missing library is named as such. |
| State | Each run gets a fresh globals dict. The page stays warm for 90 seconds after a run, then the WebView is destroyed. |
| Timeout | 5 seconds from the start of a run. On timeout the WebView is destroyed, which ends the script, and the reply says so. A render process that dies (for example out of memory) gives "Error: stopped, the script used too much memory." The next call starts a cold page. |
| Stop | Stop during a run, or while the page loads, destroys the WebView in the same way, so no script goes on and the next call does not wait behind it. |
| Code size | At most 20000 characters. |

JavaScript runs in Rhino: ES5, 5 seconds, 4000 characters. `console.log` and `print` both write a line, with any number of values.

## Opt-in download

The runtime is not in the APK and a script never starts a download. Without auto mode the first Python call in a chat brings up a card (`agent/PyOffer.kt`) with the size and the buttons *Download* and *Not now*.

| Case | What happens |
|---|---|
| Download | The step says that Python is being downloaded, then the same call runs. A download that fails ends the step with the reason. |
| Not now | The model is told to use JavaScript. This chat is not asked again until the user taps *Ask again* on the skipped step or the app restarts. |
| No answer in time | The model is told that nobody answered. The next call asks again. |
| Code may run without asking | The card comes all the same. That choice says what a tool may do, not what is put on the phone. It has no "Always for this tool". |
| Auto mode is on | No card. The download starts at once, also on mobile data, and the step says "Downloading Python, 6.4 MB". |
| A scheduled run or a helper | Nobody is asked. The call returns an error that tells the model to use JavaScript or to point the user to Settings. |

*Download Python* in Settings does the same ahead of time. Both download five files from the `pyodide@314.0.8` npm package on jsDelivr into the app's no-backup folder: 6.4 MB on the wire (gzip), 13.5 MB on disk. The version and every file's SHA-256 and size are pinned in `PyPins`; a file that does not match is deleted, and the files are the same bytes as the project's own release archive `pyodide-core-314.0.8.tar.bz2` (SHA-256 `ff3e5f9d9bc8e98ff30b99515535fc24d375994f47a978c61975d653e162ca37`). Both state the size and work on any network. *Remove Python* deletes the files.

| File | Bytes | SHA-256 |
|---|---|---|
| `pyodide.js` | 18726 | `d4e1e0f06c29162eadf0c3f323c746884242b257d1faa94760442a4ac929e9a1` |
| `pyodide.asm.mjs` | 1250259 | `22514b8be6980e28a02c8b1d6387ce8dfe666fc4edf8d547cff5dce29ff4d972` |
| `pyodide.asm.wasm` | 9597892 | `e14d49ceca9b4a0e274ea918f3a898de2d3880b6e5573a6cfe1a2267ecc70329` |
| `python_stdlib.zip` | 2545550 | `2bd3394a145bfbbe5bbc9d9d6ab9136abbb986c6fef6c142b3a2962227aa5c28` |
| `pyodide-lock.json` | 119077 | `5dc2fc119108bc148c7457dc86e7675b5c87e1cafd420b9c34c1eaef7b36c010` |

After the download the runtime works offline. The files are checked by size on each start and by checksum only when downloaded.

## Measured

x86_64 emulator, Android 15, WebView 124, a debug build, over a fast link. A phone with an arm64 CPU will be slower on the cold start; these are not phone numbers.

| Measure | Result |
|---|---|
| Download and install of the five files | about 1.1 s |
| Cold start (WebView create, load, Pyodide ready) | 2.7 to 3.7 s, typically 3.0 s |
| Warm run, `print(1+1)` | 8 to 17 ms |
| Warm run, a sum of 100000 squares | 29 to 39 ms |
| 100000 `print` calls (output capped) | 0.5 s |
| Infinite loop | stopped at 5.0 s, next call is a cold start of 2.6 s |
| Allocation loop (50 MB blocks) | stopped at 5 s, renderer gone after the stop |
| Memory with the page warm | about 113 MB renderer PSS, plus about 90 MB in the app process that a bare test app already used |

## Checks that were run

Each was run in the test app on the emulator and answered as expected.

| Attempt | Result |
|---|---|
| `urllib.request.urlopen` to an outside host | fails with an error |
| `js.fetch`, `js.XMLHttpRequest`, `js.WebSocket` | `None` |
| `js.CabooseBridge` | `None` |
| Image with an outside `src` | no request reaches the interceptor (the CSP stops it) |
| `open()` on an app data path | `FileNotFoundError` |
| `os.listdir('/')` | only the in-memory folders above |
| A name set in one run | not visible in the next |
| A script that raises, and one with a syntax error | the traceback of the user's frames in the `[stderr]` part |

## Why not Chaquopy

| Point | Pyodide in a WebView | Chaquopy |
|---|---|---|
| APK growth | none; 6.4 MB downloaded once | about 7.3 MB (arm64-v8a) plus 4.3 MB of stdlib for Python 3.13 per the artifacts it fetches; a build with both ABIs it supports (arm64-v8a, x86_64) is about 19 MB larger. Not measured in a built APK, see below. |
| ABIs | any, it is WebAssembly | arm64-v8a and x86_64 only for Python 3.13 (a request for armeabi-v7a fails the build) |
| License | MPL 2.0 | MIT |
| Isolation | a separate renderer process, no network, no app files; a timeout destroys it | in the app process; no way to stop a thread that does not return, no process boundary, and it can read the app's files unless the interpreter is hardened |
| Build | no change | the plugin did not build when it was tried, with Kotlin 2.0.21 and KSP on Gradle 8.10 (versions 16.1.0 and 17.2.0 both stopped with "Current thread does not hold the state lock"), and has not been tried with the tools in use now; the Play and full flavors would both have to change |
| Offline | after the first download | always |

Pyodide was chosen: it needs no build change, it keeps user code out of the app process, and a timeout really ends the script. The cost is a 3 second cold start and a separate download. Chaquopy starts faster and works offline from install, but it enlarges both flavors and runs in-process.
