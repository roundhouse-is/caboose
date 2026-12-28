---
type: Log Entry
title: "A pass with its times in a row"
description: "Labels in one row and times in the next are read by their columns; boarding is read from the pass itself; a time on the card never goes away without a word; the code is also looked for outside a trip."
status: stable
kind: Fix
tags: [log, folders, trips, android, ios]
---

# A pass with its times in a row

A photo of a pass with "DEPARTURE BOARDING ARRIVAL" over "14:10 13:30 15:25" gave a card with 14:10 and "Compare the time". When the folder became a trip and the code was read, 14:10 was gone without a word. Boarding never came onto the card, also when it had a line of its own: the model of that evening left the field out, or called it "boarding", and nothing looked at the pass itself.

| Part | Now |
|---|---|
| Labels over values | Each value gets its label back (`PassRows`): also with a second language, AM and PM, another order, one below the other, or as a table with bars. As many values as labels are needed. A sentence is no label |
| Boarding | Read from the pass when the model does not give it, in a mail or paper with one departure and one day |
| Columns that do not fit | An empty column, "2:10P", or a boarding that is not in the three hours before the departure: the row gives nothing |
| The end of boarding | "Boarding closes 13:55", "Cierre de embarque 13:55" and "Fin d'embarquement 13:55" are no boarding time |
| Another gate or terminal than behind the label | It goes, or the card asks |
| A row of bare times | The one that a model takes for the departure stays with "Compare the time", also when the model quotes the row |
| When the code is read | The flight and the day are sure. A time, gate or terminal that the pass does not explain stays on the card and asks |
| Another seat in the code than in the words | The card has that of the code and says to check, also while boarding is next |
| Folders that are no trip | A paper from which a flight was read is looked at for its code, once, after its words. The code goes when the paper is taken out |

Read three times each by two home models on 17 invented layouts. The models still leave out the gate or the arrival at times; then the card has none.
