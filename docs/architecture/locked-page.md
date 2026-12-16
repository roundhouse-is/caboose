---
type: Architecture
title: The locked page
description: The one place where HTML that a model wrote is shown. What it takes, what can come out, which locks it has, what was tried to get past them, and why pages with script wait.
status: draft
tags: [architecture, security, documents, generative-ui]
---

# The locked page

Code: `page/LockedPage.kt` and `page/PageSource.kt`, and on the iPhone [its own](#on-iphone). It shows one HTML file that a model wrote, without script. [Documents](written-documents.md#web-pages) of the kind web page use it. The [design](../design/live-visuals.md) has more for later.

## How to use it

```kotlin
val page = PageSource(html, title, pictures = mapOf("2" to PagePicture("image/png", bytes)))
page.refusal()   // words for the model, or null when the page can be shown
page.leftOut     // how many things it wanted from the web, for a line to the model

val state = remember(page) { PageState() }      // Loading, Shown or Stopped
LockedPage(page, Modifier.fillMaxSize(), state) { link -> /* show the whole address and ask, as for any link */ }
pagePdf(context, page, file, PrintAttributes.MediaSize.ISO_A4)   // a PDF, without showing the page
page.alone { name -> dataAddress(name) }        // one file for a browser, which has none of the locks
```

| Part | Rule |
|---|---|
| Length | At most 500,000 characters |
| Pictures | Only ones the app hands in. The page names them `picture:2`, or holds them as `data:` |
| Refused | Too long, shows nothing, names a picture that is not there. Something from the web is not refused, it stays empty and is counted |
| Look | A page without colours of its own gets those of the app, also as `--bg`, `--surface`, `--text`, `--text-2`, `--line` and `--accent`. One that sets a single colour itself stands on white, unless it says that it knows dark, since its colours were chosen for white |
| Text size | That of the phone, and two fingers make all of it larger. A PDF has the normal size |
| Headings in large text | On a narrow page `h1` and `h2` get a share of the width in which a word of about ten letters fits, over the sizes of the page. Other words have the full size |
| Place | `PageState` keeps how far it is scrolled, for a page that is loaded again after a change |
| Paper | Always light, 11 point, margins of 15 mm. Headings stay with the text after them, rows and pictures are not cut |
| A link | A tap is handed to the app, which shows the address. A link to a place in the page moves there |
| A form | Sent by `post`, nothing happens and the page stays. Sent by `get`, it is an address and is handed on like a link |
| Time | Nothing to see after 10 seconds: `Stopped`. A PDF waits for the page, as a busy phone can take longer to draw a long one |

Links can carry words out, as in any answer, but only when a person opens them.

## The locks

Each one closes a way that was open without it.

| Lock | What got out without it |
|---|---|
| No script | Besides all below: WebRTC, web sockets, name lookups made by script. See [pages with script](#pages-with-script) |
| The app answers every load, with the page, a picture it was given or nothing | Pictures, styles, type, frames, objects, forms, the `ping` of a link |
| `link` and `meta` tags are taken out and `iframe` tags made harmless before the page is loaded | `dns-prefetch` and `preconnect`. They look up a name or connect **past the app and past every other lock**. A name such as `words-from-the-chat.example.org` carries words out, with no tap |
| No part of a page can move on by itself | `meta refresh`, and the two above from HTML inside an `object` or `embed` |

The third one works on the text of the page. A tag begins with these letters or is another tag, so there is no second way to write it. A `link` goes out whole, because one that only has another name is never closed and the rest of the page would lie in it. What that step does not see gets the other name. An `iframe` is taken out because it can hold such a tag written as entities. A `meta` goes because WebView 74 takes a page that moves on by itself for a tap, when a finger was on the page shortly before. The app then asked about an address that nobody had tapped.

### Left out, because they closed nothing more

| Lock from the design | Why not |
|---|---|
| `blockNetworkLoads` | Closes exactly what the app's own answer closes, and not name lookups or connecting ahead |
| A content policy (CSP) | The same for a page without script. It let name lookups, connecting ahead and WebRTC through |
| The `sandbox` policy | There is no script that could use an address of its own |
| A process of its own | The engine already draws a page in a process without rights. The cookies of the app's browser are out of reach for a page that cannot make a request |
| Ending a page that does not answer | The process that draws is shared with the browser and with Python, and ending it ends them too. A late page is left |

If that process dies, for want of memory for one, the page says so and the app goes on.

## The attack test

`EscapeTest` loads a page with about 85 ways out, once for each set of locks. It needs an emulator and something on the computer that writes down what arrives, so it does not run by itself. Run it again before a lock is changed and before a page may have script.

```sh
emulator -avd NAME -port PORT -dns-server 127.0.0.77 -tcpdump FILE   # no name is ever resolved, and all traffic is recorded
adb shell svc wifi disable                                           # the recording has only the other network
adb shell am instrument -w -e class app.caboose.page.EscapeTest -e lockTest 10.0.2.2:8911 \
  is.roundhouse.caboose.test/androidx.test.runner.AndroidJUnitRunner
```

Port 8911 of the computer needs a small web server that answers everything with 200 and writes down the path. The names `WAY.LOCKS.leak.test` in the recording are name lookups. Other ports tell WebRTC and connecting ahead apart, see the code.

Android 15, WebView 124:

| Locks | Ways that got out |
|---|---|
| None, with script | 42 |
| None, no script | 24 |
| Every lock of the design, with script | **13**: WebRTC in four forms, a name lookup in eight, connecting ahead |
| Every lock of the design, no script | **6**: name lookups in five forms and connecting ahead |
| The page as it is | **None**, in five runs. A tap on a link went to the app |

Android 10, WebView 74, the oldest version the app runs on:

| Locks | Ways that got out |
|---|---|
| None, with script | 50 |
| None, no script | 29 |
| The page as it is | **None**. A tap on a link went to the app |

A finger that stays on a link for 1.2 seconds lets nothing out on either version, also without locks. No menu and no preview opens. WebView 124 starts a drag that carries the address, which goes nowhere unless it is dropped somewhere.

## On iPhone

Code: `ios/Caboose/Page/`. `PageSource.swift` has the same rules, with the same cases in its tests. `LockedPage.swift` shows the page in a `WKWebView`.

| Lock | What got out without it |
|---|---|
| No script of the page | See [pages with script](#pages-with-script) |
| The page comes from a scheme of the app, with a policy that allows its styles, `data:` and the pictures it was given | Pictures, styles, type, frames, objects, video, sound, the `ping` of a link |
| `link` tags are taken out and `iframe` tags made harmless, as on Android | `dns-prefetch` and `preconnect`, past the policy |
| No part of a page can move on by itself | Forms and `meta refresh` |
| No link keeps its address. The app puts one of its own scheme there, which only it can read | **A finger on a link is enough**: WebKit looks up the name of the site when a link is touched, held or tapped, before it asks the app |
| No preview when a link is held | It would load the page behind the link |

Moving the addresses is a script of the app. It runs in a world of its own, which WebKit keeps apart from the page, while the page itself runs none.

`EscapeTests` is a unit test. It runs with the others and needs nothing but the simulator. It shows a page with about 50 ways out twice: without locks, to know which ways work at all, and as the app shows it. Names end in `.local`, so the simulator asks for them on the network around, where the test listens.

iOS 27.2, simulator:

| Locks | What got out |
|---|---|
| None, no script | 21 paths, a connection ahead, 4 names |
| Policy | The connection ahead, a name of `dns-prefetch`, the name of a tapped link |
| Policy, cleaned page, staying | The name of a tapped link |
| The page as it is | **None**, also with a real finger that held and tapped a link |

A rule list of WebKit that blocks every address closed all of these except the tapped link, so it would add nothing here.

The text follows the text size of the phone through `text-size-adjust`. A PDF is drawn from the same locked page. The app's style asks for the colours behind the words there, because WebKit leaves them out on paper and white words would be lost.

## Pages with script

They stay shut. With script on, WebRTC sends packets to any address and looks up any name, and so does a `link` that script adds. No setting of the WebView and no policy closed either. What the model wrote into the page could leave that way without a tap.

| Way on | |
|---|---|
| Controls of the app with formulas, part A of the design | Safe as it is. There is no code in them |
| Taking WebRTC out of the page with script of our own before it starts | Does not close name lookups, so it is not enough |
| A view in a process that cannot reach any network | Android offers none for a WebView. An engine inside the app that has no network code would be one, and is a large addition |
