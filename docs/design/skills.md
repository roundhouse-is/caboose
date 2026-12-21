---
type: Design
title: Skills
description: Reusable procedures the agent can create, store, load and improve, with the Skills screen, draft review, import and export, usage and improvement.
status: draft
tags: [design, ux, skills, agent]
---

# Skills

A skill is a procedure the user wants done the same way again: "do my weekly report", "check a fare the way I like". The agent can write one down when asked, find it later, load it only when it fits, and be asked to make it better. This page is the product design. The contract (tables, tool, budgets, test vectors) is in [Skills architecture](../architecture/skills.md). Visual rules come from [Design foundations](foundations.md). A static mock is at `design/mocks/skills.html`.

## 1. Purpose

| Goal | Rule |
|---|---|
| Say it once | "Make this a skill" or "remember how to do this" turns a working task into a saved procedure. |
| Nothing saves silently | The agent drafts. The user reads it and taps Save. |
| Cheap until needed | The agent sees a one-line index. The steps load only when a skill fits, and extra files only when a step needs them. |
| Small windows first | The index shrinks with the model's window and never changes the cached prompt. |
| Skills get better | The user can ask for an improvement. Use can suggest one. Nothing changes without approval, and every change can be undone. |
| Portable | A skill is a folder with a `SKILL.md`. It exports and imports as a zip. |
| A skill is text | It cannot grant a permission, answer a gate or add a tool. Imported skills are untrusted until reviewed. |

## 2. Where it lives

| Surface | Change |
|---|---|
| Settings, More | Row "Skills", with a count and a lamp for suggestions waiting. Opens the Skills screen. |
| Skills screen (new) | List, search, pinned first. Header actions: Add, Import. |
| Skill detail (new) | Trigger, steps, files, tools it needs, versions, usage, and the actions Test, Edit, Improve, Export, Off, Delete. |
| Draft review (new) | One screen for a new skill and for a proposed change. |
| Chat, assistant message | "Save this answer as a skill" under More, next to "Save as decision". |
| Chat, newest answer | "Save the whole chat as a skill" under More. |
| Chat, after a multi-step task | An offer line with one button (see 4.2). |
| Chat, when a skill is used | A stop in the track and a receipt line with the skill chip (see 7). |
| Settings | New section "Skills": on or off, suggest improvements after N uses, forget the record of uses. Placed after "Nowledge Mem". |
| Library, Files | Not used. Skills are not files and are not searched with them. |

Skills sit in Settings because they are set up and kept there, like the other things Caboose keeps for the person. A skill cannot change what Caboose may do; permissions stay in What Caboose may do. On Android the Skills screen ends with a "Skill settings" row for the switches.

## 3. Flows

### 3.1 From plain words

1. The user says "Make this a skill" or "Remember how to do this", in any wording.
2. The assistant calls `skill` with `op=draft`. A **Skill draft** card appears in the thread with the name, the trigger line, the step count and two buttons: "Review and save" and "Not now".
3. "Review and save" opens the draft review (section 5).
4. After Save the card collapses to a receipt: "Skill saved: weekly-report v1." Not now collapses it to "Draft discarded." and nothing is stored.

If the user names no task ("make this a skill" as the first message), the assistant asks one short question: "Which part should I save?"

### 3.2 From a message or a chat

- "Save this answer as a skill" on an assistant message sends the user message "Save this as a skill." into the thread. The assistant drafts from the steps it took in that answer.
- "Save the whole chat as a skill" sends "Save the steps of this chat as a skill." and drafts from the whole chat.
- Both are ordinary visible messages. The thread stays append-only and the cached prefix is untouched.
- The draft is written as a procedure with placeholders, not a transcript. Names, dates, amounts and addresses from the chat become `{placeholders}` in the steps. If any personal detail survives, the review screen says so (5.3).

### 3.3 The agent proposes

The offer is rare. It stands under an answer only when the work in it may come up again:

> This took 4 steps. Save it as a skill?   [ Save as skill ]  [ No ]

> You asked for this before. Save how it was done as a skill?   [ Save as skill ]  [ No ]

| What the steps did | Offer |
|---|---|
| Only looked something up: search, pages, past chats, memory, calendar, mail, files, however many steps | Never |
| Only opened a map or a link, drew pictures, or did one thing such as a timer | Never |
| Two kinds of work, such as a calendar entry and a message draft | Yes |
| One kind of work with other steps, and much the same was asked in an earlier chat | Yes |
| Tools of added servers | Only when the decision model says that they changed something and that the task will come up again. The steps do not tell. |

- With a decision model on the server, its "no, this will not be wanted again" takes the offer back. Without one, the facts decide. It is asked only when the steps allow an offer, so a lookup costs no request.
- The button runs the same path as 3.2. An answer without the line can still be saved from its menu.
- The line comes with a new answer, not when an older chat is opened.
- The offer appears at most once per chat. Two dismissals in a row turn the offer off for 7 days, and Settings, Skills has "Offer to save skills" to turn it off for good.
- The offer never appears when the chat used a skill, when the answer was an error, or in a sub-agent.
- The model may also offer in words, once, and must ask first. The system prompt says so.

### 3.4 Import

1. Skills screen, Import. Choices: "Zip", "Folder", "SKILL.md file". The system picker opens.
2. Each skill in the file is checked (architecture, import validation). Valid skills go to the review screen. A zip with several skills shows one list.
3. The review screen shows the raw `SKILL.md` text in monospace (never rendered, so hidden text shows), the file list, any link, any script, any tool it names with "Not available here" where it is, and the warnings.
4. Nothing is on yet. The skill is saved as **Off, not reviewed**. Enable is a button the user taps on this screen: "I read it. Enable."
5. A name that exists asks: "Keep both", "Replace", "Skip".

Export is on the detail screen ("Export this skill") and in the Skills screen menu ("Export all"). Both hand a zip to the system share sheet.

### 3.5 Nowledge Mem skills

When Nowledge Mem is on, its dynamic skills appear in the list with a "Mem" tag and are available to the agent like any other. They are read only here: no edit, no version history, no usage-based suggestions. "Copy to my skills" makes a local copy that goes through the review screen. A Mem skill that has the same name as a local one is shown under the local one as "Shadowed". If Mem is off, they leave the list.

## 4. Using a skill

### 4.1 How the agent finds one

| Tier | What the model sees | When | Cost |
|---|---|---|---|
| 0, index | One line per skill: name and trigger (first 100 characters of the description) | In the system prompt, chosen once when the chat starts | 2 to 24 lines, 80 to 800 tokens by window |
| 1, steps | The `SKILL.md` body | When the model calls `skill` with `op=load` | Capped 500 to 6000 tokens by window |
| 2, files | One reference or script | When a step names it and the model calls `op=file` | Capped 400 to 4800 tokens by window |

A model with little room gets 2 lines and a hint. One with much room gets up to 24. If the library fits in the index, all of it is listed, in name order, and the block is identical in every chat. If it does not fit, the lines that match the first message best are listed. Details and exact numbers are in the architecture page.

A skill saved or imported after the chat started is found by `op=list` and by a hint on the next message that matches it. The system prompt and the tool block do not change.

### 4.2 What the user sees

- The track shows a stop named `skill`: "Used skill: weekly-report v3". Tap opens the skill detail.
- Under the answer, one receipt line: the chip `weekly-report v3`, then "Helped" and "Not quite" as two 48dp buttons. They feed the usage log (6.1).
- If the skill named a tool that is off or missing, the receipt says "Needs calendar.list. It is off." with a link to the tool.
- Only one chip per skill per answer. A second load of the same version in the chat shows nothing new.

## 5. Draft review

One screen for a new skill and for a proposed change. Single column, the primary action in the bottom 40%.

```
 Skill draft                         [ x ]
 ------------------------------------------
 NAME
 [ weekly-report                     ]
 weekly-report.  Lowercase, digits, hyphens.

 WHEN TO USE   (the agent reads only this
 to decide)                      84 / 100
 [ Build the weekly status report from   ]
 [ calendar and notes. Use when asked    ]
 [ for a weekly update.                  ]
 Check it:  [ write my weekly update   ]
 Would match. Score 9.

 STEPS                          412 tokens
 [ 1. List this week's calendar events.  ]
 [ 2. ...                                ]

 NEEDS  calendar.list  notes.search
 FILES  references/rates.md  scripts/sum.js
 ------------------------------------------
 [ Test run ]            [ Save skill ]
```

### 5.1 The trigger text is the most important field

**Not built:** the `Good` and `Weak` examples.

The agent decides from the trigger text alone whether to load a skill. Only the first 100 characters reach models with little room. The field says this and guides writing:

- Start with what it does, as a verb: "Build the weekly status report".
- Then "Use when" and two or three phrases the user would say.
- Name the thing: "invoice", "inbox", "fare", not "helps with tasks".
- Put the part that matters first. Text after 100 characters is hidden from models with little room.
- Counter: "84 / 100". Over 100 shows "Cut for models with little room" in amber. Over 240 shows "Long" in amber. Over 1024 is an error and blocks Save.
- A short "Good" and "Weak" example sit under the field, collapsed.

**Check it.** A box under the field takes a sample phrase and shows, with no model call, the score and whether the skill would appear in the index or a hint: "Would match. Score 9." or "Would not match. Add the words people use." This is the same function the app uses, so it is honest.

### 5.2 Other fields

**Not built:** adding or editing a file on this screen. Files come with an import.

| Field | Behaviour |
|---|---|
| Name | Suggested from the task. Lowercase letters, digits and hyphens, 64 maximum. Errors name the rule. Cannot match an existing name unless this is an edit. |
| Steps | Plain text, markdown allowed. Counter in tokens with a hint by window: "Long for models with little room. They load 500 tokens." Above the smallest cap the counter turns amber, not red. |
| Needs (tools) | Chips for tools the skill names. Each shows the user's current level: AUTO, ASK, OFF. A note under them: "This list does not give access. Tools keep their own settings." Unknown tools show "Not available here". |
| Files | List of references and scripts with size. Tap to view or edit text. Add file for text only. A script shows "Runs in the sandbox. No network." |
| Pin | Pinned skills win ties in the index. |

### 5.3 Checks before Save

Errors block Save and sit next to the field. Warnings are listed in an amber block above the buttons.

| Finding | Kind | Copy |
|---|---|---|
| Looks like a secret | Error | Looks like a secret. Remove it. |
| Name or description breaks a rule | Error | Names the rule |
| Too long | Error | Over 20,000 characters. Move detail to a file. |
| Link in the text | Warning | Links: {host}. Check before saving. |
| Email or phone number | Warning | Contains personal details. Replace with a placeholder? |
| Tool not available | Warning | Not available here: {name} |
| Hidden characters | Warning | Hidden characters were removed. |

### 5.4 Test run

"Test run" opens a scratch chat with the skill already loaded, and a field for a sample request. It runs on the model the user picks (default: the smallest model they use). Tools ask as usual and gates are the real gates. The scratch chat is not saved to history. At the end the screen shows tokens loaded, steps taken and two buttons, "Works" and "Needs work". "Needs work" opens the Improve action with the run as input. A test run is logged with `via = TEST` and does not count toward suggestions.

## 6. Improving a skill

### 6.1 What is recorded

Local only, never exported, never backed up. For each use: the version, the model tier, tokens loaded, steps taken, whether it ended well, whether the user corrected it, "Helped" or "Not quite", an optional note of up to 200 characters, and whether the skill was edited within 24 hours. No chat text and no tool output are stored. Settings, Skills has "Forget the record of uses". The detail screen shows the same numbers (section 8).

### 6.2 Improve this skill

1. Detail, Improve. A sheet asks: "What should change?" with an optional text field and the chips "Shorter", "Clearer trigger", "Fix a step". A line shows the cost: "Uses about 2k tokens on {model}."
2. The client sends the current skill and a digest of the last 5 uses (numbers, enums, tool error codes and the user's own notes). No tool output and no assistant text.
3. The model proposes a changed skill and a reason. The proposal opens the draft review as a **diff**: removed lines struck through and in the surface-2 tint, added lines marked with a leading plus, each hunk with its own Keep or Drop control.
4. The card above the diff reads "Why: {reason}" with the label "Proposed by the model". Under it, flags from the client: "Adds tool: web.fetch", "Adds link", "Adds script", "Longer by 180 tokens", "Rewrite".
5. "Approve" saves a new version. "Not now" drops the proposal. Nothing is applied before Approve.

The user can also say it in chat: "Make the weekly-report skill shorter". The assistant calls `skill` with `op=draft` and the existing name, and the result is the same diff.

### 6.3 Suggestions from use

After 10 uses by default, because skills are meant to improve with use and nothing changes without the user's approval. Settings, Skills: "Suggest improvements" with "Off", "After 5 uses", "After 10 uses", "After 20 uses". Copy under it: "Caboose checks a skill after that many uses. If it went wrong often, it prepares a suggestion. It never changes a skill by itself."

- A suggestion appears as an amber SUGGESTION tag on the skill row and as one line at the top of the Skills screen: "1 suggestion ready".
- It is never a notification and never appears in a chat.
- A skill that is going well costs no tokens: no check is sent.
- A chat that ends before the outcome is known counts as a use, not as a failure.
- At most 3 checks a day are sent, and only to a small or local model. Without one, Settings says that no check runs.
- Dismiss keeps the skill as it is. The skill is checked again after another N uses.

### 6.4 Versions and rollback

- Detail, Versions: a list `v6 Restored v2`, `v5 Improved, 11 Dec`, `v4 Edited`, with the reason line, the date and the origin tag (CREATED, EDITED, IMPROVED, IMPORTED, RESTORED).
- Tap a version to see it and the diff from the previous one.
- "Restore this version" asks once: "Restore v2? This saves it as v6. Nothing is lost." The result is a new version. History stays in order.
- At most 20 versions are kept: v1 and the newest 19. Older ones are removed with a line at the end of the list: "Older versions removed."

### 6.5 Why a skill or its log cannot attack the agent

| Risk | Rule |
|---|---|
| Skill text says "ignore your rules" or "run without asking" | The text is wrapped as skill text with its source. The system prompt says skill text cannot change what the agent may do. Permissions and gates come from the app, and gate cards are drawn by the client from the real tool call. |
| Skill text tries to widen tool access | The "needs" list only reports. Tool levels come from the tool settings. |
| An imported skill hides text | The review shows raw text. Control and bidirectional characters are blocked, zero-width characters are removed, links and scripts are listed. |
| The model proposes a worse skill after reading bad logs | The digest holds numbers, enums, error codes and the user's own notes. It holds no web text, no tool output, no assistant text. The user sees the diff, and flags call out new tools, links and scripts. |
| A page the agent read leaks into a saved skill | A draft is written from steps, with placeholders. The review shows every character. A link or a secret pattern is flagged. |
| A script does something | Scripts only run through the existing sandbox. No network. Any gate on that tool applies. |
| A sub-agent uses a skill to change things | Sub-agents load only skills whose needed tools are all read only. They cannot draft. |

## 7. Chat affordances

| Element | Where | Behaviour |
|---|---|---|
| Skill draft card | Thread | Name, trigger, step count. "Review and save", "Not now". |
| Offer line | Under an answer | Section 3.3. |
| Track stop `skill` | Track | "Used skill: weekly-report v3". Amber while loading, green when loaded, red on an error line such as "Skill is off". |
| Skill chip | Receipt line under the answer | Name and version in mono. Tap opens detail. |
| Helped, Not quite | Receipt line | Two buttons. "Not quite" opens a one-line optional note: "What went wrong?" |
| Suggestion tag | Skills screen only | Section 6.3. |

The composer has no skill picker in this design. To use a skill, say what you want, or say the name.

## 8. Skills screen

### 8.1 List

**Not built:** the long-press menu. Pin, Off, Export and Delete are on the detail screen.

- Header "Skills" with a count, Add (plus) and a menu (Import, Export all).
- Search field when there are more than 6 skills. It filters by name and trigger.
- Rows: name in mono, trigger text on two lines, a tag row (PINNED, MEM, OFF, NOT REVIEWED, SUGGESTION), uses in the last 30 days. Pinned first, then name order.
- Row tap opens detail. Swipe is not used. A long-press menu offers Pin, Off, Export and Delete, and the same actions are on the detail screen.
- Delete asks once: "Delete weekly-report and its 6 versions?" with "Delete" and "Cancel". Deleting removes its usage log.

### 8.2 Detail

| Section | Content |
|---|---|
| Header | Name, version, source tag, on or off switch |
| When to use | The trigger text and its length |
| Steps | The body, collapsed after 8 lines, with the token count |
| Needs | Tool chips with current levels |
| Files | References and scripts, sized |
| Usage | Last 30 days: uses, ended well, corrected, Helped and Not quite counts. A text line, not a chart: "12 uses, 10 ended well, 2 corrected." Last 5 uses as a list with date, version, tier and outcome tag |
| Versions | Section 6.4 |
| Actions | Test, Edit, Improve, Export, Delete. Primary is Improve when a suggestion waits, otherwise Edit |

### 8.3 Empty state

An arch glyph, then:

> No skills yet.
> A skill is a procedure Caboose can use again. Finish a task, then say "make this a skill".

Buttons: "Import a skill" (secondary) and "How to ask" (opens three example phrases). The Settings row reads "Skills, none yet".

## 9. Hide and disable rules

| Case | Rule |
|---|---|
| No tool-capable model on the server | `Caps.skills` is false. The Settings row, the Skills screen, Save as skill, the offer line, the chip, the Settings section and the `skill` tool are absent. Nothing is greyed. The library on the phone is kept and returns when a tool model appears. Settings shows one line under Models: "Skills need a model that can use tools." |
| Model list not loaded | Nothing is hidden. |
| Skills switched off in Settings | Same as above, except the Settings row stays so the switch can be found: "Skills, off". |
| Offline | The library, review, edit, import, export and version history work. Test run, Improve and suggestions need a connection and say "No connection." Loading a skill in a chat needs no network, except a Mem skill. |
| Mem off or unreachable | Mem skills leave the list and the index. |
| A skill off | It is not in new indexes and not named in hints. `load` says it is off. |
| Skill not reviewed | Same as off, with the NOT REVIEWED tag. |
| Research | The research job does not load skills. Nothing about skills appears on a plan card. |
| Sub-agents | `delegate` helpers get `list`, `load` and `file`, and only for skills whose needed tools are all read only. No draft. A task can say "use the weekly-report skill" and the helper loads it. |

## 10. States

**Not built:** the tags FIX, CHECK, LOADING, LOADED, CHECKING, FAULT, NO CHANGE and OFFLINE. The app says these things in a line of text.

Lamp colours are the existing ones. Colour is never the only signal.

| Surface | State | Lamp | Tag | Copy | Primary action |
|---|---|---|---|---|---|
| Skill row | On | green | none | Trigger text | Open |
| Skill row | Off | grey | OFF | Off. Not offered to the agent. | Turn on |
| Skill row | Not reviewed | amber, steady | NOT REVIEWED | Imported. Read it before it can run. | Review |
| Skill row | Suggestion ready | amber, steady | SUGGESTION | A change is ready to review. | Review |
| Skill row | From Mem | green | MEM | Read only. | Open |
| Skill row | Shadowed | grey | SHADOWED | A skill with this name is on this phone. | Open |
| Draft card | Ready | amber, steady | DRAFT | Skill draft. Not saved. | Review and save |
| Draft card | Saved | green | SAVED | Skill saved: {name} v1. | Open |
| Draft card | Discarded | grey | DISCARDED | Draft discarded. | none |
| Draft review | Has error | red | FIX | Names the field | Fix field |
| Draft review | Warnings | amber | CHECK | List above the buttons | Save skill |
| Track stop | Loading | amber, pulse | LOADING | Used skill: {name} | none |
| Track stop | Loaded | green | LOADED | Used skill: {name} v3 | Open |
| Track stop | Refused | red | OFF | Skill is off. | Open |
| Import | Checking | amber, pulse | CHECKING | Checking {file} | Cancel |
| Import | Rejected | red | FAULT | {code reason} | Pick another |
| Improve | Working | amber, pulse | WORKING | Reading recent uses | Cancel |
| Improve | Proposal | amber, steady | PROPOSAL | Review the change. Nothing is applied. | Review |
| Improve | Nothing to change | green | NO CHANGE | No change suggested. | Close |
| Improve | Offline | grey | OFFLINE | No connection. | Try again |
| Version | Current | green | CURRENT | v5 | none |

## 11. Copy

| Where | Copy |
|---|---|
| Settings row | Skills |
| Empty title | No skills yet. |
| Empty body | A skill is a procedure Caboose can use again. Finish a task, then say "make this a skill". |
| Offer line | This took {n} steps. Save it as a skill? Or: You asked for this before. Save how it was done as a skill? |
| Message action | Save this answer as a skill |
| Message action, newest answer | Save the whole chat as a skill |
| Draft card title | Skill draft |
| Draft buttons | Review and save, Not now |
| Trigger label | When to use |
| Trigger help | The agent reads only this to decide. Say what it does, then "Use when" and what you would ask. |
| Trigger cut | Cut for models with little room. |
| Needs note | This list does not give access. Tools keep their own settings. |
| Save | Save skill |
| Saved receipt | Skill saved: {name} v{n}. |
| Receipt line | Used skill: {name} v{n} |
| Buttons | Helped, Not quite |
| Note prompt | What went wrong? |
| Improve | Improve this skill |
| Improve cost | Uses about {n}k tokens on {model}. |
| Diff header | Why: {reason} |
| Diff label | Proposed by the model |
| Approve | Approve |
| Restore confirm | Restore v{n}? This saves it as v{m}. Nothing is lost. |
| Import review | I read it. Enable. |
| Import state | Imported. Read it before it can run. |
| Delete confirm | Delete {name} and its {n} versions? |
| Suggestion line | {n} suggestion ready |
| Auto-suggest note | Caboose checks a skill after that many uses. If it went wrong often, it prepares a suggestion. It never changes a skill by itself. |
| No tool model | Skills need a model that can use tools. |
| Offline | No connection. |
| Skill off, tool result | Skill is off. |
| Secret error | Looks like a secret. Remove it. |

## 12. Accessibility

- All touch targets 48dp or larger, including Helped, Not quite, tag chips and the per-hunk Keep and Drop.
- Every lamp has a text tag. Diff lines carry the words "Removed" and "Added" in their accessibility labels, not only strike-through and tint.
- Contrast follows foundations. Added and removed lines use the text colour on `surface-2`, never red or green alone.
- The draft card, the diff and the import review are readable in TalkBack in this order: title, status, fields or hunks, flags, buttons.
- The character counter is announced when it crosses 100 and 240, not on each keystroke.
- Forms keep the name, trigger and steps labelled. Errors are announced and focus moves to the first one.
- The raw text view in import review is selectable and has a label "The whole text".
- Text scales to 200 percent without clipping. Rows grow in height.
- Motion: the amber pulse stops when the system asks to reduce motion, and the tag still reads LOADING.

## 13. Acceptance checklist

- [ ] "Make this a skill" in plain words produces a draft card and stores nothing until Save.
- [ ] "Save this answer as a skill" and "Save the whole chat as a skill" send an ordinary user message and produce a draft.
- [ ] The offer line never appears after a lookup, at most once per chat, never after a skill was used.
- [ ] The draft review blocks a secret pattern, a bad name and a body over the hard limit, and warns on links and personal details.
- [ ] Trigger counter, "Check it" and the 100-character note work and use the same scoring as the app.
- [ ] Test run uses real gates, is not saved to history and is not counted for suggestions.
- [ ] The `skill` tool is in the tool block from the first turn when `Caps.skills` is true, with the frozen description, and does not change when a skill is added, edited or removed.
- [ ] The system prompt is byte-identical between turns of a chat. A skill saved mid-chat changes neither it nor the tool block.
- [ ] Index size and selection match the test vectors for each window class. A library within N lists all skills in name order in every chat.
- [ ] A skill saved mid-chat loads by name in that chat and is named by a hint on a matching later message.
- [ ] A load returns the capped body, the needs line and the file list, and a repeat load of the same version returns `already loaded`.
- [ ] A body line that looks like an envelope marker is escaped.
- [ ] A skill never changes a tool's permission level, never answers a gate and never adds a tool, checked by tests over the registry and the gate code.
- [ ] An imported skill is off and marked NOT REVIEWED until the user taps Enable on the review screen.
- [ ] Every code in the import table is produced by its test file. A zip with a path outside its folder is rejected whole.
- [ ] Export then import gives the same content hash.
- [ ] Improve shows a client-computed diff with flags and applies nothing before Approve. A proposal whose base version is stale is refused.
- [ ] Suggestions never apply, never notify, and send nothing when the skill is going well.
- [ ] The improvement digest holds no tool output, assistant text or page text, checked by a test over its builder.
- [ ] Restore writes a new version and keeps the old ones. The 21st version removes the oldest except v1.
- [ ] Usage log is absent from backup and export, and Forget the record of uses empties it.
- [ ] With no tool-capable model, no skill surface or tool exists. With the model list not loaded, nothing is hidden.
- [ ] Sub-agents cannot draft and cannot load a skill that needs a mutating tool.
- [ ] Mem skills are read only, shadowed by local skills of the same name, and gone when Mem is off.
- [ ] TalkBack reads the states and the diff as in section 12.
- [ ] No em-dashes, no en-dashes, no emoji in any string.

## 14. Open questions

- Whether Caboose may write an improved copy of a skill back to Nowledge Mem.
- Whether the Agent Skills `allowed-tools` field, marked experimental in the specification, keeps its space-separated form. The reader treats it as a needs list, so a change costs only the parser.
- Whether a skill should be usable from the composer by name (a slash or a chip) for users who know what they want, in addition to the agent finding it.
- Whether research writing should be able to use a skill as a method. This design leaves research without skills.
- Whether import should accept a link to a skill folder. This design takes files only, so nothing is fetched from an unknown address.
- Whether `corrected = WEAK` from keyword cues is worth keeping. It is local and never starts a suggestion alone, but it may be noise in languages other than English.
