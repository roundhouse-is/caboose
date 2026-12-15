---
type: Reference
title: App Store rules for servers and services
description: What Apple's review guidelines say about signing in to a service that sells credit, what Caboose does and leaves out on iPhone because of it, and what to ask before a release.
status: draft
tags: [ios, policy, sign-in, setup]
---

# App Store rules for servers and services

Read on 12 December 2026 in the [App Review Guidelines](https://developer.apple.com/app-store/review/guidelines/), last updated on 16 October 2026. This is a reading of the rules, not a ruling: only a review by Apple decides. The same questions for Android are in [Google Play policy](play-policy.md).

## What was decided

Caboose is free and sells nothing. The services it connects to do sell something. On iPhone it therefore says less about money than any Android build.

| Question | Rule | What Caboose does |
|---|---|---|
| A link to a page that sells credit | 3.1.1(a): outside the United States, apps "may not include buttons, external links, or other calls to action that direct customers to purchasing mechanisms other than in-app purchase" | No such link. Mammouth sells credit on the page with its keys, so that place is named in words. The key pages of Mistral, Gemini and Ollama are linked |
| Words that ask to buy | 3.1.3: the apps that may use another way to pay "cannot, within the app, encourage users to use a purchasing method other than in-app purchase" | No "Add credit", as a button or as advice. When credit is used up, the card says so and nothing more. What the server said about it is not quoted, because it often asks to add credit |
| A ChatGPT plan | 3.1.1(a) and 3.1.3 as above | **Manage usage** opens the usage page of ChatGPT, where a person sees and limits what Caboose used. It sells nothing. No page, button or text says how to get or upgrade a plan. The page of the plan only says that Plus or Pro is needed |
| What a service costs | No rule against stating it was found | The page says who is paid and where it stops, before anybody agrees |
| A message goes to a company | 5.1.2(i): "You must clearly disclose where personal data will be shared with third parties, including with third-party AI, and obtain explicit permission before doing so" | The page of each service says what leaves the iPhone and to whom. Its button begins with **Agree** |
| Using a service of somebody else | 5.2.2: "ensure that you are specifically permitted to do so under the service's terms of use" | OpenRouter documents its sign-in for other apps, and the plans give out keys for them. Their terms were not read for this page |
| A sign-in with another company | 4.8 asks for a second choice when that sign-in makes the account of the app | Does not apply. Caboose has no account, and a person can always type an address |

One set of texts is used for every country, although the rule for the United States is looser.

## The privacy manifest

`ios/Caboose/PrivacyInfo.xcprivacy` is in the app and in its Share extension. App Store Connect takes no app that uses a listed system call without a reason.

| Entry | Value | Why |
|---|---|---|
| System calls that need a reason | User defaults, `CA92.1` | The app reads and writes its own settings. No other call on Apple's list was found in `ios/` |
| Tracking | No, and no domains | |
| Data that is collected | None | Apple means data that the maker of the app or a partner can read for longer than a request needs. The makers of Caboose get nothing |

The privacy policy opens from About in Settings. Guideline 5.1.1(i) asks for the link inside the app too.

## Open before a release

| Item | Why |
|---|---|
| The sign-in page of OpenRouter also leads to its shop | It is opened to sign in, not to pay, but a reviewer may see it as a way to another purchase. Ask Apple in writing before a build with it goes to the store. Without it, the key can be made in a browser and pasted |
| Which exception fits an app that uses an account of another company | 3.1.3(f) is for free companions of a paid web tool and names four kinds. AI is not one of them |
| Whether a script that the model wrote falls under 2.5.2 | It only calculates, with the JavaScript of iOS, and nothing is downloaded. The rule does not name it, see [Code on iPhone](../architecture/code-on-iphone.md#what-apple-says). Ask with the question above. TestFlight need not wait |
| The privacy label in App Store Connect | It has to say the same as the manifest. "None" holds only when the server that the person picked is no partner of the makers. If that is in doubt, declare photos, sound, other user content and search history for the function of the app, in both places |

## Checked and not found

- A rule that names a service where the person brings an own key.
- A statement on whether a server that the person runs is a third party. Caboose names the server in either case.
