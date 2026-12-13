---
type: Design
title: Backup to Google Drive
description: Sign in to Google once, back up to your own Drive by hand or on the schedule, and find the backup again on a new phone. Scope compared, sign-in, upload, what is kept and what goes wrong.
status: stable
tags: [design, backup, setup, privacy]
---

# Backup to Google Drive

The user signs in to Google once. After that a backup goes to their own Drive, by hand or on the schedule, and a new phone finds it during setup. The folder from the system picker stays as it is, for people who use it and for those without a Google account. What a backup holds and how it is locked do not change. How it is built: [Drive backup](../architecture/drive-backup.md). How it is used: [Backup and restore](../usage/backup-and-restore.md).

No Google library is added. The app talks to the Drive REST API over its own HTTP client.

## Which permission

Google offers two that are narrow enough. Both are marked non-sensitive [1], so neither needs Google's review or shows the "unverified app" page, and both allow the call that says whose account it is [2].

| | `drive.appdata` | `drive.file` |
|---|---|---|
| What the app can reach | A hidden folder of its own | Files it made itself, or that the user opens with it |
| What the user sees in Drive | Nothing but a size, under Manage apps | A folder "Caboose backups" with dated files |
| Delete one backup | No, only the whole hidden folder | Yes |
| Download a backup in a browser | No | Yes, and restore it with "Choose backup file" |
| User removes the app from their Drive | Google deletes the folder with every backup in it [3] | The files stay |
| After that, on signing in again | Nothing is left | The app may no longer see its old files. The user downloads one and picks it |

**Choice: `drive.file`.** A backup is the user's own data, so they should be able to see it, delete it and take it away. The hidden folder also fails at the worst time: removing Caboose from the Google account, perhaps to end the mail sign-in, would delete every backup.

That files stay, but may be hidden from the app after it was removed, is reported by developers and not stated on Google's pages. The empty list therefore says what to do.

## Sign-in

| Question | Answer |
|---|---|
| Client | The app's public Google client, with PKCE and the redirect mail uses. A client typed under Mail is not used here, so that nobody has to switch on the Drive API in a project made for mail |
| Grant | One of its own, for the Drive permission only. It is never joined with mail's, and has its own sealed record. Connecting or disconnecting one leaves the other alone |
| Disconnect | Forgets the sign-in on this phone. The backups stay |
| Revoking at Google | Not done by the app. Google ends every grant of a project at once, for all its clients [4], so it would end the mail sign-in too. The dialog says that removing Caboose on Google's own page does the same |

## Backup

| Step | Rule |
|---|---|
| 1. Check | Encryption on with no passphrase is refused first, before anything is sent. Then Google is asked for the folder, so a dead sign-in shows before the work of packing |
| 2. Pack | Into a file in the app's private no-backup folder, as a stream. A backup may be larger than the memory an app gets |
| 3. Send | A resumable upload. After a break the app asks how much arrived and goes on from there, also when the app was closed in between |
| 4. Check again | Size and MD5 that Drive reports must match the file |
| 5. Tidy up | Only now are older ones deleted: the newest three from this phone stay. Backups of another phone are never touched |

Automatic backups use the schedule, the charging rule and the Wi-Fi switch there already are. A backup by hand goes on when the user leaves the screen.

One place is in use at a time. Choosing Drive while a folder is set keeps the folder going until the sign-in is done.

## Restore

Setup asks "Restore a backup?" and offers "Find it in Google Drive" first. After the sign-in it lists the backups with time, size and phone. The chosen one is fetched, and from there the steps are those of a file. With a wrong passphrase the app says that there is no reset and no copy of the passphrase, and what is left to do.

## What goes wrong

| Case | What the user reads | Trying again |
|---|---|---|
| No network, or Google is busy | Which of the two, and that what was sent is kept | Goes on where it stopped |
| Storage full | The backup was not saved, earlier ones are untouched, free up space or leave out images | Next time it is due |
| Sign-in ended | Why that happens, with "Sign in again" and a mark in the Settings list | After the sign-in |
| Drive API switched off in the Google Cloud project | That the owner of that project has to switch it on, and that the phone is fine | Next time it is due |
| Permission unticked on Google's page | Sign in again and leave it ticked | After the sign-in |
| Organisation forbids it | Use another account or a folder | |

A fault in an automatic backup raises one notification, once trying again no longer helps.

## Sources

Read on 12 December 2026.

1. [Choose Google Drive API scopes](https://developers.google.com/workspace/drive/api/guides/api-specific-auth)
2. [Method: about.get](https://developers.google.com/workspace/drive/api/reference/rest/v3/about/get)
3. [Store application-specific data](https://developers.google.com/workspace/drive/api/guides/appdata)
4. [OAuth 2.0 for installed applications](https://developers.google.com/identity/protocols/oauth2/native-app)
5. [Upload file data](https://developers.google.com/workspace/drive/api/guides/manage-uploads)
