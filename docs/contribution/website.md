---
type: Guide
title: The website
description: How the public landing page is laid out, built, checked and deployed, and the rules for what it may say.
status: stable
tags: [website, cloudflare, contribution]
---

# The website

The landing page for `caboose.roundhouse.is` lives in `site/`. It is static HTML and CSS with no JavaScript, no third-party request and no tracker. These docs are not published with it.

| Path | Holds |
|---|---|
| `site/index.html`, `site/404.html` | The page and the not-found page |
| `site/privacy/index.html` | The [privacy policy](#the-privacy-policy) of both apps and of this website |
| `site/assets/css/site.css` | Colours, type, layout and the demos |
| `site/assets/fonts/` | Archivo and JetBrains Mono subsets with their OFL licences |
| `site/brand/` | The mark, lockups, avatar, icons and social cards, with their sources. Its `README.md` says which file is for what |
| `site/_headers` | Security headers and cache rules, read by Cloudflare |
| `site/wrangler.jsonc` | The Worker `caboose`: static assets only, serving `site/dist` |

## Build

| Command | Result |
|---|---|
| `make site/build` | Assembles `site/dist`. Needs only `sed` and `cp` |
| `make site/serve` | Builds and serves on `127.0.0.1:8792`, without `_headers` |
| `make site/brand` | Draws the brand files, the icons and the social cards again. Needs `uv`, and a container for the PNG files |
| `make site/clean` | Removes `site/dist` |

## The one action

`SITE_DOWNLOAD_URL` in the `Makefile` is where every "Get Caboose" button leads: the latest GitHub release. `SITE_TESTFLIGHT_URL` is the public link to the test version for iPhone, a plain link and no button. The APK people download there is the `play` flavor: Play Protect stops the `full` one, see [Build flavors](../architecture/build-flavors.md). The page says that Android asks once to allow installs from the browser, and that the app does not update itself.

## The privacy policy

The policy is served at `/privacy/` and linked in the footer, and both apps link to it in Settings under About. It is in effect since 13 December 2026. A change of its text is published only after the owner has read it.

| To change | Where |
|---|---|
| The text | `site/privacy/index.html` |
| The date, with every change of the text | `SITE_PRIVACY_DATE` in the `Makefile` |
| The contact address | `SITE_CONTACT` in the `Makefile`. The app has its own default for reports, see [Address for reports](../usage/build-and-run.md#address-for-reports) |

Every sentence in it is a fact of the code of both apps. A change that makes something leave the phone, keeps something new or asks for a permission changes the policy in the same pull request, and the [answers for the stores](../reference/store-privacy-answers.md) with it. The test version for iPhone has a part of its own, because there Apple sends us crash reports. It makes no promise that the code does not keep, and does not call the app audited or certified.

## The demos

| Section | Form |
|---|---|
| One request and what comes of it, Connect a service, Live with the camera, A picture and its change | A phone with steps |
| Something in the post: a letter, a bill, a folder | A phone with screenshots, one for each situation |
| Worth keeping: documents, files, search. Worth doing twice: timetable, mail, skills | One small picture each, no phone. Another one is one more list item |
| Data | Text |
| What you need | Four cards that answer "Do you have an AI server?", the download, text |

A demo with steps is a group of radio buttons. CSS `:has()` shows the parts of the phone whose `data-s` lists the checked step, and labels inside the phone check the next one. They therefore work by keyboard and without JavaScript. The phone is hidden from screen readers, because the step texts say the same. A browser without `:has()` shows all parts in turn. With reduced motion, parts appear at once.

The phones are drawn in HTML and CSS, apart from [the paperwork](#the-paperwork-screenshots), so there is no screenshot to take again. When a screen changes, read its words in `android/app/src/main/java/app/caboose/ui/` and change them in `index.html`.

`caboose-day.webp` and `caboose-night.webp` are pictures that Caboose drew, resized, with no metadata. The second is a change to the first. The page says that they are real, and the words in the phone are the ones that made them. The server used could not edit images, so the page shows the line `Drawn again from the new description`. The Live demo has no sound, and what its camera sees is a drawing.

## The paperwork screenshots

`paper-letter`, `paper-bill` and `paper-folder`, each `-light.webp` and `-dark.webp`, are screens of the Android app, and the page says that they are real and their content is made up. When one of these screens changes, take it again.

| What | How |
|---|---|
| Phone | An emulator of its own with the `play` debug build, 800 x 1800 at 320 dpi, the demo mode of the status bar |
| Content | A stand-in server and mailbox on the computer. Invented names, the example IBAN `DE89 3704 0044 0532 0130 00`, no logo |
| File | Lossless WebP, so that the ground has the colour of the page, no metadata, 800 x 1800 |

The line "Bills and folders are in the Android app only" is the one place to change when the iPhone has them.

## Text size and contrast

| Rule | How |
|---|---|
| Text to read follows the text size of the browser | Its size is in `rem` and the widths of the layout are in `em`. At 200% a wide window gets one column, and the steps of a demo stand in two rows or more on a phone |
| The phones and small pictures keep their size | They are in `px`. Drawn ones are hidden from screen readers, because the text beside them says the same. Screenshots and pictures have alt text |
| Text has 4.5:1 | The colours are those of `design/tokens.css` |
| The outline of what can be tapped has 3:1 | `--edge`. `--line` only parts things |
| What can be tapped is 48 px high | Links that stand alone, steps and buttons |

Look at 360, 400, 700 and 1280 px, light and dark, and at 360 px with a text size of 200%.

## The message

The headline is "Gets it done. With your AI." The page, the share card, the README and the repository lead with what Caboose does: documents, pictures, mail, calendar, research, voice, timers and your services, with the AI the person chooses.

- The first demo opens on a result people want. A question for permission may be one of its later steps.
- That Caboose asks before it acts is a fact, not the message. The page says it once as text, beside what leaves the phone, and says there that it can be turned off.
- The cards show one request and several things that came of it. They are read at 300 px wide in a chat, so they hold few and large words.
- "A Roundhouse project" stands on the cards, in a band of its own on the page and in the footer. The first screen does not carry it.

The share card is `site/assets/img/share-card.png`. Chat apps keep a picture by its address, so a new card gets a new file name, in the `Makefile` and in the `og:image` and `twitter:image` tags. The social preview, `site/brand/github-social.png`, is uploaded by hand in the settings of the repository.

## What the page may say

- Every claim is true of the code on `main`. Check it against [Usage](../usage/index.md) and the source, and update the page when the behaviour changes.
- Words inside a phone are the app's own words, apart from chat content. The page says that some controls are left out. When a screen of the app changes, the phone that shows it changes too.
- Places, services and results in the demos are made up, and the page says so. Nothing is presented as a recording. The two real pictures and the three real screens are labelled as real.
- It does not say that no other app does something. The demos show what Caboose does.
- It says that Caboose needs an AI server and has no model, and it names what leaves the phone.
- The choices of a server have the words of [the first page](../design/hosted-providers.md#the-first-page) of the app. Roundhouse is marked as recommended and stands beside the person's own computer, in a card of the same size.
- It says server for what answers and service for what gives more tools, as [the app does](../design/plain-words.md).
- Nothing that is not built or not released is shown. The download is the `play` flavor, so what only the `full` one does, such as missed calls, reply help and screen control, is not on the page.
- Mail names only the app password, which is how a new Gmail account is added. Google Drive backup is named beside the folder: its Google project is in production since 13 December 2026, so every account can sign in.
- The iPhone app is named as a test version, with the link to TestFlight and the oldest iOS it runs on. The demos are the Android app, so the page says which of the parts it shows are not on the iPhone yet. Shorten that list when one arrives, see [Still missing](../design/iphone.md#still-missing).

## Fonts

The three WOFF2 files come from the font files in the app (`res/font`), cut to basic Latin with fonttools. `archivo-display` is fixed at width 68 and weight 900, `archivo-body` at width 100 with weights 400 to 800, and `jetbrains-mono` has weights 400 to 600. A character outside basic Latin, the middle dot, the quotes and the arrow falls back to a system font.

## Deploy

Cloudflare Workers Builds builds and deploys the site from `main` on GitHub.

| Setting | Value |
|---|---|
| Worker | `caboose`, the same as `name` in `wrangler.jsonc` |
| Root directory | `site` |
| Build command | `make -C .. site/build` |
| Deploy command | `npx wrangler deploy` |
| Preview command, other branches | `npx wrangler preview` |

The build needs `make`, `sed` and `cp`, which the build image has. The brand files are committed, so the build needs no browser and no `uv`. It copies only the icons from `site/brand/`. The domain `caboose.roundhouse.is` is attached to the Worker in the Cloudflare dashboard.
