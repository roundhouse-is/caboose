---
type: Guide
title: Working procedure
description: "How a change is made: scope, worktree, checks, commits."
status: stable
tags: [contribution]
---

# Working procedure

1. State the scope in one sentence: the unit of work, the target and the outcome.
2. A new feature, or a change to how a screen looks or works, small ones included, starts with a proposal page for the owner. See `.agents/rules/ux.md`.
3. Work in a worktree under `.worktrees/<name>` on a hyphenated branch (`feat/user-auth`), rebased on the latest `main`.
4. Keep the change to one topic. No drive-by edits or reformatting.
5. Check what the change can break, before pushing. Text, docs and the website: the hooks, `make docs/check` and `make site/build`. A link or a line of code: also a compile. Logic: the tests of what changed. `make check` is for a change that reaches far, and before a release. While iterating, run only the tests the change touches (`./gradlew :app:testFullDebugUnitTest --tests '<class>'`, one iPhone suite) and compile one variant; run the full suites of the side that changed once, as the last check before landing, not after every fix. Run one Gradle command at a time in a worktree. Hooks are the standard `pre-commit` ones; nothing in this repository enforces rules with custom scripts.
6. Write commits as Conventional Commits, summary line 50 characters or fewer and body lines 72 or fewer. Prefer a summary-only message.
7. A new user-visible behavior updates the page that describes it and adds a log entry under `docs/logs/`.
8. Never commit keys, gateway addresses, device serials or local paths.

Project rules live in `AGENTS.md` and `.agents/rules/`.
