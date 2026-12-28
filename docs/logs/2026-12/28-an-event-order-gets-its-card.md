---
type: Log Entry
title: "An event order gets its card at once"
description: "An order for the calendar in Live gets its card without a question back, on the right day also around New Year, and the answer says what was saved."
tags: [log, voice, calendar, reminders, android, ios]
kind: Fix
status: stable
---

# An event order gets its card at once

"Put a dentist appointment in my calendar on Friday at ten" got a question back in half of the tries: which dentist, how long, where.

- **The cause was one line.** Below each message of Live stood that the answer is spoken, so be brief and natural. The model then talked in place of calling the tool. The line now says to do what is asked first, and that only the words after it are spoken. With the old line the first answer was a call for 9 of 18 orders, without any line for 17 of 18. With the new one 19 of 20 spoken orders ended as the right event. The words of the tool made no difference. Where the day or the time is missing, Live asks for that and for nothing else, and no longer takes the time that the clock says.
- **Two halves are one order**: after "Put a dentist appointment in my calendar" and, a pause later, "on Friday at ten", the model asked "What time?", because the voice model had asked that. The model is now told that the second message goes on from the first.
- **The second half corrects the first**: when the first half was saved already, for the whole day or at a time nobody said, "At three" put a second event beside it. The model now sees what the answer before it saved, and a new event with the same name on that day changes the one that Caboose has just made. An event that you made, moved or renamed yourself is never changed this way. "Remind me on Sunday at six", and then "to pack the train tickets", is one reminder with that name.
- **A claim with another time**: "I changed the event to 8:30", with nothing changed, passed as talk of the event that stood at 12:00. A time that was not saved is now a claim, and is checked as one. "At half past eight" after such an event is an order too, though it reads like mere words.
- **The right hour aloud**: the voice model told 16:45 as 3:45 PM in five of five tries. With AM or PM in its call it now gets the times that way. It also hears when the person changed the card. After another time it now says just that; after another day it says the right one, and may still ask whether that is meant.
- **The right year**: on 28 December the model wrote "Friday 2 January 2026". The days in the message now carry the year where it differs, and code moves a date that is long over to the next year. "On the fifth" is checked too. A weekday that nobody said is dropped, so the card does not ask about it. The weekday of a letter stays, also when the order comes a message or two after the photo. See [the checks of a day](../../architecture/model-routing.md).
- **"On Friday at ten", said to a card**, had moved the event to a Thursday that was over. The model that changes a card now gets the next days by name, and the day that was said is checked here too.
- **True words after a yes**: after a change on the card the answer still said the old time. The day and the times of the answer are now those that were saved. This also goes for reminders. And when an event of that name is there already, so that nothing was added yet, the answer cannot say that it was.
- **An answer without an end**: in Live a model that repeats itself is stopped after 6,000 letters, and Live says "The model did not come to an answer." It is asked once more first, on another engine where the server has one: that happened with one order in ten.
- **A field with nothing in it**: a model wrote `"reminder": false` five times, each time it was told that this cannot be read, and the event was never saved. False, null, "none" and 0 in a field of an event or a reminder now count as left out. `"none"` as a reminder still means none.
