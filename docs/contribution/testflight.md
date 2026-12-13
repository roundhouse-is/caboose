---
type: Guide
title: Send the iPhone app to TestFlight
description: What has to exist at Apple, how a build is archived and uploaded, the answer on encryption, and the texts for testers and for the review.
status: draft
tags: [contribution, ios, release]
---

# Send the iPhone app to TestFlight

No build has been uploaded yet. An archive without a signature builds. Signing, the upload and what Apple checks afterwards have not been tried.

## Once, at Apple

These steps need a person with an account. Nothing in this repository holds a credential or a team id.

| Step | Where |
|---|---|
| A membership in the Apple Developer Program, with the latest agreement signed. Without the signature no app can be added [1] | developer.apple.com, App Store Connect under Business |
| Sign in to Xcode with that account | On the Mac: Xcode, Settings, Accounts |
| Register `is.roundhouse.caboose` as an explicit App ID with App Groups. App Store Connect offers only bundle ids that are registered | developer.apple.com, Identifiers |
| Add the app: iOS, a name that nobody else has, the main language, the bundle id above, and an SKU, any text of your own such as `caboose-ios`. The role has to be Account Holder, Admin or App Manager [1] | App Store Connect, Apps, plus button |
| Give `make` the team id, ten letters and digits | See below |

The second bundle id, `is.roundhouse.caboose.share`, the group `group.is.roundhouse.caboose`, the certificates and the profiles are for Xcode to make during the first signed archive.

The team id is in the membership details at developer.apple.com. Put it in the environment as `DEVELOPMENT_TEAM`, or in `ios/signing.mk`, which git ignores:

```make
DEVELOPMENT_TEAM ?= <team id>
```

## Each build

| Command | What it does |
|---|---|
| `make ios/archive` | Builds `ios/build/Caboose.xcarchive` for a real iPhone. Signed when `DEVELOPMENT_TEAM` is set, otherwise without a signature, as a check |
| `make ios/upload` | Archives, signs for the store and **sends the build to App Store Connect**. It stops when `DEVELOPMENT_TEAM` is not set |

Run `make ios/upload` in Terminal on the Mac itself. Over `ssh` the keychain with the signing key can be locked, and signing then fails.

The version comes from `ios/project.yml` and is raised by the [release pull request](releases.md). The build number in the project stays 1. `ios/upload.plist` leaves it to Xcode, which manages the number at each upload. To know later which commit a build came from, note it next to the number that App Store Connect shows.

After some minutes the build is under TestFlight.

| Testers | How many | Review |
|---|---|---|
| Internal: people with a role in App Store Connect | 100 | None is named [2] |
| External: by mail or a public link | 10,000 | The first build is reviewed, later ones may be [2] |

A build can be tested for 90 days [2].

## What the archive holds

| Part | State |
|---|---|
| Devices | iPhone only, iOS 26.1 and newer, arm64 |
| Share extension | Inside, with the version and build number of the app |
| Icon | One picture of 1024 pixels. Xcode makes the sizes. There is no drawing of our own for the dark and the tinted look, so iOS derives them |
| Launch screen | The colour of the ground, set in the property list |
| Usage texts | Microphone, calendar, reminders, location, alarms and the local network. Photos need none, because the picker of iOS hands over only what is picked |
| Privacy manifest | In the app and in the extension, see [the privacy manifest](../reference/app-store-policy.md#the-privacy-manifest) |
| Debug entries | None. The launch flags for tests are only in debug builds |

## Encryption

`ITSAppUsesNonExemptEncryption` is `false` in the property list, so App Store Connect does not ask at each upload. Read on 13 December 2026:

| What Apple says | Source |
|---|---|
| "Set the value to NO if your app [...] doesn't use encryption, or if it only uses forms of encryption that are exempt from export compliance documentation requirements." | [3] |
| "Typically, the use of encryption that's built into the operating system [...] is exempt from export documentation upload requirements, whereas the use of proprietary encryption is not." | [3] |
| "Your app uses encryption limited to that within the Apple operating system": "No documentation required in App Store Connect." | [4] |
| "Your app uses an industry standard algorithm, not provided within the Apple operating system": a French declaration, only for an app on the App Store in France | [4] |

| What Caboose uses | From |
|---|---|
| HTTPS | `URLSession` |
| Keys and sign-ins | The Keychain |
| Hashes | CryptoKit |
| The backup file: AES, the key from the passphrase, random numbers | CommonCrypto |
| The check value of the backup file (GHASH, the second half of AES-GCM) | Own code, after the published standard NIST SP 800-38D |

| How sure | What |
|---|---|
| Sure | The app has no encryption of its own invention and no library for it. All that makes text unreadable comes from iOS |
| Very likely, not confirmed by Apple | `false` is right. The own code checks that a file was not changed and hides nothing, and iOS has the same standard as `AES.GCM` in CryptoKit. Read very strictly it could count as the second case in Apple's table. That asks for a paper only for the App Store in France |
| Not settled | The law of the United States beyond Apple's question. Apple says that an app with exempt encryption may have to send a yearly report to the government [3]. It is due on 1 February for the year before [5]. Source code that anyone can get is outside these rules when its cryptography is standard [6], and the source of Caboose is public. Whether that also covers the app that Apple hands out was not found. Ask Apple or a lawyer before the App Store |

Apple puts the responsibility for the answer on the maker of the app [7].

## Texts for TestFlight

They go to App Store Connect under TestFlight, Test Information. They are drafts, change them with the build.

**Beta App Description**

> Caboose is a chat app for the AI server you choose: your own computer, Roundhouse, OpenRouter or an AI plan you already have. It answers, looks things up on the web, reads your calendar when you ask, writes documents and listens to your voice. It asks before it changes anything on your iPhone, until you allow it.
>
> Caboose has no AI of its own and no account with us. You need a server or a key, and some services cost money. This is an early version. Make a backup in Settings before you rely on it.

**What to Test**

> Please try these on a real iPhone. So far the app ran only on a simulator.
>
> - Set up your server. Did you always know what to do next?
> - Live: talk to Caboose, interrupt it, use headphones.
> - Set a timer and an alarm, add an event and a reminder.
> - Ask something that needs your location.
> - Leave the app while it answers, and come back.
> - Share a web page, a photo and a PDF to Caboose from another app.
> - Make a backup and restore it.
>
> Tell us what surprised you, what was hard to read, and where you waited too long. Do not put keys or private chats in a report.

**Feedback Email**: `hello@caboose.roundhouse.is`

**Privacy Policy URL**: `https://caboose.roundhouse.is/privacy/`

## Notes for the review

Apple wants a sign-in for an app that needs one, and it must not expire during the review [8]. Caboose has no account of its own, but without a server only the built-in example works, and its words are fixed. So the reviewer needs a server. One of these has to be chosen and made before the first external build:

| Way | What the reviewer does | What the maintainer provides | Against it |
|---|---|---|---|
| A key for an AI plan, such as Gemini, Mistral or Mammouth | **I have an AI plan already**, pick it, paste the key | A key made only for this, with a limit where the service has one | Free use of Gemini lets Google read the messages in some countries. Not every plan has pictures or voice |
| OpenRouter | **No, or I am not sure**, then sign in | A separate account with a little credit, its name and password | The sign-in may ask for more than a password. Its page also leads to a shop, see [open points](../reference/app-store-policy.md#open-before-a-release) |
| A server of your own | **Type an address** | An address on the internet and a key | It has to run during the whole review |

Never put the key or the password in this repository. Enter them only in App Store Connect, and delete them after the review.

Draft, to be completed with the way that was chosen. The field holds 4000 bytes [8]:

> Caboose is a chat app for an AI server that the user chooses. There is no account with us and we run no server. Nothing is sold in the app.
>
> To look around without a server: on the first page tap "See an example". Its words are fixed.
>
> To use the app: [the steps and the key or the sign-in].
>
> Then you can try: "What is on my calendar tomorrow?" (iOS asks for calendar access), "Set a timer for five minutes" (Caboose asks before it sets it), and the round button at the right of the text box for Live (microphone).
>
> The pages for OpenRouter and the AI plans say what leaves the iPhone and to whom, and their button begins with "Agree". Where the user types the address of a server, the page says what goes to it.
>
> Any http address is allowed (NSAllowsArbitraryLoads), because many people run their server at home without a certificate.
>
> "Report this answer", under More at each answer, shows a report that the user can send to us by mail.

Apple also asks for a contact: name, mail and a phone number that begins with + and the country code [8].

## Sources

1. [Add a new app](https://developer.apple.com/help/app-store-connect/create-an-app-record/add-a-new-app/)
2. [TestFlight overview](https://developer.apple.com/help/app-store-connect/test-a-beta-version/testflight-overview/)
3. [Complying with encryption export regulations](https://developer.apple.com/documentation/security/complying-with-encryption-export-regulations)
4. [Export compliance documentation for encryption](https://developer.apple.com/help/app-store-connect/reference/app-information/export-compliance-documentation-for-encryption/)
5. [Annual self-classification](https://www.bis.gov/learn-support/encryption-controls/annual-self-classification)
6. [15 CFR 742.15(b)](https://www.law.cornell.edu/cfr/text/15/742.15)
7. [Overview of export compliance](https://developer.apple.com/help/app-store-connect/manage-app-information/overview-of-export-compliance/)
8. [App Review information](https://developer.apple.com/help/app-store-connect/reference/app-review-information)
