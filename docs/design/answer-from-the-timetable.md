---
type: Design
title: Answer a mail from Your turn
description: When a mail in a folder asks the person to choose, the step becomes a Reply row in Your turn. Caboose shows the choices it read in the mail and a box for their own words, the chat model writes the answer in that thread, and the person reads it and sends it with an OK. What happens when no mailbox can send, both phones, and the tests.
status: stable
tags: [design, folder, mail, timetable, approvals]
---

# Answer a mail from Your turn

A mail in a folder asks: "Are you joining us in Hamburg for onboarding, or should we send your hardware to your address in Munich?" Today the folder makes this the person's next step and [Your turn](actions.md) shows it with **Done**. But a question is answered by writing back, and **Done** sends nothing. With this design the row's button is **Reply**. One tap shows the two choices and a box for something else. Caboose then writes the answer, and the person reads it and sends it. All names and places here are invented.

## What is there already

| Part | Today | Used here for |
|---|---|---|
| Steps from mail | The folder reading gives entries of kind `step` with `who` (`person` or `them`), a sentence from the mail, and a check of each one against that sentence ([Folders](../architecture/folders.md#entries-are-the-truth)) | The ask itself. A Reply row is always a checked step of the person |
| Whose turn | `NextStep` gives the turn back to the others once the person sends a mail after the step ("You answered. Wait for them") | What happens after sending. Nothing new |
| The follow-up mail | `FolderCare.draft` and `FolderFollow` write a mail that asks for news, check it, and send it through `email.send` or `email.draft`, as a reply found by its Message-ID. `FolderCare.sent` puts the sent mail in the folder | The way the draft is checked, the recipient, the send and the copy in the folder |
| Mail tools | `email.send` always asks, with From, To, Subject and the whole text. `email.draft` saves to the Drafts folder or opens the mail app. **Send** is off for a mailbox until the person turns it on ([Email](email.md)) | Send and the ways out when sending is off |
| `reply_draft` row | A draft of the message assistant for a chat app, under **Today**, with **Open** and **Dismiss** | Not used. It is a different thing: a message drafted from a notice, not a mail in a folder |

## When a step becomes a Reply

The folder reading already sends each mail to the model and gets its entries back. A step now carries two more fields, from the same request, so no new model call is made:

| Field | Meaning |
|---|---|
| `reply` | True when the person does this step by writing back to the one who asked, such as answering a question, confirming, or choosing |
| `options` | The choices the mail offers, at most four, each with short words in the person's language and the part of the mail it comes from (`quote`) |

The model decides `reply` and `options` by reading the mail. No list of words such as "or" or a question mark decides it. The app then checks without a model:

- The step must be a sure step of the person: not **Compare**, not **New. Check it**, not taken out, not done.
- Each option's `quote` must stand in the mail, as for every entry. An option that fails is dropped. With fewer than two left, the step has no options.
- A step that is not `reply`, or a letter's step (paper has no thread), stays a plain step with **Done**.

| Mail says | Result |
|---|---|
| "Are you joining us in Hamburg, or should we send your hardware to Munich?" | Reply, options "Join in Hamburg" and "Send the hardware to Munich" |
| "Please confirm that 3 February suits you." | Reply, no options. Only the box for words |
| "Please upload your signed contract by 31 January." | Not a reply. A step with **Done** |
| "Dana, can you book the room?" (to a colleague in Cc) | `who` is `them`. Not on Your turn |
| "Your hardware ships on Monday." | No step |

## The row

A new kind, `folder_reply`, in the same group and order as a folder step (by its last day, else **No day**), and counted like one.

| Line | Example |
|---|---|
| What | "Hamburg onboarding or hardware to Munich?" (the step's words) |
| When | "By Fri 8 Jan", or nothing without a day |
| From | "Folder New job at Northwind" |
| Button | **Reply** |
| Menu | **Done**, **Later**, **Open the folder** |

**Done** in the menu is for an answer given another way, such as by phone. It does what **Done** on a folder step does.

## Reply: choose, read, send

One sheet drawn by the app, in three parts that follow each other on the same sheet.

1. **Choose.** The question as the step holds it, with the quote under it. Then one full-width button for each option, then **Something else**, which opens a box for the person's own words (typed or dictated). The choice and the box together are also allowed: "Send it to Munich, but I come to Hamburg in March."
2. **Write.** The chat model writes the answer. It gets a fixed instruction, the mail being answered and the last two mails of the thread inside the fence for mails, the chosen option with its quote, and the person's words. It writes in the language of the thread, in its tone (formal or familiar as the other side writes), as a reply to that mail. It is a request of its own with no tools, so no chat prefix changes ([Invariant 1](../architecture/context-engine.md)).
3. **Read and send.** From, To, Subject ("Re: " and the subject of the mail) and the text, all visible, and the last three editable. **Send it** is the one ask for that mail and goes through `email.send` ([ADR 0003](../adr/0003-approvals-are-the-users-to-set.md)); there is no second Send this email? card. **Always for this tool** and auto mode apply as for any send. **Save as draft** and **Copy** are in the menu.

The draft is checked like the follow-up mail (`FolderFollow.taken`): a day, number or amount that neither the thread nor the person's words hold, a link, an address that is not in the thread, or a gap to fill in, and it is asked for once more. A second failure shows the box empty with "Your server wrote nothing that agrees with this mail. Write it yourself or try again." The draft is kept with the folder until the step or the choice changes, so leaving the sheet loses nothing.

| Decision | Rule |
|---|---|
| Recipient | The sender of the mail that asked. A Reply-To on another domain is not followed. Never an address that a rule let in, that waits, or that failed the check |
| Mailbox | The one that received the mail, as `MailRoute.sender` does for `reply_to_id`. Another mailbox is refused |
| Thread | `reply_to_id` of that mail, so `In-Reply-To` and `References` are set |
| Cc | None. Only the sender gets it |
| Language of the sheet | Questions, options and buttons in the person's language. Only the mail text follows the thread |

## After sending

`FolderCare.sent` puts the sent mail in the folder with its Message-ID. The step is then answered by mail, so `NextStep` says "You answered. Wait for Northwind", the row leaves Your turn at once, and the silence reminder starts as for any answer. A sent mail cannot be taken back, so there is no **Undo**.

**Save as draft**, **Copy** and **Open in mail app** send nothing, so the row stays, with the note "Draft saved" or "Copied". When a later look finds the sent mail in the thread, the turn passes in the same way.

## When nothing can send

Invariant 2: no button that can only fail. The row keeps **Reply**, since choosing and writing still help. What the last part offers depends on what is there:

| State | Last part offers |
|---|---|
| The mailbox can send | **Send** (with the gate), menu **Save as draft**, **Copy** |
| **Send** is off for that mailbox | **Save as draft** in that mailbox, **Open in mail app**, **Copy**, and the line "Sending is off for this mailbox. Turn it on in Connections." |
| The mailbox asks to sign in again, or is gone | **Open in mail app**, **Copy** |
| No mail app on the phone | **Copy** |
| The server has no chat model (model list loaded) | No Reply: the row is a plain step with **Done**. When the list has not loaded, nothing is hidden |

**Open in mail app** is `email.draft` with `mode: app`, so it asks first as today. A `mailto:` cannot set the sender or the thread, and the sheet says so in one line.

## Both phones

Android: `ActionKind.FOLDER_REPLY` in `ActionRules.kt` and `ActionsStore.kt`, the sheet beside the folder's follow-up sheet. iPhone: the same kind in `ActionRules.swift` and `ActionsDesk.swift`, the sheet in SwiftUI, with the list at the top of Chats. The reading fields, the checks and the row rules are the same code twice, tested from the same files. Every button is 48 dp or 44 pt or more. At the largest text the options stack, the text box grows, and **Send** stays under the text. A screen reader reads the question, then each option as a choice, then **Something else**.

## Tests

The shared files are in `android/app/src/test/resources`, which the iPhone tests read through `ios/project.yml`.

| File | New cases |
|---|---|
| `folders.json`, new `replies` | The five mails in the table above, with the expected `reply`, `who` and options. An option whose quote is not in the mail is dropped. One option left gives no options. A **New. Check it** step never becomes a reply. A German thread and a familiar English thread, to check language and tone of the draft by hand on a real model |
| `folders.json`, new `replyDrafts` | Like `followup`: drafts that are taken or not. A day only the person wrote is taken. An amount in neither is not. A link is not. A new address is not |
| `actions.json` | `buttons.folder_reply` is **Reply** with **Done**, **Later**, **Open the folder**. A board case with a reply step due tomorrow in **Tomorrow**, one without a day in **No day**, and the count. A case where an own mail after the step removes the row. A case for each row of the table above on what the last part offers |
| Unit | The recipient rules: Reply-To on another domain, a mailbox signed out, another account refused |
| UI | Android and iPhone: tap **Reply**, choose, see the draft, send through the gate, row gone. Light, dark, and the largest text |
| UI in a folder with two open steps | Android and iPhone: both cards and both Timetable rows, Reply to one, choose an option, read the draft, see the send gate, and the no-send fallback |

## Decisions by the owner

1. **Language of the answer.** The reply is written in the language of the thread, as the follow-up mail is.
2. **Reply to all.** The reply goes to the sender only. The person can add recipients in To before sending.
3. **Questions without choices.** A mail that asks a question also becomes **Reply** when it offers no choices, with only the box for the person's words.

## Several open steps in one folder (owner, 19 Dec 2026)

A folder can hold several open steps at the same time, for example "E-sign the contract" and
"Answer where the hardware goes". Each open step is its own card at the top of the folder
(yours first, then by date) and its own row in the Timetable, with its own Done, Later and
Reply. Finishing or editing one never hides or changes another. Shared vectors: a folder with
two open person steps and one their step gives two rows and three cards.
