---
type: Guide
title: Working procedure
description: "How a change is made: scope, worktree, checks, commits."
status: stable
tags: [contribution]
---

# Working procedure

1. State the scope in one sentence: the unit of work, the target and the outcome.
2. Work in a worktree under `.worktrees/<name>` on a hyphenated branch (`feat/user-auth`), rebased on the latest `main`.
3. Keep the change to one topic. No drive-by edits or reformatting.
4. Run `make check` before pushing. Hooks are the standard `pre-commit` ones; nothing in this repository enforces rules with custom scripts.
5. Write commits as Conventional Commits, summary line 50 characters or fewer and body lines 72 or fewer. Prefer a summary-only message.
6. A new user-visible behavior updates the page that describes it and adds a log entry under `docs/logs/`.
7. Never commit keys, gateway addresses, device serials or local paths.

Project rules live in `AGENTS.md` and `.agents/rules/`.
