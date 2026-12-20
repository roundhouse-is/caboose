# Code rules

- Kotlin, Jetpack Compose, Room, WorkManager, OkHttp, kotlinx-serialization. Package `app.caboose`.
- Search the tree for an existing helper before writing one. Reuse `Rh`, `Budget`, `Router` and `Caps` rather than parallel logic.
- Never infer from a name, size, price or window how clever, quick or good a model is. See "No guesses about models" in `docs/architecture/model-routing.md`.
- Settings go through `Prefs`. No new ambient environment variable and no test-only backdoor in release code. Debug-only launch extras are listed in `docs/reference/debug-flags.md`; add new ones there.
- Pure functions (planning, budgets, routing, capability checks) get unit tests that were seen failing first.
- A test that needs an HTTP server uses `app.caboose.MockWebServer`, not OkHttp's own: it ignores programs that probe new local ports, and a test without an answer fails instead of waiting.
- Comments say what the code cannot: a constraint, a workaround, a surprising dependency. No narrative and no restating code.
- Text shown to the user follows the product voice: plain, short, operational, no emoji.
- A screen change is not done until it is easy to read at the largest text size, in light and dark, on a small phone, with pictures to show it. Colours come from the theme in `ui/Theme.kt`, whose contrast `ContrastTest` measures, and text stands on a solid ground. See "Large text" in `docs/design/foundations.md`. Before it lands, every screenshot passes the UX review in `.agents/skills/ux-review/`.
- Never log message text, headers or keys. Request logging is limited to hashes and lengths in debug builds.
- No em-dashes or en-dashes in code, comments or docs. Use a colon, comma or hyphen.
