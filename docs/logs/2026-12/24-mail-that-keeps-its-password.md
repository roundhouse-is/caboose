---
type: Log Entry
title: "Mail keeps a password that works, and finds Müller"
description: "A search with an accent or umlaut works on every mail server, only a refused sign-in says that the password was refused and only after a second try, mailboxes that were marked wrongly come back by themselves, and Müller, Anna keeps her address."
tags: [log, mail, folders, search, sign-in, android, ios]
kind: Fix
status: stable
---

A folder named "Café" said that the mail servers refused the password, although the passwords were good. The letter é went to the server in a form that strict servers do not take, and each "no" of a mail server was called a refused password. That mark stayed until the person typed the password again.

## What a person notices

- **Search (both):** words and folder names with letters such as ü, é, ß or 東 find their mails. A server that cannot search for them is named as that, not as a refused password.
- **Password (both):** "refused" is said only when the server refused the saved password at two sign-ins, half an hour or more apart. A busy server, a cut line, or a phone that cannot open the password just now is tried again by itself, in amber.
- **After the update (both):** mailboxes that were marked wrongly are tried once at the start and come back without a tap.
- **Mailbox page (both):** **Try again** beside **Replace password**, with the time of the last try. When a server gives no word about the password for hours, the page offers both and says since when.
- **Notice (Android):** "Mail needs you" comes when the password was refused twice, whatever Caboose was doing, and not for a fault that it tries again by itself.
- **Names (both):** a sender written as "Müller, Anna" keeps the address, for rules, folders and replies.
- **Subjects (Android):** a subject that a shop sends without encoding, such as "Rechnung für Müller", is read right.

See [refused sign-ins](../../architecture/email.md#refused-sign-ins) and [what is sent to the server](../../architecture/email.md#what-is-sent-to-the-server).

## Tests and checks

- The mail test servers of both phones refuse letters outside ASCII in a quoted string, for all mail tests. The shared test words are in `.agents/rules/tests.md`.
- No real mailbox was used. How each provider words its refusals, and that each takes the new search, is not shown by a test.
