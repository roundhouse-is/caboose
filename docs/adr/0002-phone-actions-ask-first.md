---
type: Decision
title: "Phone actions ask first"
description: "Anything that touches the phone, sends or deletes is gated on the user's approval."
status: deprecated
tags: [adr]
---

# Phone actions ask first

Replaced by [Approvals are the user's to set](0003-approvals-are-the-users-to-set.md).

## Decision

Actions that touch the phone (alarms, timers, calendar, share, dial) and anything that sends, spends or deletes show an approval card before running. Choices are allow once, always for this tool, or not now. The card is drawn by the app and cannot be styled by the agent.

## Consequences

- Unattended runs (timetable) can use only tools the user has already allowed.
- A tool that is switched off is never offered to the model.
