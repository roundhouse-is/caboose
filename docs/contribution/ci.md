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
| `android`, once for each flavor | `make android/check/play` and `make android/check/full`, the two halves of `make android/check`: lint, unit tests, interface test compiles and the release compile. The `play` half compiles all unit tests and runs only those that `play` has for itself | Something in `android/`, `line/`, the `Makefile` or the workflow changed |
| `line` | `make line/check`, that the generated calls and licences are up to date, and the build for the four Android processors, see [The line to a computer](computer-line.md) | Something in `line/`, the generated calls or the build of the Android app changed |
| `ios` | The unit tests and the first screens of the iPhone app on a Mac. All interface tests when started by hand with **everything** ticked | Something in `ios/` or `line/`, or what it reads from `android/`, changed. In a private repository only when started by hand, because a Mac costs ten times the minutes |
| `mac` | Chooses between a Mac of GitHub and a [rented one](#rented-macs) for `ios` | Only for the pull request of a release |
| `gate` | Fails when one of the others failed, was cancelled, or was skipped although something of it changed | Always. This is the one to require before a merge |

The hooks, the docs and the Android checks are those of `make check`, so a change that passes on your computer passes there. `make check` does not run the iPhone tests.

Nearly all unit tests are the same for both flavors, so a push runs them once, for `full`, and for `play` the few in `src/testPlay`. Each night at 01:17 UTC the workflow runs on `main` with all unit tests of `play`, and without the iPhone and the line. A test that is red only there is a difference between the flavors that no test in `src/testPlay` covers yet. `make android/check/play EVERY=1` does the same on a computer. Nothing is released on the short run: the pull request of a release, the commit of a release on `main` and a run started by hand with **everything** ticked run all unit tests of both flavors too. A copy of the repository has no run at night.

Each `android` job allows 45 minutes and stops its unit tests after 15, which stops only a hang. The test classes are shared out over several processes: half the processors of the machine and at most 8, so 2 on GitHub. A test therefore never uses a fixed port or a file outside its temporary folder. On a computer with 64 processors the 5,759 tests of the `full` flavor took 7 min 28 s in one process and 2 min 31 s in 8, on 27 December 2026. The 8 used 7.8 GB together, the one 2.4 GB.

### Memory of the Android checks

A machine of GitHub has 4 processors and 16 GB. So each flavor has a machine of its own, and the Kotlin compiles run there one after the other: `GRADLE_FLAGS` in `ci.yml` and in the `build` job of `release.yml` gives the Kotlin daemon 5 GB and sets `-Pcaboose.oneCompile`, which `android/app/build.gradle.kts` reads. A computer compiles several at once with the 8 GB of `android/gradle.properties`.

The debug and the release compile of one flavor used to run at the same time. As the app grew, the two took 4 minutes on GitHub on 25 December 2026 and 9 to 11 minutes two days later, when one run ended with "GC overhead limit exceeded" and the next was still in these two tasks when its 45 minutes were over. Measured on 27 December 2026 on a busy computer, with 4 processors, a limit of 16 GB, no swap, no build cache and 5 GB for Kotlin:

| Run for the `full` flavor | Result | Kotlin heap in use after a collection | Peak with the file cache |
|---|---|---|---|
| Both compiles at once | Not done after 11 minutes, 7 of them spent collecting | 4.9 GB | 8.5 GB |
| One after the other | Both done after 9 minutes | At most 2.9 GB | 6.9 GB |
| Lint and the compiles of the tests | Passed | At most 1.2 GB | 9.5 GB |
| `make build/release`, with the `full` compile already done | Passed in 17 minutes; the `play` compile ran beside the shrinking of `full` | At most 2.5 GB | 13.3 GB |

The unit tests run there in 2 processes. In the same limits, with lint beside them, the two used 3.6 GB and everything together 9.6 GB at most.

When a run gets slow in the compile tasks, look here first. Lint fills the 4 GB of the Gradle daemon, but only 2.7 GB of it were in use after a full collection, so do not take from it to give to Kotlin.

The `ios` job uses the machine and the Xcode of `release.yml`, set as `DEVELOPER_DIR` in both, so the tests compile what ships. Another Xcode can refuse Swift that this one takes. Change both together.

The `ios` job keeps the built line to a computer between runs: two libraries, under a key of every file of `line/`, which names the version of Rust, the `Makefile` and the Xcode. A run with the same key takes them and needs no Rust. No other key is ever tried, so an old library cannot hide a break, and the `line` job keeps nothing and builds from the start. They are saved as soon as they are built, so a run that turns red later still leaves them for the next.

All interface tests take an hour or more on the machines of GitHub, so a push gets only the unit tests and `FirstRunTests`. `FirstRunTests` is a step of its own, so that only a test that fails there gets one more try: a lookup of a text field once did not return for minutes while the app sat idle. The unit tests get no second try. The second try runs only while the process of the tests lives, so the set-up of an interface test is not `async`: XCTest ends the process when a test with an async set-up fails. The simulator is started once, at the beginning of the job while the app compiles, and stays on for all test steps, because some minutes after each start iOS draws its gallery of wallpapers and slows the machine for minutes. A push also leaves out `PhoneEngineTests`, which tests the speech engine of iOS and not Caboose: on a busy machine its list of voices took minutes. And it leaves out the suites that drive a live `WKWebView` or WebKit store (`WebKitPageTests`, `ApprovalWordsWebKitTests`, `BrowserWebKitTests`, `BrowserPrivateAndReadCardWebKitTests` and `BrowserTasksWebKitTests`): on these machines WebKit's process and cookie store stall, show nothing or drop navigations at random, and one commit passed on one machine and failed on the next. It also leaves out six tests that need a real reading of a picture or a live script room: `EscapeTests.nothingGetsOutOfAScript`, which runs a script in WebKit, and `LetterCardTests.aPhotoOfALetterGetsItsCard`, `MailTests.aPhotoOfALetterIsRead` and three of `PaperTurnTests` (`aPageOnItsSideIsFoundAndTurnedBack`, `theUprightPageReadsWell` and `aPageIsLookedAtUprightAndTheServerGetsThatPicture`), which need Vision to read the words of a photo: these machines have no graphics unit, and Vision found no words or ran past its bound. They run on the Mac before landing. `DrawnPageTests`, `ApprovalWordsTests`, `BrowserTests`, `BrowserPrivateAndReadCardTests` and `BrowserTasksTests` run on each push and try shared vectors, words, policy, state and stand-in views without WebKit. The full `CabooseTests` target including those live WebKit suites runs on a Mac before landing; start the workflow by hand on GitHub with **everything** ticked for all of them too, and for the screenshot classes of the `Shots` test plan. Started by hand without it, as `release.sh` does for a release pull request, the job runs the same tests as a push. A test that runs for more than three minutes is stopped as stuck: the slowest one takes under two. A failed test gets no second try.

Saved stores in the iPhone unit tests keep the app's models without their external-storage option: the test bundle removes that option from the store schema at load. Measured in one test process on the Mac, a saved store with the option made no `tmp/.LINKS` entry on open, one empty `.LINKS/<UUID>` directory on its first save, and Core Data removed it 0 to 13 ms after the container was let go; without the option the store made neither a `.LINKS` entry nor a `.caboose_SUPPORT` folder, and a 2 MB `Attached` reloaded inline. Opening a store with 300 old `.LINKS` directories present took 117.4 ms against 9.3 ms with none, and the 300 synthetic directories stayed. A full run opened 763 containers: 320 saved, 442 temporary and one direct old-schema store. The GitHub stalls are inferred, not measured here, to come from `_PFGarbageManager` cleanup walking the `.LINKS` directories that saved stores with external storage make; after a full run the temporary folder held 264 to 296 empty directories in `tmp/.LINKS`.

`TempStore` still keeps each saved test store in a folder of its own under the temporary directory, tracks the store's weak `ModelContainer` rather than the `Store`, and removes the folder when the container is gone and the next store is made, and the last ones at the end of the run. `TempStoreTests` makes five stores, checks that no `.LINKS` directory appeared and that `clean()` removes those exact folders, without a queue wait or time bound. A full `CabooseTests` run that watched the shared dispatch queue passed 2548 tests in 271 suites in 447 s with no stall and left 0 `.LINKS` entries and 0 `.caboose_SUPPORT` folders. On our Mac the old way did not stall either: 150 stores with a 2 MB `Attached` took 1859 ms and 300 took 3976 ms, without a stall; extra disk load was not tried.

## When a download fails

The checks fetch libraries from Maven Central, Google and GitHub, and those can refuse for a while, Maven Central with `429 Too Many Requests`. Three things make a run outlast a refusal:

- The Gradle home is kept between runs by `setup-gradle`. Only runs on `main` write it, and it is not pruned, so a library that one run fetched is there for the next. The build cache is left out: it had grown to 6 GB of the 10 GB that GitHub keeps for a repository, so GitHub threw the libraries out, and a run on 24 December 2026 failed because it had to fetch them again and was refused.
- Gradle tries a repository that answers 429 or 5xx six times, waiting from 2 s and doubling, before it gives up. The settings are in `android/gradle.properties` and apply to every build, the release too.
- The speech runtime of the iPhone app, two archives on GitHub, is kept between runs of the `ios` job.

A failure that is still a download in the log is worth one rerun of the failed jobs. Anything else is a fault to look into.

## When GitHub has no Mac

GitHub cancels a job that got no machine after about 15 minutes, with the words "The job was not acquired by Runner". From 13 to 28 December 2026 that ended 74 of our Mac jobs. `.github/workflows/mac-again.yml` starts such a job again, with the jobs that need it, so `gate` gives its answer anew.

| Question | Answer |
|---|---|
| Which jobs | Only one that was cancelled, never had a machine and carries those words. A red test, or a job that a person or a newer push cancelled, is left alone. A red job beside it stays red and is not run again |
| Which runs | `ci`, `release` and `release-please`, when the run has ended, is the newest and is younger than 3 days. Newest means: of its branch or pull request for `ci`, and of all releases for a release. The run of an older push to `main` is therefore not started again |
| How often | At most 4 times for one job of a run: 5, 15, 30 and 60 minutes after it was cancelled. What counts is how often the job got no machine, so the approval of a run is no start |
| Who waits | Nobody. A pass takes seconds, when one of those runs ends and four times an hour, and starts what has waited long enough. GitHub can delay the passes of the clock, so a start can come later |
| Signing | Waits for a person at each start, as before. A new start of `build-ios` begins only after the run has ended, so after the approval for the APKs, and `sign` then asks again, see [Releases](releases.md) |
| Rights | `actions: write` and `checks: read`. It checks nothing out, runs nothing of a pull request and has no secret. A job that is started again has the rights of its first start |

Each start is a notice in the summary of its run: `gh run list --workflow mac-again.yml`, then `gh run view <id>`. The run that it started shows a second attempt. To stop it, use `gh workflow disable mac-again.yml`.

## Rented Macs

The pull request of a release can take its iPhone tests to a rented Mac of Avrea at once, because a release waits for them. The job `mac` of its run sends `ios` there, and `gate` counts as always.

| Question | Answer |
|---|---|
| The switch | The repository variable `CI_RUNNERS`. Only the value `avrea` rents a Mac. Without it, or with `github`, everything stays at GitHub |
| How often | Only the first start of `ios` in a run, and a new commit is a new run. Every later start is at GitHub |
| Time and price, 28 December 2026 | One Mac: 19 to 23 minutes and 1.53 to 1.86 USD, at 0.08 USD a minute. The same tests took 79 minutes at GitHub. On a rented Mac the job stops after 35 minutes instead of 45, waits at most 2 minutes for the simulator and the destination instead of 5 and 15, allows a test 5 minutes instead of 10, does not retry the first screens, and does not upload test results of a failure, so a hang costs less |
| The money of the month is used up, or no Mac comes | Avrea cancels the job and with it the whole run, or the next pass of `mac-again` does after 5 minutes. Then `mac-again` starts all that was cancelled again, with `ios` at GitHub. Checks that have passed are kept. Beside a red check only `ios` starts again, and a run that a person cancelled is left alone |
| What may not be built there | Anything that ships. The machines send compilers and package tools to caches and mirrors of Avrea, and their Xcode 27.2 was beta 3 (27B5038j) where GitHub has the final one (27B52). `release.yml` names only machines of GitHub, and reads no cache |
| Pull requests from outside | This workflow never rents for them. But such a pull request can change the workflow and name the rented machine itself, and it then runs at our cost without approval once its author has had one pull request merged. Set **Require approval for all external contributors** in the settings for Actions, and look at changes under `.github/` before approving a run. The limit of the month at Avrea is the last stop |

## Tools

Every action is pinned to a commit, with its version beside it. Dependabot opens one pull request a month for the actions and one for the Android libraries. A new major version comes in a pull request of its own.

The workflows are checked by `actionlint`, a pre-commit hook. The versions of `okf` and `pre-commit` are in `ci.yml`, with the checksum of `okf`. Change both by hand.
