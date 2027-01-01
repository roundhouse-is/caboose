---
type: Architecture
title: Storage
description: What is stored on the phone, how secrets are sealed, and the backup file format.
status: stable
tags: [storage, security, backup]
---

# Storage

Everything lives on the phone. There is no server component.

| Data | Where | Notes |
|---|---|---|
| chats, messages, memory, automations, MCP servers, files | Room database `caboose.db` | schema version 51. What [About me](../design/about-me.md) shows is the table `memories` |
| what each question, document, attached file and memory is about, as numbers | the same database, table `meanings` | Only with an embedding model on the server. Deleted with its message, document or memory by a foreign key. Not in a backup. See [finding past chats](past-chats.md#by-meaning) |
| runs of each schedule | the same database, table `automation_runs` | the last 20 of each; deleted with the schedule by a foreign key |
| plain [reminders](scheduling.md#plain-reminders) | the same database, table `reminders` | Words and a time. Deleted with Done. In a backup |
| [standing watches](watching.md) | the same database, tables `watches`, `watch_sources` and `watch_events` | Config, URLs, compact hashes and short verified quotes (no raw HTML). Local `section_hashes_json` (`<=64 KB`) stays out of backups. On iPhone matching SwiftData/store records |
| [folders](folders.md) | the same database, tables `folders`, `folder_mails`, `folder_entries`, `folder_files` and `folder_filed`. Papers in `files/folders/` | The words of the mails, the PDF files, pictures and passes in them, and the papers that the person put in. Deleted with the folder. Only in a locked backup, without the files that mails came with. After a yes for a folder, [readable copies](folders.md#filed-in-the-drive) go to the person's Google Drive or the folder for backups. On iPhone the model `Folder` in the store of the chats, in a locked backup too |
| [payees and paid bills](bills.md#what-is-kept) | the same database, table `bills` | Never sent to a server. Deleted in Library. Only in a locked backup |
| what tools said in a turn, and the tail of its message | the same database, table `turn_log` | Deleted with its message by a foreign key. Not in a backup or a shared chat. See [context engine](context-engine.md#what-tools-said-stays-in-the-chat) |
| [documents the model wrote](written-documents.md) | the same database, tables `documents` and `document_versions` | The last 10 versions as whole texts. Deleted with their chat. In a backup with their chat |
| the steps under an answer | column `toolJson` of `messages` | Name, arguments, time and the first 400 characters of each result, by [the rules of what is kept](context-engine.md#what-is-not-kept). In a backup with their message |
| the unsent message of each chat | `no_backup/drafts/<chat id>/`, and `new/` for the chat that has not begun | `ui/Drafts.kt`. The words, a copy of each photo, the text of each file and long paste, and the PDF of a scan. Written 0.4 seconds after the last change, and deleted when the message is sent or emptied, or with its chat. Not in a backup. Never written for a temporary chat. On iPhone, `drafts/<chat id>/` beside `caboose.store` (excluded from backup), `folder-<id>/` for an unsent folder question, and `new/` for a new chat, in `Data/Drafts.swift` |
| messages waiting for the gateway | the same database, table `send_queue` | deleted with their chat by a foreign key, so a restore also clears them; not in a backup |
| how far a run of the timetable got | the same database, table `work_steps` | deleted when the run has ended, after 7 days at the latest; not in a backup. See [scheduling](scheduling.md#a-run-that-android-stops) |
| skills, their versions and files, usage log, proposals, Mem name cache | the same database, tables `skill*` | no destructive fallback: a missing migration fails loudly, because these rows hold what the user wrote |
| generated images and saved files | `files/media/` | listed in Library under Files |
| photos of a message | `files/media/up_*.jpg` | `vision/Photo.kt` turns the pixels upright, limits the long edge to 1280 and writes a new JPEG, so no EXIF is kept. Before 12 December 2026 the pixels were stored as they came and EXIF was lost, so a photo may lie on its side with nothing to tell. `Photo.turn` turns one on request. The preview in the composer uses the same decoder |
| [letters](letters.md#what-is-kept) and their words | `files/media/letter_*` | Named by the card in the chat and deleted with it. On iPhone one PDF and one file of words among the pictures of the chats |
| words of attached [documents](documents.md) | `files/media/doc-*.txt` | named by the message they came with, listed in Library. A scan has its `doc-*.pdf` beside it while pages are unread |
| settings | app preferences | not copied by Android auto-backup (`allowBackup` is off); `suggestionsOn` and `suggestionLedger` travel in backups so restored phones do not re-offer kinds |
| keys of [model servers](model-servers.md), backup passphrase | app preferences, sealed | AES-256-GCM under a non-exportable Android Keystore key |
| Google Drive sign-in, and an upload that was begun | preferences `drive_auth`, sealed | Same key. Never in a backup; see [Drive backup](drive-backup.md) |
| a packed backup on its way | `no_backup/backup/` | deleted when it arrived, or when its upload cannot go on |
| static key of an MCP server | the `token` column of its row, sealed | Same key. Opened only to call the server and to write an encrypted backup |
| Mem sync cursors and per-chat opt-outs | preferences `mem_sync` | ids, counts, times and the Mem address, no text; see [Nowledge Mem source](memory-source.md) |
| a [temporary chat](temporary-chat.md) | memory, and `cache/temp/` for its files | never in `caboose.db`, Library or a backup; removed when the chat closes |

## Sealed secrets

`Sealer` seals a short secret as base64 of IV, ciphertext and tag. Every seal uses a fresh IV. `Vault` supplies the Keystore key. `Settings.toString` prints neither secret, so a log line or crash report cannot leak them through a data class.

Opening a secret has three answers on both phones (`Opened` on Android, `Keychain.Found` on iPhone):

| Answer | When | What the app does |
|---|---|---|
| the text | it opened | uses it |
| not now | the Keystore did not answer, or the iPhone was not unlocked since it started | Keeps what is stored and writes nothing over it. It is never shown as signed out, and no request goes out without the key. The app looks again when it comes to the front and before the next use |
| gone | another key sealed it, the record is damaged, or there is no Keychain item | Asks the person for it again. A new key replaces the old record |

`Kept` in `data/Kept.kt` holds a secret of the settings with its sealed text, so a change of another setting writes the same text back. A key that the person enters or removes always wins. While the logins of the search services do not open, each change, a removal too, is sealed on a line of its own and joined to the others when they open. When the Keystore does not take a new secret on Android, `NotStored` tells the person to try again, and the old one stays. No backup is made while its passphrase, or a key that belongs in it, does not open.

A service may drop the old token when it gives a new one. A renewed sign-in that the key store does not take therefore counts from memory and is written again before each use and when the app comes to the front, until it is taken or the app ends (`Late` on Android, `Secrets.renew` on iPhone). The key behind `Vault` is looked for and made by one caller at a time, because a second new key would replace the first.

An answer that says nothing about the secret is asked for once more at once. A connected service that never had a key or a sign-in does not depend on the key store: its entry says so (`sealed` in `connections.json` on iPhone, no record in `mcp_auth` on Android). When the secret of a service does not open for a message, `ServerTools` keeps no empty list for the chat and does not wait before it asks again. The end of that message tells the model which service it cannot use and why, and the next message looks again.

The kept messages of Reply help on Android follow the same rule: `ChatVault` makes a change that arrives meanwhile again on top of the old ones as soon as they open.

## Files of a chat

The database says which files are in use: images, takes, clips and the text of documents named by a message or a waiting message, photos of a waiting message, and entries of the `files` table. `data/ChatFiles.kt` compares them by file name, because a restore can put another folder in front.

| When | What is deleted |
|---|---|
| A chat is deleted | Its messages, waiting messages, research jobs and the note of which tools it was given, then each of its files that nothing else names. A running turn is stopped first |
| A message is deleted | What tools said in the turn it began, its research job, and its files that nothing else names |
| Something is deleted in Library | The file, also when a document shows it, and its place in the message. See [deleting](written-documents.md#deleting) |
| The app starts | Messages whose chat is gone, and files in `files/media/` and `cache/audio/` that nothing names and that are more than a day old |
| A backup is made | Nothing, but messages of a deleted chat and files that nothing names are left out |

## Files table

`files` holds anything saved that is not a chat image: path, name, type, size, source and time. Library lists these beside generated images. Nothing writes to it, and only an old backup may have some. They belong to no chat, so there is none to open.

## Schedule runs

`automation_runs` holds one row for each scheduled run that ended: time, outcome, the first 600 characters of the result or the error, and the id of the chat it wrote. `RunDao.record` adds a row and drops the oldest past 20 in one transaction. The link is checked when the list is read, so a run whose chat was deleted has none. `MIGRATION_5_6` creates the table and copies the one last run each schedule had. `automations` still keeps its last result for the board.

## Automatic backups

`BackupPlan` (`data/BackupPlan.kt`) holds the rules. `backupEvery` is blank for somebody who never chose, and then a place for backups is enough for a weekly one. Versions before this wrote `backupFreq = off` for everybody. It counts as a choice only where there is or was a place, because the choice was not shown without one.

| Case | What happens |
|---|---|
| Locked, and no passphrase was ever set | Nothing is planned. Settings asks for the passphrase, and setting it plans the first one |
| Locked, and the passphrase is gone after backups that worked | The backup is tried, refused by `Backup.requireKey` and reported. It is never written without its lock |
| A new place or a new passphrase after a fault | Planned anew, so the next one does not wait for the old day |
| A fault that says what to do | Not tried again until the next day it is due. Other faults are tried three times, see [Drive backup](drive-backup.md) for Drive |

`backupFailedAt` keeps the first failure since the last good backup, and `backupFault` why the last one failed. `Backup.saved` clears both.

## Backup file

Format `CBK2`: a header of counts, then the sealed data. The header is plain JSON (time, counts, media size, device name) and is bound to the sealed part as authenticated data, so an edited header makes the file refuse to open. The sealed part is a zip of `backup.json` and `media/`, under AES-256-GCM with a key from PBKDF2-SHA256 (210000 rounds) over the passphrase or the 64-character key. The file is written and read as a stream, because one with images can be larger than the memory an app gets. Android's AES-GCM keeps the whole text in memory, so `GcmStream` takes counter mode from the platform and works out the GHASH tag itself; the bytes are the same. To open a file, the tag over all of it is checked first. Then the zip is read to its end and its images are put aside, and only after that is anything on the phone replaced. A backup made with encryption off is a zip with `header.json` first. Older `CBK1` files still open; their counts show after unlock. `backup.json` carries `skill`, `skill_version` and `skill_file`; a backup from before skills existed leaves the library alone on restore. It also carries the schedule runs; from a backup made before they were kept, each schedule's last run becomes its only one. `documents` and `documentVersions` carry the documents of the chats in the file, with their ids, because the cards in the chats name them. The pictures they show count as files of the chat. From a file without them none come back. The usage log, proposals and Mem cache are never written, and a restored skill whose text no longer matches what the user reviewed returns to off and unreviewed.

### On iPhone

The iPhone app writes and reads the same file. `BackupAcrossTest` and `BackupTests` open one file of each app, from `app/src/test/resources/backups/`.

| File | What it does |
|---|---|
| `Backup/BackupFile.swift` | The frame of `CBK2` and `CBK1`, the header, the passphrase rules |
| `Backup/Sealing.swift` | AES-256-GCM as a stream. The cipher is that of iOS, and the GHASH tag is worked out here as in `GcmStream`, because CryptoKit wants the whole text in memory. A test compares it with CryptoKit |
| `Backup/ZipStream.swift` | The zip as a stream. Files over 4 GB are refused in words |
| `Backup/BackupDoc.swift` | The records of `backup.json` in the fields of Android, and the way between the two ways to keep an entry |
| `Backup/BackupMake.swift`, `Backup/BackupRestore.swift` | From the phone to the file and back. All is read and checked before anything is replaced |
| `Backup/BackupPlan.swift` | When one is made by itself and what is said about it |
| `Backup/BackupPlace.swift` | The chosen folder: its bookmark, writing with the file coordinator, and the newest three |
| `Backup/BackupRun.swift` | The order of a run, what starts it, and what is kept after a fault. For Drive see [Drive backup](drive-backup.md#on-iphone) |

The passphrase is in the Keychain, for this device only and readable after the first unlock. The place, the times and a begun upload are in `backups.json` in the folder of the app, which no backup of the iPhone has. A locked backup can be read by the app after the first unlock, because it is made and sent while the iPhone is locked. An open one is written only while the iPhone is unlocked, with the complete protection of iOS.

| Part | What differs |
|---|---|
| Added fields | `app` is `iphone`, and `shots` of a message names the page pictures of its files. Android does not know them and reads on |
| Prompt | Never written and never taken over, because it names the phone. A restored chat gets a new one with its next message |
| Paths | The file name counts. Both apps look for it in their own media folder, so `Backup.here` on Android changes a path from another phone |
| Passphrase | Typed each time and never kept |
| [Cards of letters](letters.md#on-iphone) | The same fields, and `off` on a reminder that was deleted on Android. `reminders` has a row for each one that still comes |
| Tool levels | A tool that only opens a draft on Android but writes on iPhone asks first after a restore |
| Auto mode | Never in a backup |
