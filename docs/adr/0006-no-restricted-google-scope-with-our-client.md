---
type: Decision
title: No restricted Google scope with our client
description: Caboose does not ask a new account for Gmail access with its own OAuth client. An app password is the way in, and the Drive backup asks for its own files only.
status: stable
tags: [adr, email, google, privacy]
---

# No restricted Google scope with our client

## Decision

The OAuth client built into Caboose asks Google for `drive.file` and nothing else. It does not ask a new account for `https://mail.google.com/`.

- Gmail is added with an app password.
- "Sign in with Google" for mail takes an OAuth client that the user made.
- An account that signed in with the built-in client before keeps working and can sign in again.

## Options

| Option | Who can use it | Cost |
|---|---|---|
| App password | Accounts with 2-Step Verification, unless an administrator or Advanced Protection blocks it | None |
| Our client, verified for mail | Everybody | Google's review, and a [security assessment](https://developers.google.com/identity/protocols/oauth2/production-readiness/restricted-scope-verification) by an independent assessor every year if it applies |
| Our client, in production, not verified for mail | 100 new users in the life of the project, behind a warning page | None, and then it is full |
| Our client, in testing | Accounts on a list, signed in for 7 days at a time | None |
| The user's own client | Whoever built and signed their own Caboose | The user has to set up a project in Google Cloud |

## Why

- `https://mail.google.com/` is the only scope that IMAP and SMTP accept, and Google marks it restricted. An app that asks everybody for it has to pass a review.
- Google asks for the assessment when an app "has the ability to access data from or through a third-party server". Caboose has no server of its own, but it sends mail text to the AI server that the user chose. Whether that counts is for Google to say. Google's page names no price.
- Caboose is free. The owner decided not to apply, and not to pay for an assessment if one is asked for.
- The limit of 100 users cannot be reset. A button that works for the first hundred people and then fails breaks the rule to offer only what works.
- An app password uses no API scope, so neither the limit nor the review applies to it.
- `drive.file` is not sensitive. It needs no assessment and shows no warning.

## State of the project

As of 13 December 2026 the Google project of Caboose is in production and its branding is verified. Caboose asks new accounts for `drive.file` there, and not for mail. Its Android client holds the fingerprint of the [release key](../contribution/releases.md#the-key).

## Consequences

- Accounts where Google offers no app password cannot be added without an own client. The app says why and what to do.
- Google advises against app passwords where a sign-in exists, and may end them. Then the user's own client is left, and only for some.
- Google takes each pair of package name and fingerprint [in one project only](https://support.google.com/firebase/answer/6401008), and the pair of the released app is in ours. So a new client of one's own works only with a Caboose that its owner built and signed. The app says so, and shows the package name and fingerprint where a client can be made.
- `MailOAuth.mayAsk` is the one gate. Clearing the id of an own client on a connected account falls back to the built-in one, since the account is already connected.
- A new sign-in for Drive always uses the built-in client, so a client made for mail needs no Drive API.
- The client id of mail and Drive is the same one, because existing mail accounts can be renewed only with it.
