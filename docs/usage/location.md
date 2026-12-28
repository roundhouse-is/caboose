---
type: Guide
title: Location
description: Ask where you are, what is near, how far or how to get there, follow a trip, how to allow it, and where your position goes.
status: stable
tags: [location, tools, permissions, privacy]
---

# Location

Caboose can look up where you are when a question needs it. Once you allow the location, each message also tells your server the town you are in.

| Ask, for example | What happens |
|---|---|
| "Where am I?" | The address, how exact the position is and how old |
| "What is the weather here?" | A forecast from MET Norway for the area, with a card under the answer, see [Rich chat](rich-chat.md#weather) |
| "Is there a pharmacy near me?" | It finds the town or area and searches the web with that |
| "How far is it to the main station?" | The distance in a straight line and the direction. By road it is longer |
| "How do I get to the main station on foot?" | It asks, then opens your maps app with the way there |
| "Remember where I parked" | It saves the address, the coordinates and the time in [About me](about-me.md). Ask "where did I park?" later |
| "Text Sam where I am" | A draft with the address and a map link. You send it |
| "Tell me when I am close to the station" | It follows the trip, see below |

## Allow it

The first question that needs your position brings up why, and then Android's own question. **Allow** for Location, in Tools under **Android access**, does the same ahead of time. If you said no, **Allow location** stands under the answer.

| State | What you see |
|---|---|
| Allowed | A green lamp on the Location row |
| Approximate only | Caboose knows the area to about 2 km, names no street and says so. Android renews that position every 10 minutes at most. **Use exact** on the row changes it |
| Location is off in Android | An amber lamp and **Turn on**. A question that needs it offers the same |
| Not allowed | A grey lamp and **Allow** |
| Android no longer asks, after you said no twice | The same question leads to the app settings. Allow Location there under Permissions and go back: the answer goes on |

**Find where you are** runs by itself once Android allows it. In Tools it is in **Look at this phone**, with a level of its own behind **More**: you can set it to ask first each time, or switch it off.

## How exact and how fresh

Caboose asks for a new position each time and waits at most 20 seconds. Outdoors that takes a few seconds. Indoors there may be none: then you get the last position the phone had, with its age, or the advice to go near a window.

The address comes from Android's own lookup, which needs the internet. Without it you still get the coordinates and distances between coordinates.

## Follow a trip

"Tell me when I am 500 m from the station" starts a notification with the distance that is left and **Stop**. You hear a second one when you are close, 300 m when you named no distance. It works with the screen off.

It ends when you are there, when you tap **Stop**, when you ask Caboose to stop, or after two hours. It needs the exact position and leave to show notifications. It knows the straight line only, not streets or turns: for those, open the maps app.

## The way to a booking

After **Directions** for a booking of today, the phone also looks whether you are there, if you allowed the exact position. On Android, Caboose looks every few minutes, with a notice. It ends when you are there, 30 minutes after the booking began, when the booking is closed or cancelled, or after two hours. On iPhone, iOS watches until you are there or until you next open Caboose after that time. That can be days.

## Where your position goes

| To | What |
|---|---|
| Your server | With each message, the town and the country, from a position your phone already has. The position and the address only when an answer needs them |
| The travel service, for when to leave for a booking | Where you start and where the booking is, rounded to about 100 m, the time to be there and how you go. Transitous on Android, Apple Maps on iPhone. You start from your position, from the booking before or from the place you stay at. The place of a booking or a stay is sent also when the folder is closed and without the location allowed. With **Reminders** of the folder off, only when you tap the travel time |
| The address lookup of your phone | The coordinates or the place you asked about. For the ways and the sunset on the days of a trip, the places you planned, your bookings on those days and the towns of the trip. On most phones Google runs this service |
| Web searches and pages | The town or area. The assistant is told not to send coordinates unless your question needs them |
| The maps app | The place you want to go to, not where you are |
| Logs | Nothing |

The town stays with the message in the chat on your phone, and in no backup. It is not sent in a chat on a health folder, in a scheduled run, when **Find where you are** asks first or is off, or in Live while Caboose is not on the screen. What Caboose says about the position stays in the chat like any other answer. The reading itself is not kept, so a later question reads it again. It goes into About me only when you ask for that. In a [temporary chat](temporary-chat.md) nothing is kept. A followed trip, and the way to a booking after **Directions**, is compared on the phone, kept nowhere and sent nowhere. For the time to leave, Caboose keeps when it read your position, how far away you were in steps of 100 m, the travel time, and where your bookings and stays are, but not the position.

## In a scheduled run

Android does not give a [run](timetable.md) your position. Name the town in its instruction. The draft of a run that needs a place reminds you.

## On iPhone

"Where am I?", "near me", the weather here, how far it is and where you parked work as above. iOS asks the first time a question needs your position, and not before. The approximate place is enough for most of it: turn off **Precise** in that question, and Caboose knows the area and no street.

When you said no, the answer says so. You can allow it in the Settings app of the iPhone, under **Caboose**, **Location**. **Find where you are** has a level of its own in Settings, **What Caboose may do**. iOS gives the position only while Caboose is on the screen. The address comes from Apple, and the link to share opens Apple Maps.

Caboose opens your maps app with the way to a place, by car, on foot, by bike or by public transport, or with a search near you, such as a pharmacy. It asks first. The address it opens holds the place or the search and not where you are. Caboose has to be on the screen for it. Your maps app is the navigation app you chose in iOS, in the countries where Apple lets you choose one. Such an app gets the place and not how you travel. Elsewhere it is Google Maps when you have it, and else Apple Maps.

### Tell me when I am near

"Tell me when I am near the station" asks for your OK and then works by itself, also with Caboose closed. You get one notification within 300 m, or at the distance you named, and a tap on it opens the chat. The first time, iOS asks for your location and for notifications. Keep **Precise** on and pick **Allow While Using App**: **Allow Once** ends when you leave Caboose.

Under the answer stands whether it is active, with **End**. All of them are in Settings, **What Caboose may do**, **Places you are told about**. Up to five can wait at one time, and each ends when you get there. A temporary chat does not have this.

| If | Then |
|---|---|
| You said no to one of the two questions | The answer says which one, with **Open Settings** |
| iOS does not answer | "Not started. iOS did not answer. Try again." Your permissions are as they were |
| You take a permission away later | The line turns amber and says what is missing |
| You are there already | Nothing starts, and the answer says so |
| You named less than 200 m | 200 m is used |

iOS does not promise the moment. The notification can come some minutes late, and it can miss a short stop or a place you pass quickly. Indoors and without Wi-Fi it is less exact. Do not rely on it alone for your stop. The place is compared on the iPhone and stays there. Your position is not sent for it, apart from the answer when you are there already.
