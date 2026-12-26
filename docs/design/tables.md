---
type: Design
title: Long tables on a phone
description: When a table of an answer or a card stays a table, scrolls sideways or becomes a list, how the list looks, and what copying, reading aloud and writing do.
status: stable
tags: [design, chat, tables, cards, accessibility, android, ios]
---

# Long tables on a phone

A table is good for short values that a person compares. Long text in narrow columns is a tower of single words. The app measures the table with the fonts it draws and picks the shape. There is no setting and no model behind it.

Code: `ui/TableShape.kt` and `ui/Tables.kt` on Android, `UI/TableShape.swift` and `UI/Tables.swift` on iPhone. Both run the cases of `android/app/src/test/resources/tables.json`.

## Which shape

| The table | Shape |
|---|---|
| Fits, and no cell takes more than two lines | A table. Room that is left goes first to the columns that lack the least, so only long text wraps |
| Too wide, with only numbers and short words after a short first column | Scrolls sideways. The first column stays in place |
| Everything else | A list |
| Too wide at large text | A list. Nothing scrolls sideways |

A short word is at most as wide as 12 digits. The column that stays in place is at most as wide as 16 digits, so the others keep room beside it.

## The list

| Part | From |
|---|---|
| Title of an entry | The first column. When that only counts the rows, 1, 2, 3, the second one, with the rank before it in grey |
| Title in grey | The row has none of its own, so the one above it still holds: Saturday 9:00, and then only 13:00 |
| No title | A row without one whose number is the sum of those above it, or whose words are all bold and those of the others are not. It belongs to all of them |
| At its right, in bold | The first column of money, else the first one of numbers. A row at the top names both |
| Lines below | The other columns, each with its name. An empty cell has no line |
| Tint | A row whose title the answer set in bold. When all are bold, none is tinted. The app never picks one |
| Arrow | The row has exactly one address. A tap anywhere asks to open it, with the whole address |
| Several links, a code to copy | Each keeps its own tap, and the row has none |

- After 8 rows comes **Show all 14 rows**, with the number of the table.
- **Show as a table** stands under a list, beside **Show as a chart**. It is not there at large text, where the table would only scroll.
- At large text the names stand above the values, the first number is under the title, and the row at the top is left out.
- In an answer the list has the frame of the [cards](answer-cards.md). A `ui_show` card has a frame already, so its list has none of its own.

## What counts as a number

An amount with its sign or unit before or after it: `€89`, `89 €`, `89 EUR`, `4 min`, `15 %`, `8:12`. One short word may stand before money: `from €89`. A column of numbers is one where every filled cell is a number. A dash and `n/a` count as empty here, and are still shown. A column is money when a cell or its name has a sign or a code of money.

## While it is written

A row appears when it is whole, or when the model goes on to a step after it. More rows only make a table wider, so its shape goes one way: table, then sideways, then list. That is two changes at most, and never back. In a list, the number at the right can change too, when a later row shows that a column holds no numbers or that one holds money. **Show as a table** and the chart come when the answer is finished.

## Copying, sharing and hearing

| Way | What it gives |
|---|---|
| Copy, share | Every row, also those behind **Show all**, as a table |
| Selecting in a list | The words as they stand there, with the names of the columns |
| PDF | Measured against the paper, not the screen |
| Read aloud | As for a table |
| Screen reader | One stop for each row: "Harbour House. A night: 89 €. Walk to the ferry: 4 min." |
