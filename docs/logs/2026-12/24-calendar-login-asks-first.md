---
type: Log Entry
title: "A mailbox login goes elsewhere only after a yes"
description: "The search for calendars sends the login of a mailbox only to its mail provider or to a host the person agreed to. Another calendar server is asked about once, by name, on both phones."
tags: [log, calendar, mail, privacy, android, ios]
kind: Fix
status: stable
---

The search for calendars of a mailbox started at the domain of its address and sent the user name and password with the first request. An own domain is often a website at another company. One function on each phone now decides for each request with a login whether the address may get it, also after a redirect, for an address that a server names and for calendars that are stored. A host outside the rule is asked without a login, and a calendar server there leads to one question with its name. A no is kept. Mailboxes at Google are not searched, and a search without a result is repeated after a day instead of at each opening. The rule is in [Calendars by CalDAV and Proton links](../../architecture/caldav.md#where-the-login-may-go).
