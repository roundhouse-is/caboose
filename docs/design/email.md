---
type: Design
title: Email
description: Connect one or several mailboxes so the agent can fetch sign-in codes, watch for mail, remind about replies and draft or send with approval. Routes compared, one default, fallbacks, the states and how several accounts behave.
status: draft
tags: [design, email, privacy, consent, mcp]
---

# Email

The user connects a mailbox once, and as many more as they like (section 14). After that Caboose can fetch a one-time code during a sign-in, tell the user when a thing they care about arrives, remind them when nobody replied, put a digest on the Timetable and draft or send mail after approval. Mock: `design/mocks/email.html`. Contract and test vectors: [Email architecture](../architecture/email.md). Visual rules: [Design foundations](foundations.md). Sibling designs: [Messages](messages.md) (notification drafts) and [Connections](connections.md) (MCP sign-in).

Nothing here needs a server. The app talks to the mail provider directly, and mail text goes only to the user's own gateway.

## 1. Routes compared

Facts below come from provider documentation read on 2026-12-11. Items marked "unverified" were not confirmed and are listed again in section 12.

| Route | Zero setup | Search and read | New mail | Send | Day one | Cost and risk |
|---|---|---|---|---|---|---|
| a. Notification listener on the mail app | Yes, reuses the Messages listener | No. Only the title and preview the app posts, and only while the notification exists | Yes, as it posts | No | Works at once on any mail app | No account, no history. Lock-screen redaction hides content. Play treats notification reading as sensitive, so sideload first |
| b. IMAP over TLS, SMTP for send | One account step | Yes, live search and fetch | Poll with WorkManager, optional IDLE | SMTP, or APPEND to Drafts | Gmail with an app password, iCloud, Fastmail and most others. Outlook.com needs OAuth | App passwords need 2-Step Verification and are blocked on some Workspace and Advanced Protection accounts. Gmail IMAP with OAuth needs the restricted scope `https://mail.google.com/` |
| c. Gmail API or Microsoft Graph with OAuth | One tap sign-in once a client id exists | Yes, richer than IMAP | Poll or push needs a server, so poll | Yes | Not on day one for Gmail | Gmail read scopes are restricted: a published app needs Google verification, and an annual third-party security assessment when the data can reach a server. Google names no price. An unverified app in testing is limited to listed test users |
| d. Email MCP server in Connections | Paste a URL | Whatever the server offers | No push | Server tools | Google runs an official Gmail MCP server at `gmailmcp.googleapis.com/mcp/v1` with 30 tools. Microsoft hosts a Mail server that is marked preview and legacy | Needs the user's own OAuth client and Google publishes no dynamic registration, so the existing sign-in falls back to "client id needed". Google's client type is Web application, and whether it accepts our `is.roundhouse.caboose:/oauth` redirect is unverified. Tool names are the server's, not ours |
| e. mailto and share to a mail app | Yes | No | No | The user taps Send in their own mail app | Works at once | Cannot send unattended. Best consent story there is |

Microsoft side. Outlook.com and Microsoft 365 no longer accept passwords or app passwords for IMAP, only OAuth. Personal and work accounts both work with IMAP XOAUTH2 through a public client with PKCE, which the app already knows how to do for MCP. Work accounts may need an administrator to consent. Exact scopes and the consumer and tenant behaviour need a spike.

Account pickers. Android Credential Manager gives a signed-in identity but cannot grant mail scopes. `AuthorizationClient` can grant Gmail scopes, but only to an OAuth client that Google has verified for those scopes, which brings back the verification cost. Android's own account list needs no permission and gives the app only the account that is picked, so it saves typing the address. It grants no access to mail.

## 2. Recommendation

**Not built:** fallback 1, the notification-only route. A notification of a mail app only wakes a sync. **Different in the app:** Caboose has its own Microsoft client, so nobody has to make one. Its Google client is not offered for a new mailbox, see [ADR 0006](../adr/0006-no-restricted-google-scope-with-our-client.md).

**Default: IMAP over TLS (route b), with sign-in by whatever the provider allows.** It is the only route that works for Gmail, Microsoft and the long tail without a Google review, a server, or a cloud project on the user's side.

| Account | How it signs in | Honest state on day one |
|---|---|---|
| Gmail and Google Workspace | An app password made at the Google account page. Caboose opens that page, takes the password from the clipboard on a tap and checks it at once. Under "Other ways": the user's own OAuth client | Works if the account has 2-Step Verification on, no Advanced Protection, and an administrator has not blocked app passwords. Takes about 45 seconds |
| Outlook.com, Hotmail, Microsoft 365 | "Sign in with Microsoft", a Custom Tab, XOAUTH2 | One tap with the client of the app. An organisation may let only an administrator approve it: then Caboose writes the message for them |
| iCloud, Fastmail, Yahoo, others | Server table, then an app password | Works |
| Anything else | Host, port, user, password under "Other" | Works |

**Fallbacks, in order of use:**

1. **Notification only (route a).** Offered first on the connect screen as "No account, just watch my mail app". It gives "tell me when" and one-time codes seen in previews, with no history and no search. It is also how the default route learns about new mail quickly: a post from the mail app wakes one fast sync. A notification is a wake signal, never the source of mail text for the model, when an account is connected.
2. **Gmail with the user's own OAuth client.** "Use my own Google client" is folded under "Other ways", for anyone who made a client in Google Cloud. The client of the app signs in only accounts that came in through it before.
3. **Email MCP server (route d).** Works through the existing Connections screen with no new code, for users who already run one or have a Google client. Its tools are the server's. Mail returned by it passes the same untrusted wrapper (section 5).
4. **Send by mailto (route e).** The default for drafts. Real sending is separate, see 4.

What is not decided is whether Google will keep app passwords working for consumer Gmail. If it ends them, the user's own client is the way that is left.

## 3. Setup in under a minute

**Not built:** `Watch my mail app only`.

Entry: Tools, Services, "Add mail". Also the first time the user asks for something mail-shaped and no account exists. Hidden when the gateway has no tool-capable model (section 8).

| Step | Screen | Action |
|---|---|---|
| 1 | Address field and three buttons: the provider matched from the domain, "Watch my mail app only", "Other". One line on what mail can be used for. | Type address, tap the matched provider |
| 2 | Sign-in. Gmail: "Open 2-Step Verification" for who is not sure, "Open Google app passwords", and back in Caboose "Paste and connect". Microsoft: "Sign in with Microsoft". Others: password field. | Paste or sign in |
| 3 | Check. Caboose connects, lists the Inbox size, and shows a lamp. On failure one line of reason (section 9). | Automatic |
| 4 | Pick what it may do: Read and search (on), Send (off), Watch for new mail (on, polls about every 15 minutes). One screen, three switches, and "Done". | Done |

Gmail step 2 text: "1. Check 2-Step Verification. Google gives app passwords only when it is on. Not sure? Look first. 2. Make the password. Sign in to Google as (address). Type Caboose as the name, tap Create, copy the 16 letters and come back." Whoever comes back finds "Have you copied it?" with "Paste and connect" in the middle. One tap on "Paste and connect" reads the clipboard, takes the spaces out and checks the password with Google. Anything that is not 16 letters in groups of four is refused before it is sent. The app does not read the clipboard by itself.

"Google does not offer app passwords" opens what to do in each case that Google names on [its help page](https://support.google.com/accounts/answer/185833):

| Case | What the app says |
|---|---|
| 2-Step Verification is off, or uses only security keys | Turn it on or add another way, with a button to Google's page |
| A work or school account | An administrator decides. Ask them to allow app passwords and IMAP |
| Advanced Protection | Keep it on and add another mailbox |

**Microsoft and the administrator.** When Microsoft answers with `consent_required`, AADSTS90094, AADSTS90093 or AADSTS65001, a card says that the organisation has to approve Caboose. It holds a ready message with the client id, the permissions and the address where an administrator approves, with "Share message" and "Copy message". Nothing is sent by itself. Microsoft can also stop at a page of its own and send nothing back, so "Microsoft asks for an administrator" shows the same card while the sign-in waits. Personal addresses never see it.

Defaults are chosen so the first minute ends in a working account. Send is off until the user turns it on, and even then each send asks (section 4).

## 4. What the agent gets

Connecting the mailbox is the consent to read it, so the tools that only read run by themselves, in a scheduled run too. The connect screen says it in one line. Ask and Off stay available for each tool, and a level the user picked is kept.

Tools exist only when an account is connected and its permission is not off. They sit in the tool block with frozen descriptions. Connecting or removing an account changes the block once, like a signed-in MCP server. A turn never changes it.

| Tool | Does | Default approval |
|---|---|---|
| `email.search` | Headers, the sent date and up to 300 signs of text around the words searched for, for up to 10 messages. The model answers from these and reads a message only for what they leave out. Filters: from, to, subject words, after, before, unread, has attachment | Read, auto |
| `email.read` | One message as plain text, a long one in parts, with the links it contains listed by host | Read, auto |
| `email.verification_code` | Finds a one-time code or magic link in the newest matching mail from the last 10 minutes and returns a single-use handle, not the code | Read, auto |
| `email.draft` | Opens the user's mail app on a prefilled draft, or saves it to the account's Drafts folder | Asks |
| `email.send` | Sends through SMTP. Gate shows From, To, Subject and the whole body | Asks. "Always" and auto mode apply as for any tool |
| `email.watch` | Creates, lists or removes a watch rule or a reply reminder | Asks once per rule, then it runs by itself |

Approval follows [Approvals are the user's to set](../adr/0003-approvals-are-the-users-to-set.md): the card is drawn by the app, the user may choose Always or turn auto mode on, and the receipt says "auto mode" when it did. Unattended runs use only tools already allowed.

## 5. Stories

### 5.1 Sign in for me

The user says "log in to the council portal and download the March bill". The browser lane reaches the sign-in form and the site mails a six digit code.

1. The agent calls `email.verification_code` with the site name. Caboose polls the mailbox for up to 60 seconds.
2. The result is `{status: found, kind: code, from: council.example, age_s: 14, ref: c1}`. The code itself is not in the result.
3. The agent calls the browser fill action with `ref: c1`. The browser lane resolves the handle at the moment of typing.
4. The handle is single use, ends after 10 minutes or at the first use, and is wiped when the process dies. The mail stays in the mailbox and is not changed.

The track shows "Fetched a code from council.example, used once". Magic links work the same way and open only in the in-app browser, only over https, and only when the link host is the site the browser lane is already on or a subdomain of it. Any other host asks. If two different codes could match, the tool returns `ambiguous` and the agent asks the user. It never guesses.

Why a handle: a code in the transcript is stored in history and sent to the gateway for the next turns for no benefit. The user still sees the code if the agent shows it in a card, because the user asked for that.

### 5.2 Tell me when

**Not built:** `Remind me later` and `Run this prompt`. A rule only notifies.

"Tell me when the visa office writes." Caboose drafts a rule, shows a dry run on the last 20 messages, and waits for Add rule.

- A rule is a sentence of chips: from, about, then Tell me, Remind me later, or Run this prompt.
- **Evaluation order.** 1. Code: sender, domain, subject words, label, attachment, list headers. Most rules end here. 2. The decision model, when the gateway lists one, for a plain-words condition such as "asks me for a document". One batched question set. 3. The model for short jobs, one call, when no decision model exists and the rule needs judgement. A rule with a plain-words condition and neither model is shown as "Needs a model" and does not run. It never falls back to guessing.
- A match posts a notification with sender, subject and the first 140 characters. The lock screen shows only "Mail matched a rule".
- A rule never sends mail.

### 5.3 Remind me if no reply

**Not built:** the row on the Timetable. Reminders are listed on the mail account screen.

"Remind me if Dana has not replied in 3 days." After a send or on request, Caboose stores the thread reference and a due time. At the due time it searches the thread for a newer message from someone else. If none, it posts "No reply from Dana yet" with Nudge (opens a draft), Snooze 1 day and Done. The row appears on the Timetable. Only the thread reference, the due time and the person's address are kept, not the text.

### 5.4 Daily digest

**Not built:** this row. A scheduled prompt that reads mail does the same job.

A Timetable row, for example "Mail digest, 07:30 weekdays". At the time, one run searches unread mail since the last digest, applies the wrapper, asks the model for short jobs for a digest of at most 8 lines, and posts it as a notification and a chat message. The digest is written in chat history like any answer. The run can read but not send, because unattended runs use only already allowed tools.

## 6. Mail is untrusted data

Mail is written by strangers. The rules below are code, not a request to the model.

**Not built:** the line in the track in rule 6. The flag on the tool result is built.

1. Mail text never enters the system prompt or the tool block. It arrives as a tool result, or at the tail of the newest user message for watch and digest runs, wrapped in a block that names it as data (see the architecture page).
2. It is capped by the window of the model, and a longer message is read on in parts. Hidden and zero-width characters are removed, HTML becomes visible text only, remote images are never fetched, the wrapper end marker inside mail is neutralised.
3. Mail cannot change permissions. Nothing in a message can switch a tool on, raise an approval level, add a rule, add an allowed sender or turn auto mode on. These are changed by the user, in the app, by tap.
4. A run that has read mail asks before it sends to an address that appeared only in mail text, even in auto mode. This is a proposal, see section 12.
5. Header text (display name, subject) is treated as mail text. The app draws the gate, so a sender name cannot style or fake it.
6. A message that looks like an instruction to the assistant ("ignore previous", "forward all", "you are now") is flagged: the track shows "Mail asked the assistant to act" and the tool result carries a `suspicious` flag. This is a hint for the user, not a defence on its own.

## 7. What is kept

| Data | Where | Kept |
|---|---|---|
| App password or OAuth tokens | Preferences file `mail_auth`, sealed by the Keystore key behind `Vault` | Until the account is removed. Not in the app's own backup, so after a restore the user signs in again |
| Account, server, watch rules, reminders, last seen id per folder | Preferences, no message text | Until removed. Excluded from cloud backup and device transfer |
| Mail bodies and snippets | Memory for the turn | Not written to disk. The answer the agent writes is chat history as usual |
| Code and link handles | Memory | 10 minutes or first use |
| Activity | A short log: time, account label, rule name, event. No sender text, no subject | 7, 30 or 90 days, user's choice |

Debug logs carry a hash and a length. Exception text is scrubbed of addresses and subjects. Removing an account deletes its credentials, rules and reminders. Caboose does not delete or move mail in the mailbox, and does not mark mail read.

## 8. When it is hidden

`Caps.email` is true when some text model that may call tools exists, or while the model list has not loaded. When false, the Add mail row, the Settings section, the tools, the rules and the digest row are absent and nothing is greyed. Accounts on the phone are kept and return when a tool model appears. Nothing is hidden while the list is loading. Google sign-in is shown only for an account that came in that way, and under "Other ways" with a client id of the user.

## 9. States and failure

The lamp is a colour plus a text tag. A fault shows one line of reason and the action that helps. Beside a new password stands **Try again**, since the old one may still be good, and the time of the last try. Red is only for what the person has to repair; what Caboose tries again by itself is amber.

| State | Lamp and tag | Line | Action |
|---|---|---|---|
| Connected | Green, CONNECTED | "Checked 4 min ago" | None |
| Checking | Amber, CHECKING | | None |
| Needs sign-in | Amber, SIGN IN | "Microsoft needs you to sign in again" | Sign in |
| Password refused | Red, FAULT | "Gmail refused the app password. It may have been revoked." | Try again, Replace password |
| Refused once | Amber, WAITING | "Gmail did not let Caboose in just now. Caboose tries again soon." | Try again |
| Another fault of the server | Amber, WAITING | "The mail server did not do what Caboose asked. Caboose tries again." | Try again |
| No word about the password for 4 hours | Amber, WAITING | "Gmail has not answered since 09:12. Caboose tries again. If this lasts, try a new password." | Try again, Replace password |
| Password does not open now | Amber, WAITING | "This phone cannot open the saved password just now. Caboose tries again." | Try again |
| Password gone from the phone | Amber, SIGN IN | "This phone can no longer open the saved password or sign-in. Add it again." On iPhone: "The password is missing. Enter it again." | Sign in |
| App passwords off | Red, FAULT | "This account does not let mail apps in with an app password. In an organisation, an administrator can allow it." | Try again, Learn more |
| Normal password used | Red, FAULT | "Gmail wants an app password, not your normal one." | Try again, Replace password |
| Unreachable, no network on the phone | Amber, OFFLINE | "No connection. Rules resume when it returns." On iPhone: "No connection." | Try again |
| Unreachable, the phone has a network | Amber, WAITING | "Gmail did not answer. Rules resume when it does." On iPhone: "Gmail did not answer. Caboose tries again." | Try again |
| Certificate problem | Red, FAULT | "The server's certificate did not check out. Caboose will not connect." | None. There is no bypass, but for a [server at home](../architecture/email.md#a-server-at-home) |
| Provider limit | Amber, SLOW | "Gmail asked Caboose to slow down." | Waits, backs off |
| Paused | Grey, OFF | Switched off | Switch on |

A fault after setup that only the person can repair raises one notification, once per cause, never a loop. What Caboose tries again by itself raises none. Rules wait while an account is down and a catch-up search runs when it returns, so a rule does not miss mail that arrived in the gap, up to 3 days back. Re-sign-in keeps rules and reminders.

## 10. Accessibility and copy

Touch targets 48px or larger. Lamps always carry text. Gates take focus. Voice: plain and short.

| Place | Copy |
|---|---|
| Connect, first line | "Caboose can read and search this mailbox when you ask, and the text goes to your server. It asks before it sends." |
| Gmail step | "Google makes a password only for Caboose, an app password. You can delete it any time. When you change your Google password it ends, and you make a new one here." |
| Code receipt | "Fetched a code from council.example. Used once." |
| Send gate | "Send this email to Dana? From you@, subject, full body shown." |
| Needs a model | "This rule needs a model that can judge mail. Your server has none." |

## 11. Out of scope

Calendar invites, attachments saved to Files, mailbox cleanup, and filters and rules inside the mail provider.

## 12. Open questions for the owner

1. **Auto mode and mail-sourced recipients.** Should a send to an address that appeared only in mail text still ask when auto mode is on? Recommended yes. It narrows ADR 0003, so it needs a decision.
2. **Backup of the app password.** The gateway and MCP bearer keys can now ride in encrypted backups. Should the mail credential follow? This design says no, so a restore never carries mailbox access.
3. **Google sign-in.** Decided: no. Caboose is free and does not apply for the review, so its client does not ask a new account for mail. See [ADR 0006](../adr/0006-no-restricted-google-scope-with-our-client.md).
4. **Microsoft client id.** Decided: the app carries its own public client id for Microsoft and for Google, and a user can type their own instead. For a new Gmail account they have to. For work accounts Caboose writes the message to the administrator.
5. **Google's own MCP server.** Does our `is.roundhouse.caboose:/oauth` redirect work with a Google Web application client? If not, route d for Gmail needs an https redirect or a different client type. Needs a spike.
6. **Code handle versus visible code.** Decided: a card above the chat, in memory for 10 minutes, never in the transcript or sent to the model.
7. **Watch latency.** About 15 minutes by polling, faster with the mail app's notification as a wake, or IDLE in a foreground service with a standing notification. Decided: polling stays the default, and IDLE in a foreground service is an optional switch.
8. **Play.** No Play rule specific to reading mail with user-entered credentials was found. The Data safety form and prominent disclosure presumably apply. Needs a read of the live policy before a Play build.
9. **Send path.** SMTP with the app password, or only mailto? SMTP is what makes unattended reminders possible, at the cost of the strongest consent story.

## 13. Acceptance checklist

- [ ] Adding a Gmail account with an app password takes under a minute and ends with a green lamp.
- [ ] Nothing mail-shaped is visible when the model list has no tool-capable model, and everything is visible while it has not loaded.
- [ ] `email.verification_code` never returns the code to the model, and a handle works once.
- [ ] A magic link on a foreign host asks.
- [ ] The system prompt and tool block are byte-identical across turns with and without mail in the turn.
- [ ] No message text, address or subject in debug logs.
- [ ] Removing an account removes credentials, rules and reminders.
- [ ] A send always shows From, To, Subject and the full body in a gate drawn by the app.

## 14. Several mailboxes

One account is the common case and looks the way it did: one row, one page, no account names. Everything below appears with the second one.

### What belongs to an account

| Own to each account | Shared |
|---|---|
| Address, servers, sealed password or tokens, the OAuth client that issued them | The six tools and their levels |
| Lamp, last check, backoff, fault notice | The 15 minute job, the foreground service and its notification |
| Switches: Read, Watch, Send, Watch continuously, "Ask about addresses from mail" | The OAuth client offered for the next account |
| Rules, reminders, last seen id, activity log | The one code card |

The "Ask about addresses from mail" switch is per account so that turning it off for one never loosens another. A new account starts with Send off and that switch on, whatever the others say.

A refresh token works only with the client that issued it. So an account keeps its own client id, and two accounts at one provider can use different clients.

### The first account stays where it is

An update from the version with one mailbox moves nothing. The records of the first account keep their place and become account 1, and later accounts get their own records beside them.

| Considered | Verdict |
|---|---|
| Copy the account into a new layout, then delete the old one | Rejected. A stop in the middle, or a sealed record that cannot be opened for a moment, costs the user a sign-in and the rules |
| A list of accounts as its own record | Rejected. The list and the sealed records can disagree. The sealed records are the list |
| Leave the first account in place, number the others | Chosen. Nothing is opened, resealed or rewritten. The notification buttons of the earlier version keep working |

A number is never used twice, also after an account is removed, so an old reference cannot lead into another mailbox.

### Screens

| Accounts | Tools list | Account page |
|---|---|---|
| None | "Mail" with Add mail | |
| One | The "Mail" row, then "Add another mail account" | As before |
| Several | One row for each, named by its address, with its own lamp and line, then "Add another mail account" | The same page for one account. The approvals say that they hold for every account |

Adding an address that is already there does not make a second account. The connect screen says so and opens the one there is. Signing in again keeps the address fixed, because the rules and the last seen id belong to that mailbox. An address that differs only in case is the same address, and so is a Gmail address that differs in dots, a `+` part or `googlemail.com`.

Two accounts at one provider are told apart by address everywhere. If the browser signs in to another Google or Microsoft account than the one typed, the mail server refuses it, nothing is saved and the line says which account to choose.

### Tools

| Tool | Which mailbox |
|---|---|
| Search, find a code | All that may be read, or those that `account` names. Each hit and each code says where it came from |
| Read | The one in the message id |
| Draft, send | `account`, or for a reply the mailbox that received the mail. With several accounts and neither, the tool refuses and lists them. It never picks one |
| Watch: rule | All that are watched, or the one `account` names. One rule, one id, a copy in each mailbox |
| Watch: reminder | The mailbox of the message |

A message id carries its account (`2-i57`). An id without an account is taken only while the first account is the only one. A reply from another mailbox than the one that got the mail is refused; a new mail is the way to do that.

`account` is a fixed parameter with fixed words. The addresses are never in the tool text. The model learns them from results and from the refusal, so the tool block stays the same from turn to turn and does not change when the second account is added.

### Consent

The sending account is settled before the question is asked, so the card names the From address that is then used, and a call that cannot be settled fails without a question. Always and auto mode work as for any tool. Send must be on for that account. An address found in mail text asks by the switch of the account that sends; mail read in any mailbox counts.

The levels are per tool, and the screen sets them for two groups. A tool that runs by itself does so for a new account too, limited by that account's switches. The page where the switches are set says what a send does.

### Failure

| Case | What happens |
|---|---|
| One account cannot be reached during a search | The others answer. The result names the one that was not searched and why |
| One server hangs | The others are not held up for more than 20 seconds |
| All fail | One error with a reason for each |
| One sign-in ends | Its lamp and its notification. The tools stay while another account works |
| One account is removed | Its records, codes, card, rules and reminders go. Nothing of another account is touched. Addresses remembered from mail are kept while any account is left, because forgetting them would remove a question |
| It is removed while a sign-in or a token refresh for it is running | The result is thrown away and the account does not come back |

### Watching and battery

One job every 15 minutes serves every account and connects to all at the same time, so the radio wakes once. An account in backoff is left out. The fast retries after a start are for a network that is not open yet, so they end as soon as any server answers.

"Watch continuously" is one connection for each account that has it, all in one foreground service with one notification. Turn off there turns it off for all. Renewals of the connections fall on the same 25 minute marks, so several wake the phone as often as one. A sign-in that ends stops only its own connection.

### Notifications

With several accounts a match, a reminder and a fault carry the address of the mailbox. The lock screen still shows only "Mail matched a rule". A tap opens the mail in the mailbox it came to, and a fault opens the page of its account.
