---
type: Log Entry
title: "Try again on the chat status line"
description: "Issue 140 on Android and iPhone: the chat away line names the server, shows Trying... and the failed result, keeps one check at a time, says No internet. only without a phone network, and holds its height."
tags: [log, chat, server, offline, android, iphone]
kind: Fix
status: stable
---

Issue 140 (owner report on Android): the line above the message box said the server was not answering. Tapping **Try again** showed nothing when the server stayed away, because the check was quiet, and another tap cancelled the running check. On iPhone the tap used a loud check, so the link became checking and the line disappeared and came back.

## What changed

- **Android:** the away line names the server the person gave, else "Your server", or the host with several unnamed servers; an automatic host and port is not a given name. A tap shows a small spinner and "Trying..." in its place and holds that state at least 500 ms for the eye; a failed check shows "Still not answering. Tried just now." with **Try again** back. A tap during Trying does nothing, and `ServerWatch` joins the one running check instead of cancelling it; a network change restarts a hanging check and a tap waits for the new one. Automatic checks stay quiet and change nothing on screen until the server answers. The longest line state holds the height. "No internet." replaces the server only while the phone has no network, also at the start before any callback, and a tap without one says "No internet." to TalkBack. A voices call that never answers runs outside the check and has a time limit. The failed result also ends when the network changes or a minute passes, and a screen that comes back after sleep drops it.
- **iPhone:** the same words and states through `ChatRetry` in `ChatModel`, a quiet check that joins a running one, a 60 second expiry of the failed result that also runs when the screen comes back, and the same held line height; "No internet." wins over the failed result after a tap without a network, and VoiceOver announces it. An automatic host and port is not a given name, and the message-waiting announcement has no address.
- **What ends the failed result:** the server answering, the chat using another server, a network change, or 60 seconds after the tap. An automatic check that still fails leaves it unchanged.

## Tests and shots

- **Android:** `ChatRetryTest`, `ServerWatchJoinTest`, `AppVmNetworkTest`, `RetryWordUiTest` and `RetryWordShotsTest` pass against a stand-in server; the new tests were seen red on the old network change, hung voices, missing start network and automatic name. `LargeTextUiTest` waits for the new away words. `RetryWordUiTest` checks the outcome without a wall-clock bound.
- **iPhone:** `RetryLineTests`, `RetryLineUITests` and `RetryLineShotsUITests` pass against the stand-in server; the new tests were seen red on the old automatic name, and on a deliberate break of the network-aware line and announcement and the screen-return expiry.
- **Shots:** both phones in away, trying and still away, light and dark, normal and largest text, in the shared `retry-word-shots` folder.
