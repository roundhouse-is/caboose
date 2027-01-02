---
type: Reference
title: Privacy answers for the stores
description: The answers for the Data safety form of Google Play and the App Privacy section of the App Store, each with the reason in the code.
status: draft
tags: [privacy, play, app-store, policy]
---

# Privacy answers for the stores

These answers come from the same facts as the privacy policy on the website (`site/privacy/index.html`, see [The website](../contribution/website.md#the-privacy-policy)). When one changes, the other changes too. The store pages were read on 12 December 2026. This is a reading of them, not a ruling.

## What the two stores mean

| | Google Play [1] | App Store [2] |
|---|---|---|
| Collected | Data that leaves the device, to anybody | Data that leaves the device so that the developer or a partner can access it for longer than the request needs |
| Shared | Data passed to a third party. Not counted: what the user starts or agrees to after a clear notice | No separate answer |
| Not counted | Data that stays on the phone, and data that only sender and receiver can read | Data that stays on the phone |

Caboose has no server of its maker. Its maker receives nothing but mails that people send themselves. A report of a problem is such a mail: it names the version, the phone and its system, the page, and the kind and model of the AI server, and the person sees all of it first. Data still leaves the phone, to the AI server the person set up, and that counts as collected for Google. With a ChatGPT plan, OpenAI is that AI server.

## Google Play: Data safety

The answers are for the `play` flavor.

| Question | Answer |
|---|---|
| Does the app collect or share user data | Yes, it collects. It does not share: each transfer goes to a service the person set up, or follows a request of theirs |
| Is all of it encrypted in transit | No. The app allows `http://` for a server at home, so "Yes" would be untrue |
| Can people ask for their data to be deleted | There is nothing at the maker to delete. Data on the phone is deleted in the app. Choose "No" unless the form offers this case |
| Account creation | The app has none |

| Data type | When it leaves the phone | Goes to |
|---|---|---|
| Other in-app messages | Every message in a chat. The start of past chats, to find them by meaning | AI server |
| Emails | When Caboose reads a mail, with its conversation and the mails the person sent, a mail rule judges one, or an open folder reads the mails of its matter. In each mailbox that may be read, mails that may be about a parcel to pick up. Your shopping reads the mails found with words such as “order”, “delivery”, “ride” and “taxi” (and attached PDFs inside those mails), which can name what was bought, the way of a ride, the amount and the means of payment. Your bills sends the name, the domain and the subjects of everyone who wrote in the chosen time, the first lines of mails from senders of bills and of every new mail, and bills and payment mails whole. Tidy up sends the start of folder mails, and the sender and subject of up to 12 that the person kept in or took out | AI server. Sent mail goes to the mail provider |
| Email address | Signing in to mail or Google Drive. With a ChatGPT plan, OpenAI tells the app the address, which stays on the phone | Mail provider, Google |
| Photos | A photo added to a chat, a picture that a connected service sends (to a model that can see), a camera frame in Live, a medicine pack or prescription photographed for Your health. For a picture or scanned paper, bill, form, letter or statement, the resized upright image may go to the AI server's OCR or image-capable model when one is listed (for forms, only on first extraction; clean digital PDFs send no image, and translation retries send no image); otherwise the phone reads it | AI server |
| Voice or sound recordings | Live, and speaking a message, when a server listens. Nothing leaves when the phone listens after its download, or for reading aloud with a voice of the phone. Where that download cannot run, the speech recognition of the phone listens, and the sound may go to Google | The server with the speech job, or in Live the server of a realtime model, which gets the sound while the person speaks. What is said while Live looks something up is written down first, by the server with the speech job or by the phone. Google, for its speech recognition |
| Files and docs | A file added to a chat, an attachment of a mail that the person asked about, the words of papers in a folder, a backup to Google Drive. On Android, the papers of a folder in the person's Drive once they said yes. A shared bank statement is read once (temporary file deleted straight away) and never kept in a folder; only confirmed paid marks stay. In Fill a form, raw PDF bytes never leave the phone: first extraction sends the page's extracted words (and no image on clean digital PDFs), translation sends only `{id, label, options, section}` plus context (never locked fields, signatures or saved answers), and retries send only missing or failed labels; a filled copy PDF stays on the phone in Files unless the person shares it | AI server, Google |
| Calendar events | When a question needs them. Events that Caboose adds, changes or takes out are written on the phone, and the calendar account syncs them. Those of a calendar through a mail account are written there | AI server, the calendar server of the mail account |
| Contacts | Read on the phone when a question needs them (`contacts_read`, at most 10 matching entries). Never the whole address book, and never written back | AI server |
| Approximate and precise location | The town and the country with each message once the location is allowed. The exact position when a question needs it. For the time to leave: the position while the page of a folder is open on the day of a booking, or the place of a stay or of the booking before, also with the folder closed. After Directions: every few minutes for at most 2 hours, with a notice, compared on the phone only. The address lookup of the phone (the town for the messages, town and clinic addresses in Find a doctor, the company, town and address of a rental car branch, and the addresses of bookings and appointments) | AI server for the town and for a question. MET Norway for a forecast, rounded to about a kilometre, and the stops of a trip for its packing list. Transitous for the time to leave and the ways between the planned stops of a day, rounded to about 100 m. The address service (Google on most phones) |
| Web browsing history, in-app search history | Search words (including specialty, town and language in Find a doctor; insurance stays on the phone; the place or the town of the person for a forecast when MET Norway does not answer; company, town and country of a rental car whose mail has no address; the name of a product to watch, also with a word such as “buy” and again once a week; and, when **Resolve new merchants automatically** is on (default) or **Look up** is tapped, only the bare merchant name and country code once per unknown non-delicate, non-medical merchant in **Your bills**, never amounts, IBANs, invoice numbers, addresses, mail text or customer names), with the country and language codes the search leans to, from the phone's region and language or a place named in the message, opened pages (including watched shopping pages fetched once a day, the pages of up to 10 shops when the person adds a watch by name, shop pages that only open in the browser of the app, with its cookies, clinic pages, up to two pages of a rental company, and the page and addresses of a link the person asked to be set up from), the address of a public page whose words the decision model judged not to be its main content, or that turned the phone away (to the free readers Parallel, Firecrawl or Exa, or Kagi when its sign-in exists), and up to 6 page pictures per part read for the AI server's vision model | AI server, the search service or free reader that answers (Parallel, Tavily, Firecrawl, Exa, DuckDuckGo or Wikipedia by default, or the person's own keyed service first), the websites |
| Other user-generated content | Instructions, memories and skills in the prompt. What stands under About me, to say what fits, and what it says of travel and food, to plan a day of a trip. What the person wrote about somebody in Your people, when a chat names them. Memories and the start of documents, to find them by meaning. Names and addresses of up to 20 places the person said are not for them, when an answer could suggest places | AI server |
| Device or other IDs | Collected when Google's document scanner or Google ML Kit Translation is on (Android defaults): Google ML Kit sends a per-installation identifier for diagnostics and usage analytics. The phone's model and Android version also go to the AI server when a question asks for them. The ChatGPT sign-in gives OpenAI a random name made for it, which identifies neither the phone nor the person | Google (ML Kit, when on), AI server |
| App info and performance (diagnostics) | Collected when Google's document scanner or Google ML Kit Translation is on (Android defaults): Google ML Kit sends device manufacturer, model, OS version, build, hardware accelerators, package name, app version, latency, API config, feature version, event types and error codes (plus input/output sizes for Document Scanner). Document images, output PDFs and form text never leave the phone for Google (form text stays on the phone after ML Kit's per-language model download). See also the WebView note below | Google (ML Kit, when on) |
| Crash logs | Not collected by the app | |
| Health info | What a question needs of Your health, such as medicines, allergies, diagnoses and appointments, and the words of its papers. The diagnoses, to pick places to eat for a day of a trip | AI server |
| SMS, call log, payment | Not collected | |

For each type that is collected: the purpose is app functionality, it is optional, it is not for advertising or analytics, and it is not only kept for the moment, because the AI server decides that.

When a person connects a computer in [Your computer](../design/your-computer.md), the phone opens an encrypted direct line (Tendril) to the user's own computer on the local network or a private tunnel of the user. Shipped builds have no relay, no cloud component and no third-party computer service. Nothing connects until the user pairs a computer with the camera (the pairing square is read on the phone). Requests and files sent to that computer go only to the computer the user connected, or to an AI service configured there that the user allowed. Sync `site/privacy/index.html` (including Camera and Local network permission descriptions) and `SITE_PRIVACY_DATE` in `Makefile` with these disclosures and have the owner read them before publishing, see [The privacy policy](../contribution/website.md#the-privacy-policy).

For Google ML Kit Document Scanner (on by default on Android, switchable off under Settings, **More**, **Scanning**): scanned pictures and PDFs stay on the phone and are never sent to Google. Google receives non-image diagnostics and usage data (device model, app version, an installation ID, timings and error codes), encrypted in transit over HTTPS and not shared with third parties. Mark those entries as **App functionality** and **Analytics** (optional, because the user can switch the scanner off and use the plain camera).

For Google ML Kit Translation (on by default on Android, switchable off with **Translate forms on this phone** in Settings): each needed language model (around 30 MB) downloads through Google Play services after a one-time prompt (**Get language** / **Not now**). No form text leaves the phone after the model downloads. Google may receive non-image diagnostics and usage data (device model, app version, an installation ID, timings and error codes), encrypted in transit over HTTPS and not shared with third parties. Mark those entries as **App functionality** and **Analytics** (optional, because the user can switch off **Translate forms on this phone**).

The WebView of Android can send diagnostic data to Google if the person allowed that for the phone, and it checks addresses with Safe Browsing [3]. The app turns neither off. `android.webkit.WebView.MetricsOptOut` in the manifest would end the first.

The `full` flavor is not on Google Play. There, text of allowed notifications and of the screen also goes to the AI server.

## TestFlight

Apple collects crash reports and usage data of a test version and passes them to the maker. A tester cannot turn that off. Somebody who joined through a public link has no name and no mail address there, unless they enter one with their feedback [8]. The policy says so in a part of its own.

## App Store: App Privacy

| Question | Answer |
|---|---|
| Is data collected | "Data Not Collected" fits if the AI server, which the person picks and whose terms they accept, is not a partner of the maker. This is the one point that needs a decision, because the server may keep what it gets |
| Otherwise | Health (what a question needs of Your health), Photos or Videos, Audio Data, Precise Location, Coarse Location, Emails or Text Messages (mails that Caboose reads, folders), Other User Content, Search History, Other Data Types (calendar, contacts matched by `contacts_read`). Purpose: App Functionality. Not linked to the person by the maker, not used for tracking. Location also goes to Apple Maps for the time to leave, rounded to about 100 m. |
| Tracking | No |

The safe choice is the second row. Declaring more than needed does no harm, and a wrong "not collected" can end in a rejection.

The review rules ask an app to say where personal data goes to a third-party AI and to get permission first [4]. The pages for OpenRouter and for the known plans say what leaves the iPhone and to whom, and their button begins with "Agree". The pages for an address and for a computer at home say under the address what goes to that server. They have no button to agree, because the person types the address. Connecting a computer in [Your computer](../design/your-computer.md) scans its square with the camera and talks directly over the local network or the user's private tunnel, with no relay and no third-party computer service in shipped builds. Export compliance for Tendril (`ComputerLine`) on iOS declares non-exempt encryption (`ITSAppUsesNonExemptEncryption: true`) because release builds use standard Rust cryptography outside iOS; no French declaration is required while France is not in App Store distribution, see [Encryption](../contribution/testflight.md#encryption).

The iPhone app has a privacy manifest, `PrivacyInfo.xcprivacy`, and a link to the privacy policy in Settings, which rule 5.1.1 wants [4]. The manifest says that nothing is collected. If the second row above is declared, the manifest has to say the same.

## What the stores ask of the maker

| | Google Play | App Store |
|---|---|---|
| Privacy policy | A public address that is no PDF, linked in the Play Console and in the app. It names the app or the developer and a point of contact [5] | An address in App Store Connect and a link in the app [4] |
| Postal address | Not in the policy. A personal developer account has to give a legal address. Google shows the name, the country and the mail address, and the full address only for an account that earns money on Google Play [6] | Not in the policy. Someone who counts as a trader in the EU has to give an address, a phone number and a mail address, which the store shows. Others state that they are not a trader [7] |

## What differs on the iPhone

| | On iPhone |
|---|---|
| Not there | Sign-in to Google via OAuth for mail (uses an app password; Microsoft OAuth is supported) |
| Nowledge Mem | A server that the person adds with its address and key. It gets what is searched and saved there, and whole chats only after the person turns sync on |
| Calendar, reminders, alarms | It reads, adds, changes and takes out calendar events, and adds reminders and alarms |
| Contacts | Reads up to 10 matching entries on the phone when asked (`contacts_read`), including iOS 18 limited access |
| Location | Read for an answer, for the town with each message, from a position that iOS already has, and for the time to leave while the page of a folder is open on the day of a booking, and once when the person allows it there. Only while the app is on the screen. Apple looks addresses up, and gives the travel time between two points rounded to about 100 m, also from a stay or a booking without the location allowed. For a place alert, and for the arrival after Directions, iOS compares the position by itself, and Caboose does not get it |
| Backup | A file, when the person asks for one, and every week once they chose a folder or signed in to their Google Drive. The passphrase stays in the Keychain of this iPhone |
| Forms | Clean digital PDFs send extracted words only (no image). Apple Translation (iOS 26.1+) runs on-device after a one-time pack prompt (**Get pack** / **Not now**), default on with opt-out (**Translate forms on this phone**). No form text leaves the iPhone and no extra App Store collection applies when translating on-device |
| Voice | A voice of the iPhone can read answers. What iOS lists is on the phone. When the iPhone listens after its download, the sound stays on it. Where that cannot run, the speech recognition of iOS listens, and the sound may go to Apple |
| Required reasons | Free space before the download for listening (E174.1), and the size of its own files in the speech runtime (C617.1) |
| After leaving the app | An answer goes on for a while. The notice and the Live Activity hold nothing of the chat. The notice of a place alert names the place |
| Folders | Caboose searches the mailbox for open folders also when iOS starts it in the background, and the server reads what came. A notice names the folder only when the iPhone hides it until it is unlocked. A chat sends the server what it reads from Your health to answer, such as medicines, allergies and appointments, also while the folder is locked |
| Scheduled runs | A run that the person added sends its instruction to the server, and what its tools find, also while the app is closed when iOS starts it. Its notice shows the name of the run and its answer. With the lock on, a run that was given anything of Your health says only that the result is ready |
| The phone's own backup | Settings can be in it, with the address of the server and the instructions. Chats, folders, memories, skills, pictures, connections and keys are not |

## Sources

1. [Data safety section](https://support.google.com/googleplay/android-developer/answer/10787469)
2. [App privacy details](https://developer.apple.com/app-store/app-privacy-details/)
3. [Manage WebView objects](https://developer.android.com/guide/webapps/managing-webview)
4. [App Review Guidelines, 5.1](https://developer.apple.com/app-store/review/guidelines/#data-collection-and-storage)
5. [User Data](https://support.google.com/googleplay/android-developer/answer/10144311)
6. [Information shown about developers](https://support.google.com/googleplay/android-developer/answer/13628312)
7. [Trader requirements in the EU](https://developer.apple.com/help/app-store-connect/manage-compliance-information/manage-european-union-digital-services-act-trader-requirements/)
8. [TestFlight, Privacy and Data](https://testflight.apple.com/)
