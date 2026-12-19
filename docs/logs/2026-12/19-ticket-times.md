---
type: Log Entry
title: "Ticket tables keep their rows and their own times"
description: "PDF table rows stay on one line, a quote missing from its paper waits as Compare, and a trip leg starts at the first stop's departure and ends at the last stop's arrival."
tags: [log, folders, trips, pdf]
kind: Fix
status: stable
---

A rail reservation PDF with a two-row table showed stations, dates and times as separate lines in column order. The trip took the arrival time of the last stop as its departure, and an entry whose sentence was not in the paper still set a trip time. Fixed on Android and iPhone:

- The phone reads the text of a PDF page by the position of its runs, so the cells of one table row stay on one line. On Android, where the platform gives no boxes, each line's place is asked with `searchText`; on iPhone, PDFKit line selections keep their bounds.
- An entry whose quote is not in its paper or mail is checked again when it is kept, and booking data does not copy a quote that failed its check. It waits as **Compare** and sets no trip day or time or step date until the person confirms or fixes it.
- `PlanCheck` reads a leg's start as the departure of its first stop and its end as the arrival of its last stop. A time from another row, or a row whose times cannot be told apart, leaves the time out and waits as **Compare**. Dates like `17.12.` are read without a year.

## Checks

- Android unit tests of both flavors, lint and both debug builds passed. The generated two-row PDF test passed on a headless emulator with `Platform 14` and `Platform 5`, plus the trip and paper UI test with shots in `ticket-times-shots/`.
- iPhone touched suites passed, including the generated two-row PDF test. The full `CabooseTests` run ran 1565 tests with 8 issues in existing WebKit and phone sound tests.
