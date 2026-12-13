---
type: Design
title: Lessons from Mammouth
description: What Mammouth AI's phone app does well for people who are not technical, what its reviews say, which of its faults Caboose shares, and a ranked shortlist of improvements.
status: draft
tags: [design, research, ux]
---

# Lessons from Mammouth

[Mammouth](https://mammouth.ai) sells one subscription to many companies' models, in a web app, an Android app and an iPhone app. This page looks for what Caboose can learn from it. Ideas that are built are marked in section 5. Mock for ideas 1 to 3: `design/mocks/lessons-mammouth.html`.

Read on 12 December 2026 from public pages only: both store listings with their screenshots, the help pages, 156 store reviews and two independent reviews. Nobody signed in or installed the app, so its behaviour is read, not tried. **(inferred)** marks a conclusion of ours.

## 1. In short

1. **People love a second opinion, not a model menu.** Asking another model again is the feature Mammouth is built around. Choosing a model is also what confuses people. Caboose can offer the first without the second.
2. **The first minute decides.** The largest complaint by far is a wall before anything can be seen. Caboose has a wall too: it asks for a server address and a key.
3. **Files are where trust breaks.** People cannot get a file in, or cannot get one out. Caboose is weak on both.

Caboose should also keep what it does right: it says which model wrote an answer and never moves a chat to another model without saying so.

## 2. What the app is good at

| Topic | What it does | For a person who is not technical |
|---|---|---|
| First use | Account, plan, then one text box and the word Auto [P1][R] | The chat looks simple. The wall before it is the main complaint |
| Choosing a model | Seven kinds, such as Light and Reasoning, then brands [H2]. Auto picks by the message [H5] | Auto is the good part. The rest needs a long help page |
| Asking another model | **Reprompt with**, a button under your message, with eight brands [P1]. Any earlier message can branch off [H5] | The best idea in the app. By Mammouth's own count 34% of text requests and 41% of pictures are asked again [H2] |
| Projects and assistants | One thing for both: a name, instructions, files and a model, and it holds its chats [H3] | One idea to learn instead of two |
| Pictures, video, music | In the same chat. Shape is set with words such as 16:9 [H6] | Easy to start. Four reviews report that video crashes the app |
| Voice | Dictation, read aloud, and live voice with captions that can search and knows the chat [H5] | Strong on paper, mixed in reviews |
| Web search | Source cards above the answer, small numbers in the text [P1] | Clear where an answer comes from |
| Documents | Up to 50 files in a chat, scans up to 50 pages [H1]. Writes Word and PDF files [P1] | Far ahead of Caboose |
| Connectors | Four ready ones and any public MCP server. Local addresses are refused [H4] | Caboose can reach a server at home |
| Limits | A budget for every three hours, then a lighter model goes on [H1]. A page shows the use [H5] | Work never stops. The help does not say that the chat tells you |
| Sharing, history | Links to chats, shared assistants, search, pins, moving many at once, import [H5][H7] | One review calls the export easy |
| Home screen | An icon opens one assistant in text, voice, dictation or camera [H8] | Small and useful |

## 3. What reviews say

**Read: 156.** 141 on Google Play, which is every review with text that its public list gave for 22 language and country pairs (93 French, 24 German, 15 English, 9 other), from 28 March to 11 December 2026. 15 on the App Store from France, Germany and Italy. Grouped by hand. One review can be in several groups, and 36 on Play fit none.

Play shows 4.6 stars from 422 ratings. Of the 141 with text, 57 give one star and 51 give five. So people who write are far less happy than people who only tap (inferred). Reviews since version 1.1.0 of 25 November are mostly five stars: 18 of 21. Whether that comes from the new version or from a prompt to rate is unknown.

| Complaint | Play | App Store | Does Caboose share it? |
|---|---|---|---|
| Must pay before seeing anything | 26 | 0 | **Yes, in its own way.** Setup asks for a server address and a key on its second screen (`ui/Setup.kt`). [Hosted and home servers](hosted-providers.md) plans an easier way in |
| Answers weak, or worse than the original service | 17 | 0 | Depends on the server. **Who wrote this** names the model |
| Crashes, or does not start | 15 | 0 | Unknown. There are no public reviews of Caboose |
| Limits reached fast, or not clear | 15 | 0 | No limits of its own. A server that has run out needs its own card, planned in [Hosted and home servers](hosted-providers.md) |
| A file or picture does not go in or come out | 9 | 1 | **Yes, for documents and text.** See the gaps below. Pictures can be saved and shared |
| Models or screens hard to understand | 7 | 1 | **Partly.** One chat model keeps it simple, but `qwen3, asked for auto` is written for experts |
| Voice fails or is limited | 4 | 1 | Partly. Without a speech model on the server there is no read aloud |
| Signed out again and again | 4 | 0 | **Partly.** The server key stays. The Google Drive sign-in ends every 7 days while its project is in Testing ([backup](../usage/backup-and-restore.md)) |
| Forgets what was said | 3 | 0 | By design no: a [long chat](../usage/long-chats.md) is summarized and says so |
| Poor on large screens | 0 | 2 | No, see [adaptive layouts](../usage/adaptive-layouts.md) |

| Praise | Play | App Store |
|---|---|---|
| Good value | 18 | 5 |
| Many models in one place | 16 | 5 |
| European, careful with data | 7 | 0 |
| Easy or practical | 7 | 1 |
| Asking again and comparing | 6 | 1 |
| Own assistants and projects | 4 | 0 |

An independent tester who paid for an account [T1] saw a long document read well, but a short chat lose facts from its first message by the fifth. The tester suspects a silent change to a smaller model and could not prove it. A notice about the limit appeared on the first day. The article quotes 2.1 of 5 on Trustpilot, which we could not open.

## 4. Gaps

| Idea | Caboose | Where it shows |
|---|---|---|
| Ask another model for one answer | **Has**, on Android: [Ask another model](../usage/rich-chat.md#ask-another-model). The model it asks can be set under Models | `ui/AskAnother.kt` |
| Share or save an answer or a chat | **Has**, on Android, also for a research report: [Share or save](../usage/chat.md#share-or-save) | `share/ShareSheet.kt`, `share/ChatPdf.kt` |
| Read whole documents | **Has** on Android: PDF, Word, Excel and more, [all pages](../architecture/documents.md). The iPhone takes one photo and no files | `docs/DocText.kt`, [attachments](../usage/chat.md#attachments), [iPhone](iphone.md) |
| See the app before connecting | **Lacks** | `ui/Setup.kt` |
| Finish an answer after you leave | **Has**, on Android. An answer goes on and says when it is ready | [chat](../usage/chat.md#leaving-while-an-answer-is-written) |
| Select part of an answer and ask about it | **Has** on Android: [use a part of an answer](../usage/chat.md#use-a-part-of-an-answer). On iPhone words can be selected but not asked about. Text in other apps can be sent to Caboose | `ui/AnswerSelect.kt`, [system surfaces](../usage/system-surfaces.md) |
| Start one assistant from the home screen | **Has.** [Add to home screen](../usage/skills.md#put-one-on-the-home-screen) on a skill | `surfaces/SkillIcon.kt` |
| Go from text to voice in the same chat | **Has**, on Android. A button in the text box talks in the open chat | [chat](../usage/chat.md#live) |
| Projects with files and instructions | **Partly.** Skills hold a way of working, and one set of instructions holds for all chats. Chats cannot be grouped | [skills](../usage/skills.md) |
| Source cards | **Partly.** Search asks the model to name sources in its text. Tappable citations are designed, Not built | [research](research.md) |
| Choose the shape of a picture | **Lacks.** Every picture is square, 1024 by 1024 | `net/Rh.kt` |
| Other languages | **Lacks.** The app speaks English only | `ui/`, words are in the code |
| Several pictures at once, changing one, voice, MCP, search in history, pins, the model's name | **Has** | [rich chat](../usage/rich-chat.md), [connections](../usage/connections.md) |

Left out because they do not fit an agent on your own server: plans and quotas, teams, shared links that need a service, and developer tools.

## 5. Shortlist, ranked

Size: S is up to a day, M two to four days, L a week or more, for one app. These are estimates.

| # | What you get | Looks like | Size | Risk and mental load |
|---|---|---|---|---|
| 1 | **Built on Android.** **Ask another model.** A second opinion on one answer, from any server | One line under More opens a list of the chat models your server has. The new answer comes below, with its name. The next message goes to your usual model | M | Reads the chat again, and a home computer may need a minute to load the model. Load: one menu line. |
| 2 | **Built on Android.** **Share or save.** Take an answer, a report or a chat out of the app | One sheet: share as text, save as PDF, save as a text file. It says where the file went | S for text, M with PDF | Chats can hold private text, so steps and attachments stay out. Load: one menu line |
| 3 | **Built on Android.** **Read whole documents.** A lease or a letter, not its first three pages | The file chip says "All 14 pages read". The answer names pages. A scan says that it has no words | M | Long files fill a small model, so read parts when needed, never all in the prompt. Older Android versions may need a library. Load: none |
| 4 | **Built on Android.** **Look around first.** See what Caboose does before finding a server | "See an example" on the first page opens a short chat, marked as an example, with an approval card to try | S | Must never look like a real answer. Fit it to the new first page in [Hosted and home servers](hosted-providers.md). Load: one link |
| 5 | **Built on Android.** **Finish when I leave.** Put the phone away during a long answer | A quiet notice while it works, then "Answer ready", with no chat text in it | M | Android limits such services, and Play asks for a reason. Approvals still wait for you. Load: one notice |
| 6 | **Built on Android.** **Use a part.** Copy one sentence, or ask about it | Hold a word to select, then **Copy** or **Ask about this**, which puts a quote above the text box | S | Selecting across paragraphs and tables is fiddly. Load: none, phones work this way |
| 7 | **Built on Android.** **A skill on the home screen.** "Translate" or "Shopping list" in one tap | **Add to home screen** on a skill, opening a new chat with it loaded | S | Only useful to people who have skills. Load: none until used |
| 8 | **Built on Android.** **Keep talking here.** Go from typing to voice without starting over | Live, started from an open chat, knows it and writes into it. From the bar it starts a new one, as today | M | A long chat makes the first spoken answer slow. Two ways into Live must be told apart. Load: small |

**Start with 1 and 2.** They answer what people praise and what they miss, reuse parts that exist, and add two lines to one menu. Number 1 also gives something to everyone whose server does not use the four names.

### Earlier decisions

- **One chat model for all chats: the evidence supports it.** People value the second answer, and the model menus confuse. One review of 156 asks to pick the model before a chat begins.
- **No model per project: some evidence against.** Four people praise assistants of their own, and those can each have a model. The owner's choice. Our advice is to wait, and let idea 7 show whether skills are enough.
- **Roundhouse as the recommended path: one caution.** The largest complaint is a wall at the start, so the recommended path needs an example before its form (idea 4).
- **Approvals as they are:** nothing found speaks against them.

## 6. What not to copy

| Not this | Why |
|---|---|
| A quiet change to a smaller model when a limit is reached | It saves the moment and costs the trust. Stop, say it, keep the message and offer the choice |
| Asking for an account and a payment before showing anything | The most common complaint |
| A model name with a menu at the top of every chat, and seven kinds of model | It asks the person to know models. Caboose has one setting and a step up |
| Colours, hats and limited-time extras for assistants | More to look at, nothing done |
| A link that sends a prompt by itself | Mammouth's help warns about its own links [H9]. Caboose only fills in a draft |

## 7. Not known

- Everything behind the account: the real steps of sign-up, the menus, the message at a limit, how branches look on a phone, the quality of voice, speed, the settings.
- Trustpilot and Product Hunt refused to open. Videos were not watched: many are paid for, by one count [T1].
- Reviews without text, and Play reviews in languages the public list did not give.
- For idea 5, how soon Android stops an answer in the background. It was not tried. For idea 3 the answer is in [Documents](../architecture/documents.md#pdf).

## Sources

All read on 12 December 2026.

**Stores.** [P1] [Google Play](https://play.google.com/store/apps/details?id=ai.mammouth.application), updated 25 November 2026, 16 screenshots, eight for phones and eight for tablets. [P2] [App Store](https://apps.apple.com/us/app/mammouth/id6761525677), version 1.1.0 of 25 November 2026, nine iPhone screenshots, 4.4 from 13 ratings in France. [R] The 156 reviews on these two. Screenshots are advertising: they show the best case.

**Help pages.** [H1] [Limits](https://info.mammouth.ai/docs/quota-policy/). [H2] [Choosing a model](https://info.mammouth.ai/docs/choosing-the-right-ai-model/). [H3] [Custom mammouths](https://info.mammouth.ai/docs/mammouth-assistant-tutorial/), which also covers projects. [H4] [Connectors](https://info.mammouth.ai/docs/connectors/). [H5] [Release notes](https://info.mammouth.ai/docs/release-notes/), to 26 November 2026. [H6] [Pictures](https://info.mammouth.ai/docs/how-to-generate-stunning-images/). [H7] [Teams](https://info.mammouth.ai/docs/teams/). [H8] [Mobile shortcuts](https://info.mammouth.ai/docs/mobile-shortcuts/). [H9] [Use as a search engine](https://info.mammouth.ai/docs/browser-search-shortcut/). Also [get started](https://info.mammouth.ai/docs/introduction-to-mammouth/), [tips](https://info.mammouth.ai/docs/six-useful-tips-about-mammouth/), [questions](https://info.mammouth.ai/docs/FAQ/) and [prices](https://mammouth.ai/pricing).

**Others.** [T1] [Digitiz](https://digitiz.fr/mammouth), 18 August 2026, a paid account and three tests, says it has no ties. [T2] [Comparateur-IA](https://comparateur-ia.com/avis/mammouth), March 2026, earns from some links, so it was given no weight. [T3] [Android: processes and app lifecycle](https://developer.android.com/guide/components/activities/process-lifecycle), for idea 5: work in an app that is no longer in use may get little time or be ended.
