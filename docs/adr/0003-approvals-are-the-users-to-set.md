---
type: Decision
title: "Approvals are the user's to set"
description: "Every tool may be always allowed, and auto mode grants every approval until the user turns it off."
status: stable
tags: [adr]
---

# Approvals are the user's to set

## Decision

Tools that touch the phone, write to other services or send ask first by default. The user can choose "Always for this tool" on any approval card, whatever the tool does, and can turn on auto mode with the Auto mode switch in the chat menu. Auto mode grants every approval in chat. It is one switch for the whole app: turned on in one chat, it stays on in every chat until it is turned off. The switch sits apart from the modes, because it is a setting and not a kind of message, and only the switch itself reacts to a tap. While it is on, "Auto on" with an amber lamp stays in view above the composer, and the receipt for each action says "auto mode".

Scheduled runs and the message assistant keep their own rules: an unattended run uses only tools already allowed, and per-contact auto-send has its own caps and undo window.

## Why

The user owns the phone and the account. Approval cards that cannot be dismissed for good slow down people who have decided to trust the agent, and protect nobody else. The default stays cautious, the choice is the user's, and a tool that is switched off is still never offered.

## Consequences

- The card is still drawn by the app and cannot be styled by the agent.
- The download of Python asks in auto mode too, with its size. It puts something on the phone and is not an action of a tool.
- An event whose date does not fit the weekday in its source asks in auto mode too, on iPhone. It is a question which day is right, and only the user knows.
- `web_fetch` and the browser accept any http or https address, including the home network and the tailnet.
- This replaces [Phone actions ask first](0002-phone-actions-ask-first.md).
