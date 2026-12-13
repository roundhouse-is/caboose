---
type: Log Entry
title: "A server that learns to edit photos"
description: "A server that learns to edit photos"
tags: [log, update]
kind: Update
status: stable
---

Roundhouse can edit photos, and its model list says which models do. Caboose now goes by that list there. Before, it asked the edit path, which gives the same answer for every model, so it would have sent photos to models that refuse them.

When a model is marked as able to edit, Caboose uses it as soon as it has loaded the list again. Before, an older "no" for the same model could stay for up to a day.
