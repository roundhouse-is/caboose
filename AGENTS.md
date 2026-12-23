# AGENTS.md

Caboose is a mobile agent for an OpenAI-compatible gateway: a native Android app (Kotlin, Jetpack Compose) in `android/` and a native iPhone app (Swift, SwiftUI) in `ios/`. They share contracts, test vectors and docs, not code. Design assets are in `design/`, the landing page in `site/`, documentation in `docs/` (an OKF bundle).

## Non-goals

- No server component. The gateway does the model work and does not host MCP servers; the app is the MCP client. A person's own computer may help the phone. Chats, memory and permissions stay on the phone; the computer holds only what a request or a task needs, for at most 7 days.
- No desktop app in this repository. Caboose for the computer is its own project. The part of the phone is in `docs/design/your-computer.md`.
- No custom scripts or custom hooks to enforce rules. Rules live in `.agents/rules/` and checks use standard `pre-commit` hooks.

## Invariants

1. **The prompt prefix stays byte-stable between turns.** Never put a clock, a changing memory list or a per-turn tool filter in the system prompt or tool block. Volatile content goes at the tail of the newest user message. See `docs/architecture/context-engine.md`.
2. **Only offer what the server has.** A feature with no model behind it is hidden, never shown as a button that can only fail. Nothing is hidden when the model list has not loaded.
3. **No secrets in the tree, logs or backups.** The gateway key is sealed with the Android Keystore, or kept in the iOS Keychain for this device only. Debug logs carry hashes, never message text.
4. **Consent is the user's to set.** Anything that changes something on the phone or in a connected service, or sends a message, asks first by default. The user can allow a tool for good, or turn on auto mode, which grants every approval until it is turned off. See `docs/adr/0003-approvals-are-the-users-to-set.md`.

## Route

| Need | Read |
|---|---|
| Code style, build | `.agents/rules/code.md` |
| Writing tests: unit or UI, shots, waits, data | `.agents/rules/tests.md` |
| Docs and the OKF bundle | `.agents/rules/docs.md` |
| Commits, branches, history | `.agents/rules/commits.md` |
| Designing a screen or a feature: hierarchy, levers, words, proposals | `.agents/rules/ux.md` |
| Reviewing screens, buttons and UX before a change lands | `.agents/skills/ux-review/SKILL.md` |
| How a change is made | `docs/contribution/working-procedure.md` |
| The iPhone app | `docs/design/iphone.md`, `docs/contribution/iphone-app.md` |
| The landing page | `docs/contribution/website.md` |
| What the app does and why | `docs/index.md` |

## Improving the rules

Rules and skills are improved all the time; they are not dogma. When one is shown not to work, or a gap is found, change it, with a clear rationale, feedback or a UX principle behind it, and name that in the commit. Propose it the same way as any other change. Never work around a rule in silence: follow it, or change it.

## Verify

Checks fit the change, see step 5 of `docs/contribution/working-procedure.md`. A new feature, or a change to how a screen looks or works, is shown to the owner as a proposal page first, see `.agents/rules/ux.md`. A change to what a person sees also passes the [UX review](.agents/skills/ux-review/SKILL.md) on both phones. `make check` runs all of them: the pre-commit hooks, the docs validation, Android lint and unit tests. Run `make help` for the rest.
