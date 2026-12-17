---
type: Design
title: Mail and calendar services
description: How a person connects mail and calendars at Kagi, Proton, Fastmail, Google, Microsoft, iCloud and any other host with one address and one sign-in, what each service lets a phone app do, which account Caboose uses, what is hidden, and the order to build.
status: draft
tags: [design, email, calendar, privacy, consent]
---

# Mail and calendar services

**Recommendation.** One **Add an account** flow by address. Caboose finds the service from the address, asks for one sign-in or one app password, and takes mail and calendar from it together. A calendar the phone already shows is read from the phone, so it needs no second sign-in. A service that a phone cannot reach says so on the address step, with no button that can only fail. Caboose picks the sending mailbox and the calendar by itself and names them in the question, where one tap changes them. Build first: Microsoft on iPhone, then Kagi and address lookup on Android, then calendars through the account (CalDAV), then a Proton calendar by its link.

Mock: `design/mocks/mail-calendar.html`. Builds on [Email](email.md) and [Calendar](../usage/calendar.md). Decision on Google: [ADR 0006](../adr/0006-no-restricted-google-scope-with-our-client.md).

## The problem

People keep mail and calendars at more than one service, and some of those services cannot be added today. Mail and calendar are two separate setups: mail through Caboose's own account screen, the calendar only through what the phone's system calendar already syncs. A Proton or Kagi customer, an Outlook user on iPhone, or an iCloud user on Android cannot get both in Caboose.

Who it is for: a person with one or two mailboxes and a calendar, often at a privacy-minded paid service, who should not have to learn what IMAP or CalDAV is.

## What exists today

| | Android | iPhone |
|---|---|---|
| Mail sign-in | App password (Gmail, iCloud, Fastmail, Yahoo, by hand), Sign in with Microsoft (Caboose's own client), own Google client. `mail/Account.kt`, `mail/MailOAuth.kt`, `mail/MailSignIn.kt` | App password only. Microsoft addresses cannot be added. `Mail/Providers.swift` |
| Finding the servers | The table of four services, then "Other mail server" by hand | The table, then the domain's `MX` and `SRV` records (`MailLookup` in `Mail/Providers.swift`) |
| Mail tools | Search, read, sign-in code, draft, send, watch, rules, reminders. `mail/MailTools.kt` | Search, read, draft, send. `Mail/MailTools.swift` |
| Several mailboxes | Yes. Send with several and none named refuses and lists them ([Email, section 14](email.md#14-several-mailboxes)) | Yes, same rule |
| Calendar | Reads and adds through `CalendarContract`, which holds what Android syncs: Google, and others through a sync app. `calendar/CalendarRead.kt`, `calendar/CalendarAdd.kt` | Reads and adds through EventKit, which holds iCloud and every account added in the iPhone's settings. `Agent/CalendarRead.swift`, `Agent/EventPlan.swift` |
| Morning runs | A [scheduled run](../usage/timetable.md) such as "Morning mail" reads mail and the calendar with tools already allowed, and stops for an OK before anything that sends | Same, see `Actions/MorningBell.swift` |
| OAuth on iPhone | PKCE sign-in exists for MCP servers (`Net/OAuth.swift`), not used for mail | |

So the missing parts are: Microsoft on iPhone, address lookup on Android, any calendar the phone does not already sync, and an honest answer for services with no way in.

## What each service allows

Every row was read on 17 December 2026. "Unknown" means it could not be confirmed and needs a spike.

| Service | Sign-in a phone app can use | What it must register or pass | Mail read and send | Calendar | Limits |
|---|---|---|---|---|---|
| **Gmail, Google Calendar** | App password over IMAP and SMTP. OAuth needs `https://mail.google.com/` | That scope is restricted: Google's verification, and a yearly security assessment when data can reach a third-party server [G1]. An unverified app is capped at 100 new users [G2]. Testing apps lose sign-in after 7 days [G3] | IMAP, SMTP | Synced by Android itself. On iPhone once the Google account is in the iPhone's settings. `calendar.events` is sensitive, a lighter review [G4] | Caboose does not apply, see ADR 0006. Less secure sign-in ended for Workspace on 1 May 2025; app passwords still work [G5] |
| **Outlook.com, Microsoft 365** | OAuth with PKCE, public client | `Mail.Read`, `Mail.Send` and `Calendars.ReadWrite` need no administrator by default [M1]. An organisation may turn user consent off, or allow it only for verified publishers [M2]. Publisher verification is free with a partner account [M3] | IMAP and SMTP with XOAUTH2, or Graph | Graph `Calendars.ReadWrite` with the same sign-in. On iPhone, in EventKit only if added in the iPhone's settings | Outlook.com has taken no password since 16 September 2024 [M4]. Exchange Online SMTP with a password goes off by default after December 2026 [M5] |
| **iCloud** | App-specific password | Nothing | IMAP `imap.mail.me.com`, SMTP `smtp.mail.me.com` port 587 [A1] | CalDAV `caldav.icloud.com` with the same kind of password (secondary [A2]). On iPhone already in EventKit | Needs two-factor sign-in. A new Apple Account password ends all app passwords (secondary [A2]). No push to other apps |
| **Fastmail** | App password today. OAuth with PKCE is open to native apps with a private-use scheme, no registration [F1] | Nothing for a private-use scheme redirect. An https redirect is registered by hand [F1] | IMAP and SMTP, or JMAP | CalDAV. JMAP calendars not open yet [F1] | OAuth scopes named on the page are JMAP only. Whether an OAuth token works for IMAP and CalDAV is unknown. API tokens are not on the Basic plan [F2] |
| **Kagi Mail** (public beta) | App password, one for each app [K1] | Nothing | IMAP, SMTP port 465, JMAP, all at `mail.kagimail.com` [K1] | CalDAV at the same host [K1] | No OAuth for mail apps yet [K1]. Kagi's MCP server reads only and cannot send [K1]. Whether one app password serves both mail and CalDAV is unknown |
| **Proton Mail, Proton Calendar** | None on a phone | No public API for other apps (secondary [P1]) | IMAP and SMTP only through Proton Bridge, which runs on Windows, macOS and Linux and needs a paid plan [P2] | No CalDAV. A calendar can be shared by a link that anyone can read [P3] | Proton's roadmap of 16 December 2026 promises CalDAV through Bridge, with no date [P4]. Still a computer, not a phone |
| **Yahoo** | App password | OAuth for IMAP and CalDAV needs a commercial agreement [Y1] | IMAP, SMTP | CalDAV with OAuth only, so unknown with an app password | |
| **Zoho** | OAuth with PKCE for mobile apps [Z1] | A client at Zoho | REST API. IMAP with XOAUTH2 needs a Self Client [Z2] | Unknown | Tokens last an hour [Z1] |
| **GMX, Web.de** | Password | Nothing | IMAP, off until the person turns it on in web settings [X1] | Unknown | GMX turns it off again after long disuse [X1] |
| **Tuta, HEY** | None | | No IMAP, no bridge [T1] [H1] | | No way in from another app |
| **Any other host** | Password or app password | Nothing | IMAP, SMTP | CalDAV, found by `SRV` records or `/.well-known/caldav` (RFC 6764) [D1] | Thunderbird's autoconfig file and its public database name servers for many domains; take it over https only [D2] [D3] |

Reach, for the order below: Gmail has about 1.8 billion accounts, Yahoo about 225 million monthly users, Proton reports over 100 million accounts (all secondary [U1]). By opened mail, Apple Mail leads and Outlook desktop is near 6 % [U2]; that counts apps, not accounts, and Apple's privacy protection inflates it. Counts for iCloud and Outlook.com accounts are unknown.

## Options

| | A. One account, mail and calendar together (recommended) | B. Mail and calendar as two setups | C. Only through the phone's own accounts |
|---|---|---|---|
| Steps for a Fastmail or Kagi person on Android | Address, app password, done: mail and calendar | Mail as today, then a second setup with server and the same password | Install a sync app, set CalDAV there, come back. Mail as today |
| A calendar the phone already shows | Used from the phone; the account says "on this phone" | Could be added twice | Yes |
| Proton | The calendar by its link, read only | The same, in the calendar setup | Not possible |
| Code | One CalDAV and iCalendar reader on each app, beside the phone's calendar | Same code, more screens | None |
| Lever count | None new | One more screen | None, but work outside the app |

**Why A.** One credential is one consent and one place to remove it. The person thinks "my Fastmail", not "my IMAP and my CalDAV". B adds a screen for nothing. C costs the person the most and leaves Proton and Kagi on iPhone out.

## The flow

| Step | Screen | What happens |
|---|---|---|
| 1 | Address | The service is found from the address: the table, then the domain's `MX` and `SRV` records, then the autoconfig file over https. A box says what this account gives, with a tick or a cross for mail and calendar, in words the person knows |
| 2 | Sign in | One button: **Sign in with Microsoft**, or **Open Fastmail app passwords** and **Paste and connect**, or a password field. Google keeps the app password steps of [Email](email.md#3-setup-in-under-a-minute) |
| 3 | Check | Caboose logs in to mail, then looks for calendars with the same credential. Nothing is saved before mail works. A calendar that fails does not stop mail: the page says the calendar was not found |
| 4 | What it gives | The account page: Read and search, Send (off), each calendar with a switch, Add events. A calendar the phone already shows is listed as "on this phone" and read from there |

A calendar is the same as one on the phone when the phone's calendar account has the same address at the same service. Then the phone's copy is read and written, so an event is never added twice and **Undo** works as it does now.

**Proton.** The address step says "Mail: Proton lets other apps in only through Proton Bridge on a computer" with a cross, and offers **Paste calendar link** for a calendar shared from Proton. Such a calendar is read only. Tuta and HEY show one line that they let no other app in, and nothing to tap.

**Kagi.** Added to the table of both apps, with its app password page. Kagi's MCP server is not offered: it reads only, and the account does more.

## What Caboose can do then

| Account gives | Tools | Asks |
|---|---|---|
| Mail | Search, read, sign-in code, draft, send, watch, as in [Email](email.md#4-what-the-agent-gets) | Reading runs by itself. Draft, send and watch ask |
| Calendar it may write | Read the calendar, add events, with the same card as today | Reading runs by itself. Adding asks, the card names the calendar |
| Calendar by link | Read the calendar | Never asks; it cannot change anything |

The tools stay the ones there are today. A calendar through an account joins the same `calendar_read` and `calendar_add` as the phone's calendars, so the tool block does not change when one is added.

## Which account

The person is never asked to set a default.

| Job | Picked | Shown |
|---|---|---|
| Reply | The mailbox that got the mail. Unchanged | From, in the question |
| New mail | 1. The one the person names. 2. A mailbox at the recipient's domain. 3. The one the person last wrote to this address from, found in Sent. 4. The one used last for a new mail. 5. The first added | From, with **Change** in the question. **Change** lists only mailboxes with Send on, and holds for this mail |
| Add events | As today: named, then used before, then the one with most events. Read-only calendars are left out | The calendar's name in the question |
| Search and read | Every account with Read on, each hit named | |

This replaces "refuses and lists them" from [Email](email.md#tools). The question already shows From, so a wrong pick is caught by the same OK that guards the send.

## What is hidden

| Case | What the person sees |
|---|---|
| The service has no mail route (Proton, Tuta, HEY) | A cross and one line on the address step. No mail switch, no Send |
| An account with no calendar found | No Calendar section on its page |
| Only read-only calendars, nothing writable | No **Add events**, and `calendar_add` is not offered. A request to add says where it could go |
| A read-only calendar named for adding | A line "Family is read only", and the card offers the calendar Caboose would use |
| No model that can call tools | Nothing mail or calendar shaped, as today. Nothing hidden while the model list loads |
| Microsoft organisation that needs an administrator | The message for the administrator, as on Android today |

## Credentials and what the privacy texts say

| Thing | Kept |
|---|---|
| App password or tokens | One per account, for mail and calendar together, sealed by the Keystore on Android and in the Keychain for this device on iPhone. Not backed up |
| A calendar share link | Treated as a password, because anyone with it can read the calendar. Sealed the same way |
| Calendar events read | In memory for the turn, like mail text |

The privacy policy and the store answers must say: calendar events and mail are read from the services the person connects, sent only to the person's own server, and never to us. Play's Data safety and Apple's privacy label then list calendar events beside email as data the app handles, not collected by the developer. The exact wording needs the owner (question 4).

## Edge cases

| Case | What happens |
|---|---|
| Offline | Accounts show OFFLINE. Calendars on the phone still read; a calendar through an account says it was not read |
| One service down | The others answer; the answer names the one that was not read |
| App password ended (new account password) | SIGN IN on the account; mail and its calendar stop together, rules stay |
| The same calendar through an account and on the phone | Read from the phone only, listed once |
| A share link that stops working | FAULT with "Proton no longer shares this calendar", and **Replace link** |
| Repeating events and time zones from CalDAV | Expanded on the phone like the phone's own; the card shows the other zone as today |
| Screen reader | The service box reads as one: "Proton. Mail cannot be reached from a phone. A calendar can be read by its link." A tick or cross is never the only sign; each line says it in words |
| Largest text | The service box drops to "Mail" and "Calendar" with tick or cross; the main button stays on the first screen. Addresses break after the @. The question with From scrolls with the chat |
| Light and dark | Solid surfaces only, colours from the theme as measured by `ContrastTest` and `InkTests` |

## Order to build

Ranked by people served, then by cost. Each becomes its own issue.

| # | What | Serves | Cost | Why here |
|---|---|---|---|---|
| 1 | Sign in with Microsoft on iPhone, mail only | Every Outlook.com and Microsoft 365 person on iPhone, who today cannot add their mailbox at all | Medium. Android's client and flow exist, iPhone has PKCE for MCP | The largest group that is shut out today |
| 2 | Kagi in the table on both apps, address lookup (`MX`, `SRV`, autoconfig over https) on Android, and the honest line for Proton, Tuta and HEY | Kagi, custom domains, and everyone who typed a Proton address | Small | Cheap, and the backlog item names Kagi |
| 3 | Calendars through the account by the open standard (CalDAV, which is WebDAV), for any host that offers it: iCloud, Kagi, Fastmail, Nextcloud, a company's own server, on both apps | iCloud people on Android; anyone whose host speaks CalDAV | Medium to large. A CalDAV client and an iCalendar reader on each app | Biggest new ability, but the phone's calendar already covers Google and iPhone users |
| 4 | A Proton calendar by its share link, read only | Proton people | Small once 3 exists, it reuses the iCalendar reader | The one thing Proton allows |
| 5 | Microsoft calendar through Graph when it is not on the phone | Outlook people who keep their calendar only in the Outlook app | Medium. One more scope in the sign-in of 1 | After 1, and only once a spike shows how many lack it on the phone |

**Not built:** a Fastmail sign-in of its own (Fastmail works through the standards, IMAP, SMTP and CalDAV, with an app password, like any other host), Gmail through Caboose's own Google client (ADR 0006), Proton Mail (no route from a phone), Tuta and HEY (no route), Kagi's read-only MCP server as a mail account, Yahoo calendar (needs an agreement).

## Decisions

Owner, 17 December 2026:

- One "Add an account" flow by address, built in the order above.
- Caboose picks the sending mailbox itself and shows From with **Change** in the question.
- Proton calendar share links are accepted, sealed like a password and marked read only. No Proton Bridge.
- Verify as a Microsoft publisher, and list calendar events in the privacy texts before step 3 ships.
- No first-class Fastmail support: it is not popular enough to earn its own sign-in. Fastmail, like any other host, comes in through the open standards (IMAP, SMTP, CalDAV) with an app password.
- Several accounts, personal and work, stay supported as today ([Email, section 14](email.md#14-several-mailboxes)); calendars follow the account they came with.

## Open questions for the owner (answered)

1. **Pick the sending mailbox by itself?** Today a send with several mailboxes and none named refuses. Recommended: yes, pick by the order above and show From with **Change** in the question, since the OK already guards it.
2. **Proton calendar links.** A share link gives read-only access to anyone who holds it. Recommended: accept it, keep it sealed like a password, and say "read only" everywhere.
3. **Microsoft publisher verification.** Some organisations allow only verified publishers. Recommended: verify, since it is free with a partner account; no money involved.
4. **Store answers.** Recommended: list calendar events next to email as handled on the device and sent only to the person's own server, in the privacy policy, Play's Data safety and Apple's label, before step 3 ships.
5. **Proton Bridge on one's own computer.** Bridge listens on the computer itself. Recommended: do not offer it until Proton supports a phone route; a setup that needs a computer always on and a network tunnel is not few steps.

## Sources

All read 17 December 2026.

| | Source |
|---|---|
| G1 | https://developers.google.com/identity/protocols/oauth2/production-readiness/restricted-scope-verification |
| G2 | https://support.google.com/cloud/answer/7454865 |
| G3 | https://developers.google.com/identity/protocols/oauth2 |
| G4 | https://developers.google.com/identity/protocols/oauth2/production-readiness/sensitive-scope-verification |
| G5 | https://knowledge.workspace.google.com/admin/sync/transition-from-less-secure-apps-to-oauth |
| M1 | https://learn.microsoft.com/en-us/graph/permissions-reference |
| M2 | https://learn.microsoft.com/en-us/entra/identity/enterprise-apps/configure-user-consent |
| M3 | https://learn.microsoft.com/en-us/entra/identity-platform/publisher-verification-overview |
| M4 | https://support.microsoft.com/office/c5d65390-9676-4763-b41f-d7986499a90d |
| M5 | https://techcommunity.microsoft.com/blog/Exchange/updated-exchange-online-smtp-auth-basic-authentication-deprecation-timeline/4489835 |
| A1 | https://support.apple.com/en-us/102525 |
| A2 | https://busymac.com/docs/busycal/70630-using-busycal-with-icloud (secondary) |
| F1 | https://fastmail.com/dev/ |
| F2 | https://www.fastmail.help/hc/en-us/articles/5254602856719 |
| K1 | https://help.kagi.com/kagi/mail/ |
| P1 | https://dev.to/considus/proton-bridge-mcp-and-the-problem-with-encrypted-mail-j49 (secondary) |
| P2 | https://proton.me/support/operating-systems-supported-bridge |
| P3 | https://proton.me/support/share-calendar-via-link |
| P4 | https://proton.me/business/blog/proton-business-roadmap-2027 |
| Y1 | https://senders.yahooinc.com/developer/developer-access |
| Z1 | https://www.zoho.com/accounts/protocol/oauth/mobile-applications.html |
| Z2 | https://www.zoho.com/mail/help/sasl-xoauth2-smtp-imap-pop-protocol-exchange.html |
| X1 | https://support.gmx.com/pop-imap/toggle.html |
| T1 | https://tuta.com/blog/desktop-clients-tutanota |
| H1 | https://www.hey.com/faqs/ |
| D1 | https://wiki.mozilla.org/Thunderbird:Autoconfiguration:ConfigFileFormat |
| D2 | https://wiki.mozilla.org/Tb:Autoconfiguration |
| D3 | https://bugzilla.mozilla.org/show_bug.cgi?id=971347 |
| U1 | https://clean.email/blog/email-providers/most-popular-email-providers (secondary) |
| U2 | https://www.oberlo.com/statistics/most-used-email-clients |
