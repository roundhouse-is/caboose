---
type: Design
title: Next on iPhone
description: "Build-ready designs for the iPhone app: more than one server (draft)."
status: draft
tags: [ios, models]
---

# Next on iPhone

Nothing on this page is built. It covers row 1 of [Still missing](iphone.md#still-missing). Android has both, so each part says what stays the same, what iOS changes and what is left out. A part goes from this page when it is built, and what is true then moves to the usage and architecture pages.

Apple's and Google's pages were read on 14 December 2026.

## Rules for the parts

| Rule | Detail |
|---|---|
| Parts | Those that exist: `NoteCard`, `choices`, `valueRow`, `ModelPicker`, `TrackView`, `Lamp`, `MainButton`, `OutlineButton`, `WordButton`. No menu or alert of iOS |
| Size | Targets of 48 pt. At the accessibility sizes buttons stand under each other, and every page scrolls. Each new page gets a `ScreenTest` at the largest size |
| Keys while locked | iOS starts Caboose on a locked iPhone, where a `WhenUnlocked` key reads as missing. All drawers of `Keychain` have to be readable after the first unlock. The timetable brings this change, so build after it |
| Before the first unlock | A start in the background with `isProtectedDataAvailable` false does nothing but ask for a later time. Otherwise settings could be read as empty and saved |
| `Info.plist` | `UIBackgroundModes` and `BGTaskSchedulerPermittedIdentifiers` are shared with the timetable. Add to them, never replace them |
| Real iPhone | The simulator has no background work, no camera and no locked screen. Every "not promised" below is tried on a phone before release |
| Privacy policy | The quoted sentences are those of today. They change in the release that has the feature, not before |

## More than one server

**Outcome.** A person can add servers and give a single job, such as pictures or speech, to another one. With one server nothing looks different and no server name appears.

Behaviour, words and the rules for lists are those of [model servers](../usage/model-servers.md) and [its architecture](../architecture/model-servers.md).

### Screens

| State | Words |
|---|---|
| Settings, one server | As today, with **Add a server** in place of **Use another server** |
| Settings, two or more | One row for each: lamp, name and "Connected, 12 models", "Not answering. Images need it.", "Refused its key.", "Needs its key." or "Not used". Below them **Add a server** |
| Models | A job on another server than the chats shows the name under its model |
| A job, two or more servers | Above the list of models **Server**: "Same server" with the name, then the others. One without a model for it: "Lists no model for this.", and it cannot be picked. **Add a server for this** |
| Add a server | The cards of today: Roundhouse, **My own computer**, **Sign in with OpenRouter**, **Use another AI plan**, **Type an address** |
| It works | "Connected, 12 models". **Name**. **Use it for**: a row for each job with "Now: auto on Studio". A job that nobody does is ticked already. **Add Studio** |
| Only names | "This server gives names but not what each model does. Pick a model for each job you want it to do." |
| Known address | "You already have this server". **Open** |
| A server | **Name**, address, key ("Key saved. Paste a new one to replace it."), "Used for" with its jobs, **Remove this server** |
| Remove | **Remove Studio?** "Its key is deleted from this iPhone. Your chats stay." Each job with "Moves to image on Attic" or "No other server lists image models.", **Change**. **Remove Studio**, **Cancel** |
| Cannot go | "Chats run on this server and no other one lists a chat model, so it cannot be removed." |
| Last one | **Sign out**, as today |
| A server is away | Its buttons are dimmed: "Studio is not answering." In Live: "Live needs Studio. It is not answering." |
| Service says no | The card of today, and **Use another server** |

### Rules

| Case | Rule |
|---|---|
| Main server | The first one. It does every job without its own, and the next one takes its place when it goes |
| Never instead | A request never goes to another server because the first one is away. Reason: the person chose who gets their words |
| Who gets what | A server gets only what its job needs. One without a job is not contacted |
| Decisions, finding by meaning | Always the server of the chats, without a row in Settings. Reason: both read the words of chats |
| Away | Each server has its own state. Those with a job are looked at as the one is today |
| A model is gone | Another of the same kind on the same server does pictures and speech, and Settings says so. For chats the app asks. No order by name, size or price |
| Chats move to another server | The system text and tools of a chat do not change. Names, addresses and states never enter a prompt |
| What was learned | Windows, photos and changes of pictures are kept by address and model already, so two servers do not mix |
| Moving over | `url` and `models` become the first server and its jobs in one write. Keys stay where they are: the Keychain has them by address, so two servers cannot have the same one. `url`, `key` and `list` stay as views of the server of the chats, so code that only chats does not change |
| Restore | The rules of `withServersFrom`. The line "The iPhone uses one server at a time." goes. Added servers say "Needs its key." |
| Approvals | None. Giving a job to a server is the consent. A tool cannot add a server or move a job |

### APIs

None is new. [Keychain items](https://developer.apple.com/documentation/security/ksecattraccessibleafterfirstunlockthisdeviceonly) stay on this device. The question of iOS for the local network is asked once for the app and not for each server. A refusal looks like a computer that does not answer, so a second server gets the same card as the first one today.

### Files and tests

| | |
|---|---|
| Add | `Net/ModelServers.swift` (server, job, the move, removal, joining a backup), `App/Servers.swift` (lists and states of each), `UI/ServersView.swift` |
| Change | `AppModel`, `Models`, `SettingsView` with `ModelPicker`, `PowerView`, `AskAnother`, `ImageMaker`, `LiveModel`, `WhoSpeaks`, `BackupDoc`, `BackupMake`, `BackupRestore` |
| Reuse | `servers/*`, `models.json`, `chat-models.json`, `voices.json`, `chat-bodies.txt`, `backups/android.cbk` |
| Write first | The move from the settings of today, with a crash in the middle and with no server. Then: a request for each job goes to its server with its key and to no other one, the body of a chat is the same after a second server, a rename and a removal, one server away leaves the other alone, removal moves jobs and deletes one key, the cases for backups in `ModelServersTest` |

### Privacy policy

| Today | New |
|---|---|
| "On Android you can give jobs such as speech or pictures to other servers, and Caboose sends your messages only to servers that you gave a job. The iPhone app uses one server at a time." | "You can give jobs such as speech or pictures to other servers, and Caboose sends your messages only to servers that you gave a job." |
| "When you speak, the sound goes to your server to be written down, on Android to the one you gave that job." | "When you speak, the sound goes to the server you gave that job, to be written down." |

**Left out.** Paths of one's own and **Test and save**: almost no server needs them, and an address that does can still be used from Android. A job in a backup whose server has such a path is not taken over, and the report after the restore names it. A server for each chat, which Android does not have either.

**For the owner.** Nothing. The order of building is that of this page. This part touches `AppModel` the most, so nothing else should be built beside it.
