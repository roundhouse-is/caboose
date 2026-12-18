---
type: Log Entry
title: "Several browser tasks and the switcher on iPhone"
description: "The iPhone browser now runs several tasks side by side with the same task desk, words, switcher, Stop per task and Stop all as Android, each with its own web view, state, private store and approval."
tags: [log, browser, ios, tools]
kind: Feature
status: stable
---

Finished the last iPhone browser gap from [backlog #4](../../design/browser-and-automation.md):

- **Task desk**: Ported `BrowserDesk` to iPhone. Up to three tasks run at once (two with less than 4 GB of memory); one task holds a site, with hosts of one registrable domain counted together, and later tasks wait in order with `WAITS ITS TURN` and Android's wait words. Redirects and link/form navigation respect the desk, and a circle of tasks fails with Android's refusal. Stop and finish leave the desk, so its site is free for the next task.
- **Own pages, stores and approvals**: Each task keeps its own `WKWebView`, snapshot, trace and step list. Each private task gets its own non-persistent `WKWebsiteDataStore` and discards it at the end; normal tasks share the persistent jar. Approvals and your-turn questions stay on their task, and an approval waiting in one task does not block another.
- **Cards, switcher and Stop all**: The chat card shows the task's site, state, step or approval, and a line for other chats' tasks such as "1 more browser task needs you" (or "2 more browser tasks, 1 needs you"). The line opens the **Browser tasks** list, sorted with what needs the person first, then what works, then what waits its turn. Each row has its own **Open**, **Stop** and approval answers, and the list has **Stop all**. The panel shows its chat name and a **Tasks** button when more than one task is active; choosing a task swaps the page in the same panel without losing either page.
- **Tests and deliberate break**: `BrowserTasksTests` uses local fixtures only: two tasks run at once without mixing pages or steps, each private task has its own non-persistent store, Stop one leaves the other running and frees its site, approvals in two tasks stay independent, Stop all ends every active task including a queued one, and the desk keeps room, one task per site and the line words. Breaking `Browser.stopAll()` on purpose to finish tasks instead of stopping them made `stopAllEndsEveryTaskIncludingAQueuedOne` fail on three expectations; restored, all passed. `BrowserShotsUITests` checks the panel switcher and Stop all and takes the two-task, panel and switcher screenshots in light and dark, normal and largest text.
- **Checks**: Android `make lint test` passed for both flavors. On the Mac the touched suites and `BrowserShotsUITests` passed, then full `CabooseTests` passed once (1452 tests in 159 suites). Screenshots of the two tasks, panel and switcher are in the shared `ios-tasks-shots` folder.
- **Docs**: Updated [In-app browser lane](../../architecture/browser-lane.md#on-iphone), [The agent's browser](../../usage/browser.md), [Browser and automation](../../design/browser-and-automation.md), [Caboose on iPhone](../../design/iphone.md) and the debug flags.
