---
type: Design
title: Restaurant and cafe menus
description: Structured menu views from websites and paper scans, allergies and intolerances in Your health, on-device food preferences, multi-language translation with original names and staff cards, quiet on-demand menu actions on bookings, quoted model output, typed blocks and build slices.
status: draft
tags: [design, menus, health, privacy, languages, scanner, timetable, generative-ui, android, ios]
---

# Restaurant and cafe menus

**Verdict.** A restaurant or cafe menu in Caboose renders as a structured view built from fixed typed blocks (never free generated layout). In chat, whenever a menu appears (camera photo, shared picture or PDF, web page, or scan), the model calls a dedicated `menu` tool with the menu it read and Caboose shows a compact interactive menu card inline instead of bullet text, expanding in place or opening the full Menu view. Every read verifies dishes and allergen declarations against verbatim quotes (dropping anything unquoted; no word lists or regexes for dishes or allergens). Allergies and intolerances live directly inside the **Your health** folder under `AppLock` (created implicitly when the first allergy or intolerance is saved), while non-health diet, likes and dislikes stay in on-device `food_profile`; **Food and allergies** edits both. Matching runs on the phone after the read so neither leaves the phone unless a personal question needs it. Every language pair works: dish names, sections and allergen legends are translated into `PersonLanguage` with the verbatim original kept beside them, a whole-menu **Show original** toggle flips locally, and **Tell the staff** shows a large table card in the menu's language. Menus also attach quietly to dining bookings (Timetable calendar event, trip day plan, or reminder notification) with on-demand fetch as the default.

All restaurants, dishes, places, domains and dates on this page and in the mockups are invented. Reference date: Sunday 20 December 2026.

## What exists today

| Piece | Today | Role here |
|---|---|---|
| Asking for a menu in chat | Plain bullet answer with section price ranges and drink prices | Model calls `menu`; chat shows a compact inline menu card that expands in place or opens the full Menu view, with follow-ups answered from the kept menu |
| Paper and camera scanning | Android `scan/DocumentScanner.kt` (ML Kit Document Scanner with `TakePicture` fallback); iPhone `UI/PageCamera.swift` (`VNDocumentCameraViewController`) | Captures paper menus (up to 8 pages) into upright EXIF-stripped JPEGs plus local OCR (`PaperPages` / `PageEye`) |
| Typed blocks and recipes | [Generated folders](generated-folders.md), `ui.show` in [generative UI](../architecture/generative-ui.md) | Dedicated `menu` tool (not a `ui_show` card kind) rendering the same fixed typed menu blocks; model fills JSON fields only |
| Health lock and privacy | One `AppLock` for private data ([health folder](health-folder.md#round-1-the-lock-phase-1b)), locked `CBK2` backups ([storage](../architecture/storage.md)) | Guards the **Your health** folder, where allergies and intolerances live (created implicitly on first save) |
| Web and page reading | [Page reading](../architecture/page-reading.md), `PageReading` public-host rules, `robots.txt` rules from [health folder](health-folder.md#reading-a-practices-website-politely) | Fetches official restaurant menus politely without cookies or logins |
| Calendar, Timetable and trips | `CalendarRead` / [CalDAV](../architecture/caldav.md), [Timetable](../usage/timetable.md), [trip folder](trip-folder.md#the-day-plan) | Attaches a quiet **Menu** action (source and date) to the booking itself; nothing enters [Your turn](actions.md) or adds to any count |
| Language rule | `PersonLanguage` ([context engine](../architecture/context-engine.md#the-language-of-the-answer)) | Sets the translation language; server model reads and translates |
| Verbatim quote checks | `TermsCheck` ([terms](terms.md)) | Reused to verify dish quotes, dates and allergen declarations |

## 1. Where preferences live

Allergies and intolerances (health data) live inside the **Your health** folder ([health folder](health-folder.md)) as `FolderEntry` rows (`kind = allergy` and `kind = intolerance`), editable there and from **Food and allergies**, with no separate allergy store and no read-only mirror. **Decision:** diets, likes and dislikes (not health data) stay in a separate local `food_profile` store (`caboose.db` on Android, a SwiftData model on iPhone) so they stay usable without `AppLock` and without creating a **Your health** folder. Neither uses local `memories` or Nowledge Mem as a second truth.

| Category | Examples | Where stored | Health data? | Guarded by `AppLock` | Backup | Nowledge Mem sync | Leaves phone |
|---|---|---|---|---|---|---|---|
| **Allergies** | Peanuts (severe), shellfish | **Your health** folder (`FolderEntry`, `kind = allergy`) | Yes (GDPR Art. 9) | Yes | Locked `CBK2` only | Off by default; explicit opt-in via Your health Mem sync only | Only in `MenuTail` on a personal menu question (while unlocked), or one selected rare phrase |
| **Intolerances** | Lactose, fructose | **Your health** folder (`FolderEntry`, `kind = intolerance`) | Yes (GDPR Art. 9) | Yes | Locked `CBK2` only | Off by default; explicit opt-in via Your health Mem sync only | Only in `MenuTail` on a personal menu question (while unlocked), or one selected rare phrase |
| **Diet** | Vegetarian, pescatarian, halal | `food_profile` store | No | No | Locked `CBK2` preferred | Separate explicit opt-in | Only in `MenuTail` on a personal menu question, or one selected rare phrase |
| **Likes and dislikes** | Loves mushrooms, spicy broth; avoids coriander | `food_profile` store | No | No | Standard or locked | Separate explicit opt-in | Only in `MenuTail` on a personal menu question |

**Allergies in Your health and implicit creation.** Allergies and intolerances are regular `FolderEntry` rows inside **Your health** (with `value` holding the name and `plan` holding severity or notes as JSON, matching [Your health](health-folder.md#data)), shown under an **Allergies and intolerances** part and editable directly there as well as from **Food and allergies**. If no **Your health** folder exists yet when the person saves their first allergy or intolerance (in **Food and allergies**, from a chat update card, or from a confirmation chip), Caboose creates one implicitly (`kind = "health"`, name `"Your health"`). It asks nothing more than the save itself: no setup wizard, no extra confirmation dialog, and no mail search. It appears in Library as **Your health** (or **Your health, locked** when locked), flips New folder step 1 to **Open Your health**, and takes the exact same single `AppLock` defined in [Your health](health-folder.md#round-1-the-lock-phase-1b) (on by default, 5-minute open window, one switch in Settings -> **Lock**, locked `CBK2` backups only, `.completeFileProtection` on iPhone, recents screenshot hidden while locked content shows). Saving only a diet, like or dislike does **not** create a **Your health** folder. When several health folders exist (for another person), menus read from the owner's own **Your health** folder. Following App Store 5.1.2(vi) and [storage](../architecture/storage.md), allergies never go to iCloud Drive, never appear on the lock screen or home widget, and never enter Nowledge Mem by default ([mem sync](mem-sync.md)).

**Prompt prefix and server disclosure.** Preferences and allergies never enter `ContextEngine.freeze` (the system prompt), never enter the tool block, and never ride into unrelated chats ([Invariant 1](../architecture/context-engine.md)). Standard menu reads (the `menu` tool in chat and `MenuRead.ASK` ahead of a booking) send **zero** **Your health** allergy data and **zero** `food_profile` data; picks and allergy marks are matched **on the phone** after `MenuCheck`. They travel to the person's own server **only** inside `MenuTail` (at the tail of the newest user message when a chat question asks for personal advice that needs them, with allergies included only while unlocked) or when translating a custom **Tell the staff** phrase outside `menus-phrases.json`. First use shows one plain line: `"Menu scans are read by your server. Your food notes stay on this phone unless a question needs them."`

**How the person sets and changes them.**

| Way | Flow | Consent rule |
|---|---|---|
| Inside **Your health** | **Allergies and intolerances** part on the **Your health** page edits those entries directly | Person acts directly |
| Plain page | Settings -> **Food and allergies** (also one tap from any menu view) is an editor across both stores: **Allergies** (with severity note) and **Intolerances** write into **Your health** (creating it implicitly on first save if absent); **Diet** and **Likes and dislikes** write into `food_profile`. Add, edit and delete with **Undo** | Person acts directly; first allergy save creates **Your health** with no extra prompt |
| In words in a chat | "Add peanut allergy, severe, and I like spicy food." Model returns a structured update card showing exact lines by category and destination (**Your health** or food preferences) with **Save** and **Not now** | Explicit tap per [ADR 0003](../adr/0003-approvals-are-the-users-to-set.md) |
| Passing remark in chat | "I am skipping shrimp tonight." **Never** writes to **Your health** or `food_profile` silently | At most one quiet confirmation chip (`Save shrimp allergy to Your health?`) that writes only on tap |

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
| Entry points | Chat `+` -> **Scan a menu**, any camera photo or picture/PDF shared in chat (the model calls `menu` to show it inline), and booking fallback (**Scan the menu at the table**) |
| Verification | Original scan pages stay linked to the menu entry so tapping **Open source** or a dish quote shows the exact photo |

## 6. Ahead of a booking (on the booking itself)

A menu is information for a booking, not a task. It belongs to the booking itself and **never** enters [Your turn](actions.md#what-counts) or adds to any count.

```mermaid
flowchart LR
    B[Calendar or trip booking within 48 h] --> D{Dining booking? Decision model}
    D -->|No| X[Ignore]
    D -->|Yes| G{Background fetch on in Settings?}
    G -->|No: default| M[Booking shows quiet Menu action; fetches when tapped]
    G -->|Yes| F[Fetch day before via PageReading + MenuSource.rank]
    M -->|Tapped| F
    F -->|Official menu found| R[Booking carries quiet Menu + source and date]
    F -->|Unofficial only| U[Booking carries quiet Menu + amber Unofficial copy]
    F -->|None found| N[Booking carries Scan the menu at the table]
```

**Detecting a dining booking.** Detection uses the decision model (or an existing restaurant booking mail in a folder), never a keyword list or regex.

**When it fetches.** **On demand is the default.** Every dining booking shows a quiet **Menu** action that fetches the restaurant's menu when tapped (via `PageReading` and `MenuSource.rank`, then caches it on the booking). Background day-before fetch (24 h ahead, or on app open if the phone was offline) is **off until turned on in Settings -> Food and allergies** (respecting [ADR 0003](../adr/0003-approvals-are-the-users-to-set.md) and [Invariant 2](../architecture/context-engine.md)). There is no consent prompt on a booking's first appearance.

**Verifying the official source (`MenuSource.rank`).**

| Rank | Rule | Result |
|---|---|---|
| 1 | Official restaurant domain matching venue name, street address or imprint; respects `robots.txt`, `PageReading` public-host rules, no cookies or logins; supports HTML and PDF menus | Marked **Official site** (green lamp) |
| 2 | Printed date/season or HTTP/PDF date checked against today | If older than 90 days, adds amber **Older menu** strip |
| 3 | Delivery platform, review-site copy or aggregator | Kept only as fallback, marked amber **Unofficial copy** (`Prices and dishes may differ.`) alongside **Scan the menu at the table** |
| 4 | No official menu found, site blocks reading, or image-only social feed | Stores no dishes; booking shows `No official menu online` with **Scan the menu at the table** and **Open site** (if known) |

**Where the menu appears.** The booking carries a quiet **Menu** action (with source and date once fetched; never allergy counts or dish names, keeping health data off calendars, trip summaries and lock screens). When no official menu was found, the booking shows `No official menu online` and **Scan the menu at the table** instead.

| Surface | Not fetched yet (default) | Official menu found | No official menu found |
|---|---|---|---|
| Timetable day view (calendar event, below **Your turn**) | Event row (`19:30 · Calendar`, `Dinner · Bistro Zum Alten Turm`) with quiet **Menu** button (tapping fetches) | Event row (`19:30 · Calendar`, `Dinner · Gasthaus Kornmühle`) with green lamp `Official site · 18 Dec 2026` and quiet **Menu** button (overflow: **Refresh**, **Open site**) | Event row (`19:00 · Calendar`, `Dinner · Trattoria Ponte Verde`) with amber lamp `No official menu online` and quiet **Scan the menu at the table** button (overflow: **Try again**, **Open site**) |
| Trip's day plan ([trip folder](trip-folder.md#the-day-plan)) | Booking row carries quiet **Menu** button (tapping fetches) | Booking row under its stop's day carries the same `Official site · 18 Dec 2026` line and quiet **Menu** button | Booking row carries amber `No official menu online` and quiet **Scan the menu at the table** button |
| Booking's own reminder notification | Existing reminder adds quiet **Menu** action (tapping fetches); on a locked screen, shows `"Reminder"` only | Existing reminder (`"Dinner at 19:30, Gasthaus Kornmühle"`) adds `Official site · 18 Dec 2026` and a quiet **Menu** action | Existing reminder adds `No official menu online. Scan the menu at the table.` and **Scan the menu at the table** (on a locked screen, shows `"Reminder"` only, matching [Timetable](../usage/timetable.md#reminders)) |

**Nothing goes into Your turn.** [Your turn](actions.md#what-counts) holds only what the person, and only the person, can move forward. Checking every ahead-of-booking state confirms none belongs there:

| State | Belongs in **Your turn**? | Where it lives instead | Adds to count? |
|---|---|---|---|
| Menu not fetched yet (on-demand default) | No (waits quietly for the person to tap **Menu**) | On the booking itself as **Menu** | 0 |
| Official menu fetched | No (information for a booking, not a task) | On the booking itself | 0 |
| Unofficial menu copy | No (information with provenance warning) | On the booking itself, amber label | 0 |
| No official menu found | No (optional fallback at the table, not a task to clear) | On the booking itself as **Scan the menu at the table** | 0 |
| Fetch failed or site blocked | No (nothing blocks the booking) | On the booking itself (**Scan the menu at the table**, **Try again**) | 0 |

Result: **no** ahead-of-booking menu item ever enters **Your turn** or adds to any count on Android Timetable, iPhone Chats, the home widget, or the morning notice.

**Tests never use live web search.** All fetch, ranking and booking-surface tests run against `menus.json` vectors and scripted fake HTTP responses. See `design/menus/booking-menu.html` and `design/menus/booking-surfaces.html`.

## 7. Chat `menu` tool, verification, and follow-ups

Whenever a menu appears in a conversation (a photo taken with the camera, a picture or PDF shared in, a page read from the web, or a scan), the model calls the `menu` tool with the structured menu it read. The chat renders a compact interactive menu card inline instead of bullet text. **Never** write word lists or regexes for dishes, diets, ingredients, or allergens.

### 7.1 Dedicated `menu` tool vs `ui_show` ("Show a card")

| Criterion | Dedicated `menu` tool (recommended) | `menu` type inside `ui_show` ("Show a card") |
|---|---|---|
| Small-window token budget | Costs 0 tokens in `<= 32k` base sets until a chat actually needs menus (`Sensor` / `more_tools` / `given`) | `ui_show` is a core tool in every tier (already 268 tokens in minimal / 331 in full, over half the small-window base block per [small windows](small-windows.md)); adding nested menu fields taxes every unrelated turn |
| Schema shape and size | Dedicated nested schema (`sections -> items -> declared_allergens`), `StrictTools`-compatible, `32 KB` raw cap | `ui_show` is a flat union with a hard `6 KB` raw argument cap (`12 KB` stored per [generative UI](../architecture/generative-ui.md)); a 20 to 40 dish menu with quotes often takes 8 to 24 KB |
| Verification and local matching | Runs `MenuCheck` (verbatim quote check, injection drop, `never.words`), on-device matching (allergies/intolerances from **Your health** under `AppLock`; diet, likes and dislikes from `food_profile`), and writes `ChatMenu` for follow-ups | Generic display card returning `"shown"` with no quote verification, no health-lock boundary, and no menu persistence |
| Reply instruction | Returns `"Showing the menu, N dishes, M picks. Say so in one sentence."` so dishes are not duplicated in bullet text | `ui_show` tells the model `"Still answer in text."` so prose carries the full answer |
| Codebase precedent | Matches `bill_read`, `letter_read`, `shop`, and proposed `ui_live` ([live visuals](live-visuals.md)), which all stay outside `ui_show` | Mixes a domain-verified, health-adjacent view into the generic chart/table/card tool |

**Recommendation.** Use a **dedicated `menu` tool** (wire name `menu`, UI label **Show a menu**). Keep `ui_show` small and unchanged.

### 7.2 The `menu` tool contract (byte-stable per Invariant 1)

| Property | Value |
|---|---|
| Wire name / label | `menu` / `menu` (UI display name: **Show a menu**) |
| Group / risk / approval | `Built in` / `read` / `auto` (no gate needed to display a read menu) |
| Full description (fixed) | `"Show a restaurant or cafe menu inline in the chat whenever a menu appears in a photo, picture, PDF, scan, or web page. Pass the restaurant name, menu language, source kind and date, allergen legend, and every section and dish with its original name, translated name in the user's language, price, declared allergens, and verbatim quote from the menu. Call this tool instead of listing dishes as bullet points."` |
| `ToolShort` description (`tool-short.json`, fixed) | `"Show a restaurant or cafe menu inline in the chat with sections, dishes, prices, allergens and quotes."` |
| Argument limits | `32 KB` raw arguments, max 2 `menu` calls per assistant turn |
| `StrictTools` compatibility | All objects closed (`additionalProperties: false`), no free-form maps, no `oneOf`/`allOf`/`not` ([tool calling](../architecture/tool-calling.md#strict-mode)) |
| `KeepRules` | `yes` (validated arguments and short result stay in `turn_log` / `Entry.kept`) |

**Fixed JSON argument schema:**

| Field | Type | Required | Meaning |
|---|---|---|---|
| `restaurant` | `string` | Yes | Venue name as printed on the menu |
| `menu_language` | `string` | Yes | BCP 47 language code of the menu (for example `de`, `ja`, `fr`) |
| `source_kind` | `string` enum | Yes | `camera`, `photo`, `pdf`, `scan`, `web_official`, or `web_unofficial` |
| `source_label` | `string` | No | Domain, file name, or short source label |
| `menu_date` | `string` | No | Printed date or season |
| `date_quote` | `string` | No | Verbatim quote of the printed date |
| `allergen_legend` | array of `{code, original_label, label, quote}` | No | Decoded allergen legend rows printed on the menu |
| `sections` | array of `{original_name, name, items}` | Yes (min 1) | Menu sections in printed order |
| `sections[].items[].id` | `string` | Yes | Short stable id within the menu (for example `s1-1`) |
| `sections[].items[].original_name` | `string` | Yes | Verbatim dish name in the menu's language |
| `sections[].items[].name` | `string` | Yes | Translated dish name in `PersonLanguage` |
| `sections[].items[].price` | `string` | No | Printed price |
| `sections[].items[].original_description` | `string` | No | Verbatim printed description |
| `sections[].items[].description` | `string` | No | Translated description in `PersonLanguage` |
| `sections[].items[].declared_allergens` | array of `{code, label, quote}` | No | Allergens listed for this dish with their verbatim quote |
| `sections[].items[].cautions` | array of `{allergen, reason}` | No | Common-ingredient cautions when the menu has no legend |
| `sections[].items[].diet_marks` | array of `string` | No | Explicitly printed marks (`vegan`, `vegetarian`, `spicy`) |
| `sections[].items[].quote` | `string` | Yes | Verbatim excerpt from the menu proving the dish exists |

**When `menu` joins the tool block (Invariant 1).** Per [context engine](../architecture/context-engine.md#which-tools-a-chat-carries), the tool set of a chat only grows and is never filtered per turn:

| Window | When `menu` joins | Persistence |
|---|---|---|
| Large (`> 32k`, tool calling known) | In `baseTools` from turn 1 in fixed registry order (after `letter_read`, before `app_status`) | Byte-stable for the entire chat |
| Small or compact (`<= 32k`, or unknown tool calling) | Omitted from the 4/7-tool core; joins **once** via (1) `Sensor` decision model (`ADD_AT = 0.8`) or `ruleHits` fallback, (2) `given` set when starting **Scan a menu** or attaching a menu photo/PDF with menu intent, or (3) `more_tools` when the model encounters a menu photo, PDF, or web page | Stored in `Sensor.Memo` / `Chat.carries`; stays for the rest of the chat |

**Short tool answer returned to the model:**

| Outcome | Tool result text |
|---|---|
| Valid, `M > 0` picks | `"Showing the menu, N dishes, M picks. Say so in one sentence."` |
| Valid, `M == 0` picks | `"Showing the menu, N dishes. Say so in one sentence."` |
| Valid, `D > 0` dishes dropped | `"Showing the menu, N dishes, M picks (D skipped without quotes). Say so in one sentence."` (omit `, M picks` if `M == 0`) |
| Zero dishes survived `MenuCheck` | `"No menu dishes passed quote verification; no card shown. Ask for a clearer photo or another source."` |
| Schema error (first failure in turn) | `"error: <path>: <reason>. Call menu again or answer briefly."` (max 160 chars; one retry) |
| Schema error (second failure) | `"error: not shown. Answer briefly without listing the whole menu."` |

Background ahead-of-booking fetch (Section 6) and standalone `+ -> Scan a menu` keep using the focused `MenuRead.ASK` call (no chat history, zero **Your health** allergies or `food_profile`), emitting the exact same menu JSON into the same `MenuCheck` and on-device matcher pipeline.

### 7.3 Verification (`MenuCheck`), on-device matching, and what is sent when

```mermaid
flowchart LR
    S[Photo, PDF, web page, or scan] --> M[Model calls menu: no allergies or food_profile sent]
    M --> V[MenuCheck: quotes, injection drop, never.words]
    V --> L[On-device match: Your health + food_profile]
    L --> C[Inline card + ChatMenu store + short tool result]
```

**Code checks (`MenuCheck`, same discipline as `TermsCheck` in [terms](terms.md)).**

| Check | Rule |
|---|---|
| Verbatim `quote` | Any dish with a missing or blank `quote` is dropped unconditionally. When source text exists (web page via `web_fetch`/`PageReading`, PDF text via `document_read`/`PaperRead`, or local OCR via `PaperPages`/`PageEye`), `quote`, `declared_allergens[].quote`, `allergen_legend[].quote`, and `date_quote` must appear verbatim (whitespace and case normalized) in the source text; unverified dishes and allergen declarations are dropped, and unverified dates are cleared |
| Photo-only reads | When a camera photo yields too little OCR text to verify against, every kept dish still requires a non-empty `quote`, and `source_bar` displays `Read from photo by your server. Check on the menu.` |
| Prompt injection guard | Lines flagged by `MailText.suspicious` (for example, menu text telling an assistant to ignore rules or call a tool) are dropped |
| Hard allergy filter | Code removes any dish matching a saved allergy or intolerance (declared, caution, or ingredient) from **Good for you**, even if proposed |
| Pick count and order | At most 4 picks; ordered by the dish's position on the menu, never by guessed quality |
| Forbidden words | All generated labels and UI strings pass `never.words` (`safe`, `allergen-free`, `guaranteed`, `you can eat this`) |

**On-device matching.** Matching runs locally on the phone right after `MenuCheck` with zero extra server round-trip. Code reads Allergies and Intolerances from the **Your health** folder (only while `AppLock` is open) and matches them against decoded `allergen_legend` labels, `declared_allergens`, `cautions`, and translated descriptions. It reads diet, likes and dislikes from `food_profile` (always readable) and matches them against `diet_marks`, dish names, and descriptions to build up to 4 picks with one-line reasons. When a **Your health** folder exists and `AppLock` is shut, the menu renders with no locked allergies exposed, builds taste/diet picks from `food_profile` if any, and shows one quiet strip: `Unlock Your health to mark your allergens` with **Unlock**. When no **Your health** folder exists, no unlock strip appears.

**What is sent to your server, and when.**

| Action | Sent to server | Allergies or `food_profile` sent? |
|---|---|---|
| Initial menu read in chat (`menu` tool) | Photo, PDF, or web text plus the user's message | **No** |
| Expanding card, **Show original**, dish detail sheet, verified `menus-phrases.json` **Tell the staff** | Nothing (local only) | **No** |
| **Tell the staff** for a rare allergy or language outside `menus-phrases.json` | Target language plus that selected phrase only | **Only that selected allergy/diet line** |
| Neutral follow-up in chat (`"What is vegan here?"`, `"Translate the drinks"`, `"How much is the soup?"`) | Kept verified menu in chat history / `MenuTail` | **No** |
| Personal follow-up in chat (`"What can I eat here?"`, `"Any hidden allergens for me?"`, `"Pick a main for my tastes"`) | Kept verified menu plus `food_profile` and (while unlocked) **Your health** allergies/intolerances at the tail of that user message (`MenuTail`), gated by decision model and unlock state | **Yes, only when needed (allergies only when unlocked)** |
| Ahead-of-booking fetch (on-demand or background `MenuRead.ASK`) | Restaurant web page only | **No** |

### 7.4 Inline menu card in the chat

Stored as a chat message with `kind = "menu"` and role `system` (same pattern as `kind = "ui"` and `kind = "selfhelp"` so the rendered card is not duplicated in model history), paired with a `ChatMenu` record keyed to the chat.

| Part | Compact state (default) | Expanded state (after tapping `"N more dishes"`) |
|---|---|---|
| Assistant reply line | One sentence from the model (`"I read the Gasthaus Kornmühle menu: 11 dishes, 2 picks for you."`) | Same line above the card |
| Card header | Venue name, language pair (`German to English`), quiet **Open full menu** action | Venue name, language pair, **Show less**, **Open full menu** |
| `source_bar` | Lamp + source kind + date/time (`Camera photo · Today, 19:15`); amber strip for unofficial, stale, or photo-only OCR | Same |
| Profile strip | Compact pills (diet/likes from `food_profile`; allergy/intolerance pills when **Your health** is unlocked); unlock strip when locked | Same |
| **Good for you** | Up to 2 picks with one-line reasons (at largest text: 1 pick visible cleanly) | Up to 4 picks |
| Sections | First section's dishes (normal, red dimmed allergy, amber intolerance rows; tap opens **Dish detail sheet**) | All remaining sections plus decoded allergen legend |
| Expand toggle | **`N more dishes`** button at the foot of the dishes | **`Show less`** button |
| Actions | **Show original** (local zero-call flip), **Tell the staff**, **Open full menu** | Same |

**Largest text, light and dark, both phones.** On Android (200%) and iPhone (AX5), in both dark and light themes: the original dish name stacks under the translated name, the price moves onto its own line, action buttons stack full width (`>= 48dp` Android / `>= 44pt` iPhone), metadata uses `text2` contrast, and every coloured lamp pairs with words. See `design/menus/chat-menu-inline.html` and `design/menus/chat-menu-expanded.html`.

### 7.5 Follow-ups in the same chat

| Mechanism | Rule |
|---|---|
| `turn_log` replay | Because `menu` is `KeepRules = yes`, its validated arguments and short result stay in `turn_log` (`Entry.kept` on iPhone) and replay verbatim with KV-cache prefix reuse |
| Answering follow-ups | Questions like `"What is vegan here?"` or `"Translate the drinks"` answer directly from the kept menu without re-reading the photo or refetching the page |
| After compaction or tool-result cut | `ChatMenu` stays attached to the chat. A `Survivors` line (`Kept menu: <restaurant> (<N> dishes, <language>)`) sits below `"Kept as it was:"` in the summary, and `MenuTail` attaches the compact verified menu JSON at the tail of the newest user message when a follow-up asks about the menu |
| Honest not-found | If the person asks about a section absent from the read pages (for example, drinks not in the first photo), Caboose says it was not in the read menu and offers to photograph that page |

See `design/menus/chat-menu-followup.html`.

## What is hidden when something is missing

| Missing | What Caboose shows |
|---|---|
| No server or no chat model (list loaded) | Menu parsing, **Good for you**, **Ask about this menu** and auto-translation hidden; original scan photos remain viewable |
| No vision model | Paper scans fall back to local OCR text fed to the chat model; if OCR yields too little text, says so plainly and offers **Retake photo** |
| Web search or page reading off | Automatic and on-demand booking fetches hidden; **Scan a menu** and **Open site** remain |
| Offline | Already-fetched and scanned menus open fully offline, including **Show original** and `menus-phrases.json` **Tell the staff** cards |
| No **Your health** folder yet | Menus work normally with no allergy marks and no unlock strip; saving the first allergy or intolerance in **Food and allergies** (or from a chat card/chip) creates **Your health** implicitly with no extra prompt |
| **Your health** locked (`AppLock` shut) | Allergies and intolerances stay hidden in **Food and allergies** and on menus (diet, likes and dislikes in `food_profile` stay readable and editable); menus show `Unlock Your health to mark your allergens` with **Unlock** |
| Empty `food_profile` and no allergies | **Good for you** hides; one quiet dismissible setup card offers **Set preferences** |
| No allergen legend on menu | Legend section hides; amber notice says `This menu lists no allergens; ask the staff.` |
| No screen lock on phone | **Food and allergies** and **Your health** show `Set a screen lock on this phone to lock Your health.` with **Open settings** (same as [health folder](health-folder.md#slice-11-one-lock-one-switch)) |

## Mockups

Each HTML file under `design/menus/` renders both phones (`Android`, `iPhone`), both themes (`dark`, `light`) and both text sizes (`normal`, `largest`).

| Screen | HTML mockup | Normal PNG | Largest PNG |
|---|---|---|---|
| German menu, rich profile | `design/menus/menu-rich.html` | `design/menus/shots/menu-rich-normal.png` | `design/menus/shots/menu-rich-largest.png` |
| Unofficial copy, no profile | `design/menus/menu-sparse.html` | `design/menus/shots/menu-sparse-normal.png` | `design/menus/shots/menu-sparse-largest.png` |
| Japanese scan, no legend | `design/menus/menu-japanese.html` | `design/menus/shots/menu-japanese-normal.png` | `design/menus/shots/menu-japanese-largest.png` |
| Dish detail sheet | `design/menus/dish-detail.html` | `design/menus/shots/dish-detail-normal.png` | `design/menus/shots/dish-detail-largest.png` |
| Tell the staff table card | `design/menus/tell-staff.html` | `design/menus/shots/tell-staff-normal.png` | `design/menus/shots/tell-staff-largest.png` |
| Food and allergies editor | `design/menus/preferences.html` | `design/menus/shots/preferences-normal.png` | `design/menus/shots/preferences-largest.png` |
| Booking menu in Timetable day view | `design/menus/booking-menu.html` | `design/menus/shots/booking-menu-normal.png` | `design/menus/shots/booking-menu-largest.png` |
| Trip day plan, reminder and on-demand fetch | `design/menus/booking-surfaces.html` | `design/menus/shots/booking-surfaces-normal.png` | `design/menus/shots/booking-surfaces-largest.png` |
| Chat: photo and inline menu card | `design/menus/chat-menu-inline.html` | `design/menus/shots/chat-menu-inline-normal.png` | `design/menus/shots/chat-menu-inline-largest.png` |
| Chat: inline menu card expanded | `design/menus/chat-menu-expanded.html` | `design/menus/shots/chat-menu-expanded-normal.png` | `design/menus/shots/chat-menu-expanded-largest.png` |
| Chat: follow-up from kept menu | `design/menus/chat-menu-followup.html` | `design/menus/shots/chat-menu-followup-normal.png` | `design/menus/shots/chat-menu-followup-largest.png` |

## Slices to build

Each slice ships on both phones with tests written and seen failing first. Shared vectors live in `android/app/src/test/resources/menus.json` and `menus-phrases.json`. **No test performs live web search or fetches a real site.**

| Slice | Scope | Tests first |
|---|---|---|
| 1. Allergies in Your health, food preferences and editor | Allergy and intolerance `FolderEntry` rows (`kind = allergy` / `intolerance`) editable inside **Your health**; implicit **Your health** creation on first allergy or intolerance save (asks nothing beyond the save, applies `AppLock` as for any **Your health** folder, no mail search); `food_profile` table / SwiftData model for non-health diet, likes and dislikes; locked `CBK2` backup guard; Settings -> **Food and allergies** editor writing allergies/intolerances to **Your health** and diet/likes/dislikes to `food_profile` (plus background day-before fetch toggle, off by default); chat proposal card showing destination with **Save** / **Not now** | Saving the first allergy with no **Your health** folder creates one (`kind = "health"`, name `"Your health"`) with no extra prompt, applies `AppLock`, appears in Library (`"Your health, locked"` when shut), and flips New folder step 1 to **Open Your health**; saving only diet/likes/dislikes does not create **Your health**; editing an allergy in **Your health** or in **Food and allergies** reads the same row (no mirror); locked `CBK2` backup keeps allergy/intolerance entries locked; `AppLock` hides allergies on both screens while diet/likes/dislikes stay editable; passing chat remark never writes; UI test add/edit/undo |
| 2. Menu reader and matcher core | `MenuRead.ASK`, `MenuCheck` quote check, injection drop, on-device `MenuMatcher` (reads allergies/intolerances from **Your health** under `AppLock` and diet/likes/dislikes from `food_profile` locally after `MenuCheck`), hard allergy filter, `never.words` | `menus.json` vectors: German EU codes, Japanese no-legend, missing quote dropped, prompt-injection dropped, allergy hit removed from picks even if proposed, locked `AppLock` hides **Your health** allergies while keeping `food_profile` picks, no **Your health** folder shows no unlock strip |
| 3. Menu view and staff card | New blocks `source_bar`, `picks`, `phrase_card`, row kind `dish`; **Show original** local flip; Dish detail sheet; **Tell the staff** with `menus-phrases.json` + model fallback | Render tests (rich, sparse, Japanese, unofficial, stale); `Show original` makes zero server calls; UX review in light, dark, normal and largest text |
| 4. Paper menu scan | Wire `DocumentScanner` (Android) and `PageCamera` (iPhone) up to 8 pages, OCR fallback, multi-page legend merge, source photo viewer | Fake-scanner UI test; multi-page merge vector (legend on page 2 joins codes on page 1); OCR-only fallback test |
| 5. Ahead of a booking | Agentic dining booking check, `MenuSource.rank`, on-demand fetch when **Menu** is tapped (default), background day-before fetch off until enabled in Settings -> **Food and allergies** (no consent prompt on first booking appearance), quiet **Menu** action (source and date once fetched) on Timetable day view calendar events, trip day plan rows and booking reminder notifications, **Scan the menu at the table** fallback; zero **Your turn** rows and zero count impact | Scripted HTTP tests for official site, > 90 days stale, unofficial copy, blocked site; zero live web search; **Your turn** list and Timetable/widget counts stay unchanged when menus attach; lock-screen notice carries no allergy data; first booking shows quiet **Menu** action with no consent prompt and fetches only when tapped; background day-before fetch stays off until turned on in Settings |
| 6. Chat `menu` tool and inline card | `menu` tool (`Built in`, fixed description + `ToolShort`, `StrictTools`-safe schema, `KeepRules = yes`), one-way `Sensor` / `more_tools` join, `MenuCheck` quote verification against chat web/PDF/OCR text (dropping unquoted dishes), on-device matching (**Your health** allergies under `AppLock` + `food_profile`), short tool answer (`"Showing the menu, N dishes, M picks. Say so in one sentence."`), `kind = "menu"` chat card + `ChatMenu` store, compact inline card (`source_bar`, picks, first section, `"N more dishes"` expand in place, **Show original**, **Tell the staff**, **Open full menu**), `MenuTail` + `Survivors` carry-over across compaction, selective `food_profile` and unlocked **Your health** allergy tail only on personal follow-ups | `menus.json` vectors for `menu` schema, `StrictTools` transform, `MenuCheck` dropping unquoted dishes and injections, on-device matching reading **Your health** allergies, excluding saved allergies and respecting locked `AppLock`; scripted-server chat tests verifying prompt prefix byte-stability (`menu` stays in tool block once added), zero allergies or `food_profile` sent on initial read or neutral follow-ups (`"What is vegan here?"`, `"Translate the drinks"`), `food_profile` and (while unlocked) **Your health** allergies sent in `MenuTail` only on personal follow-ups, zero re-read/refetch on follow-ups before and after compaction, and short tool result; UI tests on both phones (light/dark, normal/largest) for inline card, expand in place, **Show original** (0 server calls), **Tell the staff**, and **Open full menu** |

## Decisions

Owner decisions recorded on 20 December 2026.

| Topic | Decision | What it means |
|---|---|---|
| Allergies storage vs **Your health** folder | Stored in **Your health**, not separately | Allergies and intolerances are `FolderEntry` rows inside **Your health** ([health folder](health-folder.md)), editable there and via **Food and allergies**. Saving the first allergy or intolerance creates **Your health** implicitly with no extra prompt and the same `AppLock`. Diets, likes and dislikes (not health data) stay in `food_profile`. |
| Unofficial delivery-platform copies | Option (a): show with amber warning | Kept only as fallback with an amber **Unofficial copy** strip (`Prices and dishes may differ.`) alongside **Scan the menu at the table**. |
| Fetching a menu ahead of a booking | On demand by default; background fetch off in Settings | The quiet **Menu** action on each dining booking fetches when tapped. Background day-before fetch is off until turned on in Settings -> **Food and allergies**. No consent prompt appears on a booking's first appearance, and nothing enters **Your turn**. |
| Dishes containing a saved allergy | Option (a): keep in place, dimmed | Kept in place in the full menu, dimmed with a red `Contains <allergen> (listed)` tag so diners can check dishes for tablemates or ask about modifications. |
| Fixed templates for the staff card | Option (a): templates with model fallback | Ship verified `menus-phrases.json` templates for EU 14 allergens across about 15 common languages, falling back to the server model for rare allergies or languages. |

## Open questions for the owner

1. **Dedicated `menu` tool vs `ui_show` ("Show a card") kind.** Putting menus inside `ui_show` would bloat a core tool present in every small-window chat and hit its flat `6 KB` limit. Options: (a) dedicated `menu` tool with its own `StrictTools`-safe schema, `MenuCheck`, on-device matching (**Your health** allergies under `AppLock` + `food_profile`), and one-sentence reply instruction (recommended); (b) add a `menu` type inside `ui_show`.
