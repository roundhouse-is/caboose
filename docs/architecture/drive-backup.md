---
type: Architecture
title: Drive backup
description: "How backups reach Google Drive: the sign-in and its sealed record, the resumable upload, what is deleted when, the fault table, the Google Cloud project and how it is tested without Google."
status: stable
tags: [backup, oauth, storage, security]
---

# Drive backup

Design and the choice of permission: [Backup to Google Drive](../design/drive-backup.md). The file format: [Storage](storage.md#backup-file). The code is the package `app.caboose.drive`.

| Part | Job |
|---|---|
| `DriveAuth`, `DriveTokens` | Sign-in address, code exchange, renewal. Token replies are read by `MailOAuth.parseToken`, and `TokenPlan` decides when to renew |
| `DriveSignIn` | The trip through the browser. `OAuthRedirectActivity` offers a redirect here first; it is taken only when its `state` matches |
| `DriveStore` | The sealed record |
| `DriveApi` | The REST calls, upload and download |
| `DriveKeeper` | The order: send, compare, then delete old ones |
| `DriveBackup` | A whole run, its state for the screens, and the way back |

## Stored on the phone

Preferences file `drive_auth`, sealed by the `Vault` key, excluded in `backup_rules.xml` and `data_extraction_rules.xml`, and not part of the app's own backup.

| Entry | Holds | Ends |
|---|---|---|
| `account` | Address, client id, access and refresh token, expiry, scope | On disconnect. When Google ends the sign-in, the tokens go and the address stays |
| `pending` | State and PKCE verifier of a sign-in in the browser | Used once, 10 minutes |
| `upload` | Address of a begun upload, name, size, MD5, time, counts, and a hash of the settings the file was made with | When the upload is done, or fails for good |
| `phone` | A random name for this phone, not sealed | When the app's data is cleared |

A renewal that comes back after a disconnect or a change of account is thrown away.

## In the Drive

The folder and the files carry private `appProperties`, which only this app can read. They are found by these and not by name, so the user can rename and move them.

| Property | On | Value |
|---|---|---|
| `caboose` | Folder, file | `folder` or `backup` |
| `at` | File | Time the backup was made |
| `device` | File | Model name of the phone, as in the file's own header |
| `phone` | File | The random name above. Only files with this phone's name are ever deleted |

Deleting is for good and not to the trash, where a file goes on using storage. If the clock of the phone went back, the backup that was just sent still stays.

### Papers of folders

The [papers of a folder](folders.md#filed-in-the-drive) go to the same account, after a yes of their own. The permission is the same, so nothing new is asked of Google. They are in `Caboose folders`, beside the backups, and the marks keep them apart from those.

| Property | On | Value |
|---|---|---|
| `caboose` | The folder for all, the folder of one matter, file | `folders`, `matter` or `paper` |
| `matter` | Folder of one matter, file | When the folder was made on the phone. So it is found again after a restore |
| `mark` | File | What is in it, so that nothing is sent twice |

## Upload

`POST /upload/drive/v3/files?uploadType=resumable` opens the upload. Its address comes from a reply and gets the access token, so one on another host is refused. The file goes in one `PUT`.

| Answer | Next |
|---|---|
| Connection lost, 429, 5xx | Wait 1, 2, 4, 8 seconds. Ask with `Content-Range: bytes */<size>`, go on after the last byte of `Range`. Progress starts the count again, five tries without any end the run |
| 200 to that question | It had arrived. Nothing is sent again |
| 401 | Renew the token once |
| 404 or 410 | The upload is over. Begin a new one, once |
| Any other 4xx | The run ends with its line |

The packed file stays in `noBackupFilesDir/backup/` while its upload can go on: for a day on the schedule, for an hour by hand, where the user wants what is on the phone now. It is dropped when the passphrase, encryption, the images switch or the account changed since. Android ends a background job after ten minutes, so a large first backup can take several.

A download goes on with `Range` after a break, and is compared with Drive's MD5 before it is offered for restore.

## Faults

`DriveErrors` reads `error.errors[].reason` and `error.details[].reason`.

| Fault | Cause | Tried again by itself |
|---|---|---|
| `Offline`, `Busy` | No connection, `rateLimitExceeded` and its like, 429, 5xx | Yes |
| `SignIn` | 401 after a renewal, `invalid_grant`, `insufficientPermissions` | No |
| `ApiOff` | `accessNotConfigured`, `SERVICE_DISABLED` | No |
| `Full` | `storageQuotaExceeded` | No |
| `Gone`, `Damaged`, `Refused` | 404, a sum that differs, anything else | No |

## Google Cloud project

The client id of the app comes from the build (`caboose.googleClient`, see [Build and run](../usage/build-and-run.md#google-drive)) and is not in the sources, because Google's terms forbid that. In a build without one, `DriveAuth.offered` hides Drive in Settings and at setup, except for an account that is signed in already.

A new sign-in uses the app's own client (`DriveAuth.client`), whatever client is set for mail, and asks for `drive.file` alone, never for mail. An account that signed in with another client keeps it, because Google shows a client only the files that client made.

| Needed in the project of the OAuth client | Why |
|---|---|
| Google Drive API enabled | Without it every call is `accessNotConfigured` |
| `https://www.googleapis.com/auth/drive.file` under Data Access | Declares the permission on the consent page. Non-sensitive, so it needs no verification |
| Publishing status "In production" | In Testing only listed test users can sign in, and Google ends each sign-in after 7 days |
| Verified branding | Google shows the name and the logo only after its check of them, the home page and the privacy policy. A change of one of these needs the check again |

The project of the built-in client is in production with verified branding since 13 December 2026. Its client holds the fingerprint of the release key.

## On iPhone

The rules, the marks in the Drive and the faults are the same. `DriveTest` and `DriveTests` run the cases of `drive-faults.json`. The code is in `ios/Caboose/Drive` and `ios/Caboose/Backup`.

| Part | What differs |
|---|---|
| Client | One of its own, of the type iOS, in the same project: [how to make it](../contribution/iphone-app.md#google-drive). Its way back is the client id turned round, because Google takes no other address from such a client |
| Sign-in | The sheet of iOS for it. One made to look for a backup does not choose the place for new ones |
| Kept | The account in the Keychain, for this device only. The begun upload is in `backups.json`, beside the place |
| Sending | `DriveSend`: one `PUT` from a file in a background session, which goes on when iOS has ended the app and starts it again when the file has arrived. The app then asks Drive what it has, as after any break. The rest after a break is sent as a file of its own |
| Mobile data | Only for a backup by hand |
| Weekly | A `BGProcessingTask` with power and network. iOS picks the moment, so one that is two days overdue is made in the open app |
| By hand | A `BGContinuedProcessingTask`, with "Backing up" in a Live Activity |
| After a fault | One that passes: again after an hour, and only the card says so, unless the Keychain has not opened the passphrase, the sign-in or a key for a day. Then one notice comes too. Any other: again after a day, with one notice until a backup has worked |
| Fetching | In pieces of 4 MB, so a break costs one of them |

## Tests

`DriveTest` runs against `FakeDrive`, an in-memory stand-in for the token endpoint and Drive: an upload that breaks, a closed app, an upload that is over, a renewal, full storage, the switched-off API, what is deleted and when. `GcmStreamTest` and `BackupCodecTest` hold the streamed file against the platform's own AES-GCM in both directions.

A debug build can use a stand-in on a device, see [Debug launch flags](../reference/debug-flags.md). `DriveBuild` exists once in the debug and once in the release source set, so a release build has no such switch.
