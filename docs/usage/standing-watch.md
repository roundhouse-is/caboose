---
type: Usage
title: Standing watch
description: Keep an eye on web pages, blogs, topics, flights, and games without daily noise. Start from chat, a shared link, or Timetable, get grounded updates separated into Action needed and FYI, and control privacy and notices.
status: draft
tags: [usage, watching, timetable, notifications, privacy]
---

# Standing watch

Standing watch ("Keep an eye on") checks a page, blog, news topic, flight, or game for you and stays quiet when nothing has changed. When something matters, it shows what changed with a verbatim quote or new link and tells you whether you need to act.

All examples below are invented. For the design reference, see [Standing watch](../design/watching.md).

## What you can watch

| Kind | Example | What Caboose checks | When it ends |
|---|---|---|---|
| **Page or blog** | `kestrel.example/log/winter-build-log` | The page itself, plus its feed or blog index when it has one, so new posts are caught | When you stop it, or when the page is gone |
| **Topic or news** | `"EU right-to-repair battery rules"` | One daily search for unseen articles that match your goal | When you stop it |
| **Compound** | `kestrel.example/log/winter-build-log` plus external news | Official page/feed and an external search leg inside one watch | Same as a page watch |
| **Flight, game, or event** | Flight `NV 412` (not in mail), `Harbour Wolves vs Cedar City` | Public web search summaries and readable pages on the day or event window | Automatically once landed, final, or cancelled |
| **Price** | `Orrin T3 headphones` under `180 EUR` | Shop pages and mail alerts (also shown in **All watches** under **Prices**, keeping [Your shopping](shopping.md) and gift ideas intact) | When bought or stopped |

If an order, parcel, or booking is already tracked from your mail in **Your shopping** or a trip folder, Caboose links to that tracker instead of making a second watch.

## Start a watch

| Way in | What happens |
|---|---|
| **Ask in chat** | Say `"Keep an eye on kestrel.example/log/winter-build-log for shipping delays or actions"`. Caboose shows a **WATCH · DRAFT** card with **Not now** and **Start watching**. Nothing is checked until you tap **Start watching** (unless Auto mode or Always for this tool is on, in which case it starts at once with **Undo**). |
| **Share or paste a link** | Tap **Watch this page** under the link. It starts checking that page right away with **Undo**. Shop links also keep **Watch its price** and **Check listing**. |
| **Timetable -> Watching -> Add a watch** | Paste a link or type a topic, flight, or game in one field and tap **Start watching**. |

Tap **Change settings** on a draft card to edit the target, the **Goal**, whether an **External search** runs alongside a link, the **Follow-up mode** (**Report updates** by default or opt-in **Report & look deeper**), and how notices arrive. Giving only a URL never turns on external web search unless you ask for it or switch it on.

## What arrives and where it lives

Open **Timetable** on either Android or iPhone. **Watching** sits between **Your turn** and **Runs**, and stays hidden when you have no watches.

- **Nothing changed:** Zero notices and zero chat messages. Checking `"2 days ago"` changing to `"3 days ago"` or a new comment count is ignored.
- **FYI update (`NEW`):** Appears in the compact **Watching** strip and **All watches**, and at most once a day in a quiet watch digest.
- **Action needed (`ACTION`):** Appears once in **Your turn** (never repeated inside the **Watching** strip below it), with a quote from the source, **Done**, and **Open page**. If the quote names a deadline such as `"by 18 Jan"`, you can tap **Remind me 17 Jan** inside the watch detail view.
- **Flight, game, and event status cards:** Entity watches show a compact status card in watch detail and on update or final cards with up to 3 short facts confirmed from the source (such as landed status, scheduled time, or a final score), the actual checked time (for example `Checked 20:15`), and the source note. When no confirmed facts are available, Caboose falls back to the short summary text. Finished events (`landed`, `final`, or `cancelled`) show a neutral hollow **ENDED** label (not an active green dot) and stop checking. Caboose never invents missing facts and never promises live gate or baggage-belt alerts.
- **All watches:** Groups watches into **Needs you**, **New updates**, **Quietly watching**, and **Paused & past**. When there are more than 5 watches or more than one type, filter chips (`All`, `Pages & topics`, `Prices`, `Ended`) appear. Price watches show alongside non-price watches and open their existing price watch page, while **Your shopping**, gift-idea watches, and price-drop rows in **Your turn** stay intact with no duplicates.
- **Follow-up mode:** **Report updates** is the default. Turn on **Report & look deeper** per watch (in setup, **Change settings**, or watch detail) to let Caboose run one bounded read-only pass (up to 3 linked official pages or 1 confirming search) after a verified update. It can prepare an **Open page** link when a verified quote names a portal or action page, a due-date reminder, or an unsent mail draft card. It never sends, submits, cancels, or books anything automatically, and it is unavailable when offline, local-only, or in a temporary chat.
- **Still-watching check-ins:** If an active watch has been quiet for 3 months or running for 6 months since it started, Caboose shows a calm check-in in notifications, **Your turn**, and watch detail with **Keep watching**, **Pause**, and **Stop**. It asks once per window and respects quiet hours and lock-screen privacy.
- **Ask follow-ups:** Reply directly under an update card in chat, or tap **Ask about this** in watch details. If the watch started from a share chip or **Add a watch**, Caboose opens a new chat seeded with the watch goal and the verified quote.

## Notices and quiet hours

| Setting | Behavior |
|---|---|
| **Essential updates** *(default)* | Immediate notice for **Action needed** outside quiet hours; unsaid **FYI** updates fold into at most one digest a day |
| **Action needed only** | Only **Action needed** notifies; **FYI** updates stay quiet inside the app |
| **Quiet** | No notices; check updates inside **All watches** |

- **Quiet hours:** `22:00-07:00`.
- **No duplicate morning rings:** An action that notifies immediately (for example at `08:12`) is not repeated in a later watch digest (for example at `08:20`) or the `09:00` morning notice (see [Timetable](timetable.md)).
- **Locked screen:** Every watch notice hides names, sites, and quotes and reads `"An update from your watches. Unlock to view."`

## Controls

| Action | Effect |
|---|---|
| **Pause** / **Resume** | Stops or restarts background checks until you change it |
| **Snooze** (1 day or 1 week) | Stops all background checks until the wake date, then resumes automatically |
| **Check now** | Checks the watch immediately |
| **Stop watching** | Ends the watch, with **Undo** right after |
| **Pause all** | Inside the `...` menu, pauses every active watch at once |

## Android and iPhone differences

- **Active limit:** Up to 15 active non-price watches at once.
- **Event-day checks:** For flights, games, or events, Android offers an opt-in 2 to 4 hour check interval on the event day (off by default).
- **iPhone background timing:** iOS decides when background checks run and limits each wake to about 30 seconds, so Caboose checks a batch of 3 to 5 oldest-due watches per wake and checks the rest when you open the app.
- **Honest cadence:** Watch cards show the actual checked time (for example `Checked today 08:12`) and never promise live gate or baggage-belt alerts.

## Privacy and limits

- **What leaves your phone:** Watched pages are checked directly from your phone. If you turn on a topic or external search leg, the query goes to your chosen search service (see [Web search](web-search.md)). When a page actually changes, the changed excerpt goes to your model server to summarize.
- **Blocked sites:** Background checks never send watched links to third-party web reader services. If a site needs sign-in or refuses automated reads, Caboose pauses that source instead.
- **Temporary chat:** Watches need saved storage, so they cannot start in a [temporary chat](temporary-chat.md). Caboose explains this in plain text.
- **Health folder lock:** Watches linked to **Your health** inherit its screen lock and never send health terms to web search. There is no separate per-watch lock setting.
- **Backups:** Backups keep watch settings, links, compact change fingerprints, and short quotes, never full web pages. See [Backup and restore](backup-and-restore.md).

## When a watch cannot check

| Label | What happened | What to do |
|---|---|---|
| **BLOCKED** | The site asks you to sign in or blocks automated reading. Caboose never saves logins | Tap **Open page** to read it yourself, or **Stop** |
| **ON OPEN** | Site rules disallow automatic checks, or the page needs a browser without a feed | Open the watch to read it privately on demand |
| **FAILED** | Your phone could not reach the site or server for 3 checks or 48 hours | Check your connection or tap **Check now** |
| **ENDED** | A flight landed, a game finished, or a page was gone for 2 days | Tap **Watch again**, **Find replacement**, or leave it under **Past** |

On a compound watch, if the official page stops working or gets blocked, the external search leg keeps running and Caboose asks whether to continue with search only, replace the link, or stop.
