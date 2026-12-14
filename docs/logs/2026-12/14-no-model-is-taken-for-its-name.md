---
type: Log Entry
title: "A model nobody chose is taken by the server's word or by use, not by its place in the list."
description: "One function decides which model is taken when none was chosen: the server's own default, then the one used last, then the order of the list."
tags: [log, update]
kind: Update
status: stable
---

When nobody chose a model, the Android app now asks one function, `Jobs.fallback`. It takes the router or default that the server states, then the model used last on that server, and only then the first name in the server's list, which ranks nothing. Before, three places took the first name directly. See [No guesses about models](../../architecture/model-routing.md#no-guesses-about-models).
