---
type: Log Entry
title: "Restaurant and cafe menus"
description: "Design and standalone HTML/PNG mockups for structured menu views, locked on-device food preferences and allergies, multi-language translation with staff cards, paper menu scanning, and ahead-of-booking Timetable rows."
tags: [log, design, menus, health, privacy, languages, scanner, timetable, android, ios]
kind: Creation
status: stable
---

Added [Restaurant and cafe menus](../../design/menus.md), along with 7 standalone HTML mockups under `design/menus/` and 14 rendered PNG shots under `design/menus/shots/` covering Android and iPhone, light and dark themes, and normal and largest text sizes.

The design defines an on-device `food_profile` store (with allergies and intolerances treated as health data under `AppLock`), a fixed `menu` recipe with new typed blocks (`source_bar`, `picks`, `phrase_card` and `dish` row kind), hard allergy filtering with honest `"ask the staff"` limits, any-language translation with original names and **Tell the staff** table cards (worked out for German to English and Japanese to English), multi-page paper menu scanning via `DocumentScanner` and `PageCamera`, ahead-of-booking **Menu for tonight** rows verified against official sources, two focused model calls with verbatim quote checks, 6 test-first build slices and 5 open questions for the owner.
