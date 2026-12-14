---
type: Design
title: Next on iPhone
description: "Build-ready designs for the iPhone app: automatic backups and Google Drive, research, the camera and a dark screen in Live, and more than one server (draft)."
status: draft
tags: [ios, backup, research, live, models]
---

# Next on iPhone

Nothing on this page is built. It covers rows 2 to 5 of [Still missing](iphone.md#still-missing). Android has all four, so each part says what stays the same, what iOS changes and what is left out. A part goes from this page when it is built, and what is true then moves to the usage and architecture pages.

Apple's and Google's pages were read on 14 December 2026.

## For all four

| Rule | Detail |
|---|---|
| Parts | Those that exist: `NoteCard`, `choices`, `valueRow`, `ModelPicker`, `TrackView`, `Lamp`, `MainButton`, `OutlineButton`, `WordButton`. No menu or alert of iOS |
| Size | Targets of 48 pt. At the accessibility sizes buttons stand under each other, and every page scrolls. Each new page gets a `ScreenTest` at the largest size |
| Keys while locked | iOS starts Caboose on a locked iPhone, where a `WhenUnlocked` key reads as missing. All drawers of `Keychain` have to be readable after the first unlock. The timetable brings this change, so build after it |
| Before the first unlock | A start in the background with `isProtectedDataAvailable` false does nothing but ask for a later time. Otherwise settings could be read as empty and saved |
| `Info.plist` | `UIBackgroundModes` and `BGTaskSchedulerPermittedIdentifiers` are shared with the timetable. Add to them, never replace them |
| Real iPhone | The simulator has no background work, no camera and no locked screen. Every "not promised" below is tried on a phone before release |
| Privacy policy | The quoted sentences are those of today. They change in the release that has the feature, not before |

## 1. Automatic backups and Google Drive

**Outcome.** A person picks a folder or Google Drive and sets a passphrase once, and Caboose makes a backup every week by itself. A new iPhone finds the backups in Drive and puts one back.

The file, the passphrase rules, what is deleted when and the faults are those of [Drive backup](../architecture/drive-backup.md) and [Backup to Google Drive](drive-backup.md).

### Screens

`BackupView`, from top to bottom: the card, **Back up now**, **Save to**, **Automatically**, what goes in, **Restore**.

| State | Words |
|---|---|
| Never backed up | Card, grey lamp: **Not backed up**. "Your chats are on this iPhone only." |
| Good | Card, green: **Backed up**. "Last backup 12 Dec 2026, 02:14. 48 MB. Google Drive." |
| Working | Card, amber: **Backing up 40%**, then **Uploading 40%**, with **Cancel** |
| Failed | Card, red: **Not working**. "Backups have failed since 12 Dec 2026." and the line of the fault |
| Late by a week | Card, amber: **Backup is late**. "iOS has not given Caboose the time for it. Tap Back up now." With Background App Refresh off: "Background App Refresh is off for Caboose, so backups are made only while it is open." and **Open Settings** |
| Save to, no place | Rows **Choose a folder** and **Google Drive**. "Once there is a place, Caboose makes a backup every week by itself." |
| Save to, folder | The name of the folder, **Change**. "The newest three from this iPhone are kept." |
| Drive, before sign-in | "Caboose keeps its backups in a folder of your Drive, "Caboose backups". It can open only files it made itself and nothing else in your Drive." **Sign in with Google** |
| Drive, signed in | The mail address, **Disconnect**. "In the folder "Caboose backups". The newest three from this iPhone are kept." |
| Disconnect | **Disconnect Google Drive?** "Caboose forgets this sign-in and stops backing up to Drive. The backups already there stay. If you also remove Caboose in your Google account, its sign-ins on your other phones end too." **Disconnect**, **Cancel** |
| Automatically | One switch, **Every week**. "On Wi-Fi, while the iPhone is charging and not in use." |
| Passphrase | Row **Passphrase**, "Set" or "Not set". Its page has the two fields of today. "It is kept in the Keychain of this iPhone and never in a backup. If you lose it, nobody can open the backup." |
| No lock | The footer of today, and with Drive: "Google and anyone who can open your Drive can read your chats and memory." |
| Restore | **Choose a backup file** as today, and **Find it in Google Drive**, also on the first page after installing |
| Drive list | "Looking in" and the address, then a row for each: date and time, size, kind of phone. "Fetching 40%". After that the page **Backup found** of today |
| Drive list, empty | "No Caboose backup found for" and the address. "Caboose sees only files it made itself. A backup from an Android phone may be hidden from it. Look in Drive for the folder "Caboose backups", download the file and choose it here." |

The lines for each fault are those of `DriveErrors`, with "iPhone" for "phone". Settings shows "Not working" or "Sign in again" beside **Back up or restore**.

### Rules

| Case | Rule |
|---|---|
| First one by itself | As soon as there is a place and a passphrase. Without a passphrase nothing is written in clear, unless the lock was switched off |
| When | Due seven days after the last good one. A `BGProcessingTask` with power and network. If it is two days overdue and Caboose is open on Wi-Fi, it is made then. Reason: Apple promises no time at all |
| Back up now | Goes on after leaving, as a `BGContinuedProcessingTask` named "Backing up". It may use mobile data. With no place it opens the Files sheet as today, so a single backup by hand needs no place |
| Cut off while packing | The half file is deleted and the next time starts again |
| Cut off while sending | The packed file is kept for a day, by hand for an hour. The next try asks Drive how much arrived and sends the rest. Five tries without progress end it |
| Offline, busy | Tried again by itself, told on the card only |
| Other faults | One notice, "Backup not made", without a reason. Not again until one has worked |
| Folder gone | "That folder can no longer be reached. Choose it again." No other place is taken instead |
| Low space, full Drive | Earlier backups stay. The line says what to do |
| Two kinds of phone, one Drive | Only files with this iPhone's random name are deleted |
| Approvals | Choosing the place and switching it on is the consent. No model can start, read or delete a backup |
| A restore | Brings neither the place nor the sign-in nor the passphrase |

### APIs

| For | Use | Not promised |
|---|---|---|
| The weekly one | [BGProcessingTask](https://developer.apple.com/documentation/backgroundtasks/bgprocessingtask) | Any time. It runs only while the iPhone is idle and is ended when somebody picks it up. [earliestBeginDate](https://developer.apple.com/documentation/backgroundtasks/bgtaskrequest/earliestbegindate) only says "not before". [Off](https://developer.apple.com/documentation/backgroundtasks/bgtaskscheduler/error/code/unavailable) without Background App Refresh |
| By hand | [BGContinuedProcessingTask](https://developer.apple.com/documentation/backgroundtasks/bgcontinuedprocessingtask) | That it runs to the end |
| The folder | [Directory access](https://developer.apple.com/documentation/uikit/providing-access-to-directories) with a saved bookmark | That the bookmark stays good, or that a cloud folder can be written while locked. Nothing on the page says either |
| Sending | One `PUT` from a file in a [background URLSession](https://developer.apple.com/documentation/foundation/urlsessionconfiguration/background(withidentifier:)) | When. A transfer begun in the background is [always at the choice of iOS](https://developer.apple.com/documentation/foundation/urlsessionconfiguration/isdiscretionary). Closing Caboose in the app switcher cancels it |
| Going on after a break | Drive's own [resumable upload](https://developers.google.com/workspace/drive/api/guides/manage-uploads) | Apple's [resuming](https://developer.apple.com/documentation/foundation/pausing-and-resuming-uploads) works only with servers that speak an internet draft. Google's way is another one, so the app asks with `Content-Range: bytes */size` and sends the rest as a new file. Every `PUT` names its range, in case iOS repeats it |
| Sign-in | [ASWebAuthenticationSession](https://developer.apple.com/documentation/authenticationservices/aswebauthenticationsession) with the scheme of the client, which is the client id turned round, and PKCE | Google [closed the loopback address](https://developers.google.com/identity/protocols/oauth2/resources/loopback-migration) for iPhone clients, so `Loopback` cannot be used. It recommends its own SDK. We take none, because the app has no packages |

A locked iPhone [cannot read files](https://developer.apple.com/documentation/uikit/uiapplication/isprotecteddataavailable) with complete protection. `BackupFile` writes such files today, so the packed file of an automatic backup needs [until first unlock](https://developer.apple.com/documentation/foundation/fileprotectiontype/completeuntilfirstuserauthentication). An unlocked backup is open data, so this holds only for a file with a passphrase. One without a passphrase is made only while the iPhone is unlocked.

### Google's console, for the owner

1. In the project of the Android client, under Clients, create a client of the type iOS with the bundle id of `ios/project.yml`. [Team ID and App Store ID are optional](https://support.google.com/cloud/answer/15549257). Leave App Check off, because it needs Firebase in the app. There is no secret.
2. Check that the Drive API is on and that `drive.file` is under Data Access. Both are there for Android.
3. Do not change the name, the logo or the home page, so that the branding stays verified.
4. Give the client id to the release build as `CABOOSE_GOOGLE_CLIENT`, as on Android. It is not in the sources. Without it Drive is hidden.
5. Create it shortly before the release. Google deletes a client that was not used for six months.
6. Once, with one account on both kinds of phone: look whether the iPhone lists a backup from Android. [Google's page](https://developers.google.com/workspace/drive/api/guides/api-specific-auth) speaks of files of "an app" and does not say whether two clients of one project are one app. The app works either way, and the empty list says what to do.

### Files and tests

| | |
|---|---|
| Add | `Backup/BackupPlan.swift` (when, what is said), `Backup/BackupRun.swift` (the order), `Backup/BackupPlace.swift` (folder and bookmark), `Drive/DriveAuth.swift`, `DriveApi.swift`, `DriveFault.swift`, `DriveKeeper.swift`, `DriveSend.swift` (background session), `UI/DriveView.swift` |
| Change | `BackupView`, `BackupFile` (protection), `Keychain` (drawers `backup` and `drive`), `CabooseApp` (registration, events of the session), `Away` (`LongerTask` gets its title and name), `SettingsView`, `SetupView`, `project.yml`, the Makefile (client id) |
| State | Account and passphrase in the Keychain. Bookmark, times and the begun upload in the Caboose folder, which no backup of the iPhone has |
| Reuse | `backups/android.cbk`, `backups/iphone.cbk` |
| Write first | `drive-faults.json`: answer of Google, fault, line, tried again or not, taken from `DriveTest` and run by both apps. Then `BackupPlanTests` (the names in `BackupPlanTest`, and late, overdue, refresh off) and `DriveTests` against a `StandIn/DriveStandIn.swift`: a break, a closed app, an upload that had arrived, one that is over, the newest three, a clock that went back, a renewal after a disconnect, an upload address on another host |

### Privacy policy

| Today | New |
|---|---|
| "On Android you choose a folder or your own Google Drive. From then on Caboose makes a backup every week by itself." and "On iPhone Caboose makes a backup only when you tap Back up now, and you pick where the file goes. Caboose does not delete it there." | "You choose a folder or your own Google Drive. From then on Caboose makes a backup every week by itself. You can switch that off. Caboose keeps the newest three backups of a phone in that place and deletes older ones. On iPhone you can also save a single backup anywhere, and Caboose does not delete that one." |
| "Android keeps the passphrase locked on the phone for the next backup. The iPhone app does not keep it." | "The phone keeps the passphrase locked for the next backup." |
| "Caboose for Android can use your Google account for two things, if you choose to. The iPhone app has no sign-in to Google." | "Caboose can use your Google account for backups, and on Android also for Gmail, if you choose to." |

**Left out.** Daily and monthly, because one good rhythm needs no choice. A generated key, because iOS offers a strong password in the field; one from Android still opens a file. iCloud Drive as a place of its own, because it is a folder in Files.

**For the owner**

| Question | Recommendation |
|---|---|
| The iPhone client in the same Google project, or one of its own? | The same. It has the verified page already, and only there is a chance that each phone sees the other's backups |
| Keep the passphrase on the iPhone? | Yes, in the Keychain of this device. Without it no locked backup can be made alone |

## 2. Research

**Outcome.** A person asks for a report, sees a plan, starts it and can leave. The report with numbered sources comes into the chat, and what iOS cuts off goes on when Caboose is opened.

The engine, its prompts, its limits and the report are those of [Research](../architecture/research-and-subagents.md#research): 3 to 6 questions, 8 sources, 3 at a time, 5 minutes of work, 120,000 tokens.

### Screens

One card in the chat, with **RESEARCH** and a lamp with its word. VoiceOver hears each new word once.

| State | Word | On the card |
|---|---|---|
| Checks the question | PLANNING | "Checking the question. Nothing is searched yet." **Cancel** |
| Too vague | NEEDS YOU | "Answer what you can. These change what is searched." Up to three questions, the field "Your answers", **Continue**, **Skip**, **Cancel** |
| Plan | PLAN READY | The questions. "Up to 5 min, from up to 8 sources. It goes on if you leave the app." With a paid search: "Searches with Kagi, on your key. 4 paid searches." **Start research**, **Change**, **Cancel** |
| Change | PLAN READY | A cross at each question, "Add a question" up to six, "Sources to try", "The report", **Done** |
| Works | WORKING, WRITING | Three stops: "Searching the web, 4 questions", "3 of 8 sources read", "Writing the report". The time, **Cancel** |
| iOS paused it | WAITING | "iOS paused this after 3 of 8 sources. It goes on while Caboose is open." **Cancel** |
| No server or network | WAITING | "Waiting for the server" |
| Done | DONE, or DONE, GAPS | "Report ready. 8 sources, 4:10." With gaps: "Some sources could not be read; the report says so." The report is the document under it |
| Failed, stopped | FAILED, STOPPED | The reason, or "Stopped." **Run again** |

The way in is the words of the person, or **Research a question** behind the plus. The Live Activity says "Researching" and one of the three stops. The notices are "Report ready" with "8 sources, 4 min.", "No report", and "Research paused" with "Open Caboose to go on." None of them has the question, which differs from Android, because no notice on iPhone says what a chat is about.

### Rules

| Case | Rule |
|---|---|
| Approval | **Start research** is the approval. Auto mode, or **Always** for this tool, starts the plan by itself. Nothing is searched before |
| Longer work | Asked for at the tap on **Start research**, not after some seconds, because Apple wants it to follow an action of a person |
| Progress | Counted: each search, each source and the report are one unit. iOS ends first what does not move |
| iOS ends it | What was read stays: the notes of each source are saved as it finishes. The next time Caboose is on the screen it goes on from there without a question, because it was approved. Searches and sources that are done are not asked again |
| The person ends it in the Live Activity | The app cannot tell that from iOS ending it, so the card waits and has **Cancel** |
| Time | Only time at work counts, so a pause does not use up the five minutes |
| No Live Activity, or refused | Half a minute, then WAITING |
| Notes | In the chat's own store, gone with the report, with **Cancel** and with the chat. Never in a backup. A backup shows a run that had not ended as STOPPED |
| Chat | Can be used meanwhile. One run in a chat and one at work in the app, others wait |
| Temporary chat, no model with tools | Not offered |
| Prompt | `research` is added at the end of `Tools.all`, so the tool block changes once with the update and then stays. The card has the role `system` and is never sent. The report goes in as an ordinary answer |
| While a plan waits | A second call gets the same note back, as `Research.waits` does |

### APIs

[BGContinuedProcessingTask](https://developer.apple.com/documentation/backgroundtasks/performing-long-running-tasks-on-ios-and-ipados) through `Stay`, with the network. Apple does not promise a length, may end it at any time and may refuse it at the start. A `BGProcessingTask` is not used to go on: it would run at night, long after the person wanted the report. A background URLSession is not used either: it only loads files and cannot run the steps between.

### Files and tests

| | |
|---|---|
| Add | `Agent/Research.swift` (engine), `Agent/ResearchPlan.swift` (check, draft, citations, report), `App/ResearchRun.swift` (state, notes, pause), `UI/ResearchCard.swift` |
| Change | `Tools`, `Need` (report, with the question and the limit 0.5 of `Wish.Report`), `Store` (kind `research`), `ChatModel`, `Away` (name, title and counted progress), `Kept`, `BackupMake` and `BackupRestore`, `Thread`, `ChatScreen`, `project.yml` |
| Reuse | `mode-sentences.json`, `chat-bodies.txt`, `kept.json`, `backups/android.cbk` |
| Write first | `research.json` from the cases in `ResearchTest` and `ResearchPrepTest`: plans with broken JSON, numbering, invented markers, the shape of a report. Both apps run it. Then `ResearchTests`: nothing is searched before the start, a failed source, no source, a report that was not written, a pause after three sources that reads only the other five, time that stands still in a pause, cancel ends every request, no notes in a backup |

### Privacy policy

| Today | New |
|---|---|
| "An answer you asked for can go on after you leave the app." | "An answer or a report you asked for can go on after you leave the app, and a report that was paused goes on when you open it again." |

**Left out.** [A job in parts](subtasks.md) with `delegate`: it was slower than the chat's own searches when measured, and research is the one job where parts help. Depth levels, an estimate of tokens and a list of every source while it runs, which Android does not have either.

**For the owner.** Nothing. A paid search is named on the plan before it costs anything.

## 3. Live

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

**Left out.** Video, because the server gets single pictures. Mute on the Lock Screen, see above. Live in a small window over the chat: ending it leads back to the chat in one tap. Starting Live from Control Center, which is row 7.

**For the owner**

| Question | Recommendation |
|---|---|
| May the microphone stay open with the screen off without a switch for it? | Yes. The person started Live, the Lock Screen shows it, and silence ends it. A switch would be one more thing to find |

## 4. More than one server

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
