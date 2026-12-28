---
type: Guide
title: Releases
description: How a release is numbered, checked, signed and published, and what GitHub needs for it.
status: stable
tags: [release, signing, contribution]
---

# Releases

A release is two APKs on a GitHub release, and the iPhone app of the same commit on [TestFlight](testflight.md). `Caboose.apk` is the `play` flavor and the one people download. `Caboose-full.apk` is the `full` flavor, see [Build flavors](../architecture/build-flavors.md). Both carry the same application id and the same signature, so a phone holds one of them at a time. The names never change, so `releases/latest/download/Caboose.apk` is always the newest version.

## How a release is made

1. Every push to `main` runs `release-please.yml`. It reads the commits since the last release and keeps one release pull request up to date, with the new version and `CHANGELOG.md`. Before 1.0 a `feat` or a breaking change raises the middle number and a `fix` the last one.
2. Go through [Before the merge](#before-the-merge).
3. Merge the pull request. This is the decision to release. release-please tags the merge and makes the release as a draft, which only maintainers see.
4. `release.yml` builds both APKs without a signature, signs them in a job of its own, attaches them with their [mapping files](#reading-a-crash) and `SHA256SUMS`, puts the entry of the version from [`WHATS-NEW.md`](#what-is-new) above the commits in the notes, says which file to take, and publishes the draft. It also archives the iPhone app, signs it, uploads it to TestFlight, waits for Apple to finish processing it, writes "What to test" from the same entry if the build has no such text, adds it to the group "Friends & Family", and submits it for beta app review when ready. Both signings wait for one approval, and a failure of the iPhone app does not hold up the APKs. The iPhone app is built with the Xcode named as `DEVELOPER_DIR` in the workflow, and the `ios` job of [the checks](ci.md) tests it with the same one. Change both together. Use the same one for a build by hand.

When a step fails, or signing is not switched on, the release stays a draft and nobody sees it. Start `release.yml` by hand with the tag to try again. When the APKs are out and only the iPhone app failed, run the failed jobs of the same run again. A job that got no Mac [starts again by itself](ci.md#when-github-has-no-mac), and its signing asks for approval again. After a failure of `testflight` that job alone runs again. After one of `build-ios` GitHub also repeats the signing and `publish`, which then finds the release published, checks its files against its own `SHA256SUMS`, changes nothing and ends green. It ends red when a file is missing or differs. With an empty tag it only builds, and keeps the unsigned files with the run. With `testflight_version` set to `X.Y.Z` (and `tag` empty), it skips the builds and runs only the step that adds that existing TestFlight version to "Friends & Family" and submits it for beta app review.

The version is written in `android/app/build.gradle.kts` and `ios/project.yml`. Only the release pull request changes it. `versionCode` follows from it: 1.2.3 becomes 1002003.

## What is new

`WHATS-NEW.md` at the root of the repository says in plain words what changed for people, version by version, newest first. It is the only place for these texts:

| Where | What it takes |
|---|---|
| Both apps, **More settings**, **What's new**, and the line on Chats | The build puts the file into the app. See [What's new](../design/whats-new.md) |
| The notes on GitHub | The entry of the version as it stands, above the list of commits |
| "What to test" on TestFlight | The lines for the iPhone, then "Tell us what surprised you, what was hard to read, and where you waited too long. Do not put keys or private chats in a report." |

The agent that prepares the release writes the entry, and a second agent checks it against the commits.

```
## 0.18.0 (24 December 2026)

### New

- Two notices for what you booked: one the evening before, and one when it is time to go, with a button for the way.

### Fixed

- Android: Sending a file to another app works again.
```

An entry with nothing to tell has "Small repairs. Nothing works differently." under its heading, and no list. When only the other phone has lines, the app shows that sentence.

1. **Say what the person can do now, or what no longer goes wrong.** Not what changed in the code.
2. **Only what somebody would notice.** Leave out tests, docs, clean-up and repairs of faults that were never in a release.
3. **New or Fixed.** New is something that was not possible before. A repair is never put under New.
4. **3 to 6 lines for each phone, the most useful first.** At most 500 characters. Several commits on one thing are one line. Nothing to tell is one sentence: "Small repairs. Nothing works differently."
5. **One or two short sentences a line, in the words the app shows.** "Your turn", "Talk anytime". No code words, commit titles, issue numbers or names of libraries.
6. **True as written.** Each line is checked against its commit by somebody who did not write it. No "faster", "better" or "improved" without saying what is different.
7. **Name the phone** when a line is for one only: start it with "Android: " or "iPhone: ". The app leaves the name out.
8. **Honest about faults.** When data was shown, lost or sent wrongly, say so plainly, and what the person has to do, if anything.
9. **Nobody's private matters.** No testers, no real names or examples. A security fault is told without a recipe for using it.

### The entry of the next version

Land the entry on `main` before the release, with the number that the open release pull request carries. release-please rewrites the pull request only when its list of commits changes, and a `docs:` commit does not change it. When the branch of the pull request lacks the entry, bring `main` into it with **Update branch**. Later commits rewrite it as always.

| When | What happens |
|---|---|
| The entry is on `main`, the version is not yet raised | Every build is green. An app shows no entry of a version newer than its own |
| The release pull request has no entry for its version | `theVersionOfTheAppHasAnEntry` is red on both phones, so `gate` is red and nobody can merge it |
| A later `feat` changes the number of the release pull request | The same test is red. Give the heading the new number |
| The entry has more than 6 lines or 500 characters for a phone, or a heading that the apps cannot read | Red in every build |
| A release runs without an entry all the same, such as one for an older tag | `release.yml` warns and goes on: the notes have the commits only, and TestFlight gets only the words for every build |

## The key

Android installs an update only when it has the signature of the version on the phone. All releases are therefore signed with one key, for good. If the key is lost, people have to uninstall and lose what they did not back up.

The maintainer holds the key outside this repository: a PKCS12 file and a `keystore.properties` next to it with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`. Never commit, print or log either one.

The certificate of the release key has this SHA-256 digest. Anyone can compare a download with it:

```
0dff500ad8342687d67f238a9c1074ab2c1d03ccb33369c5c0dc8a34ccf7b8ab
```

Google asks for the SHA-1 digest of the same certificate. The app compares itself with it (`Fingerprint`), so a new key has to be entered there and in the Google project:

```
06:48:D2:01:EE:6F:C4:FE:CE:AD:52:84:6E:59:5C:8E:42:A0:0B:9A
```

## Before the merge

1. `ci.yml` has passed on the last commit of `main`, and on the head of the release pull request, where the check `gate` is required. A workflow made the pull request, so GitHub holds its own run as **Action required** until a maintainer approves it. Approve that run. One that is started by hand on the branch does not help: GitHub [does not count its checks](https://docs.github.com/en/pull-requests/collaborating-with-pull-requests/collaborating-on-repositories-with-code-quality-features/troubleshooting-required-status-checks) for the pull request, and it refused such a merge on 21 December 2026.
   release-please rewrites the pull request after every push to `main`, and each new head needs a run of its own. Merge only the head whose run passed: `gh pr merge --match-head-commit <sha>` refuses any other. Rerun failed jobs only when they broke before their first step or a download was refused, see [when a download fails](ci.md#when-a-download-fails). Any other failure is a fault to fix.
2. Run `make build/release` with `CABOOSE_SIGNING=<path to keystore.properties>`. Without it the APKs come out unsigned, with `unsigned` in their names. Set `CABOOSE_GOOGLE_CLIENT` to the Google client id of the app, or the build has no [backup to Google Drive](../usage/build-and-run.md#google-drive). Leave `CABOOSE_REPORT_TO` and `caboose.reportTo` unset, so that [reports](../usage/build-and-run.md#address-for-reports) go to the address in the source.
3. Install the APK over the previous release on a phone and open it. Chats and sign-ins must still be there.
4. Read the notes in the pull request. They become the list of commits in the release, so edit them there when they are hard to understand. What people should know goes into the [entry](#what-is-new), and a second agent has checked it.

## What GitHub needs

| Setting | Why |
|---|---|
| Environment `release-signing`, with a required reviewer, only for `main` | Each signing waits for a yes, and no other job can read the key |
| Secrets of that environment: `CABOOSE_KEYSTORE` (the PKCS12 file in base64), `CABOOSE_KEYSTORE_PASSWORD`, `CABOOSE_KEY_ALIAS`, `CABOOSE_KEY_PASSWORD` | The key. They are never secrets of the repository, which every workflow on a branch can read |
| Secrets of that environment: `ASC_KEY` (the content of the `.p8` file), `ASC_KEY_ID`, `ASC_KEY_ISSUER`, `APPLE_TEAM_ID` | The [key for App Store Connect](testflight.md#once-at-apple). It has the role Admin and reaches every app of the team |
| Repository variable `IOS_SIGNING` set to `true` | Switches the upload to TestFlight on |
| Repository variable `ANDROID_SIGNING` set to `true` | Switches the signing job on. It fails when the certificate is not the one above |
| Repository variable `GOOGLE_CLIENT_ID`: the [Google client](../architecture/drive-backup.md#google-cloud-project) of the app | Backups to Google Drive. A release without it stops with an error. It is no secret, but [Google does not allow it in public sources](https://developers.google.com/terms) |
| Repository variable `GOOGLE_CLIENT_ID_IOS`: the [client of the iPhone app](iphone-app.md#google-drive), another one in the same project | The same on iPhone. Without it the release only warns, and the app does not show Google Drive |
| A rule for `v*` tags: nobody moves or deletes them | A release keeps the sources it was built from |
| A rule for `main`: the check `gate` is required | See [Checks on GitHub](ci.md) |
| Actions may create pull requests | release-please opens one |

On the free plan, environments and rules work only in a public repository. Do not put the key on GitHub before that.

## What is left out

R8 takes code and resources that nothing uses out of a release build, and joins what is left. That makes the APK about five times smaller. A debug build is not shrunk.

Code that is only found by its name looks unused to R8. `android/app/shrink.pro` names what has to stay, each rule with its reason. Libraries bring their own rules. Do not store or compare the name of a class: R8 may join two classes into one. Try anything new that looks up a class by name in a release build. For ML Kit `release.yml` looks itself: it stops when a class that the manifest names for it has lost its constructor, because the app would then open the plain camera in place of Google's document scanner without a word.

## Reading a crash

Names are not hidden, because the source is open. They still mislead in a trace: where classes were joined, the trace can show the name of another one, and its line numbers are not those of the source. The mapping file of the same APK puts both right. Every release carries `Caboose.mapping.txt.gz` and `Caboose-full.mapping.txt.gz`. For your own build it is in `android/app/build/outputs/mapping/`.

```
gunzip Caboose.mapping.txt.gz
"$ANDROID_HOME"/cmdline-tools/latest/bin/retrace Caboose.mapping.txt trace.txt
```

The trace says `r8-map-id-` and a number in place of the file name. The line `pg_map_id` at the top of the right mapping file has the same number.

## From a debug build

A debug build has another signature, so the first release does not install over it. Make a backup in Settings, uninstall the debug build, install the release and restore the backup. Sign-ins are not in a backup, see [backup and restore](../usage/backup-and-restore.md).
