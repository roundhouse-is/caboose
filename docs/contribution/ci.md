---
type: Guide
title: Checks on GitHub
description: What the workflows check on a pull request and on main, when the iPhone tests run, and how versions of tools are kept.
status: stable
tags: [ci, github, contribution]
---

# Checks on GitHub

`.github/workflows/ci.yml` runs on every pull request and every push to `main`. It has no secret and can only read.

| Job | Runs | When |
|---|---|---|
| `hygiene` | The pre-commit hooks on every file, a search for secrets in every commit, `make docs/check`, `make site/build` | Always |
| `android` | `make android/check`: lint, unit tests, interface test compiles and the release compile of both flavors in one Gradle run | Something in `android/`, the `Makefile` or the workflow changed |
| `ios` | The unit tests and the first screens of the iPhone app on a Mac. All interface tests when started by hand with **everything** ticked | Something in `ios/`, or what it reads from `android/`, changed. In a private repository only when started by hand, because a Mac costs ten times the minutes |
| `gate` | Fails when one of the others failed | Always. This is the one to require before a merge |

The hooks, the docs and the Android checks are those of `make check`, so a change that passes on your computer passes there. `make check` does not run the iPhone tests.

The `android` job allows 45 minutes and stops each of its two unit-test tasks after 15 minutes. Both tasks run at once and take about 3 min 15 s on this machine; on GitHub's slower runner the green runs took close to 5 minutes, so 15 minutes stops only a hang.

The `ios` job uses the machine and the Xcode of `release.yml`, set as `DEVELOPER_DIR` in both, so the tests compile what ships. Another Xcode can refuse Swift that this one takes. Change both together.

All interface tests take an hour or more on the machines of GitHub, so a push gets only the unit tests and `FirstRunTests`. `FirstRunTests` is a step of its own, so that only a test that fails there gets one more try: a lookup of a text field once did not return for minutes while the app sat idle. The unit tests get no second try. It also leaves out `PhoneEngineTests`, which tests the speech engine of iOS and not Caboose: on a busy machine its list of voices took minutes. And it leaves out the suites that drive a live `WKWebView` or WebKit store (`WebKitPageTests`, `ApprovalWordsWebKitTests`, `BrowserWebKitTests`, `BrowserPrivateAndReadCardWebKitTests` and `BrowserTasksWebKitTests`): on these machines WebKit's process and cookie store stall, show nothing or drop navigations at random, and one commit passed on one machine and failed on the next. It also leaves out six tests that need a real reading of a picture or a live script room: `EscapeTests.nothingGetsOutOfAScript`, which runs a script in WebKit, and `LetterCardTests.aPhotoOfALetterGetsItsCard`, `MailTests.aPhotoOfALetterIsRead` and three of `PaperTurnTests` (`aPageOnItsSideIsFoundAndTurnedBack`, `theUprightPageReadsWell` and `aPageIsLookedAtUprightAndTheServerGetsThatPicture`), which need Vision to read the words of a photo: these machines have no graphics unit, and Vision found no words or ran past its bound. They run on the Mac before landing. `DrawnPageTests`, `ApprovalWordsTests`, `BrowserTests`, `BrowserPrivateAndReadCardTests` and `BrowserTasksTests` run on each push and try shared vectors, words, policy, state and stand-in views without WebKit. The full `CabooseTests` target including those live WebKit suites runs on a Mac before landing; start the workflow by hand on GitHub with **everything** ticked for all of them too, and for the screenshot classes of the `Shots` test plan. Started by hand without it, as `release.sh` does for a release pull request, the job runs the same tests as a push. A test that runs for more than three minutes is stopped as stuck: the slowest one takes under two. A failed test gets no second try.

The `ios` job turns on a queue probe in the test runner: a plain thread sends an empty block to the shared dispatch queue every second, and when one does not return within 5 s it writes a line with the process id and the time since, then a second line when it returns. On that first line the host runs `sample` on the process at once and again 60 s later, writes a `spindump` only where `sudo` needs no password, keeps those files in the failure artifact and prints the first 200 lines of shared queue threads in the log. The probe also logs when `DriveTests` starts and ends, and it stays until three runs on GitHub are green.

Saved stores in the iPhone unit tests keep the app's models without their external-storage option: the test bundle removes that option from the store schema at load. Measured in one test process on the Mac, a saved store with the option made no `tmp/.LINKS` entry on open, one empty `.LINKS/<UUID>` directory on its first save, and Core Data removed it 0 to 13 ms after the container was let go; without the option the store made neither a `.LINKS` entry nor a `.caboose_SUPPORT` folder, and a 2 MB `Attached` reloaded inline. Opening a store with 300 old `.LINKS` directories present took 117.4 ms against 9.3 ms with none, and the 300 synthetic directories stayed. A full run opened 763 containers: 320 saved, 442 temporary and one direct old-schema store. The GitHub stalls are inferred, not measured here, to come from `_PFGarbageManager` cleanup walking the `.LINKS` directories that saved stores with external storage make; after a full run the temporary folder held 264 to 296 empty directories in `tmp/.LINKS`.

`TempStore` still keeps each saved test store in a folder of its own under the temporary directory, tracks the store's weak `ModelContainer` rather than the `Store`, and removes the folder when the container is gone and the next store is made, and the last ones at the end of the run. `TempStoreTests` makes five stores, checks that no `.LINKS` directory appeared and that `clean()` removes those exact folders, without a queue wait or time bound. A full `CabooseTests` run with the queue probe on passed 2548 tests in 271 suites in 447 s with no `QUEUE_STALL` and left 0 `.LINKS` entries and 0 `.caboose_SUPPORT` folders. On our Mac the old way did not stall either: 150 stores with a 2 MB `Attached` took 1859 ms and 300 took 3976 ms, without `QUEUE_STALL`; extra disk load was not tried.

## When a download fails

The checks fetch libraries from Maven Central, Google and GitHub, and those can refuse for a while, Maven Central with `429 Too Many Requests`. Three things make a run outlast a refusal:

- The Gradle home is kept between runs by `setup-gradle`. Only runs on `main` write it, and it is not pruned, so a library that one run fetched is there for the next.
- Gradle tries a repository that answers 429 or 5xx six times, waiting from 2 s and doubling, before it gives up. The settings are in `android/gradle.properties` and apply to every build, the release too.
- The speech runtime of the iPhone app, two archives on GitHub, is kept between runs of the `ios` job.

A failure that is still a download in the log is worth one rerun of the failed jobs. Anything else is a fault to look into.

## Tools

Every action is pinned to a commit, with its version beside it. Dependabot opens one pull request a month for the actions and one for the Android libraries. A new major version comes in a pull request of its own.

The workflows are checked by `actionlint`, a pre-commit hook. The versions of `okf` and `pre-commit` are in `ci.yml`, with the checksum of `okf`. Change both by hand.
