# Test rules

Both phones. A test is the cheapest one that can fail for the reason it exists.

## Pick the level

| What is checked | Where it goes |
|---|---|
| A decision, rule, parse, wording choice, route, budget, prompt content, state change | Unit test: `android/app/src/test`, `ios/CabooseTests` |
| A rule both phones have | Unit test on each phone, fed by one shared vector file in `android/app/src/test/resources/` |
| A server or model answer and what the app does with it | Unit test against `app.caboose.MockWebServer` (Android) or the stand-in server in unit tests (iPhone) |
| Navigation, layout, gestures, accessibility, legibility at the largest text, button order | UI test: `android/app/src/androidTest`, `ios/CabooseUITests` |
| Pictures of screens for review | Shot test, in the shot classes only |

- A UI test asserts what a person sees or can do. If its asserts would hold just as well against a function, the test belongs in a unit test.
- One UI happy path per feature is enough. Variations of the rule behind it are unit tests.
- Code that needs no screen never runs on an emulator or simulator. Use Robolectric where an Android type is needed.
- Pure functions get unit tests seen failing first.

## Text sizes and appearances

- Do not run a whole flow again at the largest text. Run the flow at normal size, and at the largest text check only legibility and layout of the screens it reaches.
- A shot test launches once per text size and switches light and dark inside that launch.
- Every new screen still gets shots in light and dark, normal and largest, for the UX review.

## Speed and waiting

- No fixed sleeps. Wait on the element or state, with a bound that only matters on failure.
- First-existence waits stay short (about 10 s). A longer bound only where a real network or model step is in the path, with a comment saying which.
- Put the app in the state a test needs through debug launch extras (`docs/reference/debug-flags.md`), not by tapping through other screens or scrolling step by step.
- Tests do not depend on order or on state left by another class. Each sets up and clears its own.
- `make android/ui ADB="adb -s <emulator>" CLASSES="<class> ..."` runs Android UI tests on the emulator you name and clears the data and permissions of the app before each class, so a class grants what it needs itself. One location permission that stayed on made another class red.
- A test that needs an HTTP server uses `app.caboose.MockWebServer`, not OkHttp's own: it ignores programs that probe new local ports, and a test without an answer fails instead of waiting.

## Data

- Invented data only: names, places, addresses, accounts, mails. Never real people, places from the owner's life, or copied pages.
- No real web searches, real mail, real servers or real phones in tests.
- Whatever is sent to a server is tested with the shared words: Müller, Café, Straße, 東京 and an emoji (`WORDS` on Android, `serverWords` on iPhone). A test server refuses what the standard forbids, such as letters outside ASCII in a quoted IMAP string, for every test that uses it: a lenient one hid a search that strict mail servers refuse.
- No test-only backdoor in release code; debug-only extras are listed in `docs/reference/debug-flags.md`.
