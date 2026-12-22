---
type: Architecture
title: Calendars by CalDAV and Proton links
description: How calendar discovery, the iCalendar reader, recurrence, time zones, all-day events, writes, Proton share links and the shared test vectors work on both apps.
status: stable
tags: [calendar, caldav, ical, privacy]
---

# Calendars by CalDAV and Proton links

User-facing behavior is in [Calendar](../usage/calendar.md). The design and its decisions are in [Mail and calendar services](../design/mail-calendar.md). Approvals follow [Approvals are the user's to set](../adr/0003-approvals-are-the-users-to-set.md). The phone's own calendars are in [Calendar events](calendar-events.md).

Code: Android in `calendar/Ical.kt`, `calendar/CalDav.kt`, `calendar/CalendarHub.kt`, `calendar/ProtonLinks.kt`; iPhone in `Agent/Ical.swift`, `Agent/CalDav.swift`, `Agent/CalendarDesk.swift`, `Agent/ProtonCalendars.swift`.

## Discovery and CalDAV

An account added by app password looks for calendars with the same password and user name as mail. No second credential is asked for. Password accounts are checked after mail works, and a calendar fault never takes mail away.

| Step | Request and rule |
|---|---|
| 1 | `PROPFIND` Depth 0 on `/.well-known/caldav` (RFC 6764). Known providers may start at their own host: iCloud `caldav.icloud.com`, Fastmail `caldav.fastmail.com`, Kagi Mail `mail.kagimail.com`. A custom domain uses its own `/.well-known/caldav`. Http redirects are followed up to five times; an https address is never sent to plain http (except the loopback stand-in in tests) |
| 2 | `PROPFIND` Depth 0 on the `current-user-principal` for `calendar-home-set` |
| 3 | `PROPFIND` Depth 1 on the home for `resourcetype`, `displayname`, `supported-calendar-component-set`, `current-user-privilege-set` and `calendar-color`. Only calendars that support `VEVENT` are listed. A calendar without `write`, `write-content`, `all` or `bind` is read only |
| 4 | `REPORT` `calendar-query` with `time-range` for the requested window, asking for `getetag` and `calendar-data` |
| 5 | `PUT` adds an event to a new `.ics` address with `If-None-Match: *`. A change finds the object by UID, then `PUT` to its address with `If-Match` and the server's ETag. `DELETE` with `If-Match` takes back what Caboose added |

A 401 or 403 is a refused password. A network failure is offline with its own line. Each failed calendar is named in the answer while the others still answer. The calendars found are stored in the account's non-secret mail state (`MailPrefs` on Android, `mail.json` on iPhone) with their name, address and whether they can take writes.

## iCalendar reader

Both apps read VCALENDAR text the same way: folded lines, escaped text, `DATE`, `DATE-TIME` with `Z`, a local time with `TZID` or a floating time, and `VTIMEZONE`.

| Part | Rule |
|---|---|
| Time zones | A `TZID` is matched to an IANA zone when the name is one, also after a vendor prefix. A custom `VTIMEZONE` with `STANDARD` and `DAYLIGHT` rules is evaluated from its offsets and yearly rules. A floating time uses the phone's zone |
| All-day | A date keeps its date in every zone. Android stores midnight to midnight UTC like `CalendarContract`; iPhone stores the start of the local day like EventKit. The shared vectors compare the day, not the encoding |
| Repeats | `RRULE` supports `DAILY`, `WEEKLY`, `MONTHLY`, `YEARLY`, `INTERVAL`, `COUNT`, `UNTIL`, `BYDAY` with an ordinal, `BYMONTHDAY`, `BYMONTH` and `WKST`. Each occurrence keeps its local wall time in the event's zone, so a weekly 09:00 event stays at 09:00 across a clock change while its UTC instant moves |
| Exceptions | `EXDATE` removes an occurrence, `RDATE` adds one, and a `RECURRENCE-ID` override replaces that occurrence (for example a moved and renamed meeting). `STATUS:CANCELLED` is skipped |
| Output | `Occurrence` records title, place, notes, begin, end, all day, calendar, free (`TRANSP:TRANSPARENT`), answer and UID. The UID is shown to the model with a remote event so a later call can change it, never to a person: screens and notices show the event line with the calendar name in plain words and without model-only annotations |

Reading is bounded to the requested window, at most 366 days and 60 events, like the phone's calendars. Recurrence expansion stops after a bounded number of candidates and occurrences.

## Writing and approval

A calendar through an account joins the same `calendar_read` and `calendar_add` tools as the phone's calendars, with the same card, checks, conflict look and 40-event limit. Adding or changing an event always goes through the usual approval (ADR 0003), and the card names the target calendar. The model names a calendar or Caboose picks the one used before, then a writable one; read-only calendars are left out of writes. A named read-only calendar is not written to.

A remote event carries its UID. `calendar_add` with that `uid` changes the event instead of adding a duplicate. On Android and iPhone, Undo deletes only what that call added, using the stored address and ETag. On iPhone and Android the phone's own calendars are still used when they are allowed and the person has not named a calendar of an account.

## Proton share links

A Proton calendar can be added by a share link from the address step of **Add an account** or from **Paste calendar link** under **Calendars** in Tools. It is listed with the other calendars under **Calendars** and marked `Proton calendar · read only, by its link` so its name cannot be mistaken for a calendar of a mail account. The link is treated as a password: sealed with the Android Keystore (`calendar_links` preferences file, excluded from backup and device transfer) or kept in the iPhone Keychain for this device only (drawer `calendar-links`). Only the name, time and fault line stay in the calendar store; the link itself never does.

The link is read only. It is checked when added, then each time the calendar is read with the same iCalendar reader. A 401, 403, 404 or 410 shows "Proton no longer shares this calendar." and the link can be replaced. It never asks for approval because it cannot change anything. A Proton link shares the calendar with anyone who has it, so the screen says read only everywhere.

## Tools and visibility

`calendar_read` is offered only when there is something to read: one calendar on the phone that Caboose may read, one found through a mail account, a Proton link, or on Android folders that hold dated entries. A chat that has `calendar_read` keeps it, and a chat that started without it does not gain it when a folder gains a dated entry. `calendar_add` is offered only when at least one writable calendar exists. Adding an account's calendars does not add a new tool or change the tool block while the calendar exists; the existing tool definitions stay byte-stable.

The calendars appear where the phone's calendars do: the calendar tools, scheduled runs in the Timetable, and the dates a letter or trip puts into the calendar. In Tools, `Calendars` lists the phone's calendars and the ones from accounts and links, each with a switch; add or remove a Proton link there too. The switches for remote calendars are not in a backup.

## Tests

The shared vectors are `android/app/src/test/resources/caldav.json` with four iCalendar fixtures (`caldav-all-day.ics`, `caldav-recurring.ics`, `caldav-overrides.ics`, `caldav-custom-zone.ics`). Both apps run them in `IcalTest` and `CalDavTests`:

- discovery through `/.well-known/caldav`, the principal and the calendar home, with writable and read-only calendars;
- a weekly event across the autumn clock change in `Europe/Berlin`, and a custom `VTIMEZONE`;
- an all-day event;
- a recurring event with `EXDATE` and a moved override;
- adding an event, finding it by UID, changing it with `If-Match` and deleting it;
- a refused password, which stops after the first request;
- a Proton share link, including a gone link.

No real account is used. Android tests use `MockWebServer` with a dispatcher; iPhone tests use `StandIn/CalDavStandIn.swift`, a small Network listener. The Android account test also checks that the password keeps working for discovery from the sealed account record. A Proton link test checks that the link is never on disk in clear.
