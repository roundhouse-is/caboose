---
type: Log Entry
title: "Long tables are a list on the phone"
description: "A table with long text in an answer or a card is shown as a list where it does not fit, on both phones."
tags: [log, tables, chat, cards, android, ios]
kind: Feature
status: stable
---

- **A list where text is long**: a table whose cells would take more than two lines has one entry for each row: the title, the first number at its right, and the rest with the names of the columns. A row with one link opens it. **Show as a table** goes the other way. See [Long tables on a phone](../../design/tables.md).
- **Many numbers still scroll sideways**, and the first column stays in place.
- **Cards follow the same rule.** Android cut long cells there, and the iPhone showed the names of empty cells.
- **An amount may end with its sign**: "89 €" and "89 EUR" are numbers and stand at the right.
- **The price leads**: it stands at the right before other numbers, also with a dash or "from €89" in a cell. A rank stands before the title, and a row without a title shows the one above it in grey.
- **While an answer is written** a row appears when it is whole. The shape goes from table to sideways to list, and never back.
- **One stop for each row** with a screen reader, on both phones.
