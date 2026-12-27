# UX rules

How to design what a person sees in Caboose, on both phones. Each rule is short, and each one says how to check it. A rule that already has a home is linked, not repeated. The check before landing is the [UX review](../skills/ux-review/SKILL.md). These rules improve like any other, see "Improving the rules" in `AGENTS.md`.

## Already decided elsewhere

| Rule | Home |
|---|---|
| Only offer what the server has. Nothing is hidden before the model list loads | `AGENTS.md`, invariant 2 |
| Asking before sending or changing something is the person's to set | `AGENTS.md`, invariant 4; `docs/adr/0003-approvals-are-the-users-to-set.md` |
| Easy to read at the largest text, in light and dark, on solid grounds, with measured contrast | `.agents/rules/code.md`; "Large text" in `docs/design/foundations.md` |
| Voice: plain, short, operational, no emoji | `.agents/rules/code.md`; "Voice" in `docs/design/foundations.md` |
| Word choices per screen, "server" and not "gateway", figures without a decision go to About | `docs/design/plain-words.md` |
| No guesses about a model from its name, size, price or window | `.agents/rules/code.md` |
| Button order (dismissive left, main right, main on top when stacked), one main action per area, button words | `.agents/skills/ux-review/references/checklist.md`, Buttons |
| Answer first, machinery second. One accent | `docs/design/foundations.md`, Principles |
| Shots on both phones, light and dark, normal and largest | `.agents/rules/tests.md` |
| Invented data only | `.agents/rules/tests.md`, Data |

## 1. Hierarchy

- **H1. One main thing per screen and per card.** Name it before drawing: what does the person come here for? It gets the top, the largest type and the only red button.
- **H2. Weight follows importance.** The answer outweighs how it was made. A tool step, a page that was read, a source or a cost is one quiet line at most. A card is earned only when it is the answer or needs a decision.
- **H3. Details on demand.** Show first what the person needs first. The rest is one tap away: a row that opens, **Details**, **More**, the step list.
- **H4. Say it once.** A fact appears in one place on a screen: not in the step list and a card, not in a title and a heading, not in a summary and the card under it.
- **H5. The order holds at the largest text.** The main thing is still first. What steps aside goes into a menu or behind a tap, not off the end of the screen.
- **H6. A detour comes back.** A way out of something half done, to Settings, a mailbox, a permission or a paper to look at, opens over it: every way back leads to the same step, with what was chosen and typed, and with what changed meanwhile.
  Never close the half-done thing before leaving it; it ends when the person closes it or goes elsewhere. Why: a person who had to turn on a lock for Your health landed on the chats and had to start again.
- **H7. The three dots stand once for one kind of thing.** A page has its own dots at the top; what is done with one item stands as words under it. Lists of mails, papers, chats and files keep a menu per row. Why: a tester who wanted to correct a booking pressed the dots of the page, which look the same.

Do: an answer, then one line, "Searched with Brave · 6 results · read 2 pages", that opens the list of sources.
Don't: two "READ A PAGE · DONE" cards with an excerpt, a word count and two outlined buttons each, under a two-line answer, while the step list already names both reads.
Check: cover all but one region of the shot at a time; the eye lands on the main thing first. Count the places each fact appears: one. At the largest text, the machinery is shorter than the answer.

## 2. Few levers, capability in the moment

- **L1. The app chooses, and is quiet when all is well.** A setting or a question exists only when the right choice depends on what the app cannot know: where private text goes, or permission to act.
- **L2. Show a capability where and when it helps.** Offer it in the card that needs it ("Remind you on Sat 26 Dec?"), not as a switch in Settings. Settings may hold the same choice as the place to change one's mind.
- **L3. Decide the default.** A new feature ships with its default chosen and written down. A lever is not a way to put off a decision.
- **L4. Few choices at once.** At most three actions on a card, one of them main. A longer list goes behind **More** or a search.
- **L5. A tap, not a guess.** Where a guess could misfire, offer one plain tap instead of switching by itself. Switch by itself only on a clear failure, such as a refused session or a dropped connection.
- **L6. No theatre.** Before adding a warning, a question or a limit, name what it stops. If other ways stay open, leave it out. No token counts, caps or questions about usage; a stop against a runaway loop is fine.
- **L8. Question every restriction.** A guard, a limit, one more confirmation, something not kept, not shown or left out, "to be safe" or "for privacy", has to answer four things: the real harm to this person, how likely it is, what they lose by it, and which other ways stay open. This is an app on the person's own phone, with a server they chose and trust. Without a clear gain for them, leave it out, or let them choose with the useful way as the default. For a larger one ask somebody who does not know your reasons.
  Why: such guards are added by reflex, each by itself sounds right, and together they make the app worse without stopping anything.
- **L7. Take one away.** Prefer removing a banner, setting or step to adding one. A change that adds a lever says what it removes, or why nothing can go.

Do: under an answer about a bill, a card "Remind you on Sat 26 Dec?" with **No** and **Remind me**.
Don't: a Settings page of switches and sliders for lead time, exact alarms, context window and temperature.
Check: list every new setting, banner and question in the change; each names what the app cannot know. A person can use the feature the first time without opening Settings. List every new restriction too, with its four answers.

## 3. Words

- **W1. Name a thing by what the person gets.** "Quick voice", "Lock the backup", "Look for new tools". The technical name goes in small print, in About, or to the screen reader, where it helps.
- **W2. Keep exact terms where the person needs them to act.** Model names on the Models page, an address, a key, a port, an account number. Set them in mono, copyable, and never rename them.
- **W3. A fault says what happened and what to do now.** One or two short sentences. No exception names, status codes, JSON or HTML. See `docs/design/plain-words.md`.
- **W4. Recovered failures stay quiet.** When the app can try again by itself, it does so first and says nothing. A failure that was recovered lives in the step list. A failure that leaves no useful answer gets a card with the reason in plain words and the next step.
- **W5. Show nothing rather than a guess.** When the decision model leaves a field empty, the field stays empty. No fallback from a word list or the sender's name.
- **W6. No ranking of models.** Never "stronger", "bigger", "smarter" or "better" about a model, see `.agents/rules/code.md`.

Do: "Your server is not answering. It may be busy or switched off. Your message is kept." with **Try again**.
Don't: "RhException: HTTP 503 upstream_unavailable".
Do: a Live chip "Quick voice" with "LFM3 Audio 2B" in small print. On the Models page, the real model name.
Don't: a Live chip that says only "LFM3 Audio 2B". A Models page that renames models "Smart" and "Fast".
Check: read every new string aloud as someone who has never heard of a token, an endpoint or OAuth. Each fault answers "what happened" and "what now". Search the new strings for class names, codes and braces.

## 4. Look while designing, and after building

- **E1. Draw before code.** Mock every state of the change (empty, working, done, failed) at normal and the largest text, in light and dark, on both phones. Look at all of them before writing app code.
- **E2. Look for:** the hierarchy checks of section 1; the next step; what the change removes; the words read aloud; the largest text with the keyboard up; the two phones side by side; long and empty data (a long name, no items, a large amount).
- **E3. Who looks.** The designer checks every frame. When in doubt, one reviewer from another model family gets the pictures and the problem, not the designer's conclusion. Then the owner, see section 5.
- **E4. After building.** Every delivered shot goes through the UX review, on both phones, with no sampling. The lead opens every flagged shot. The shots are put next to the agreed mockups; a difference is fixed, or shown to the owner.

Do: a sheet per state with the frames of both phones, light and dark, normal and largest.
Don't: one light shot at normal size from one phone.
Check: the proposal and the landing both have the full set; a missing frame is a finding (Coverage in the checklist).

## 5. Show the owner first

- **P1. A proposal before the repo.** A new feature, or a change to how an existing screen looks or works, is first shown to the owner as an artifact page, small changes included. Nothing is added to the repo before the owner says yes. Only a fix that restores the agreed design needs no proposal.
- **P2. What the page shows.** The problem in one paragraph, with the report or shot that raised it. Before and after, on both phones, at normal and the largest text, in light and dark, for every state. The exact words. What moves where and what goes. One recommendation, at most one alternative.
- **P3. Invented data on the page too.** The data rule of `.agents/rules/tests.md` holds for proposals: never real personal data, the owner's or a tester's. A real report is redrawn with invented data.
- **P4. Only blocking questions.** Everything else is decided on the page and said plainly.
- **P5. Where it lives.** The page, its sources and its pictures stay in `.agents/brain/scratch/<topic>/` until the owner says yes. Then the design page goes to `docs/design/`, the mockups to `design/<topic>/`, and the build follows them.
- **P6. A page anyone can open.** One self-contained page: inline styles, no outside fonts or requests, readable on a phone, light and dark.

Check: the hand-off carries the link to the page; the owner's yes is written down before a build branch starts.

## 6. What comes back in a chat

- **C1. Prefer something to use over something to read.** When a result in a chat has a form (choices, a comparison, numbers over time, a date, a place, a bill, a plan, a draft, a state that changes), design it first as an interactive card or other generated UI, not as a paragraph.
  Why: a person can pick, change or act where they read, instead of typing the answer back or looking for the page.
- **C2. Only where it is better.** The card must save typing, looking or going somewhere, or show what words cannot. A short fact, an explanation, comfort or advice stays text. If the card only repeats the sentence above it, leave it out (H2, H4).
- **C3. Act in place.** The tap that follows from the result is on the card: pick, change, keep, undo, open. After it the card shows the new state itself. Invariant 4 holds: a card that changes or sends something is the approval, or asks for it.
- **C4. One kit.** Use a component that exists before drawing a new one, see [generative UI](../../docs/architecture/generative-ui.md). The model sends data; the app checks it and draws it with its own parts. No layout, markup or button that a model made up.
- **C5. The words alone still answer.** With a small model, an unknown component, an old chat, a screen reader or a copy of the text, nothing is lost. A faulty card falls back to text, never to an empty box.

Do: "Which train?" gives three rows with time and price to pick from, and the picked one stays marked.
Don't: three trains in a paragraph and "Tell me which one you want". A card with a title and one sentence that the answer already said.
Check: for each new result in a chat, the proposal says in one line why it is a card or why it is text. Take the card away: the answer is still right. Take the text away: the person can still act.
