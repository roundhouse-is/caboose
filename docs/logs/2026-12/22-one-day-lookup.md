---
type: Log Entry
title: "One lookup for a day: calendar, folders, mail"
description: "When the calendar had nothing for a day, asking when a train was brought a second question instead of reading the trip folder. calendar_read now falls through to the dated folder entries for those days, then mail, names its source, and says plainly when all are empty, on both phones in chat and Live."
tags: [log, calendar, folders, mail, android, ios]
kind: Update
status: stable
---

[Calendar](../../architecture/calendar-events.md) and [Calendar usage](../../usage/calendar.md) describe the lookup. In Live and in typed chats the model read the calendar, found nothing and asked which time was meant, while the trip folder held the train with its day and time. One tool, `calendar_read`, now asks its sources in code: the calendar, then the dated entries of the folders (journeys, stays, appointments, deliveries) for the days asked about, filtered by the time range and the words, then mail by those words over the 60 days up to the earlier of the asked day and today, and only when `email_search` is on and allowed without asking. When no folder entry matches the words, mail is searched too and both are shown. The result names the source, a calendar not read and mail not searched are named rather than called empty, a partial mailbox search says which mailbox was searched, a past day says the 60 days before it, words that matched nothing keep their hint, temporary chats skip folders and mail, and a health folder follows the folder tool's lock rule on both phones. On Android `calendar_read` stays in a chat that carried it. Tool text stays fixed, kept results are blanked like mail, and the shared cases are in `lookup.json` with tests through the tool and a turn on both phones.
