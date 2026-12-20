---
type: Design
title: Restaurant and cafe menus
description: Structured menu views from websites and paper scans, on-device food preferences and locked allergies, multi-language translation with original names and staff cards, quiet menu actions on bookings, quoted model output, typed blocks and build slices.
status: draft
tags: [design, menus, health, privacy, languages, scanner, timetable, generative-ui, android, ios]
---

# Restaurant and cafe menus

**Verdict.** A restaurant or cafe menu in Caboose renders as a structured view built from fixed typed blocks (never free generated layout), populated by one focused server-model read with verbatim quotes (no word lists or regexes for dishes or allergens). It pairs with a single on-device **Food and allergies** profile where allergies and intolerances are treated as health data under `AppLock` and only travel to the person's own server inside a menu call that needs them. Every language pair works: dish names, sections and allergen legends are translated into `PersonLanguage` with the verbatim original kept beside them, a whole-menu **Show original** toggle flips locally, and **Tell the staff** shows a large table card in the menu's language. Menus come from the restaurant's own website, from a paper scan (`DocumentScanner` on Android, `PageCamera` on iPhone), or attached quietly to a dining booking itself (its Timetable calendar event, a trip's day plan, or its reminder notification).

All restaurants, dishes, places, domains and dates on this page and in the mockups are invented. Reference date: Sunday 20 December 2026.

## What exists today

| Piece | Today | Role here |
|---|---|---|
| Asking for a menu in chat | Plain bullet answer with section price ranges and drink prices | Replaced by a rich typed menu card that opens the full Menu view |
| Paper and camera scanning | Android `scan/DocumentScanner.kt` (ML Kit Document Scanner with `TakePicture` fallback); iPhone `UI/PageCamera.swift` (`VNDocumentCameraViewController`) | Captures paper menus (up to 8 pages) into upright EXIF-stripped JPEGs plus local OCR (`PaperPages` / `PageEye`) |
| Typed blocks and recipes | [Generated folders](generated-folders.md), `ui.show` in [generative UI](../architecture/generative-ui.md) | Fixed `menu` recipe rendered by the app; model fills JSON fields only |
| Health lock and privacy | One `AppLock` for private data ([health folder](health-folder.md#round-1-the-lock-phase-1b)), locked `CBK2` backups ([storage](../architecture/storage.md)) | Guards allergies and intolerances without requiring a health folder first |
| Web and page reading | [Page reading](../architecture/page-reading.md), `PageReading` public-host rules, `robots.txt` rules from [health folder](health-folder.md#reading-a-practices-website-politely) | Fetches official restaurant menus politely without cookies or logins |
| Calendar, Timetable and trips | `CalendarRead` / [CalDAV](../architecture/caldav.md), [Timetable](../usage/timetable.md), [trip folder](trip-folder.md#the-day-plan) | Attaches a quiet **Menu** action (source and date) to the booking itself; nothing enters [Your turn](actions.md) or adds to any count |
| Language rule | `PersonLanguage` ([context engine](../architecture/context-engine.md#the-language-of-the-answer)) | Sets the translation language; server model reads and translates |
| Verbatim quote checks | `TermsCheck` ([terms](terms.md)) | Reused to verify dish quotes, dates and allergen declarations |

## 1. Where preferences live

One structured local store (`food_profile` in `caboose.db` on Android, a SwiftData model on iPhone) holds every food preference so there are not two conflicting truths across local `memories` and Nowledge Mem.

| Category | Examples | Health data? | Guarded by `AppLock` | Backup | Nowledge Mem sync | Leaves phone |
|---|---|---|---|---|---|---|
| **Allergies** | Peanuts (severe), shellfish | Yes (GDPR Art. 9) | Yes | Locked `CBK2` only | Off by default; explicit opt-in via Your health Mem sync only | Only inside `MenuMatch` or `MenuTail` on a menu question |
| **Intolerances** | Lactose, fructose | Yes (GDPR Art. 9) | Yes | Locked `CBK2` only | Off by default; explicit opt-in via Your health Mem sync only | Only inside `MenuMatch` or `MenuTail` on a menu question |
| **Diet** | Vegetarian, pescatarian, halal | No | No | Locked `CBK2` preferred | Separate explicit opt-in | Only inside `MenuMatch` or `MenuTail` on a menu question |
| **Likes and dislikes** | Loves mushrooms, spicy broth; avoids coriander | No | No | Standard or locked | Separate explicit opt-in | Only inside `MenuMatch` or `MenuTail` on a menu question |

**Health data and Your health.** Allergies and intolerances carry `health = true` and share the single `AppLock` defined in [Your health](health-folder.md#round-1-the-lock-phase-1b). If a **Your health** folder exists, it mirrors Allergies and Intolerances read-only with one link back to **Food and allergies**; people without a health folder still use menus normally. Following App Store 5.1.2(vi) and [storage](../architecture/storage.md), allergies never go to iCloud Drive, never appear on the lock screen or home widget, and never enter Nowledge Mem by default ([mem sync](mem-sync.md)).

**Prompt prefix and server disclosure.** Preferences never enter `ContextEngine.freeze` (the system prompt), never enter the tool block, and never ride into unrelated chats ([Invariant 1](../architecture/context-engine.md)). They travel to the person's own server **only** inside `MenuMatch.ASK` (when scoring a menu) or `MenuTail` (at the tail of the newest user message in a menu chat). First use shows one plain line: `"Menu scans and your food notes are read by your server. Everything else stays on this phone."`

**How the person sets and changes them.**

| Way | Flow | Consent rule |
|---|---|---|
| Plain page | Settings -> **Food and allergies** (also one tap from any menu view). Four sections: **Allergies** (with severity note), **Intolerances**, **Diet**, **Likes and dislikes**. Add, edit and delete with **Undo** | Person acts directly |
| In words in a chat | "Add peanut allergy, severe, and I like spicy food." Model returns a structured update card showing exact lines by category with **Save** and **Not now** | Explicit tap per [ADR 0003](../adr/0003-approvals-are-the-users-to-set.md) |
| Passing remark in chat | "I am skipping shrimp tonight." **Never** writes to `food_profile` silently | At most one quiet confirmation chip (`Save shrimp allergy to Food and allergies?`) that writes only on tap |

See `design/menus/preferences.html`.

## 2. The menu view

The menu view is a built-in `menu` recipe rendered from fixed typed blocks, matching [generated folders](generated-folders.md). The server model fills JSON fields; it never chooses layout, colours, font sizes or markup. Once fetched or scanned, the view renders offline with no model call.

### Typed blocks (reused vs new)

| Block or row kind | Status | What it shows | Settings |
|---|---|---|---|
| `source_bar` | **New block** | Source kind badge and lamp, plain source name (`Official site`, `Your menu scan`, `Unofficial copy`), date read or menu date, amber strip if unofficial or older than 90 days, tap to **Open source** (web URL or original scan photos) | `kind`, `label`, `date`, `stale`, `unofficial` |
| `picks` | **New block** | **Good for you** strip: up to 4 dishes matching likes, dislikes and diet, one-line reason each. Hidden when preferences are empty (replaced by one quiet dismissible setup row) | `max_items` (4) |
| `section` | Reused | Menu section heading in the person's language with original subtitle (`Starters · Vorspeisen`), in the menu's own order | `group_by = section` |
| `dish` (row kind) | **New row kind** | Translated name, verbatim original name kept beside it (stacked below at largest text), printed price, short ingredients line, decoded allergen tags, honest limit indicator. Tap opens **Dish detail sheet** | Visibility: Row (name, original, price, allergen lamp); Open (ingredients, full legend, quote) |
| `details` | Reused | **Dish detail sheet**: translated and original name, price, ingredients, decoded allergen legend, honest limit line, verbatim quote on solid `amberBg` with `4px` amber left bar, and **Ask staff about this** | Fields from `dish` |
| `phrase_card` | **New block** | **Tell the staff** table card (same large-text script pattern as [health booking](health-folder.md#ordering-a-repeat-by-country)): large text in the menu's language, person's language below, verified-template or server-translated badge, **Full screen** and **Copy** | `source` (`template` or `model`) |
| `actions` | Reused | Fixed buttons mapped to their gates: **Show original**, **Tell the staff**, **Ask about this**, **Open source** | Fixed list only |
| `status` | Reused | Quiet offline, failed-page or scan-progress line | Shown only when relevant |

### Source provenance

| Source kind | Lamp | Surface | Label example |
|---|---|---|---|
| Official restaurant site | Green | Solid `surface2`, `2px` `line` border | `Official site · kornmuehle-example.de · 18 Dec 2026` |
| Scanned paper menu | Green | Solid `surface2`, `2px` `line` border | `Your menu scan · Today, 19:15 (2 pages)` |
| Unofficial copy (delivery platform, aggregator) | Amber | Solid `amberBg`, `2px` amber border | `Unofficial copy · delivery-example.test · Read 20 Dec 2026. Prices and dishes may differ.` |
| Old menu (date older than 90 days) | Amber | Solid `amberBg`, `2px` amber border | `Older menu · Sep 2026 (over 90 days old). Check current prices and allergens.` |

### Visual system, both phones and largest text

| Area | Rule |
|---|---|
| Surfaces and shape | Solid theme tokens from `design/tokens.css`, `14px` card corners, `2px` borders, no drop shadows. Light and dark supported on every screen |
| Platform chrome | Android: `ScreenBar` with `2px` bottom rule, uppercase display title, bottom sheets, `>= 48dp` targets. iPhone: inline bar with no rule, centered title, native `.sheet` with grabber, `>= 44pt` targets |
| Largest text (200% Android, AX5 iPhone) | Dish original name stacks under translated name; price moves to its own line beneath the title instead of squeezing horizontally; buttons stack full width with the primary action on top; headings cap at 130%; no sticky footer hides menu rows |
| Contrast and lamps | Source dates, reasons and allergen limits use `text2` (never `text3`). Every coloured lamp pairs with words (`Contains peanuts`, `May contain peanuts`, `Unofficial copy`) |
| Screen reader | Each dish row is one stop: translated name, original name, price, allergen status, tap hint. **Tell the staff** marks the menu-language text with its BCP 47 language tag so VoiceOver and TalkBack pronounce it accurately |

## 3. Recommendations, allergies and sparse profiles

**Good for you.** Shows up to 4 dishes drawn strictly from stated likes, dislikes and diet. Each pick carries a one-line reason naming the exact preference (`Matches: vegetarian, loves mushrooms`). Picks preserve the menu's own order.

**No ranking by guessed quality.** Caboose never adds star ratings, "Top pick", "Best dish", "Most popular" or chef-quality scores. If a restaurant marks its own house special on the menu, that appears only as a plain quote from the menu.

**Allergies as a hard filter and honest limits.**

| Case | In **Good for you** | In the full menu | Exact words |
|---|---|---|---|
| Saved allergy matches a declared allergen code or printed ingredient | **Excluded in code** (even if the model proposes it) | Stays in place, dimmed, red lamp, solid `redBg` border | `Contains peanuts (listed)` |
| Saved intolerance matches a declared allergen or ingredient | **Excluded in code** | Stays in place, amber lamp | `Contains lactose (G, listed)` |
| Dish commonly contains the allergen (e.g. sesame/peanut sauce) with no allergen legend on the menu | **Excluded in code** | Stays in place, amber lamp | `May contain peanuts - ask staff` |
| Menu declares allergens for this dish and none match saved allergies | Eligible if it matches preferences | Normal row, quiet `text2` line | `None of your listed allergens marked. Confirm with staff.` |
| Menu lists **no allergens** for this dish (or has no legend) | Eligible only with honest limit note | Normal row, quiet `text2` line | `The menu lists no allergens for this dish; ask the staff.` |

Caboose **never** writes `"safe"`, `"allergen-free"`, `"guaranteed"` or `"you can eat this"`. A `never.words` test enforces this across all menu strings.

**When preferences are known vs empty.**

| State | What the person sees |
|---|---|
| Rich profile (allergies, intolerance, diet, likes) | Allergy summary strip, **Good for you** picks with one-line reasons, hard-filtered full menu with amber/red rows, **Tell the staff** pre-filled with allergies and intolerances |
| Sparse or empty profile (no preferences yet) | Menu works fully: translated sections, original names, prices, decoded allergen legend, **Show original**. **Good for you** hides and one quiet dismissible card appears: `Want picks for your tastes and allergies?` with **Set preferences** and **Dismiss** (no repeat nagging after dismissal) |

See `design/menus/menu-rich.html`, `design/menus/menu-sparse.html` and `design/menus/dish-detail.html`.

## 4. Languages (any language pair)

Menus are often in a language the person does not read (for example, an English reader scanning a German menu in Germany, or a Japanese menu while travelling). The design has no German-only logic and no built-in food dictionary in app code.

| Feature | How it works |
|---|---|
| Dish names | Shown in `PersonLanguage` with the verbatim original name beside or directly under it so the person can point at the menu or say it to staff (e.g. `Wild mushroom soup with thyme` / `Waldpilzsuppe mit Thymian`) |
| Section headings | Translated with original subtitle (`Starters · Vorspeisen`, `Mains · Hauptgerichte`, `Ramen · ラーメン`) |
| Who translates | The server model reading the menu (`MenuRead`). Zero word lists or translation tables for dishes in the app |
| Allergen codes and legend | Codes (`A`, `C`, `G`, `L`, `1`, `2`) keep their printed symbols; the legend is translated alongside them (`A: Gluten · Glutenhaltiges Getreide`, `G: Milk / Lactose · Milch`). If a scanned page shows codes without the legend page, raw codes stay visible with **Scan legend page**; Caboose never guesses an unprinted legend |
| **Show original** | One toggle in the top bar flips the whole menu between translated text and verbatim original text locally with zero extra model call |
| **Tell the staff** (`phrase_card`) | Large high-contrast card showing the request or allergy statement in the menu's language, with the person's language directly underneath, plus **Full screen** and **Copy** |

**Staff card wording: fixed templates vs model.**

| Case | Source | Badge shown |
|---|---|---|
| Standard EU 14 allergens, lactose/gluten intolerance, vegetarian/vegan requests across common travel languages (DE, EN, FR, ES, IT, NL, PT, PL, SV, JA, ZH, KO, TH, EL, TR) | Verified static templates in `menus-phrases.json` | `Verified template · Works offline` |
| Rare allergy, compound dietary note, dish-specific question or language outside `menus-phrases.json` | Server model translation with back-translation in `PersonLanguage` | `Translated by your server. Check with staff.` |

Two language pairs are worked out in the mockups:
- **German -> English**: `Gasthaus Kornmühle` (`design/menus/menu-rich.html`, `design/menus/dish-detail.html`, `design/menus/tell-staff.html`), with EU letter codes `A`, `C`, `E`, `G`, `L`.
- **Japanese -> English**: `Kiri Shokudō · 霧食堂` (`design/menus/menu-japanese.html`), scanned with no allergen legend, showing honest limits and a peanut caution on tantanmen.

## 5. Scanning a paper menu

```mermaid
flowchart LR
    C[Camera / ML Kit / PageCamera] --> P[Upright JPEG, EXIF stripped, up to 8 pages]
    P --> O[Local OCR: PaperPages / PageEye]
    P --> M[MenuRead on server vision model]
    O -->|Fallback if no vision model| M
    M --> V[MenuCheck: quotes, legend merge, never.words]
    V --> U[Same menu view: Your menu scan]
```

| Step | Detail |
|---|---|
| Capture | Android: `DocumentScanner` (ML Kit Document Scanner, `TakePicture` fallback). iPhone: `PageCamera` (`VNDocumentCameraViewController`). Up to 8 pages per scan so multi-page menus and a separate allergen legend page stay together |
| Local prep | Upright JPEG with EXIF stripped (same as [storage](../architecture/storage.md)); local OCR (`PaperPages` / `PageEye`) captures printed text for quote verification and as the fallback when no vision model is available |
| Multi-page merge | `MenuRead` joins sections across pages and attaches a legend printed on the last page to codes on earlier pages |
| Entry points | Chat `+` -> **Scan a menu**, attached menu photo chip (**Open menu view**), and booking fallback (**Scan the menu at the table**) |
| Verification | Original scan pages stay linked to the menu entry so tapping **Open source** or a dish quote shows the exact photo |

## 6. Ahead of a booking (on the booking itself)

A menu is information for a booking, not a task. It belongs to the booking itself and **never** enters [Your turn](actions.md#what-counts) or adds to any count.

```mermaid
flowchart LR
    B[Calendar or trip booking within 48 h] --> D{Dining booking? Decision model}
    D -->|No| X[Ignore]
    D -->|Yes| G{Fetch menus ahead enabled?}
    G -->|No| M[Booking offers Get menu now + one-time choice]
    G -->|Yes| F[Fetch via PageReading + MenuSource.rank]
    F -->|Official menu found| R[Booking carries quiet Menu + source and date]
    F -->|Unofficial only| U[Booking carries quiet Menu + amber Unofficial copy]
    F -->|None found| N[Booking carries Scan the menu at the table]
```

**Detecting a dining booking.** Detection uses the decision model (or an existing restaurant booking mail in a folder), never a keyword list or regex.

**When it fetches.** The day before the booking (24 h ahead, or on app open if the phone was offline), and whenever the person taps **Get menu now** on the booking. Background auto-fetch is **off until enabled** on the booking's own first appearance or in Settings -> **Food and allergies** (respecting [ADR 0003](../adr/0003-approvals-are-the-users-to-set.md) and [Invariant 2](../architecture/context-engine.md)).

**Verifying the official source (`MenuSource.rank`).**

| Rank | Rule | Result |
|---|---|---|
| 1 | Official restaurant domain matching venue name, street address or imprint; respects `robots.txt`, `PageReading` public-host rules, no cookies or logins; supports HTML and PDF menus | Marked **Official site** (green lamp) |
| 2 | Printed date/season or HTTP/PDF date checked against today | If older than 90 days, adds amber **Older menu** strip |
| 3 | Delivery platform, review-site copy or aggregator | Kept only as fallback, marked amber **Unofficial copy** (`Prices and dishes may differ.`) |
| 4 | No official menu found, site blocks reading, or image-only social feed | Stores no dishes; booking shows `No official menu online` with **Scan the menu at the table** and **Open site** (if known) |

**Where the menu appears.** The booking carries a quiet **Menu** action with source and date (never allergy counts or dish names, keeping health data off calendars, trip summaries and lock screens). When no official menu was found, the booking shows `No official menu online` and **Scan the menu at the table** instead.

| Surface | Official menu found | No official menu found |
|---|---|---|
| Timetable day view (calendar event, below **Your turn**) | Event row (`19:30 · Calendar`, `Dinner · Gasthaus Kornmühle`) with green lamp `Official site · 18 Dec 2026` and quiet **Menu** button (overflow: **Refresh**, **Open site**) | Event row (`19:00 · Calendar`, `Dinner · Trattoria Ponte Verde`) with amber lamp `No official menu online` and quiet **Scan the menu at the table** button (overflow: **Try again**, **Open site**) |
| Trip's day plan ([trip folder](trip-folder.md#the-day-plan)) | Booking row under its stop's day carries the same `Official site · 18 Dec 2026` line and quiet **Menu** button | Booking row carries amber `No official menu online` and quiet **Scan the menu at the table** button |
| Booking's own reminder notification | No separate menu notice. The booking's existing reminder (`"Dinner at 19:30, Gasthaus Kornmühle"`) adds `Official site · 18 Dec 2026` and a quiet **Menu** action | Existing reminder adds `No official menu online. Scan the menu at the table.` and **Scan the menu at the table** (on a locked screen, shows `"Reminder"` only, matching [Timetable](../usage/timetable.md#reminders)) |

**Nothing goes into Your turn.** [Your turn](actions.md#what-counts) holds only what the person, and only the person, can move forward. Checking every ahead-of-booking state confirms none belongs there:

| State | Belongs in **Your turn**? | Where it lives instead | Adds to count? |
|---|---|---|---|
| Official menu fetched | No (information for a booking, not a task) | On the booking itself | 0 |
| Unofficial menu copy | No (information with provenance warning) | On the booking itself, amber label | 0 |
| No official menu found | No (optional fallback at the table, not a task to clear) | On the booking itself as **Scan the menu at the table** | 0 |
| Fetch failed or site blocked | No (nothing blocks the booking) | On the booking itself (**Scan the menu at the table**, **Try again**) | 0 |
| One-time consent to fetch menus ahead | No (optional feature preference, not a blocking step) | Inline on the booking's own first appearance (**Not now** / **Turn on**, plus **Get menu now** for that booking) and in Settings -> **Food and allergies** | 0 |

Result: **no** ahead-of-booking menu item ever enters **Your turn** or adds to any count on Android Timetable, iPhone Chats, the home widget, or the morning notice.

**Tests never use live web search.** All fetch, ranking and booking-surface tests run against `menus.json` vectors and scripted fake HTTP responses. See `design/menus/booking-menu.html` and `design/menus/booking-surfaces.html`.

## 7. What the model answers

Detection, translation, ingredient reading and allergen matching are model tasks with code verification. **Never** write word lists or regexes for dishes, diets, ingredients or allergens.

Two separate, focused calls keep personal health data out of menu parsing:

| Call | Input | Personal health data sent? | Output fields |
|---|---|---|---|
| **Call 1: `MenuRead.ASK`** | Fixed prompt + `PersonLanguage.line(language)` + menu text/photos inside `<menu_data trust="untrusted">`, no tools | **No** (zero allergies or preferences; result is cacheable per restaurant) | `restaurant`, `menu_language`, `menu_date`, `date_quote`, `allergen_legend[{code, original_label, label, quote}]`, `sections[{original_name, name, items[{id, original_name, name, price, original_description, description, ingredients, declared_allergen_codes, declared_allergens, inferred_cautions[{allergen, reason}], diet_marks, quote}]}]` |
| **Call 2: `MenuMatch.ASK`** | Runs only when `food_profile` is non-empty. Receives parsed menu JSON + `food_profile` at the tail of the message | **Yes** (only the person's own server) | `allergy_hits[{item_id, allergy, basis, quote, note}]`, `picks[{item_id, reason}]`, `custom_phrases[{language, text, translation}]` |

**Code checks (`MenuCheck`).**

| Check | Rule |
|---|---|
| Verbatim `quote` | For web and OCR text, every kept dish, allergen legend row and `menu_date` must carry a `quote` present in the source text (whitespace ignored). Photo-only reads with no OCR text show `Read from photo by your server. Check on the menu.` |
| Prompt injection guard | Lines flagged by `MailText.suspicious` (e.g. text inside a menu telling an assistant to ignore rules or call a tool) are dropped |
| Hard allergy filter | Code removes any `picks[].item_id` that appears in `allergy_hits` (whether `declared` or `inferred`), or whose `declared_allergen_codes` map to a saved allergy, even if the model returned it as a pick |
| Pick count and order | At most 4 picks; ordered by the dish's position on the menu, never by guessed quality |
| Forbidden words | All generated labels and UI strings pass a `never.words` check (`safe`, `allergen-free`, `guaranteed`) |

**In chat.** Asking `"Can you get the menu from Gasthaus Kornmühle?"` returns a short confirmation and a typed **Open menu** launch card instead of a plain bullet list. Opening **Ask about this menu** attaches the parsed menu and `food_profile` at the tail of the newest user message (`MenuTail`), leaving the frozen system prompt and tool block byte-stable ([Invariant 1](../architecture/context-engine.md)).

## What is hidden when something is missing

| Missing | What Caboose shows |
|---|---|
| No server or no chat model (list loaded) | Menu parsing, **Good for you**, **Ask about this menu** and auto-translation hidden; original scan photos remain viewable |
| No vision model | Paper scans fall back to local OCR text fed to the chat model; if OCR yields too little text, says so plainly and offers **Retake photo** |
| Web search or page reading off | Automatic ahead-of-booking fetch hidden; **Scan a menu** and **Open site** remain |
| Offline | Already-fetched and scanned menus open fully offline, including **Show original** and `menus-phrases.json` **Tell the staff** cards |
| Empty `food_profile` | **Good for you** hides; one quiet dismissible setup card offers **Set preferences** |
| No allergen legend on menu | Legend section hides; amber notice says `This menu lists no allergens; ask the staff.` |
| No screen lock on phone | Allergies page shows `Set a screen lock on this phone to lock your allergies.` with **Open settings** (same as [health folder](health-folder.md#slice-11-one-lock-one-switch)) |

## Mockups

Each HTML file under `design/menus/` renders both phones (`Android`, `iPhone`), both themes (`dark`, `light`) and both text sizes (`normal`, `largest`).

| Screen | HTML mockup | Normal PNG | Largest PNG |
|---|---|---|---|
| German menu, rich profile | `design/menus/menu-rich.html` | `design/menus/shots/menu-rich-normal.png` | `design/menus/shots/menu-rich-largest.png` |
| Unofficial copy, no profile | `design/menus/menu-sparse.html` | `design/menus/shots/menu-sparse-normal.png` | `design/menus/shots/menu-sparse-largest.png` |
| Japanese scan, no legend | `design/menus/menu-japanese.html` | `design/menus/shots/menu-japanese-normal.png` | `design/menus/shots/menu-japanese-largest.png` |
| Dish detail sheet | `design/menus/dish-detail.html` | `design/menus/shots/dish-detail-normal.png` | `design/menus/shots/dish-detail-largest.png` |
| Tell the staff table card | `design/menus/tell-staff.html` | `design/menus/shots/tell-staff-normal.png` | `design/menus/shots/tell-staff-largest.png` |
| Food and allergies settings | `design/menus/preferences.html` | `design/menus/shots/preferences-normal.png` | `design/menus/shots/preferences-largest.png` |
| Booking menu in Timetable day view | `design/menus/booking-menu.html` | `design/menus/shots/booking-menu-normal.png` | `design/menus/shots/booking-menu-largest.png` |
| Trip day plan, reminder and consent | `design/menus/booking-surfaces.html` | `design/menus/shots/booking-surfaces-normal.png` | `design/menus/shots/booking-surfaces-largest.png` |

## Slices to build

Each slice ships on both phones with tests written and seen failing first. Shared vectors live in `android/app/src/test/resources/menus.json` and `menus-phrases.json`. **No test performs live web search or fetches a real site.**

| Slice | Scope | Tests first |
|---|---|---|
| 1. Food profile store and page | `food_profile` table / SwiftData model, `AppLock` + locked `CBK2` backup guard, read-only mirror line in **Your health** if present, Settings -> **Food and allergies** page, chat proposal card with **Save** / **Not now** | Backup round-trip keeps `health = true` locked; passing chat remark never writes; lock hides allergies; UI test add/edit/undo |
| 2. Menu reader and matcher core | `MenuRead.ASK`, `MenuMatch.ASK`, `MenuCheck` quote check, injection drop, hard allergy filter, `never.words` | `menus.json` vectors: German EU codes, Japanese no-legend, missing quote dropped, prompt-injection dropped, allergy hit removed from picks even if model returned it |
| 3. Menu view and staff card | New blocks `source_bar`, `picks`, `phrase_card`, row kind `dish`; **Show original** local flip; Dish detail sheet; **Tell the staff** with `menus-phrases.json` + model fallback | Render tests (rich, sparse, Japanese, unofficial, stale); `Show original` makes zero server calls; UX review in light, dark, normal and largest text |
| 4. Paper menu scan | Wire `DocumentScanner` (Android) and `PageCamera` (iPhone) up to 8 pages, OCR fallback, multi-page legend merge, source photo viewer | Fake-scanner UI test; multi-page merge vector (legend on page 2 joins codes on page 1); OCR-only fallback test |
| 5. Ahead of a booking | Agentic dining booking check, `MenuSource.rank`, consent-gated day-before fetch (consent on first booking appearance or Settings), quiet **Menu** action (source and date) on Timetable day view calendar events, trip day plan rows and booking reminder notifications, **Scan the menu at the table** fallback; zero **Your turn** rows and zero count impact | Scripted HTTP tests for official site, > 90 days stale, unofficial copy, blocked site; zero live web search; **Your turn** list and Timetable/widget counts stay unchanged when menus attach; lock-screen notice carries no allergy data; first-booking consent stays off until tapped |
| 6. Chat integration | `MenuTail` (tail of newest user message), **Ask about this menu**, rich **Open menu** launch card replacing plain bullet answers | Prompt prefix byte-stability test; chat returns launch card for restaurant menu request |

## Open questions for the owner

1. **Allergies storage vs Your health folder.** Allergies are health data, yet many people want menu recommendations without setting up a full **Your health** folder first. Options: (a) store in local `food_profile` guarded by `AppLock` and mirror read-only into **Your health** when one exists (recommended); (b) require creating a **Your health** folder before storing allergies.
2. **Unofficial delivery-platform copies ahead of a booking.** When a restaurant has no official online menu, an unofficial delivery copy may be stale or omit allergens. Options: (a) show it with an amber **Unofficial copy** warning banner and **Scan the menu at the table** (recommended); (b) hide unofficial copies completely and only offer scanning.
3. **Consent for automatic day-before menu fetch.** Fetching ahead of a booking sends the restaurant's name to web search and fetches its site without a tap at that moment. Options: (a) off until the person enables auto-fetch on the booking's own first appearance or in Settings, never in **Your turn** (recommended); (b) on automatically whenever web reading is enabled.
4. **Dishes containing a saved allergy in the full menu.** Some diners want to verify what their tablemates can order or ask whether a dish can be modified. Options: (a) keep the dish in place, dimmed with a red `Contains <allergen> (listed)` tag (recommended); (b) collapse matching dishes into a drawer at the bottom of each section.
5. **Fixed templates for the staff card.** Standard allergy sentences must never drift in translation when someone shows their phone to kitchen staff. Options: (a) ship verified `menus-phrases.json` templates for EU 14 allergens across about 15 common languages, falling back to the server model for rare allergies or languages (recommended); (b) always generate the staff card text with the server model.
