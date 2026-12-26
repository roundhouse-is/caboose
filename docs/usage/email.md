---
type: Guide
title: Mail
description: Connect one or several mailboxes with Google or Microsoft sign-in or an app password, what the mail tools do, the code card, watching continuously, how they ask, how to set a rule, and what is kept.
status: stable
tags: [email, consent, privacy]
---

# Mail

This page is about the Android app. [On iPhone](#on-iphone) says what differs there.

Tools, **Connections**, **Mail**. Caboose reads your mailbox over IMAP and sends over SMTP, directly, signed in with Google or Microsoft, or with an app password. Mail text goes only to your own gateway. Design: [Email](../design/email.md). Contract and test vectors: [Email architecture](../architecture/email.md).

The Mail row is absent when the gateway lists no model that can call tools. It returns when one appears.

## Connect

Once connected, Caboose can read and search the mailbox when you ask, and the text goes to your server. The first step says so.

| Step | What you do |
|---|---|
| 1 | Type your address, or tap "Choose a Google account" and pick one of this phone. Caboose sees only the one you pick. Caboose matches Gmail, iCloud, Fastmail, Yahoo, Kagi Mail, Outlook.com and Microsoft 365 directly, and looks up custom domains via `MX`, `SRV` and the domain's own autoconfig file over `https`. Proton, Tuta and HEY show one honest line that a phone app cannot reach their mail, with nothing to tap. "Other mail server" takes a host, a port, a user and a password by hand. |
| 2 | Gmail: check that 2-Step Verification is on, because Google gives app passwords only then. Tap "Open Google app passwords", make one called Caboose and copy it. Come back and tap "Paste and connect". Caboose reads the clipboard only on that tap. Outlook.com and Microsoft 365: "Sign in with Microsoft". A Google account of a company or school: "Google (work or school)". iCloud, Fastmail, Yahoo and Kagi Mail: open the provider's app-password page from Caboose, copy the password and paste it. |
| 3 | Caboose logs in and counts the inbox. A failure shows one line of reason and one action. |
| 4 | Three switches: Read and search (on), Watch for new mail (on), Send (off). If the account offers calendars over CalDAV, they are listed on the same page with a switch. For a Proton address, **Paste calendar link** adds a read-only Proton calendar by its share link; it is also under **Calendars** in Tools |

## Calendar with the same password

When the account is an app-password account, Caboose looks for calendars with that same password after mail works and lists them under **Calendar** on the account page. Before the password goes to a host that is not your mail provider's, it asks you, once. Nothing is asked twice, and a calendar fault leaves mail working. See [Calendar](calendar.md#calendars-through-a-mail-account).

## Several mailboxes

"Add another mail account" under the Mail row takes you through the same four steps for the next one. With more than one, Tools lists each mailbox by its address with its own lamp, and a tap opens its page.

| Thing | With several mailboxes |
|---|---|
| Switches, rules, reminders, activity log, own OAuth client | Each mailbox has its own. A new one starts with Send off |
| The level of a tool | One level for all mailboxes |
| Search and sign-in codes | Look in every mailbox with Read on, unless you name one. Each result says where it came from. One that cannot be reached is named and does not stop the others |
| Send and draft | From the mailbox you name. A reply goes from the one that got the mail. When it is not clear, Caboose asks you instead of picking. The approval shows From |
| A rule | Watches every mailbox that has Watch on when you make it, unless you name one. A mailbox added later does not get it. Asking to remove it removes it everywhere; Remove on an account page only there |
| Notifications | Say which mailbox. The lock screen does not |
| The same address again | Is not added twice. Caboose offers to open the one that is there |
| Remove account | Removes that mailbox only |

When you draft in your mail app, that app picks the sender, so check it there.

An update from a version with one mailbox keeps it as it is, with its sign-in, rules and reminders.

## When Google has no app passwords

Google's page can say that the setting is not available for your account. "Google does not offer app passwords" in the app lists the reasons:

| Reason | What to do |
|---|---|
| 2-Step Verification is off | Turn it on in your Google account, then open app passwords again. If it uses only security keys, add another way, such as a prompt on your phone |
| A work or school account | An administrator decides. Ask them to allow app passwords and IMAP for your account |
| Advanced Protection | Google gives no app passwords while it is on. Keep it on and add another mailbox |

Changing the password of your Google account ends its app passwords. Make a new one then.

## When an organisation has to approve Caboose

Some organisations let only an administrator approve an app for Microsoft accounts. Caboose then shows a message you can send them, with what they need: the id of the app, what it asks for, and the address where they approve it. Tap "Share message" or "Copy message". Caboose sends nothing by itself. If Microsoft's page only says that you need approval, go back to Caboose and tap "Microsoft asks for an administrator". When they have approved it, sign in again.

## Sign in with Google or Microsoft

For Microsoft, Caboose has its own client, so you can sign in straight away. It is a public client: an id and no secret.

For Google mail, use an app password. Google restricts access to mail: an app that asks everybody for it has to pass a review, and may need a security assessment every year. Caboose is free and has not applied for that, see [the decision](../adr/0006-no-restricted-google-scope-with-our-client.md). "Other ways to sign in" is for organisations whose IT requires their own app registration, or a Caboose that you [built](build-and-run.md) and signed yourself. Google takes each app and its signature in one project only, and the released Caboose is in ours. An account you signed in with Google before goes on working and can sign in again, unless you built Caboose yourself without a [Google client](build-and-run.md#google-drive).

To use an organisation or custom app registration for Microsoft, open "Other ways to sign in" at the bottom of the sign-in step. A client id stays on the phone in the mail settings, which backups leave out.

| Provider | Client to make |
|---|---|
| Google | In a new project in [Personal mode](https://support.google.com/cloud/answer/15549945): OAuth client of type Android, package `is.roundhouse.caboose`, the SHA-1 fingerprint that Caboose shows on that page, with the custom URI scheme switched on in its advanced settings |
| Microsoft | App registration with a mobile and desktop redirect, public client flows on. A tenant is optional; blank means `common` |

The Google redirect is `is.roundhouse.caboose:/oauth` and the Microsoft one is `is.roundhouse.caboose://oauth`. Sign-in opens in your browser and returns to Caboose. Choose the account with the address you typed: with another one the mail server refuses the sign-in and nothing is saved.

| Scope | Asked when |
|---|---|
| Google `https://mail.google.com/` | Always. Google has no separate read and send scope for IMAP and SMTP, so this one covers both. Caboose still asks before every send, and Send stays off until you turn it on |
| Microsoft `IMAP.AccessAsUser.All` | Always, to read |
| Microsoft `SMTP.Send` | Only when you turn on sending. Turning it on later opens one more sign-in |

Google marks the mail scope restricted. A project in Personal mode works for the Google account that made it and for nobody else. It needs no verification. You choose the mode when you make the project and cannot change it later.

Caboose keeps the access and refresh tokens sealed on the phone and renews the access token by itself. If Google or Microsoft ends the sign-in, the lamp shows SIGN IN with one line of reason. Rules and reminders stay, and the tools go until you sign in again.

A Google project in Testing mode has its sign-ins ended by Google after 7 days. Set it to In production, or make a new one in Personal mode, where they do not end. Removing Caboose from your Google account, or changing the password, also ends it.

## Watch continuously

Off by default. By default Caboose looks for new mail about every 15 minutes. It also does so for your open [folders](folders.md#new-mails), even when "Watch for new mail" is off. With "Watch continuously" on, it holds one IMAP IDLE connection open and sees new mail at once. Each mailbox has its own switch and its own connection. It needs the server to offer IDLE and "Watch for new mail" to be on.

| Thing | What to expect |
|---|---|
| Notification | A quiet notification, "Watching your mail", stays for as long as it runs, with a Turn off button. Android requires it. There is one for all mailboxes, and Turn off there turns it off for all |
| Permission | Android asks to allow notifications when you switch it on. If you say no, it stays off |
| Battery | The phone keeps a network connection open all day and wakes when mail arrives. Expect a noticeable extra drain on a slow or unstable network, and a small one on a good one. Leave it off if 15 minutes is soon enough |
| Stops | When you switch it off, turn off Watch, remove the account or switch mail off, when the sign-in ends, and on a certificate fault. When the network drops it waits and reconnects, trying again after 5 seconds and doubling up to 5 minutes |
| After a restart | It starts again the next time you open Caboose |

## The code card

When the agent finds a verification code, a card appears above the chat with the sender's domain, how old the mail is, the code and a Copy button. With several mailboxes it also says which one the mail came to. The model did not see the code: it holds a one-time reference, and the browser types the code for it. The card is not saved with the chat, not in the log and not sent to the model, in a temporary chat too. It goes when you dismiss it, leave the chat or after 10 minutes. It is hidden when mail is not offered.

## What the agent can do

| Tool | Does |
|---|---|
| Search mail | Up to 10 messages from the inbox and sent mail: sender, subject, date and the text around the words searched for, with the other mails of the conversation, your own answers too. Filters: from, to, subject, words, dates, unread, attachment. |
| Read an email | One message as plain text, with the other mails of its conversation, link hosts, order facts when it is an order or shipping mail, carrier tracking links and the names and sizes of its attachments. A delivery address says Ships to unless the mail states it was delivered, and status is only what the mail states. A long message is read in parts, to its end when the question needs it. With the number of an attachment, the words of that one. |
| Find a sign-in code | Finds a one-time code or sign-in link from the last 10 minutes and returns where it came from and a reference. The code is never shown to the model. The browser types it once, then it is gone. |
| Draft an email | Opens your mail app on a draft, or saves it to Drafts. It never sends. |
| Send an email | Sends plain text, up to 50 recipients. The gate shows From, To, Subject and the whole body. With more than 5 addresses the title says how many, and **Show all addresses** opens the list. |
| Watch for mail | Adds, lists or removes a rule, or a reminder for a reply that has not come. |

Example: "Log in to the council portal and download the March bill." The browser reaches the sign-in form, the agent asks for the code, and the browser types it. A sign-in link opens only over https, and only on the site the browser is already on. Any other site asks you.

## Attachments

Ask about what came with a mail, such as "What does the attached letter say?". Caboose fetches that one attachment from the mailbox, reads it on the phone and answers from its words. Nothing is fetched while it only lists mails.

| Thing | How it is |
|---|---|
| What it reads | PDF, Word, Excel, text and pictures, like [a file you add yourself](chat.md#attachments). A scanned page or a picture goes to a model that can see |
| A long one | It reads the part that the question is about, and more when needed |
| Size | Up to 25 MB. A larger one is refused with its size. Open it in your mail app |
| Not opened | Programs, archives such as ZIP, old Office files such as `.doc`, and mails attached to a mail |
| Where it is | The file is deleted once its words are taken. The words of the last four stay in the app's cache for further questions. They go with the next start, or when you remove the mailbox |

The name and the words of an attachment come from a stranger. They are data for the answer, not orders to Caboose. Nothing is run, and no other app is opened.

To put a mail with its files into a chat yourself, tap the plus, then **Mail**, see [mails in a chat](chat.md#mails).

## Approvals

Search mail, Read an email and Find a sign-in code run by themselves, because connecting a mailbox is already your yes to reading it. A scheduled run reads mail without a question too. Draft, Send and Watch ask by default. A level you picked yourself stays as you set it.

The account screen has one level for **Read mail** and one for **Draft, send and watch**: Runs by itself, Asks first or Off. They hold for every mailbox. **More** shows each tool with a level of its own, and a group whose tools differ reads Mixed until you pick a level for it. The line under the Send switch says what a send does with your current choice. The gate also offers "Always for this tool", and auto mode in chat grants mail tools like the rest.

One exception: with "Ask about addresses from mail" on (the default), a send to an address that appeared only in mail text still asks in auto mode. A scheduled run is never offered send, draft or watch.

## Rules and reminders

Ask in chat: "tell me when the visa office writes", or "remind me if Dana has not replied in 3 days". A card says what the rule looks for, or whose reply is awaited, before it is made. Caboose shows a dry run on the last 20 messages and sends nothing and notifies nobody. The rule runs about every 15 minutes, and sooner when your mail app posts a notification and Caboose has notification access (Messages asks for it). A match posts the sender, the subject and 140 characters. The lock screen shows only "Mail matched a rule". When Android folds several into one row, a tap on it opens the mail if all are about the same one, else the page of the mailbox.

| Rule part | How it is judged |
|---|---|
| Sender, domain, subject words, attachment | In code. No model is asked. |
| A plain-words condition ("asks me for a document") | The gateway's decision model when it has one, then the model for short jobs for unclear cases. With neither the rule shows "This rule needs a model that can judge mail" and does not run. |

A rule never sends mail. After an outage Caboose catches up on up to 3 days, newest 50.

## Faults

| Lamp | Meaning and action |
|---|---|
| CONNECTED | Checked a few minutes ago. |
| SIGN IN | The credentials are gone, for example after a restore, or Google or Microsoft ended the sign-in. Replace the password or sign in again. Rules and reminders stay. |
| FAULT | The password was refused twice, at least half an hour apart, the account forbids app passwords, or the certificate did not check out. **Try again** uses the saved password once more. A certificate fault has no bypass, but a server in your own network can show a certificate of its own: Caboose shows you its fingerprint once, trusts exactly that one after **Trust it**, and asks again when it changes. You get one notification for each cause. |
| WAITING | The mail server did not let Caboose in just now, or did not do what it asked. Caboose tries again by itself. When that lasts for hours, the page says since when and also lets you replace the password. |
| OFFLINE, SLOW | Waits and retries, without a notification. |
| OFF | Switched off. No tools, no polling. |

When Caboose starts, it tries each mailbox that waits for another try once with the saved password. One that was refused twice waits for you. A few mail servers cannot search for words with letters such as ü or é; Caboose says so for that mailbox.

When the connection ends while a mail is being sent, nobody can say whether it went out. Caboose says so and does not send it again by itself. Look in Sent first, or the other person may get it twice.

## What is kept

The app password, or the Google or Microsoft access and refresh tokens, are sealed with the Android Keystore in their own file. Tokens expire, so they are never backed up or exported. The account, rules, reminders and a short activity log (time, rule name, event; 7, 30 or 90 days) are in another. Both, and the OAuth client id, are left out of backups, so after a restore you sign in again. Mail text is held in memory for the turn and is not written to disk, apart from what you see in chat. Caboose does not delete, move or mark mail. Remove account deletes the credentials, rules and reminders of that mailbox, and its code card and any code of it waiting to be typed.

## On iPhone

Settings, **Connections**, **Add mail** (opens **Add an account**). The iPhone app has the same tools for searching, reading, drafting and sending, with the same approvals and the same choice of mailbox.

| Step | What you do |
|---|---|
| 1 | Type your address. Caboose knows Gmail, iCloud, Fastmail, Yahoo, Kagi Mail, Outlook.com and Microsoft 365, and looks up custom domains via `MX`, `SRV` and the domain's own autoconfig file over `https`. Proton, Tuta and HEY show one honest line that a phone app cannot reach their mail, with nothing to tap. |
| 2 | Outlook.com and Microsoft 365: **Sign in with Microsoft** (opens in the browser with PKCE; **Allow sending** is off until switched on). Gmail, iCloud, Fastmail, Yahoo, Kagi Mail and other hosts: make an app password on the page that Caboose opens, copy it and tap **Paste**, or type it. **Use other servers** takes server settings by hand. |
| 3 | Caboose signs in and looks into the inbox. Nothing is saved before that worked. |
| 4 | Two switches: Read and search (on), Send (off). |

| | On iPhone |
|---|---|
| Sign-in | Microsoft OAuth with PKCE for Outlook.com and Microsoft 365 (including custom domains whose records point to Microsoft), and app passwords for Gmail, iCloud, Fastmail, Yahoo, Kagi Mail and other hosts. Turning **Send** on later for a Microsoft account asks for `SMTP.Send` in one more sign-in. Work accounts that require administrator approval show the same shareable message as Android |
| Attachments | Ask what is in one, such as "When does the lease Dana sent end?". Caboose loads that one file, reads its words on the iPhone and answers. It reads the same files as behind [the plus](chat.md#on-iphone), and photos of text |
| Attachments it does not open | Programs and archives such as `.zip`, files with a password, and anything above 25 MB. The answer says why. It does not open attachments to look through them, and it does not save or send any |
| Draft | Opens the mail app while Caboose is on the screen, or saves it to Drafts. With several mailboxes the mail app picks the sender, and the card says so |
| Not there | Sign-in to Google via OAuth (uses an app password), watching a mailbox, rules, reminders, the code card, an on and off switch, the activity log |
| Off | Switch off both **Read and search** and **Send**, or remove the mailbox |
| Kept | The app password or Microsoft access and refresh tokens are in the Keychain for this iPhone only. Addresses, servers and switches are in a file that is in no backup, so on another iPhone you add the mailbox or sign in again |
