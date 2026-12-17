---
type: Log Entry
title: "Calendars by CalDAV and Proton links"
description: "Added calendars through a mail account over CalDAV with an iCalendar reader on both apps, and read-only Proton calendars by share link, with shared fixtures and stand-in servers."
tags: [log, calendar, caldav, privacy]
kind: Feature
status: stable
---

Both apps now read calendars through a mail account over CalDAV with the account's existing app password. Discovery follows `/.well-known/caldav`, the main principal and the calendar home, lists writable and read-only calendars, expands events with a shared iCalendar reader (recurrence, time zones, all-day dates, exceptions and overrides), and adds or changes events over WebDAV after the usual approval. The same reader runs a Proton calendar by its share link, read only, with the link sealed like a password. The Proton link sits with the calendars under Calendars on both apps, marked "Proton calendar · read only, by its link". Person-facing screens and notices show an event with its calendar named plainly, without event ids or bracket tags kept for the model. Calendars show in the calendar tools, scheduled runs and folder dates, and the tools are only offered when a calendar exists. Shared vectors and iCalendar fixtures live in `android/app/src/test/resources/caldav.json`, read by both apps against stand-in CalDAV servers.
