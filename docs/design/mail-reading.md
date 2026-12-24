---
type: Design
title: Reading mail for a folder
description: How every folder reads its mailboxes, Your shopping and Your health included, the mailbox choice with each source off until turned on, one status line with its states, how a mailbox is named, reading in small steps that resume where they stopped, automatic tries with growing gaps, and the cause line with its one action, on Android and iPhone.
status: draft
tags: [design, folder, mail, shopping, health, resilience, android, ios]
---

# Reading mail for a folder

**Verdict.** Today a folder reads each mailbox in one go that must end within 20 seconds. When it does not, the work is thrown away, the page shows the raw address of each mailbox in amber, "did not answer in time", and nothing else, and nobody tries again. The design reads in small steps, keeps every step, goes on by itself where it stopped, names a mailbox the way the person knows it, and puts the state of the reading in one line at the top of the folder with at most one action. It is one design for every folder; Your shopping and Your health also get the mailbox choice that other folders have on step 2 of New folder.

Screens: `design/mocks/mail-reading.html`, both phones, light, dark and the largest text. All names, shops, addresses and numbers in it are invented.

## What the owner saw

On Android, Your shopping opened on a grey line "New order and shipping mails are read by your server until you close Your shopping.", then two amber lines, each a full mail address with ": did not answer in time.", and nothing else.

| Finding | Where in the code |
|---|---|
| One budget of 20 seconds for all the work in one mailbox | Android `Fan.LIMIT_MS = 20_000` in `mail/Route.kt`; iPhone `MailDesk.most = 20` in `Mail/MailDesk.swift` |
| Your shopping does 11 (Android) or 14 (iPhone) full-text searches of All mail inside that budget, one after the other | `ShopFind.scan` and `FolderWork.candidates` with `BOX = "all"`; iPhone `ShopDesk.findOrders` and `MailDesk.look` |
| Each search on Android opens a new connection, signs in, searches the text of 60 days and fetches up to 20 mails of 30 KB each | `MailHub.list` uses `open().use`, `PARTIAL = 30_000` |
| What a mailbox found before the 20 seconds ran out is dropped | `Fan.out` keeps only finished jobs |
| When all mailboxes miss, one error joins the raw addresses | `Fan.out` and iPhone `ask(_:_:)` throw "address: why." |
| The error is shown in amber as it is, with no action | `ShopUi.kt` `finding.fault` in `C.amberText`; `FolderDesk.why` |
| Nothing tries again, and **Find them** does not come back | `ShopFind.find` sets `findAsked` before the scan; the fault lives in memory only |
| Your shopping reads every mailbox that allows reading | `ShopFind` passes no `Reach`; iPhone `look(…, only: nil)` |
| "Your server" sits next to mail errors, so it reads as the mail server | `SHOP_MAIL_LINE` in `ShopUi.kt` |

So the timeouts are the design of the read, not a slow phone: about 11 sign-ins, 11 body searches and up to 220 partial bodies (some 6 MB) per mailbox in 20 seconds. A large Gmail box rarely makes it, and two of them miss together.

## What the design shares

| Rule | How it shows here |
|---|---|
| Few levers, the app chooses | Batch size, gaps between tries and the order of reading are chosen by the app. The person has one switch per mailbox and, when stuck, one button |
| Plain labels | "Gmail is slow to answer", **Try now**, **Sign in again**, **Where to look** |
| Only offer what the server has | **Try now** is hidden when a try can only fail: no internet, a mailbox that asked to slow down, a sign-in that is needed |
| A source is off until turned on | Each mailbox of a folder starts off. With one mailbox, the start button names it, and the tap is the turning on |
| No message text in logs | The debug log has the folder id, a hash of the mailbox id, the step, the cause kind, the batch size and timings |
| Legible at the largest text | The status line wraps, its button goes full width; no amber text, only an amber lamp beside text in the normal colour |
| Say server | "Your server" means the model server and is never used for the mail provider, which is called by its name |

## Where to look, for Your shopping and Your health

New folder step 2 already lists each mailbox with a switch. The same rows, `MailboxRows`, now serve three places:

| Place | When | What it shows |
|---|---|---|
| New folder, step 2 | As today | The rows, each **off** until turned on (today they start on) |
| Your shopping, the **Find your orders in your mail?** card | First open with a mailbox and a server with a chat model | One mailbox: "Find your orders in Gmail?" **Find them** and **No**. Several: the question, then the rows, all off; **No** and **Find them**, which stays dimmed until one row is on |
| Your health, start card step 2 (slice 2c.1 of [the health folder](health-folder.md)) | Starting Your health with a mailbox | "Look in your mail too?" with the rows, all off. **Start** works with all off |
| The folder menu, **Where to look** | Any kept folder that may read mail | A sheet: the rows, each with its state, and one line on what is read |

The line in the card and the sheet says what happens once. Your bills has its line wherever a mailbox is turned on: step 2 of starting it and its first page, where it stands above the switches and is read first, and the sheet. The line of Your shopping is: "Caboose copies order and shipping mails from these mailboxes to this phone, and your server reads them. It looks for new ones until you close Your shopping." Your health says "letters from your practice and pharmacy" in place of "order and shipping mails". Your bills looks at every mail of the chosen time, so its line says that first: "Your server sees who wrote to you and the subjects, to find bills. Of new mails it also sees the first lines. Caboose copies invoice and payment mails to this phone, and your server reads them. It looks for new ones until you close Your bills." The grey line at the top of the page goes.

**Recommended default.** Off for every mailbox, by the owner's rule that a source is off until turned on. No mailbox is ranked or guessed: Caboose does not know which one the person shops with.

**A mailbox connected later** is off for existing folders. A folder that can read mail shows one row once: "Look in Posteo too?" with **Turn on** and **No**. Either answer removes the row.

**Turning one off** stops reading it and keeps what was already read. Turning all off keeps the folder and its mails; the status line says "No mailbox is turned on" with **Where to look**.

## How a mailbox is named

`MailName.of(box, all)` is pure and shared by test vectors.

| Case | Name on screen | Example |
|---|---|---|
| The only one of its provider | The provider | Gmail |
| Two or more of one provider | The provider and the part before the at sign | Gmail, lena.hartwig |
| Provider "Other" | The domain | mailbox.example |
| Two of one domain with provider "Other" | The domain and the part before the at sign | mailbox.example, lena |

The full address shows in Settings, Connections, and as the second line of a row in **Where to look**, in the normal secondary colour. It is never in a status line, never in amber and never in a log. A screen reader says the same name.

## The status line

One line at the top of the folder, under the title, above **Add** and the step cards. It replaces the grey mail line, the amber fault lines and the "Searching your mail" task line. It takes at most two short lines of text and one button. Tapping the line opens **Where to look**, where each mailbox has its own state.

| State | Lamp | Line | Second line | Button |
|---|---|---|---|---|
| All well | none | "Mail checked today at 18:42" | none | none |
| First read, in progress | amber, a thin bar under the text | "Reading your mail: 34 of about 120" | "What is found shows below as it comes." | none |
| Read, nothing found | none | "No order mails in the last 60 days" | "New ones show here when they come." | **Look further back** (Your shopping only, as today) |
| One mailbox failing, others read | amber | "Gmail is slow to answer" | "Caboose goes on where it stopped, at 18:40. Posteo is read." | **Try now** |
| All failing, same cause | amber | "Your mailboxes are slow to answer" | "Caboose goes on where it stopped, at 18:40." | **Try now** |
| All failing, different causes | amber | The cause of the first mailbox in the list, with "and 1 more mailbox" after its name: "Gmail and 1 more mailbox need you to sign in again" | as its cause | its action |
| Recovered | green | "All read. 12 orders found." | none | none; after the page is left, back to "Mail checked …" |
| No mailbox turned on | none | "No mailbox is turned on" | none | **Where to look** |

On Chats a folder's row keeps the rule of [Folders that keep themselves](dossiers.md#how-it-stays-fresh): amber "Mail could not be checked since Tuesday" after a day. No notification.

### The cause and its one action

The cause comes from the fault the mail code already classifies (`Fault` on Android, `MailFault.Kind` on iPhone), plus the case where the mail came but the model server did not answer.

| Cause | When | Line, for one mailbox | Second line | Button | Tries by itself |
|---|---|---|---|---|---|
| Slow | A step got no answer for 30 seconds | "Gmail is slow to answer" | "Caboose goes on where it stopped, at 18:40." | **Try now** | Yes, smaller steps |
| Cannot be reached | Connect failed, name not found, connection reset | "Gmail cannot be reached" | "Caboose tries again at 18:40." | **Try now** | Yes |
| No internet | The phone has no network | "No internet on this phone" | "Reading goes on when it is back." | none | When the network comes back |
| Signed out | Password refused, sign-in ended, app password needed | "Gmail needs you to sign in again" | "Reading goes on after that." | **Sign in again** | No, after the sign-in |
| Asked to slow down | `Fault.Slow` from the mail server's words | "Gmail asks Caboose to slow down" | "Reading goes on at 19:10." | none | Yes, after at least 15 minutes |
| Certificate | `Fault.Cert` | "Gmail's secure connection did not check out" | "Caboose will not connect. Look at it in Connections." | **Connections** | No |
| Server | Mails are on the phone, the model server did not answer | "Your server did not answer" | "34 mails are on this phone and wait for it. Caboose asks again at 18:40." | **Try now** | Yes |
| Other | Anything else | "Gmail gave an error Caboose does not know" | "Caboose tries again at 18:40." | **Try now** | Yes |

On iPhone the time is not promised, since iOS decides when the app runs in the background. There the second line says "Caboose goes on where it stopped, by itself or when you open this folder."

## Reading in steps

```mermaid
flowchart LR
  A[Search: UIDs only] --> B[Headers, 25 at a time]
  B --> C[Bodies of mails that may fit, 10 at a time]
  C --> D[Server reads them]
  D --> E[Kept, shown on the page]
  E --> B
```

| Rule | Number |
|---|---|
| Connections | One per mailbox per pass, kept open for all its steps |
| Search | One `UID SEARCH` per mailbox with the terms joined by `OR`, the window as `SINCE`; returns UIDs only |
| Order | Newest first, so what matters now shows first |
| Headers | `UID FETCH` of envelope and list headers, 25 at a time. Newsletters and own mails are dropped here, before any body is fetched |
| Bodies | 10 at a time, the first 30 KB each, as today |
| Slow | A step is slow when nothing comes from the mailbox for 30 seconds. There is no limit on the whole read |
| Smaller steps | After a slow step the batch halves (25, 12, 6, 3). After two good steps it doubles, up to 25 |
| Mailboxes | Read side by side; one slow mailbox holds up no other |
| Kept after each step | Per folder and mailbox: the window, `UIDVALIDITY`, the UIDs left to fetch, the oldest UID done, the cause and the time of the next try |
| Resume | The next pass starts at the first UID not done. A changed `UIDVALIDITY` starts that mailbox again; mails already in the folder are known by their Message-ID and not read twice |
| Partial results | Each step's mails go to the server and its orders, letters or entries show at once. Your shopping's card fills as it reads, and **Keep these** works at any time |
| Server side | Mails that came but were not read by the server stay on the phone and wait. Only the server step is tried again, not the mailbox |

### Trying again

| Try | Gap after the failure |
|---|---|
| 1 | 1 minute |
| 2 | 5 minutes |
| 3 | 15 minutes |
| 4 | 1 hour |
| 5 and on | 6 hours |

- A step that works resets the gap to the first one.
- **Try now** starts a pass at once and does not reset the ladder unless it works.
- Opening the folder starts a pass when the last try failed more than 1 minute ago.
- No internet: no timed try; the pass starts when the network comes back.
- Asked to slow down: at least 15 minutes, then the ladder.
- Signed out and certificate: no timed try; the pass starts after a sign-in or a change in Connections.
- Android: a unique WorkManager job per folder, needing a network, at the next time. iPhone: the existing background refresh task and opening the folder, with the network watched by `NWPathMonitor`.
- The waits are for events and the next time; 30 seconds of silence is the only failure bound.

## Edge cases

| Case | What happens |
|---|---|
| A mailbox removed in Connections | Its row leaves **Where to look**; what it brought stays in the folder |
| A folder closed while reading | The pass stops after the current step; nothing more is kept |
| The window moves on while a read is stopped | The kept window is used until the read ends, then the usual look from the last check |
| 0 mails match | "No order mails in the last 60 days", nothing to retry |
| Over 200 candidates | Newest 200, as today; the line counts "of about 200" |
| Phone restarts mid-read | Resumes from the kept step |
| Two folders read one mailbox | Each has its own cursor; they share one connection when they run together |
| The model list has not loaded | **Find them** shows, as today |

## Screen reader

The status line is one element: the line, the second line, then the button as its own element. The progress bar says "34 of about 120 read". A row in **Where to look** reads "Gmail, lena.hartwig@mail.example, slow to answer, switch, on".

## Build

Shared vectors in `android/app/src/test/resources/mail-reading.json`, read by both apps: mailbox names, cause from fault, the line and button for each state, the next try for each failure count and cause, the batch after slow and good steps, and resume from a kept cursor. Each test is seen failing first. No test reaches a real mailbox or server.

| Slice | Android | Tests | iPhone | Tests |
|---|---|---|---|---|
| 1. Names and words, pure | `mail/MailName.kt`, `folders/ReadLine.kt` (state and cause to line, second line, button) | `MailNameTest`, `ReadLineTest`, both reading `mail-reading.json` | `Mail/MailName.swift`, `Folders/ReadLine.swift` | `MailReadingTests.namesFollowTheSharedCases`, `linesFollowTheSharedCases` |
| 2. The status line | `ui/FolderReadLine.kt`; `shop/ShopUi.kt` drops `SHOP_MAIL_LINE` and the amber fault; `ui/FolderPage.kt` puts it under the title | `FolderReadLineUiTest.oneSlowMailboxShowsTryNow`, `noInternetHasNoButton`, `theLargestTextStacksTheButton`; `ContrastTest` on the lamp | `UI/FolderReadLine.swift`; `Shop/ShopFolderPart.swift`; `UI/FolderPage.swift` | `FolderUITests.testOneSlowMailboxShowsTryNow`, `testReadLineAtTheLargestText`; `InkTests` |
| 3. Steps and resume | `mail/ReadPlan.kt` (pure), `folders/MailCursor.kt` (Room table `mail_reads`, migration), `MailHub` keeps one connection per pass; `FolderWork.search` and `candidates` read through the plan; `Fan` keeps finished steps | `ReadPlanTest.aHangOnStepThreeResumesAtStepThree`, `slowHalvesTheBatch`, `twoGoodStepsDouble`, `newUidValidityStartsOverWithoutDoubles`; `MailHubTest.oneSignInPerPass` | `Mail/ReadPlan.swift`, `Folders/MailCursor.swift` (SwiftData), `MailDesk.look` | `ReadPlanTests` with the same four cases |
| 4. Trying again | `folders/ReadRetry.kt` (pure ladder), `FolderWatch` enqueues unique work with a network constraint | `ReadRetryTest.followsTheLadder`, `signedOutWaitsForSignIn`, `slowDownWaitsFifteen`; `FolderWorkerTest.networkBackStartsAPass` | `Folders/ReadRetry.swift`, background refresh and `NWPathMonitor` | `ReadRetryTests`, `FolderUITests.testOpeningAfterAFailureTriesAgain` |
| 5. Where to look | `ui/MailboxRows.kt` from `FolderStart` step 2; `ShopFind` takes `Reach`; folder menu row; `folders` gains `boxes` | `ShopUiTest.oneMailboxNamesItInTheButton`, `severalStartOff`, `findThemNeedsOneOn`; `FolderStartUiTest.stepTwoStartsOff`; `MigrationTest` | `UI/MailboxRows.swift` from `FolderMany` step 2; `ShopDesk.findOrders(only:)` | `ShopTests.theFindCardNamesItsOneMailboxAndSeveralStartOff`, `FolderUITests.testWhereToLookSheet` |

**Order.** 1, then 2 and 3 in parallel, then 4. Slice 5 stands alone and waits for the owner's answer on the default. Your health uses all of it when its slice 2c.1 is built. Each slice is whole on its own on each phone.

## Decided

The owner, 20 December 2026: take the recommended answers.

| Question | Decision |
|---|---|
| Mailboxes start off on New folder step 2 too, not only for Your shopping and Your health | Yes: one rule everywhere, and with one mailbox the button names it, so it costs no tap. |
| A mailbox connected later: ask once per folder, or stay off silently | Ask once, one row with **Turn on** and **No**. |
| A notification when a folder could not read mail for days | No: the amber line on Chats after a day is enough. |
| The gaps 1, 5, 15, 60 minutes, then every 6 hours | Yes. |
| Let the person rename a mailbox | No: provider and name part are enough, and it is one more lever. |
