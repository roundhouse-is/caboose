---
type: Log Entry
title: "The day of the visit"
description: "A calendar mail gives the day of its event and not its own; a picture of the chat goes into the folder; a friend's flight is not followed by the phone's place; the switches of a chat cover nothing."
status: stable
kind: Fix
tags: [log, folders, chat, location, android, ios]
---

# The day of the visit

A friend accepted an invitation for four days in February. The folder of the visit said that they come on the day of that mail in January. The boarding pass sent in the chat was not in the folder, though the answer said so, and "track the flight" followed the phone of the person who asked.

| Part | Cause | Now |
|---|---|---|
| The day | The model saw neither the subject as a date nor the calendar file, and the app set the day of the mail in front of its words | Code reads the [calendar file, then the subject](../../architecture/folders.md#the-day-of-a-calendar-mail) |
| Where it stands | Any day of a mail counted as a day of the folder | A sentence that gives a thing another day than its own is not taken |
| "to 12 February" | "to" was read as a Finnish Thursday, so a true sentence was refused | Small words beside a day are no weekday |
| The picture | It was found only when the model called it photo, picture, receipt or image | The picture that was just sent is meant, whatever it is called. **Keep this folder** takes it along |
| The flight | `trip_follow` said "the user's trip" | The call has to say whether it is the user who is on the way. For a flight, a train or another person the app starts nothing and says what can be done instead |
| Arrow and **Auto on** | They floated over the page | They stand in one row on the text box, and the page ends above it |
