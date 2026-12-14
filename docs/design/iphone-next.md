---
type: Design
title: Next on iPhone
description: "Build-ready designs for the iPhone app: the camera and a dark screen in Live, and more than one server (draft)."
status: draft
tags: [ios, backup, live, models]
---

# Next on iPhone

Nothing on this page is built. It covers rows 1 and 2 of [Still missing](iphone.md#still-missing). Android has both, so each part says what stays the same, what iOS changes and what is left out. A part goes from this page when it is built, and what is true then moves to the usage and architecture pages.

Apple's and Google's pages were read on 14 December 2026.

## For both

| Rule | Detail |
|---|---|
| Parts | Those that exist: `NoteCard`, `choices`, `valueRow`, `ModelPicker`, `TrackView`, `Lamp`, `MainButton`, `OutlineButton`, `WordButton`. No menu or alert of iOS |
| Size | Targets of 48 pt. At the accessibility sizes buttons stand under each other, and every page scrolls. Each new page gets a `ScreenTest` at the largest size |
| Keys while locked | iOS starts Caboose on a locked iPhone, where a `WhenUnlocked` key reads as missing. All drawers of `Keychain` have to be readable after the first unlock. The timetable brings this change, so build after it |
| Before the first unlock | A start in the background with `isProtectedDataAvailable` false does nothing but ask for a later time. Otherwise settings could be read as empty and saved |
| `Info.plist` | `UIBackgroundModes` and `BGTaskSchedulerPermittedIdentifiers` are shared with the timetable. Add to them, never replace them |
| Real iPhone | The simulator has no background work, no camera and no locked screen. Every "not promised" below is tried on a phone before release |
| Privacy policy | The quoted sentences are those of today. They change in the release that has the feature, not before |

## 1. Live

**Outcome.** A person can put the iPhone in a pocket and go on talking, and can show Caboose what the camera sees. The first line always says which chat the words go to.

Live on iPhone already speaks into the chat it was opened from. For the open chat only the first line, the early shortening and the words for a card are missing. The camera follows [Look in Live](../usage/live-vision.md) and [Live vision](../architecture/live-vision.md).

### Screens

| State | Words |
|---|---|
| First line | "New chat", "In this chat", "In your temporary chat", or "In the chat:" and its name, above **ON AIR** |
| The answer is only a card | "I put it in the chat." is said and shown |
| Foot, in place of the line of today | "Goes on with the screen off. Ends after 5 minutes without a word." |
| Camera off | A third round button of 64 pt, "Camera", before Mute and End. Not there when a photo cannot be sent |
| First time | Sheet **Show Caboose what you see**. "The camera shows a preview on this iPhone. A picture goes to your server only when you tap Look, or each time you speak if you turn that on. The camera goes off when you leave Caboose." **Turn on camera**, **Not now** |
| Camera on | Under ON AIR a red lamp, **CAMERA ON**. The preview stands at the top right, a tap makes it large or small. A button of 48 pt, "Use front camera" or "Use rear camera". **Look**. The switch **Send a picture each time I speak** |
| Picture waits | "Picture ready. It goes with your next words." **Replace** |
| Picture goes | Amber lamp, **CAMERA SENDING**, then the stop "Looked at 1 picture" |
| Lost, idle | "That picture got lost. It was not sent." "Camera off after 5 minutes without a look." |
| Refused | "The camera is off for Caboose." **Open Settings**. Talking goes on |
| Lock Screen and Dynamic Island | "Caboose Live", a lamp with **ON AIR** or **MUTED**, the time, **End**. Never a word that was said |
| A question for an OK, screen off | The notice of today, "Caboose needs your OK". The sheet waits in Live |
| After a call | **MUTED**. "Live stopped for a call. Tap the microphone to go on." |
| Ended alone | The chat is there. A line at its foot: "Live ended after 5 minutes without a word." |

At the accessibility sizes the preview takes the place of the turntable, the three buttons stay in one row, and the switch stands below the words and scrolls with them.

### Rules

| Case | Rule |
|---|---|
| Leaving Caboose or locking | Live goes on and does not mute, unless it was muted. The camera goes off at once and a waiting picture is dropped |
| Silence | Five minutes without a word, muted or waiting for an OK, end Live while Caboose is not on the screen. On the screen nothing ends. Reason: a forgotten microphone is worse than starting again |
| One microphone for the whole session | Today `Microphone.hear` starts and stops an engine for each sentence. With the screen off there would be neither sound nor recording while the server thinks, and iOS may stop the app. One engine runs from start to end, and what comes while Caboose thinks or speaks is thrown away at once, not kept |
| Orange dot | iOS shows it all that time. That is true: the microphone is open |
| Pictures | At most one with each thing said, after a tap or with the switch, which is off at each start. Long edge 1024, at most 300 KB, no place and no camera details, only in memory |
| In the chat | The words and `[Looked at 1 frame]`, as on Android. It is read as "With a picture from the camera." The picture is not sent again, so the prefix stays as it is |
| A server that refuses the picture | The rule for a photo in a chat |
| Network lost | The line of today, two seconds, then it listens again. What was said is not kept |
| Chat deleted, temporary chat closed | Ends Live |

### APIs

| For | Use | Not promised |
|---|---|---|
| Screen off | [playAndRecord](https://developer.apple.com/documentation/avfaudio/avaudiosession/category-swift.struct/playandrecord) with `audio` in `UIBackgroundModes` | The page says that audio continues. It does not say that an app which only listens for long is left alone. Try 30 minutes with a locked iPhone |
| Calls | [Interruptions](https://developer.apple.com/documentation/avfaudio/handling-audio-interruptions) | That the end is told. iOS 27 has new notices for it. We target 26.1, so use `interruptionNotification`, and the new ones where they exist |
| Live Activity | [ActivityKit](https://developer.apple.com/documentation/activitykit/displaying-live-data-with-live-activities), [started from the open app](https://developer.apple.com/documentation/activitykit/activity/request(attributes:content:pushtype:)) | More than eight hours, or that it is allowed. Live works without it |
| End from outside | A button with a [LiveActivityIntent](https://developer.apple.com/documentation/appintents/liveactivityintent) | On a locked iPhone [buttons do nothing](https://developer.apple.com/documentation/widgetkit/adding-interactivity-to-widgets-and-live-activities) until it is unlocked. So the five minutes are needed, and Mute is left out there |
| Camera | `AVCaptureSession` with `AVCapturePhotoOutput`, [asked for](https://developer.apple.com/documentation/avfoundation/requesting-authorization-to-capture-and-save-media) after our sheet, upright by [RotationCoordinator](https://developer.apple.com/documentation/avfoundation/avcapturedevice/rotationcoordinator) | The camera [in the background](https://developer.apple.com/documentation/avfoundation/avcapturesession/interruptionreason/videodevicenotavailableinbackground), for any app. It would also start again by itself on return, so we stop it. Set [automaticallyConfiguresApplicationAudioSession](https://developer.apple.com/documentation/avfoundation/avcapturesession/automaticallyconfiguresapplicationaudiosession) to false, or it may change the sound of Live |

### Files and tests

| | |
|---|---|
| Add | `Voice/Look.swift` (pure rules, clock passed in), `Voice/LookCamera.swift`, `UI/LookView.swift`, `App/LiveActivity.swift` (attributes and intent, in both targets), target `Widgets` with `Widgets/LiveCard.swift` |
| Change | `Sound` (one engine), `LiveModel` (leaving, silence, interruption, picture), `LiveView`, `ChatModel` (shorten as Live opens, picture for one turn), `Debug` (a picture in place of the camera), `project.yml` with `NSCameraUsageDescription`: "Live shows what the camera sees. A picture goes to your server only when you tap Look or turn on sending one each time you speak.", `NSSupportsLiveActivities` and `audio` |
| Signing | The new target needs its own bundle id and profile. No App Group |
| Reuse | `servers/*/error-photo.json`, `servers/*/chat-photo.sse`, `kept.json` |
| Write first | `LookTests` with the names in `LookTest`. `LiveTests`: leaving does not mute and stops the camera, five minutes of silence end it only off the screen, what is heard during an answer is dropped, a call mutes, the first line, the stored marker, a request body with one picture and the same prefix on the next turn |

### Privacy policy

| Today | New |
|---|---|
| "Caboose has no microphone open outside Live and the recordings you start." | The same, and after it: "Live goes on with the screen off until you end it. On iPhone it also ends by itself after five minutes without a word." |
| "On Android, a camera picture in Live goes to your server only when you tap Look or turn on sending one with each turn." | "A camera picture in Live goes to your server only when you tap Look or turn on sending one with each turn." |
| "Camera (Android)": "For photos you take in a chat, and for Look in Live." | "Camera": "For Look in Live, and on Android for photos you take in a chat." |

**Left out.** Video, because the server gets single pictures. Mute on the Lock Screen, see above. Live in a small window over the chat: ending it leads back to the chat in one tap. Starting Live from Control Center, which is a row of its own.

**For the owner**

| Question | Recommendation |
|---|---|
| May the microphone stay open with the screen off without a switch for it? | Yes. The person started Live, the Lock Screen shows it, and silence ends it. A switch would be one more thing to find |

## 2. More than one server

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
