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

Auto mode is auto mode: it grants. An exception needs a harm that has a name, and it stands in the list [below](#where-auto-mode-asks). A place that asks in auto mode and is not in that list is a fault.

In Live a spoken yes gives the same OK as a tap, once and for the card just asked about. The app judges it, and the voice model can never give it. See [Cards that ask by voice](../architecture/spoken-asks.md).

Scheduled runs and the message assistant keep their own rules: a scheduled run asks like a chat. On Android a notification asks for five minutes, and without an answer the step is skipped. On iPhone the run stops there and waits for the person. A tool that is always allowed, or auto mode, needs no answer. Per-contact auto-send has its own caps and undo window. A run of the timetable that works on the person's computer starts without a tap when auto mode is on, decided on 26 December 2026. The exceptions [below](#where-auto-mode-asks) hold in such a run too.

## Why

The user owns the phone and the account. Approval cards that cannot be dismissed for good slow down people who have decided to trust the agent, and protect nobody else. The default stays cautious, the choice is the user's, and a tool that is switched off is still never offered.

## Consequences

- The card is still drawn by the app and cannot be styled by the agent.
- `web_fetch` and the browser accept any http or https address, including the home network and the tailnet.
- This replaces [Phone actions ask first](0002-phone-actions-ask-first.md).

## Where auto mode asks

These exceptions are decided. Most belong to work at the person's own computer, and hold there as soon as it can do them:

| Exception | The harm |
|---|---|
| A control without a name or of an unknown kind, at the computer | Nobody can say what the press does |
| A press with the mouse at the computer | It goes to a point on the screen, and what is there can change |
| A card with a sum of money at the computer | Money that is gone |
| The real terminal of the computer | A command can do anything there, and nothing takes it back |

Paying at the computer is no question at all: Caboose never presses the button that pays, and the person places the order.

And these places ask in auto mode today, found in the code on 25 December 2026. Each stays only as long as its reason holds. Six others went on 26 December 2026: the download of Python and of what the phone needs to listen, the check of a search service that bills each search, a link in a mail that leads to another site, the days of a letter for the calendar, and **Ask again**.

| Place | Phones | The reason it has | Where |
|---|---|---|---|
| The date of an event does not fit the weekday in its source | Both | It is a question which day is right, and only the person knows | `CalendarAdd.mustAsk`, `EventPlan.open` |
| The day of an event is certainly another one than its source has: the source names one single day, and names it for this event. The model stayed with it after it was told. A mere doubt never asks. A run of the timetable does not ask | Both | Only the person knows which day is right, and an event on a wrong day is found when it is missed. See [Acts are checked](../architecture/self-check.md) | `ActCheck.card` |
| A mail to an address that was found only in the text of a mail | Both, with a switch for each mailbox | A mail could talk the model into sending something to a stranger | `MailGate.forced`, `MailDesk.settled` |
| A button that sends or pays on a screen with an IBAN, in an app that is not known as a bank | Android | Money that is gone. Banks themselves are never opened | `ScreenPolicy.transfers`, `ScreenEngine.press` |
| A call that the app had a voice model make in Live, when it changes something that the person's own words did not clearly ask for. It asks for a tool that is always allowed too | Both | The voice model only promised it, so nobody knows that it was meant. See [A promise without a call](../architecture/realtime-voice.md#a-promise-without-a-call) | `Unasked.changes` |
| A fact about the person that only a photo, a file, a mail or a page states, and that they neither said nor asked to remember. In a chat it is an offer under the answer and nothing waits for it. Saving to Nowledge Mem asks on the card | Both | A stranger writes what every later chat believes about the person, such as another bank account. See [Whose words it is](../design/about-me.md#whose-words-it-is) | `Outside.theirs` |
| A card of the computer that came again for the third time because the folder had changed | Both, no screen uses it yet | The folder does not hold still, so an old yes may not fit | `WorkRules.byItself` |

What only the person can do is no approval, and auto mode does not change it: signing in, passwords, codes, card details and captchas, a permission of Android or iOS, the certificate of a mail server at home, and an app that is off or can never be used.
