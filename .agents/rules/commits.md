# Commit and branch rules

- Conventional Commits: `feat`, `fix`, `docs`, `style`, `refactor`, `perf`, `test`, `build`, `ci`, `chore`, `revert`. Optional scope; `!` for a breaking change.
- Summary line 50 characters or fewer; body lines 72 or fewer, bullets indented four spaces. Imperative mood. The `gitlint` hook refuses longer lines.
- Summary only when the subject says it all. Explain why in the body only when the diff does not.
- No AI attribution trailer unless the owner asks for one.
- One topic per commit and per pull request. Fix up the owning commit (`git commit --fixup`, then autosquash) instead of piling fixes on top.
- Branches are short-lived and hyphenated: `feat/user-auth`, `fix/retry-on-401`, `docs/okf-bundle`. Work in a worktree under `.worktrees/`.
- Rebase on the latest `main` before starting. Never rewrite pushed history without the owner's sign-off.
- Nothing is pushed, and no pull request or comment is posted, without the owner's approval of that action.
