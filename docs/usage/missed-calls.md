---
type: Guide
title: Missed calls
description: "Set up missed-call follow-up: pick people, what the card and its buttons do, reminders, and how to tell whether it works on your phone."
status: draft
tags: [calls, notifications, privacy]
---

# Missed calls

When someone you picked calls and you miss it, Caboose shows a card with a text ready. It never sends the text and never places the call. This is in the `full` build only and is off until you turn it on.

## Set up

1. Open Settings, then Calls, and tap **Turn on**.
2. Tap **Turn on access** if the page says that Caboose has no access to notifications.
3. Tap **Add a person**, then **Pick from contacts**. You can also type the name exactly as your phone app shows it. Include the country code if you want to use WhatsApp.
4. If the page shows **Allow alarms**, tap it and turn on the switch. Without it the card comes at once and not after 2 minutes.

From Android 15 the system hides the caller when the number has no name in your contacts. Save such a number as a contact first, then add that person.

Caboose reads the notice your phone app shows. It asks for no call log or contacts permission. Everyone you did not pick is ignored.

## Does it work on this phone

Phone apps write their notices in different ways. Settings and the page say what has really been seen.

| State | Meaning |
|---|---|
| Not tried yet | Set up, but no missed call has been seen on this phone yet. It may not work |
| On | A missed call from your current phone app has been seen |
| Cannot read calls | Three notices from your phone app could not be read and none was recognised. Show details lists what they looked like, with no name or text |
| Needs access, No one added, Paused, Off | As named |

*Does it work here?* lists the phone app and WhatsApp apart. It says how many missed calls Android hid today, or that none was from someone on your list. To check, miss a call from someone on the list.

## The card

The card comes 2 minutes after the call. It does not come if the phone app's notice is gone by then, or if the person wrote to you on WhatsApp or SMS. If Android does not allow alarms, it comes at once. A second missed call updates the same card.

| Tap | Result |
|---|---|
| Text | Your messages app, or WhatsApp for a WhatsApp call, opens with the draft. You press Send |
| Call back | The dial pad opens with the number. You press Call |
| Remind me | Choose 30 min, 1 hour, or tonight at 19:00 (tomorrow at 09:00 in the evening) |
| The card itself | The follow-up screen: edit the draft, choose another short text, choose SMS or WhatsApp |

A person without a number gets **Open phone** and **Add number** in place of Text and Call back. The card makes no sound between 22:00 and 07:00, goes after 4 hours, and shows no name on the lock screen.

**Write one for me** on the follow-up screen asks your server for wording. It sends the name and the time of the call, never the number. It is hidden when the server has no model for it. Nothing else here uses the server.

## What is kept

Names, numbers, reminders and a log of time, name and event stay on the phone and are left out of backups. The history is kept as long as the one in Reply help and has its own Clear history button. Caboose cannot see whether you pressed Send or Call, so the log says only that the other app was opened.
