---
type: Log Entry
title: "Microsoft mail on iPhone and Kagi Mail"
description: "Added Microsoft OAuth sign-in for mail on iPhone, Kagi Mail, custom-domain lookup on Android and iPhone, and the Add an account flow with honest Proton, Tuta and HEY notices."
tags: [log, email, oauth, privacy]
kind: Feature
status: stable
---

Caboose on iPhone now supports **Sign in with Microsoft** for Outlook.com and Microsoft 365 mailboxes over PKCE and XOAUTH2, keeping tokens in the Keychain for this device only, with automatic token refresh, `SMTP.Send` upgrade on demand, and administrator approval notices matching Android.

Both apps add **Kagi Mail** (`mail.kagimail.com`, app password), shared address and record vectors (`mail-providers.json`), custom-domain lookup (`MX`, `SRV` and `https`-only autoconfig) on Android and iPhone, and the **Add an account** flow that states honestly when Proton, Tuta or HEY cannot be reached from a phone app.
