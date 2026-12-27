---
type: Guide
title: Backup and restore
description: Back up to Google Drive or a folder you pick, lock it with a passphrase or a generated key, and restore it at setup or later.
status: stable
tags: [backup, setup]
---

# Backup and restore

This page is about the Android app. [On iPhone](#on-iphone) says what differs there.

Caboose backs up to one place at a time, which you choose under Settings, Backup, Save to.

| Place | What it is |
|---|---|
| Folder | Any folder from the system picker: on the phone, or one that a cloud drive app shows. No sign-in |
| Google Drive | Your own Drive. You sign in to Google once. Not in a build [without a Google client](build-and-run.md#google-drive) |

## Google Drive

Tap "Sign in with Google", pick the account and allow the one permission. Caboose can then make files in your Drive and open those it made, and nothing else that is there. If you have chosen a folder, backups go there until the sign-in is done.

Backups are in the folder "Caboose backups". You can look at the list, move the folder, delete a backup or download one. Caboose keeps the newest three from this phone and deletes older ones only once the new one has arrived whole. Those of another phone stay until you delete them.

If the connection drops, the next try goes on where the upload stopped. "Back up now" goes on when you leave the screen, and uses mobile data if there is no Wi-Fi.

**Disconnect** makes Caboose forget the sign-in. Your backups, the papers there and the mail sign-in stay. Google goes on listing Caboose under the apps connected to your account. Removing it there ends every Caboose sign-in of that account, mail too, and Caboose may then no longer find its older files: download one from Drive and choose the file.

| Message | What to do |
|---|---|
| Google ended this sign-in | Sign in again. It ends when you remove Caboose from your Google account, or when it was not used for six months |
| Your Google storage is full | Free up space, or switch off "Pictures and files". Earlier backups are untouched |
| Google Drive is not switched on for this build | Whoever runs the Google Cloud project has to switch it on. That is Caboose, or you if you signed in with your own client |
| Google Drive cannot be reached | Check the network and tap "Back up now". Automatic backups try again by themselves |

The sign-in asks only for the files Caboose makes, never for your mail. A Google client of your own, typed under [Mail](email.md#sign-in-with-google-or-microsoft), is not used here. If you signed in to Drive with one before, that account goes on using it.

## What a backup holds

| Always | Optional | Never |
|---|---|---|
| chats and their [documents](documents.md) with earlier versions, [About me](about-me.md) with what you turned down, automations and their last runs, [reminders](timetable.md#reminders), MCP server list, model servers and their addresses, the search service and its address, model choices, tool permissions, your instructions and language | generated images and saved files (a toggle that shows their size) | the keys of model servers and search services, the backup passphrase, OAuth sign-ins (Google Drive too), Android permissions |

A backup without a passphrase leaves out your folders with their mails, bills, shopping, parcels, private notes about people and places that are not for you. Caboose says so before you make one, and again after a restore. What the phone has of them stays.

Tools that you always allowed are allowed after a restore too, and the page before it says so. From an Android phone to an iPhone some of them ask again, and the page after it says that.

A chat you deleted is not in later backups, and neither are its images. Live voice recordings are not stored by the app, so there is nothing to include.

Which papers you made [private](folders.md#private-papers) is always in it, so they are locked on the next phone too. A backup without a passphrase still holds the files of your chats readable.

Payees and accounts from your [bills](pay-a-bill.md#what-caboose-remembers) are only in a backup that is locked. So are your [folders](folders.md), with the copies of their mails and the papers you put in. The papers that came with a mail are not in it. Caboose gets them from your mailbox again when you open the folder.

Which folder a chat was begun about is always in it, without any words. So a chat about Your health is locked again after a restore, when the folder is there. In a backup that is not locked nothing marks the chats about health, but anybody who opens it can read all chats.

| The backup | A chat about Your health after the restore |
|---|---|
| Locked with a passphrase | Locked, on this phone and on another one |
| Not locked, on a phone that has the folder | Locked |
| Not locked, on another phone | Open, since folders are not in such a backup. The report after the restore says how many chats belonged to a folder that is not there and open like any other chat |
| From before the folder of a chat was in it | One made with **Explain this report** is locked when Caboose finds its folder: by the name of the paper, or because there is only one folder about health. The report says how many it did not find, and those open like any other chat. One begun with **Ask about this** is locked only on the phone that still knows it |

The [papers of a folder](folders.md#papers-in-your-drive) can also go to the same place as readable files. That is a switch of each folder and no part of a backup.

## Settings

Choose a folder or sign in to Google Drive first. The other settings show once there is a place. From then on Caboose makes a backup every week by itself, on Wi-Fi and while the phone is charging. If you picked another rhythm, or switched it off, that stays.

| Setting | Behaviour |
|---|---|
| Save to | Folder or Google Drive |
| Automatically | Says when backups are made. **More** has Off, Daily, Weekly and Monthly, and the switch for Wi-Fi only |
| Back up now | Shows "Backing up N%", for Drive also "Uploading N%", then the time, the size and "N chats, M memories, K scheduled runs" |
| Lock the backup | Encrypts it. On by default. A backup with no passphrase set is refused rather than written in clear, also when it would be made by itself. The first one waits until you set one |
| Passphrase | Type a passphrase, or generate a 64-character key. The key is shown once, with a copy button |

The passphrase is kept on the phone, sealed by the Android Keystore, so automatic backups can run. See [Storage](../architecture/storage.md).

The card at the top says when the last backup was made. When automatic ones fail it says since which day and why, until one works again, and a notification tells you too.

In a folder Caboose keeps the newest three backups that this phone made there. Files of another phone, or from before Caboose was installed again, stay until you delete them.

## Restore

Restore is on the welcome page under **I used Caboose before** on both apps, so it comes before the server question. It is also in Settings under Backup.

1. Tap "Find it in Google Drive" and sign in, then tap a backup in the list: it shows the time, size and phone of each. Or tap "Choose backup file" and pick the file. A "Backup found" card shows the save time, size, what it holds and the device it came from, read from the file header without the passphrase.
2. Enter the passphrase or key if the file is locked. **There is no way around a forgotten one**: no reset, and no copy with Caboose or Google. If the old phone still works, set a new passphrase there and back up again.
3. A track shows Unlock backup, Chats, Memories, Automations and settings.
4. "Welcome back" gives the counts and lists what did not come back: Android permissions, the keys of model servers and of the search service, MCP sign-ins, and generated files when the backup was made without them.

Restore replaces the chats with their documents, memory and automations on the phone. A backup from before there were documents brings back none. An older version of Caboose does not know **Never** in [About me](about-me.md#good-to-know): it keeps what you turned down and uses it again. It does not know [Your people](folders.md#your-people) either: the names stay, and what belongs to whom is lost. An older version on iPhone loses the dates, likes and notes too. Private notes and the chats begun from them are only in a locked backup, and an older version leaves them out. A backup without a passphrase keeps the notes that are on the phone, but not those chats. So keep the backup file, update Caboose and restore it again. A static MCP bearer key comes back from an encrypted backup. OAuth sign-ins expire, so they are never exported: sign in again. Chats set to not sync with Nowledge Mem keep that setting. Keys already on the phone are kept for servers with the same address.

The server your chats ran on becomes the one they run on here, so the phone keeps its own address and key. Other [model servers](model-servers.md) in the file are added and say "Needs its key" until you enter it. A backup from before there could be several servers brings back the model names only.

During setup a restore is also the end of it, even if you close Caboose on "Welcome back": the next start opens the chats. A backup has no keys, so one thing can be missing. If the server your chats ran on needs its key, the next page is the one for that key. If there is no server at all, the next page asks which one to use. Your chats wait meanwhile. When you connect another server instead, they go on there.

## On iPhone

The iPhone app makes the same file, so a backup can go from an Android phone to an iPhone and back. Open **Back up or restore** in Settings.

1. Tap **Set a passphrase** and type one twice. It is kept in the Keychain of this iPhone, so that backups can be made by themselves, and it is never in a backup. Switch off **Lock with a passphrase** only for a file that nobody else gets.
2. Under **Save to**, choose a folder or sign in to Google Drive. The folder can be on this iPhone, in iCloud Drive or in another drive that Files shows. The first backup is made at once when the iPhone is on Wi-Fi, and then one every week.
3. **Back up now** makes one when you want it, also with mobile data. You can leave Caboose meanwhile. Without a place it asks where to save this one file.
4. To put one back, tap **Choose a backup file** or **Find it in Google Drive**, or **I used Caboose before** on the first page after installing. What the file holds shows before you type the passphrase. The 64-character key of an Android backup works too.

| | By itself on iPhone |
|---|---|
| When | Every week, on Wi-Fi, while the iPhone is charging and not in use. iOS picks the moment and promises none. When it has left a backup out for two days, Caboose makes it the next time you open it on Wi-Fi |
| What stays | The newest three from this iPhone. Those of other phones are never deleted |
| It fails | The card says since when and why. A notification says it once. Without a network, or when Google is busy, Caboose only tries again |
| **Backup is late** | A week has passed since it was due. Tap **Back up now**. If Background App Refresh is off for Caboose, backups are made only while it is open |
| The folder is gone | Choose it again. Caboose takes no other place instead |
| Off | Switch off **Every week**, or **Disconnect** Google Drive. The backups that are there stay |

Looking for a backup in Google Drive does not make Drive the place for new ones. You choose that under **Save to**. Caboose sees only files it made itself, and a backup from an Android phone may be hidden from it. Then download the file from the folder "Caboose backups" and choose it. A version of the app that was built without a Google client does not show Google Drive.

Restoring takes the place of the chats, documents, memory and skills on the phone. Before it starts it names how many there are. If anything fails, nothing is changed.

| | What comes over from the other kind of phone |
|---|---|
| Comes over | Chats with their pictures, files and documents, [folders](folders.md) from a locked backup, memory, skills, instructions, the look, model choices, connected services, the search service, what a tool may do |
| Comes over once | Your servers with their names and jobs. Enter the key of each. A job at a [path of its own](model-servers.md#a-server-with-unusual-paths) stays on Android, and the report after the restore names it |
| Does not | Keys and sign-ins, as above. The place for backups and the passphrase. Mailboxes. Research that was not finished comes over as stopped and can be run again |
| Asks first again | A tool that only opens a draft on Android but writes on an iPhone, such as adding to the calendar |
