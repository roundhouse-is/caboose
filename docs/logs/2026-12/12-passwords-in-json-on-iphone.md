---
type: Log Entry
title: "The iPhone app takes the whole password out of JSON"
description: "Fields such as db_password are found, values with spaces go as a whole, and earlier chats are gone over once more."
tags: [log, update]
kind: Update
status: stable
---

On iPhone a password with spaces or commas in the JSON of a connected server left its other words in the chat, and a field such as `db_password` was not found. Both are fixed, with the rules of Android. What earlier versions saved is gone over once more, also what the model is sent again. Both apps run the cases in `kept.json` and `kept-asked.json`. See [what is not kept](../../architecture/context-engine.md#what-is-not-kept).
