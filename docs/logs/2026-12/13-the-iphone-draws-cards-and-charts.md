---
type: Log Entry
title: "The iPhone draws cards and charts"
description: "Charts, tables, rows to pick from, code, notes and receipts of the model are drawn on iPhone, by the rules of Android."
tags: [log, update]
kind: Update
status: stable
---

The iPhone offers `ui_show` and draws all six [types of card](../../architecture/generative-ui.md). Charts are bars, lines, shares, points and ranges. A tap reads a value, names can be sorted, and the same numbers are there as a table, on the whole screen and as a picture to share. A table in an answer that has names with numbers can be shown as a chart. What a model writes as JSON into its words is drawn too, and Live does not read it out.

Both apps check their rules against one file of cases, `cards.json`.
