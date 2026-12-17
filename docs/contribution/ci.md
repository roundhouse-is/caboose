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
| `android` | `make android/check`: lint and unit tests in one Gradle run | Something in `android/`, the `Makefile` or the workflow changed |
| `ios` | The unit tests and the first screens of the iPhone app on a Mac. All interface tests when started by hand | Something in `ios/`, or what it reads from `android/`, changed. In a private repository only when started by hand, because a Mac costs ten times the minutes |
| `gate` | Fails when one of the others failed | Always. This is the one to require before a merge |

The hooks, the docs and the Android checks are those of `make check`, so a change that passes on your computer passes there. `make check` does not run the iPhone tests.

The `ios` job uses the machine and the Xcode of `release.yml`, set as `DEVELOPER_DIR` in both, so the tests compile what ships. Another Xcode can refuse Swift that this one takes. Change both together.

All interface tests take an hour or more on the machines of GitHub, so a push gets only the unit tests and `FirstRunTests`. It also leaves out `PhoneEngineTests`, which tests the speech engine of iOS and not Caboose: on a busy machine its list of voices took minutes. And it leaves out `WebKitPageTests`, which reads pages drawn by their scripts in WebKit itself: on these machines the process of WebKit stalled or showed nothing at random, and one commit passed on one machine and failed on the next. `DrawnPageTests` runs on each push and tries what Caboose does around WebKit with views that stand in for it. Start the workflow by hand for all of them, or run the ones that fit your change on a Mac. A test that runs for more than three minutes is stopped as stuck: the slowest one takes under two. A failed test gets no second try.

## When a download fails

The checks fetch libraries from Maven Central, Google and GitHub, and those can refuse for a while, Maven Central with `429 Too Many Requests`. Three things make a run outlast a refusal:

- The Gradle home is kept between runs by `setup-gradle`. Only runs on `main` write it, and it is not pruned, so a library that one run fetched is there for the next.
- Gradle tries a repository that answers 429 or 5xx six times, waiting from 2 s and doubling, before it gives up. The settings are in `android/gradle.properties` and apply to every build, the release too.
- The speech runtime of the iPhone app, two archives on GitHub, is kept between runs of the `ios` job.

A failure that is still a download in the log is worth one rerun of the failed jobs. Anything else is a fault to look into.

## Tools

Every action is pinned to a commit, with its version beside it. Dependabot opens one pull request a month for the actions and one for the Android libraries. A new major version comes in a pull request of its own.

The workflows are checked by `actionlint`, a pre-commit hook. The versions of `okf` and `pre-commit` are in `ci.yml`, with the checksum of `okf`. Change both by hand.
