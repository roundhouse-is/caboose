---
type: Guide
title: Skills
description: Save a procedure, test it, improve it by hand or from use, and read skills from Nowledge Mem.
status: draft
tags: [skills, agent]
---

# Skills

A skill is a saved procedure the assistant loads when a request fits. Skills are in **Settings**, under **More**, then **Skills**. On Android the switches (use skills, offer to save, suggest improvements) are under **Skill settings** at the end of the list. Design: [Skills](../design/skills.md). Contract: [Skills architecture](../architecture/skills.md).

## Make one

Finish a task and say "make this a skill", or open **More** under an answer and tap **Save this answer as a skill**. A draft card appears. Nothing is stored until you review it and tap **Save skill**.

Now and then Caboose asks by itself, when an answer did several things for you or you asked for much the same before. It does not ask after looking something up.

## Set up from a link

Send a link to a page and ask to be set up from it, in any words: "Set me up as my personal shopper by reading korbwerk.example/skill.md". Caboose reads the page and shows one card under its answer with what the page offers: a skill, a service, or both.

| On the card | What happens |
|---|---|
| **Set up** (or **Add skill**) | The service is added as under Tools, Services. The skill is saved off, with the files the page links in its folder |
| **Not now** | Nothing is added |
| **Read it** | Opens the skill's review. It runs only after **I read it. Enable.** |
| **Undo** | Takes both away again |

A skill from a page is never on before you read it, also in auto mode. In auto mode the service is added at once and the card shows what was done, with **Undo**. A service that this version of Caboose cannot use yet is not offered; the card says so. Caboose never runs install commands from a page. Design: [Set up from a link](../design/set-up-from-link.md).

## Test one

**Test** on a skill, or **Test run** on a draft, opens a scratch chat with the steps already loaded.

| Thing | In a test run |
|---|---|
| Model | Your chat model by default. Tap it to pick another before the first run. |
| Tools | They act for real and ask as usual. A calendar entry made in a test is a real entry. |
| The chat | Not kept. It is gone when you leave the screen. |
| At the end | Tokens loaded and steps taken, then **Works** or **Needs work**. Needs work opens Improve. |

## Put one on the home screen

**Add to home screen** on a skill puts its icon there, with its name. A tap opens a new chat that starts with the skill loaded. You type the first message, and nothing is sent before that. The skill holds for the whole chat.

| When | A tap |
|---|---|
| The skill is switched off, or not read yet | Opens its page, where you can switch it on |
| The skill was deleted | Says so. The icon turns grey, and only you can take it away |
| Setup is not finished | Waits until it is |

The button is missing when the skill is off, and on home screens that take no icons from apps. A [temporary chat](temporary-chat.md) uses no skills.

## Improve one

| Way | What happens |
|---|---|
| Ask in a chat | Say "make the weekly-report skill shorter". The assistant proposes a change. |
| **Improve** on the skill | Say what should change, or leave it blank. |
| From use | Settings, Skills, **Suggest improvements**: Off, or after 5, 10 or 20 uses. After 10 uses by default. |

Every way ends in the same review: the old and new lines, with Keep or Drop for each change. Nothing changes until **Approve**, and **Restore** under Versions brings back an older version.

A suggestion from use is prepared when at least 30 percent of the counted uses failed, were stopped or were marked **Not quite**. It shows as a line and a tag on the Skills screen and on its row in Settings, never as a notification or in a chat. Only numbers, your own notes on **Not quite** and the skill itself are sent to the model. **Not now** drops it, and the count starts again.

## Skills from Nowledge Mem

With Nowledge Mem on, its active skills are listed with a MEM tag and the assistant can load them. They are read only here and keep no usage. **Copy to my skills** makes a copy on this phone, which you review before it can run. A skill on the phone with the same name is used instead, and the Mem one shows as SHADOWED. If Mem is off or does not answer, its skills leave the list.

## What is recorded

For each use: the version, tokens, steps, how it ended, your vote and your note. No chat text. It stays on the phone, is not in backups, and **Forget the record of uses** in Settings empties it. Nothing from a [temporary chat](temporary-chat.md) is recorded, and skills are not used there.

## On iPhone

Skills are in Settings, under More. They are the same files, so a skill that you share from one phone opens on the other, and a backup carries them with their versions.

| Thing | On iPhone |
|---|---|
| Make one | Say "make this a skill", or tap **More** under the newest answer and **Save this as a skill**. **Read and save** on the card shows the whole text, which you can change first. |
| Write or open one | **Write a skill** and **Open a skill file** in Skills. A file is a zip or a `SKILL.md`. What came from a file is off until you tap **I read it. Enable.** |
| A name that is taken | **Replace it** keeps the old text under Versions. **Keep both** gives the new one another name. |
| Change one | Ask in a chat, then **See the change** shows the old and new lines. Switch off what you do not want and save. Or tap **Edit**. |
| Go back | Tap an older one under **Versions**. |
| From Nowledge Mem | Listed under **From Nowledge Mem**, read only. **Copy to my skills** makes one of your own, which is off until you have read it. |
| Use none | Set **Use skills** to Off in **What Caboose may do**. Your skills stay. |

Scripts in a skill stay in it and are read, but the iPhone does not run them. There is no test run, no record of uses with suggestions from it and no icon on the home screen. Caboose does not ask by itself whether to save a skill, but the chat model can offer it.
