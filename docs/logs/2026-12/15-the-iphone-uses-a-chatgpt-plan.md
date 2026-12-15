---
type: Log Entry
title: "The iPhone uses a ChatGPT plan"
description: "Continue with ChatGPT works on iPhone as on Android, in the sign-in sheet of iOS, and Live asks how Caboose should listen."
tags: [log, update]
kind: Update
status: stable
---

The iPhone has **Continue with ChatGPT** on the first page and under **Add a server**. Its page says first that ChatGPT Plus or Pro is needed. The sign-in runs in the sheet of iOS and comes back to a listener on `127.0.0.1`, as OpenAI's pages describe. The rules, words and cards are those of Android: **Using ChatGPT plan** with **Manage usage**, and the cards for a plan that is used up, not covered, busy, refused or signed out. Several accounts work, one server each. The tokens are in the Keychain for this iPhone only.

**Manage usage** only opens the usage page of ChatGPT. Nothing links to getting or upgrading a plan, see [App Store rules](../../reference/app-store-policy.md).

Where no server can listen, Live asks **How should Caboose listen?**, with a voice service first and the download on this iPhone second. Neither starts by itself.

The shared cases in `chatgpt.json` pass in Swift. The sign-in, the failed card and the voice choice were tried against a stand-in, and nothing was signed in to at OpenAI. [Your ChatGPT plan](../../usage/model-servers.md#your-chatgpt-plan) says how it works for the user, and [service sign-in](../../architecture/service-sign-in.md#a-chatgpt-plan-on-iphone) how it is built.
