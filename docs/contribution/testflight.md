---
type: Guide
title: Send the iPhone app to TestFlight
description: What has to exist at Apple, how a build is archived and uploaded, the answer on encryption, and the texts for testers and for the review.
status: draft
tags: [contribution, ios, release]
---

# Send the iPhone app to TestFlight

The app is on App Store Connect as "Caboose: Your AI Assistant", because "Caboose" alone was taken. People join through the public link of the group "Friends & Family", which works once Apple has let a build through. After `release.yml` uploads a build, it waits for Apple to finish processing it, writes "What to test" if the build has none, adds the build to that group, and submits it for beta app review when it is ready for submission. Nobody has installed a build from TestFlight on a real iPhone yet.

| Build | Sent | Last change to the app in it | What Apple said |
|---|---|---|---|
| 0.1.0 (1) | 13 December 2026 | "archive the app for TestFlight" | No errors and no warnings. Ready for testing |
| 0.1.0 (2) | 13 December 2026 | "take an OpenRouter key one has", and the last words of the example | No errors and no warnings. Sent to the review for outside testers the same day |

## Once, at Apple

These steps needed a person with an account, and are done. Nothing in this repository holds a credential, a team id or a key id.

| Step | Where |
|---|---|
| A membership in the Apple Developer Program, with the latest agreement signed. Without the signature no app can be added [1] | developer.apple.com, App Store Connect under Business |
| The group `group.is.roundhouse.caboose`, and the App IDs `is.roundhouse.caboose` and `is.roundhouse.caboose.share` with App Groups, both linked to the group. `is.roundhouse.caboose.widgets`, for Live on the Lock Screen, needs no capability | developer.apple.com, Identifiers |
| The app: iOS, a name that nobody else has, the main language, the bundle id and an SKU [1] | App Store Connect, Apps, plus button |
| An API key for `make`. Its role has to be Admin, because Apple lets no lesser key sign with a certificate that it manages itself | App Store Connect, Users and Access, Integrations |

The file of the API key belongs in `~/.appstoreconnect/private_keys/` on the Mac, readable only by you. The other values come from the environment or from `ios/signing.mk`, which git ignores:

```make
DEVELOPMENT_TEAM ?= <team id>
ASC_KEY_ID ?= <key id>
ASC_KEY_ISSUER ?= <issuer id>
```

Nobody signs in to Xcode, and no certificate has to be in a keychain. So it also works over `ssh`.

## Each build

Each release sends its build from GitHub, see [Releases](releases.md). The commands below are for a build in between, on a Mac.

| Command | What it does |
|---|---|
| `make ios/archive` | Builds `ios/build/Caboose.xcarchive` for a real iPhone, without a signature of the store |
| `make ios/export` | Archives, lets Apple sign it and writes `ios/build/export/Caboose.ipa`. Nothing is sent for testing |
| `make ios/upload` | **Sends the archive of the last `make ios/export` to App Store Connect** |

Look at the exported file before the upload. `codesign -d --entitlements -` has to show the app group for the app and for `PlugIns/Share.appex`.

The version comes from `ios/project.yml` and is raised by the [release pull request](releases.md). The build number in the project stays 1. `ios/store.plist` leaves it to Xcode, which manages the number at each upload. Add a build that was sent by hand to the table at the top. The one of a release is made from its tag.

After some minutes the build is under TestFlight. For a release build, `release.yml` handles waiting, writing "What to test", adding it to "Friends & Family", and submitting it for beta app review. To send a build that was missed or uploaded from a Mac, start `release.yml` by hand with `testflight_version` set to its `X.Y.Z` version.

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
| Usage texts | Microphone, camera, calendar, reminders, location, alarms and the local network. Photos need none, because the picker of iOS hands over only what is picked |
| Privacy manifest | In the app and in the extension, see [the privacy manifest](../reference/app-store-policy.md#the-privacy-manifest) |
| Debug entries | None. The launch flags for tests are only in debug builds |

## Encryption

`ITSAppUsesNonExemptEncryption` is `true` in `ios/project.yml` since 2 January 2027 (0.30.0) because release builds link Tendril (`ComputerLine`), which uses standard cryptography in Rust crates outside iOS. It is not proprietary, so no US CCATS applies. Read on 13 December 2026:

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
| The encrypted line to a computer (Tendril / `ComputerLine`) | Standard cryptography in Rust crates outside iOS (`line/Cargo.lock`: `chacha20poly1305`, `x25519-dalek`, `ed25519-dalek`, `argon2`, `blake2`, `ring`, `rustls`) |

| How sure | What |
|---|---|
| Decided (2 January 2027) | `ITSAppUsesNonExemptEncryption` is `true` in `ios/project.yml` for 0.30.0 because Tendril (`ComputerLine`) uses standard, public cryptography in third-party Rust crates outside Apple's operating system. Not proprietary, so no US CCATS applies. Apple requires the French encryption declaration in App Store Connect only when the app is distributed on the App Store in France [4]; no documentation upload is required while France is not enabled |
| Current distribution | TestFlight only. App Store availability is not set up, so France is not enabled. Before external beta review, create an App Encryption Declaration in App Store Connect with "available on French App Store" set to no and link it to the build, with no document upload |
| If France is enabled later | Before enabling France on the App Store, file the ANSSI French encryption declaration and upload its attestation to App Encryption Documentation in App Store Connect. After Apple approves the declaration, put the App Store Connect code into `ITSEncryptionExportComplianceCode` in `ios/project.yml` for a later build |
| Not settled | The law of the United States beyond Apple's question (including BIS export compliance and annual self-classification). Apple says that an app with exempt encryption may have to send a yearly report to the government [3]. It is due on 1 February for the year before [5]. Source code that anyone can get is outside these rules when its cryptography is standard [6], and the source of Caboose is public. Whether that also covers the app that Apple hands out (now including Tendril's Rust cryptography) was not found. This is not legal advice; ask Apple or a lawyer |

Apple puts the responsibility for the answer on the maker of the app [7].

## Texts for TestFlight

They are in App Store Connect under TestFlight, Test Information. Change them there and here together.

**Beta App Description**

> Caboose is a chat app for the AI server you choose: your own computer, Roundhouse, OpenRouter or an AI plan you already have. It answers, looks things up on the web, reads your calendar when you ask, writes documents and listens to your voice. It asks before it changes anything on your iPhone, until you allow it.
>
> Caboose has no AI of its own and no account with us. You need a server or a key, and some services cost money. This is an early version. Make a backup in Settings before you rely on it.

**What to Test**

`release.yml` writes it for each build: the lines for the iPhone from [`WHATS-NEW.md`](releases.md#what-is-new), and below them these words. A text that a build already has is kept.

> Tell us what surprised you, what was hard to read, and where you waited too long. Do not put keys or private chats in a report.

**Feedback Email**: `hello@caboose.roundhouse.is`

**Privacy Policy URL**: `https://caboose.roundhouse.is/privacy/`

## Notes for the review

Apple wants a sign-in for an app that needs one, and it must not expire during the review [8]. Caboose has no account of its own, so the reviewer gets a key for OpenRouter that was made only for this and stops at a small limit. The key is entered only in App Store Connect and never in this repository. Delete it after the review.

| Without a server | With a server or a key |
|---|---|
| **See an example**, a chat with fixed words and an approval to try. The pages that say what a service costs and what leaves the iPhone | Every question, pictures, documents, Live, and all that Caboose does on the iPhone |

The steps were walked on a simulator with build 2. Not tried there are Live, which needs a microphone, and a timer that really starts, because the simulator of iOS 27.2 refuses alarms. The suggestion about the news searches the web. The field holds 4000 bytes [8]:

> Caboose is a chat app for an AI server that the user chooses. There is no account with us and we run no server. Nothing is sold in the app.
>
> WITHOUT A SERVER
> Tap "Get started", then "See an example". Its words are fixed and nothing is sent.
>
> WITH A SERVER
> Please use this OpenRouter key. It was made for this review and has a small limit: [KEY]
> 1. Copy the key. Open Caboose and tap "Get started".
> 2. Tap "No, or I am not sure". The page says what it costs and what leaves the iPhone.
> 3. At the bottom tap "I have a key", then "Paste". "The key works" appears.
> 4. Tap "Continue", then "Send a first message".
>
> THINGS TO TRY
> - Type "Write two short lines about a red train." and tap the arrow.
> - Tap "Draw a small red train at dusk". A picture can take a minute.
> - Type "Write a short packing list for a weekend by the sea as a document." Tap the card under the answer to open it.
> - Tap +, then "Photo", pick one and ask "What is in this picture?"
> - Tap "Set a 20 minute timer". Caboose asks before it sets it, and iOS asks about alarms.
> - Tap "What is on my calendar today?". iOS asks for access to the calendar.
> - The red round button at the right of the text box starts Live, a spoken chat. iOS asks for the microphone.
>
> The suggestions stand in an empty chat. The button at the top right starts one.
>
> Any http address is allowed (NSAllowsArbitraryLoads), because many people run their server at home without a certificate.
>
> "Report this answer", under More at each answer, and "Report a problem or a wish", the last row of Settings, show a report that the user can send to us by mail.

An answer can say that it wrote a document when the model never called the tool for it. Then there is no card. It happened once in four tries through OpenRouter, although the instructions forbid it. Asking again helps.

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
