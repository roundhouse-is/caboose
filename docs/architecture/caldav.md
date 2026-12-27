---
type: Architecture
title: Calendars by CalDAV and Proton links
description: How calendar discovery, the iCalendar reader, recurrence, time zones, all-day events, writes, Proton share links and the shared test vectors work on both apps.
status: stable
tags: [calendar, caldav, ical, privacy]
---

# Calendars by CalDAV and Proton links

User-facing behavior is in [Calendar](../usage/calendar.md). The design and its decisions are in [Mail and calendar services](../design/mail-calendar.md). Approvals follow [Approvals are the user's to set](../adr/0003-approvals-are-the-users-to-set.md). The phone's own calendars are in [Calendar events](calendar-events.md).

Code: Android in `calendar/Ical.kt`, `calendar/CalDav.kt`, `calendar/CalendarLogin.kt`, `calendar/CalendarHub.kt`, `calendar/ProtonLinks.kt`; iPhone in `Agent/Ical.swift`, `Agent/CalDav.swift`, `Agent/CalendarLogin.swift`, `Agent/CalendarDesk.swift`, `Agent/ProtonCalendars.swift`.

## Discovery and CalDAV

An account added by app password looks for calendars with the same password and user name as mail. No second credential is asked for. Password accounts are checked after mail works, and a calendar fault never takes mail away. The page of the mailbox looks again the next time it opens after there was no connection, and once a day while no calendar was found.

| Step | Request and rule |
|---|---|
| 1 | `PROPFIND` Depth 0 on `/.well-known/caldav` (RFC 6764). Known providers may start at their own host: iCloud `caldav.icloud.com`, Fastmail `caldav.fastmail.com`, Kagi Mail `mail.kagimail.com`. A custom domain starts at the host of its `_caldavs._tcp` record when it has one, else at its own `/.well-known/caldav`. Http redirects are followed by hand, up to five times, so that each address passes the rule below; an https address is never sent to plain http (except the loopback stand-in in tests) |
| 2 | `PROPFIND` Depth 0 on the `current-user-principal` for `calendar-home-set` |
| 3 | `PROPFIND` Depth 1 on the home for `resourcetype`, `displayname`, `supported-calendar-component-set`, `current-user-privilege-set` and `calendar-color`. Only calendars that support `VEVENT` are listed. A calendar without `write`, `write-content`, `all` or `bind` is read only |
| 4 | `REPORT` `calendar-query` with `time-range` for the requested window, asking for `getetag` and `calendar-data` |
| 5 | `PUT` adds an event to a new `.ics` address with `If-None-Match: *`. A change finds the object by UID, then `PUT` to its address with `If-Match` and the server's ETag. `DELETE` with `If-Match` takes back what Caboose added |

### Where the login may go

An own domain is often an ordinary website at another company than the mailbox. So one function, `LoginHosts.may`, is asked before each request with a login: the first one, a redirect, an address that the server names (principal, home, calendar, event), a later read or write of a stored calendar, and Undo. In doubt the answer is no.

| Address | Login |
|---|---|
| Plain http | Never |
| The host of the mail server (IMAP) | Yes |
| A name below the domain in the table: iCloud `icloud.com`, Fastmail `fastmail.com`, Yahoo `yahoo.com`, Kagi Mail `kagimail.com`, when the mail server is that provider's | Yes |
| Another name of the mail server's own domain, such as `dav.` beside `imap.` | No, the person is asked once. Some hosters rent out names below their mail domain, and no list knows them all |
| A host or port the person agreed to | Yes |
| Anything else, another port too, also when the `_caldavs` record names it | No |

An address that may not get the login is asked without one. A website there means that there are no calendars, and is no fault; a site that is down (5xx, 408, 429) is one. A calendar server there leads to a question: one that answers 401 with a Basic challenge and says it serves calendars (a `DAV` header with `calendar-access`, there or to `OPTIONS`, or a `DAV:` error body), or one that lists calendars without any login. What such a place says is not kept and not shown. The question is on the page of the mailbox, on iPhone also on the last page after adding it, and the row in Connections says **Needs you**, "A calendar needs your answer." The question reads "Send your mail password to calendar.example.org?" with **No** and **Send password**. Both answers are kept for that mailbox and host. After a no that host is not asked about again; removing the mailbox and adding it again forgets the answer, and so does another mail server for the same address.

A calendar that is stored at a host outside the rule was found before the rule was there. It stays listed, nothing is sent to it, and a read says "Your mail password goes to calendar.example.org only when you say so. Open this mailbox in Connections to answer." A trip that reads the calendar shows that line on its card. A search never takes a waiting calendar off the list, only a no does.

With stored calendars at one place and a server found at another there are two questions, one after the other. An answer about one leaves the other.

The name of a calendar is one line of at most 40 characters, whatever its server sends. In the question it stands in quotation marks.

A mailbox at Google is not searched for calendars, also with an own domain: Google opens calendars only to its [own sign-in](https://developers.google.com/workspace/calendar/caldav/v2/guide), not to an app password. The host of the mail server tells it.

Calendars use the password of the mailbox, so they wait when the mailbox does: no request takes it to a calendar server for 30 minutes after the mail server has refused it once, or after a second refusal. A calendar server that refuses it rests, counted for each host, so that many reads do not lock the account. What a person asks for goes through once a minute: a question in a chat, a part of its job, an event to add or take out. What Caboose does by itself, a run on the timetable or the calendar on a trip, is tried again after 30 minutes and then once a day. The page of the mailbox says since when the calendar server refuses, when the last try was, however it ended, and offers **Try again**. That count starts anew with a new sign-in and with the first yes, and it never marks the mailbox: calendars can be closed while mail works.

A 401 to a login is a refused password. A 403 is a server that does not allow this: a known calendar server says so, a website at a guessed address only means that there is no calendar. A network failure is offline with its own line. Each failed calendar is named in the answer while the others still answer. The calendars found are stored in the account's non-secret mail state (`MailPrefs` on Android, `mail.json` on iPhone) with their name, address and whether they can take writes.

## iCalendar reader

Both apps read VCALENDAR text the same way: folded lines, escaped text, `DATE`, `DATE-TIME` with `Z`, a local time with `TZID` or a floating time, and `VTIMEZONE`.

| Part | Rule |
|---|---|
| Time zones | A `TZID` is matched to an IANA zone when the name is one, also after a vendor prefix. A custom `VTIMEZONE` with `STANDARD` and `DAYLIGHT` rules is evaluated from its offsets and yearly rules. A floating time uses the phone's zone |
| All-day | A date keeps its date in every zone. Android stores midnight to midnight UTC like `CalendarContract`; iPhone stores the start of the local day like EventKit. The shared vectors compare the day, not the encoding |
| Repeats | `RRULE` expands `DAILY`, `WEEKLY`, `MONTHLY` and `YEARLY` with `INTERVAL`, `COUNT`, `UNTIL`, `BYDAY` (plain, or with an ordinal in `MONTHLY` and in `YEARLY` with `BYMONTH`), `BYMONTHDAY` (alone in `MONTHLY`, and in `YEARLY` with `BYMONTH`), `BYMONTH` in `YEARLY`, `WKST` in `WEEKLY` and `BYSETPOS` (1, 2, -1 or a list) on the period set. `BYSETPOS` selects from the expanded set of each interval, before `COUNT` and `UNTIL` count or limit it and before `EXDATE` and overrides remove or move a chosen date. Before the gate, `plain` drops parts that mean nothing different: `X-*` extensions, empty parts such as `BYDAY=`, a trailing comma, `RSCALE=GREGORIAN`, `BYHOUR`/`BYMINUTE`/`BYSECOND` on an all-day event or equal to the start's time, and `BYMONTH` with all twelve months outside `YEARLY`. When that leaves `BYSETPOS` with no part to choose from, each period has one date, so a list with 1 or -1 is dropped too. `COUNT` with `UNTIL` stays gated. Expansion walks periods only up to the first period that begins after the asked days, so a rule that never matches stops there and not at the safety bound. `INTERVAL` must be 1 to 10000, `BYSETPOS` -366 to 366 and not zero, and an ordinal `BYDAY` -53 to 53. Any other part or mix (`BYSECOND`, `BYMINUTE`, `BYHOUR`, `BYYEARDAY`, `BYWEEKNO`, `BYMONTH` outside `YEARLY`, `BYMONTHDAY` with `BYDAY` or outside the shapes above, an ordinal `BYDAY` outside `MONTHLY` or `YEARLY` with `BYMONTH`, an unsupported `FREQ`, `BYSETPOS` alone, or a malformed or contradictory value) is decided by one check: only its first date is kept, marked `(repeat could not be read)` in the result the model gets and wherever a person sees the event. When `DTSTART` itself is not in the set (RFC 5545 leaves that undefined), it is left out and does not count toward `COUNT`; a gated rule still shows `DTSTART`, until its `UNTIL` is past. One that is gated only for its hours, minutes or seconds also ends by its `COUNT`: at the latest when the same rule without them has given one date more than that. If a gated repeat began before the asked days, or its first date was removed or moved inside them, `calendar_read` adds "A repeat that began on 5 Jan 2026 in Work could not be read." to the missed lines (at most three, then "And N more."), and the answer never says only that there is nothing or "No events". Each occurrence keeps its local wall time in the event's zone, so a weekly 09:00 event stays at 09:00 across a clock change while its UTC instant moves |
| Exceptions | `EXDATE` removes an occurrence, `RDATE` adds one, and a `RECURRENCE-ID` override replaces that occurrence (for example a moved and renamed meeting). `STATUS:CANCELLED` is skipped |
| Output | `Occurrence` records title, place, notes, begin, end, all day, calendar, free (`TRANSP:TRANSPARENT`), answer, UID, whether its repeat could not be read, and whether that is only a notice for a removed or moved first date. The model gets a short id with each event and never the UID, and a person sees neither: screens and notices show the event line with the calendar name in plain words and without model-only annotations. The unread repeat mark stays on the event line for the model and for a person (`CalendarText.shown`). On iPhone the add-card clash look reads the phone and remote calendars through `CalendarRead.there` and `CalendarDesk.there` and shows the mark when a marked first date overlaps the added event; a gated repeat that began before the added event is not named. On Android `CalendarAdd.near` reads only the phone's calendars through `CalendarContract.Instances`, never an account or Proton calendar, and the system does not carry this mark, so the unread repeat mark never reaches the Android clash line in the app. `VTIMEZONE` rules keep their own reader and are not changed by this check |

Reading is bounded to the requested window, at most 366 days and 60 events, like the phone's calendars. Recurrence expansion stops after a bounded number of candidates and occurrences.

## Writing and approval

A calendar through an account joins the same `calendar_read` and `calendar_add` tools as the phone's calendars, with the same card, checks, conflict look and 40-event limit. On iPhone the add-card clash look includes account and Proton calendars; on Android it includes account calendars and Proton links as well (`CalendarAdd.near`). Adding or changing an event always goes through the usual approval (ADR 0003), and the card names the target calendar. The model names a calendar or Caboose picks the one used before, then a writable one; read-only calendars are left out of writes. A named read-only calendar is not written to.

A remote event is changed in place, see [change, move and take out](calendar-events.md#change-move-and-take-out). `calendar_add` no longer takes a `uid`. Undo of what was added deletes only what that call added, using the stored address and ETag, see [cards from before 0.21.0](calendar-events.md#cards-from-before-0210). The phone's own calendars are still used when they are allowed and the person has not named a calendar of an account.

## Proton share links

A Proton calendar can be added by a share link from the address step of **Add an account** or from **Paste calendar link** under **Calendars** in Tools. It is listed with the other calendars under **Calendars** and marked `Proton calendar · read only, by its link` so its name cannot be mistaken for a calendar of a mail account. The link is treated as a password: sealed with the Android Keystore (`calendar_links` preferences file, excluded from backup and device transfer) or kept in the iPhone Keychain for this device only (drawer `calendar-links`). Only the name, time and fault line stay in the calendar store; the link itself never does.

The link is read only. It is checked when added, then each time the calendar is read with the same iCalendar reader. A 404 or 410 shows "Proton no longer shares this calendar." and a 401 or 403 "This calendar link does not let Caboose in.", and the link can be replaced. It never asks for approval because it cannot change anything. A Proton link shares the calendar with anyone who has it, so the screen says read only everywhere.

## Tools and visibility

`calendar_read` is offered only when there is something to read: one calendar on the phone that Caboose may read, one found through a mail account, a Proton link, or on Android folders that hold dated entries. A chat that has `calendar_read` keeps it, and a chat that started without it does not gain it when a folder gains a dated entry. `calendar_add` is offered only when at least one writable calendar exists. Adding an account's calendars does not add a new tool or change the tool block while the calendar exists; the existing tool definitions stay byte-stable.

The calendars appear where the phone's calendars do: the calendar tools, scheduled runs in the Timetable, and the dates a letter or trip puts into the calendar. In Tools, `Calendars` lists the phone's calendars and the ones from accounts and links, each with a switch; add or remove a Proton link there too. The switches for remote calendars are not in a backup.

## Tests

The shared vectors are `android/app/src/test/resources/caldav.json` with four original fixtures (`caldav-all-day.ics`, `caldav-recurring.ics`, `caldav-overrides.ics`, `caldav-custom-zone.ics`), the `BYSETPOS` fixtures (`caldav-bysetpos-monthly.ics`, `caldav-bysetpos-monthly-list.ics`, `caldav-bysetpos-yearly.ics`, `caldav-bysetpos-until.ics`, `caldav-bysetpos-exdate-override.ics`), the unread-rule fixture (`caldav-repeat-unread.ics`), the plain-rule fixture (`caldav-plain-cases.ics`) and the folded-rule fixture (`caldav-folded-rule.ics`). Both apps run them in `IcalTest`, `IcalRepeatTest`, `CalDavTests` and `IcalRepeatTests`:

- discovery through `/.well-known/caldav`, the principal and the calendar home, with writable and read-only calendars;
- a weekly event across the autumn clock change in `Europe/Berlin`, and a custom `VTIMEZONE`;
- an all-day event;
- a recurring event with `EXDATE` and a moved override;
- `BYSETPOS` from the start, a number and the end, monthly and yearly, with `COUNT` and `UNTIL` counted after the choice, and with `EXDATE` and a moved override;
- plain normalization for `BYHOUR` equal to the start, all twelve months, an `X-` part, a time part on an all-day event, an empty part, a trailing comma, `RSCALE=GREGORIAN`, blank list entries and numeric limits, while `COUNT` with `UNTIL` stays gated;
- a rule that never matches over a year stops at the asked days for every frequency, counted in `IcalRound2Test` and `IcalRound2Tests`;
- a gated repeat whose `COUNT` has run out is gone, one place in a list of one date is the plain repeat (`IcalRound2Test` and `IcalRound2Tests`), and an all-day event keeps its days in New York on iPhone;
- the issue's rule folded across two lines and a blank in a list, read from the shared vectors;
- a gated repeat outside, removed or moved inside the asked days gives the missed line through `calendar_read` (at most three, then "And N more."), tested in `CalendarReadRepeatTest` and `CalendarReadRepeatTests`;
- an RRULE part or mix that is not read rightly keeps only its first date marked `(repeat could not be read)` in the model text, in `CalendarText.shown`, and on an iPhone add-card clash;
- adding an event, finding it by UID, changing it with `If-Match` and deleting it;
- a refused password, which stops after the first request;
- where the login goes, against invented hosts that record what reaches them (`CalendarLoginTest`, `CalendarLoginTests`), with the shared cases of the rule in `calendar-login.json`: a website, redirects, a home at another host, a stored calendar, Google, a yes, a no and the wait of a day;
- a Proton share link, including a gone link.

No real account is used. Android tests use `MockWebServer` with a dispatcher; iPhone tests use `StandIn/CalDavStandIn.swift`, a small Network listener. The Android account test also checks that the password keeps working for discovery from the sealed account record. A Proton link test checks that the link is never on disk in clear.
