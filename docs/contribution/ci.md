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

On the machines of GitHub the simulator sometimes loses the end of an animation, and then each step of that test waits a minute. The `ios` job therefore stops a test after five minutes and gives one that failed a second try. All interface tests take an hour or more there, so a push gets only the unit tests and `FirstRunTests`. Start the workflow by hand for all of them, or run the ones that fit your change on a Mac. A test that needs its second try often is still a fault to look into: the log says `iteration 2`.

## Tools

Every action is pinned to a commit, with its version beside it. Dependabot opens one pull request a month for the actions and one for the Android libraries. A new major version comes in a pull request of its own.

The versions of `okf` and `pre-commit` are in `ci.yml`, with the checksum of `okf`. Change both by hand.
