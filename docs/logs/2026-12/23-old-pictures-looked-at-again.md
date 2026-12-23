---
type: Log Entry
title: "Old pictures are looked at again"
description: "Old pictures kept as papers are looked at again in a background pass, one rule decides whether a picture's words and entries count everywhere, and a folder line with Undo restores the old paper kind."
tags: [log, folders, pictures, vision, android, iphone]
kind: Fix
status: stable
---

A picture that an older build kept as a paper is looked at again, so a photo of a chair whose stray signs became a fact of the folder no longer gives words or entries. Its words and entries stay in the store.

## Changes

| Area | What changed |
|---|---|
| One rule | `PictureLook.usesWords`/`keeps` and `PhotoLook.usesWords`/`keeps` decide what counts, with shared cases in `picture-count.json`; an older row with no kind counts as a paper, and an entry the person set, changed or confirmed always counts |
| Every reader | Folder state, page, paper viewer, menus, counts, model cards, search, tool, day lookup, reminders, health, bills, expenses, tidy and share go through the rule; `FolderWork.liveEntries` and the page entries are filtered |
| Old picture pass | `FolderFiles.relook` and `FolderWork.relookOld` look at at most three old paper pictures per background pass, only with a seeing model, skipping a locked health folder, a confirmed or changed entry and a picture that made a card, a reminder or a calendar event; unsure stays a paper, a refused file rests, a server away changes nothing, an ended app leaves its mark |
| Undo and kind | The folder line says "Some words on an older picture no longer count here." (or the count in the plural) with **Undo**; `photoBy` records `old` or `person`, travels in copies, moves, joined folders and a backup, and a person's kind is never changed by a look |
| Storage | Android `MIGRATION_43_44` adds `photoBy` to `folder_mails`; iPhone decodes it as an optional field; old rows and backups load with the empty default |
| Tests | `OldPictureTest`/`OldPictureTests` from the real store to the folder state, model card and search; shared `picture-count.json` in `PictureLookTest`/`PhotoLookTests`; `picture-backup.json` travels between phones |
| Docs | `docs/design/picture-look.md`, `docs/architecture/folders.md` and `docs/usage/folders.md` |
