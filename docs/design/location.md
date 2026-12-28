---
type: Design
title: Location
description: How Caboose reads where the user is, what it does with it, what Android allows without background location, how a trip is followed, and what was left out.
status: stable
tags: [location, tools, permissions, privacy]
---

# Location

The assistant can answer "what is near me", "weather here", "how far is it" and "remember where I parked". The use is described in [Location](../usage/location.md).

## The shape

| Part | What it does | Level |
|---|---|---|
| `location_read` | A position of now, its address, and the distance and direction to a place | Runs by itself |
| `maps_open` | Hands a place or a search to the maps app | Asks first, as every action in another app |
| `trip_follow` | Compares the position with one place until the user is close | Runs by itself, with a notification and Stop |

The text of all three is fixed. An exact position is only ever the result of a call, and the town goes at the end of a message, so the prompt prefix stays the same. They are chosen per chat like every built-in tool: the decision model first, words only when it does not answer.

## Choices

| Question | Choice | Why |
|---|---|---|
| Where a position comes from | Android's `LocationManager`: the fused provider from Android 12, the satellites and the network | No Google Play services, so it works on phones without them |
| Fresh or last known | Fresh. It asks for updates for at most 20 seconds and takes the first one that is sharp enough: 25 m at first, 60 m after 7 seconds, 200 m after 12 | The last known position can be hours old. It is used only when nothing new came, and then the answer says how old it is |
| A message that names its place | Not a reason to ask for the position. Before Android asks the person, the decision model is asked whether the answer depends on where they are. On a clear no the call ends and the model answers for the named place. Where no decision model answers, the chat model is asked the same, for at most 4 seconds and in Live 1.5. A call that names a place asks nobody. In Live the words of the turn are read, which are not in the chat yet | Models read the position for "the weather tomorrow in Vienna" as well |
| The question of the phone in Live | It comes up, and the answer goes on without the place at once: Caboose says that there is a question on the screen, that the person can ask again after it, and that they can name the town. In a typed chat the answer waits for the tap. A no counts for the answer to that message, so the next message may ask again | Live went silent for 95 seconds behind a question that nobody saw |
| A question about their own place that the model answers by itself | The app makes the call, typed and in Live, see [how a wish is found](no-modes.md#how-a-wish-is-found). No time zone is sent, whose city read like the place | Models said "You are in Berlin" from the time zone, or asked the person where they are |
| Address | Android's `Geocoder`, at most 5 seconds | Nothing to sign up for. Without it the coordinates are still there |
| Distance and direction | Computed in the app, in a straight line | Models are poor at it. The distance by road needs a map, which the maps app has |
| Approximate permission | Accepted. Android renews it every 10 minutes at most, so one that is younger is taken as it is. No street and no link, and coordinates with two decimals | A street next to a circle of two kilometres would be made up |
| Route, turns, traffic | The maps app | A route needs a map service, which is a paid service or a large download |

## The town in each message

Once Android or iOS allows the location, the end of each message says "The phone is in or near Selvhaven, Norway (12 minutes ago).", see `TownNow`. A "what can I do tonight?" then fits the town with no call. The owner approved it on 26 December 2026.

| Question | Choice | Why |
|---|---|---|
| Where it comes from | The newest position the phone already has, not older than an hour and right to 10 km | Nothing is asked, no satellite is turned on and no message waits for a position |
| The town | From the address lookup of the phone, kept in memory until the phone has moved 3 km. A message waits at most 0.3 seconds for it and else goes without it. The next one has it | One lookup for a place, not one for each message |
| How much | The town and the country. No street and no coordinates | "Near me", distances and "where am I" still read the position |
| In which messages | In each one, and in Live before each answer | The older ones are sent again as they were, so the newest line has to be there for the model to go by it after a move. Two models took the new town 18 of 18 times |
| Where it stands | Never in the system prompt or the tools | Both stay the same for the whole chat |
| Not there | Scheduled runs, helpers, letters and mails the app writes, and a chat on a health folder. Not either when **Find where you are** asks first or is off | A run has no person who is somewhere. A no to the tool is a no to this. Off the screen, as in Live with the phone locked, there is no line either: Android gives no position then, and the iPhone app reads none |
| What is kept | The end of a message is stored with it on the phone, for as long as the message is, on Android at most until the chat is shortened. It is in no backup and no shared chat | It has to be sent again as it was |
| About me | A fact that names the town or its country is not kept when only that line named it. The model is told so and saves the fact without it (`TownNow.slip`) | "I love it here" was kept as "loves living in" the town of that day, 3 of 3 times |

## On iPhone

The iPhone has `location_read` with the same words, sums and limits, in `PlaceText.swift` and `Position.swift`, and `trip_follow` in `Near.swift`.

| Question | Choice | Why |
|---|---|---|
| Where a position comes from | `CLLocationUpdate` with a `CLServiceSession`, while the app is in use | It brings up the question of iOS when it is needed. The 20 seconds begin once the person has answered it |
| Precise or approximate | What the person picks in the question of iOS. Both work | The approximate one is enough for a search or the weather |
| Address | `MKReverseGeocodingRequest` and `MKGeocodingRequest`, then `MKLocalSearch` for a name that is no address, such as a station. At most 5 seconds | It needs no account. Apple gets the coordinates or the place asked about |

### Tell me when I am near, on iPhone

`trip_follow` hands iOS a notification with a place as its trigger, [`UNLocationNotificationTrigger`](https://developer.apple.com/documentation/usernotifications/unlocationnotificationtrigger). iOS compares the position by itself, on the phone and also when Caboose is closed, and shows the notification once. Caboose is not started for it and reads no position in the background.

| Question | Choice | Why |
|---|---|---|
| Which service of iOS | The notification with a place, not `CLMonitor` | Apple: the app needs "when-in-use permissions" only, because "the system actually monitors the regions". iOS [starts a closed app](https://developer.apple.com/documentation/corelocation/requesting-authorization-to-use-location-services) for a place only with the permission Always |
| Permission | While Using the App with the precise location, and notifications. Each is asked for at the first use | With the approximate location an app [cannot watch a place](https://developer.apple.com/documentation/corelocation/cllocationmanager/accuracyauthorization). When one is refused, the receipt says which and has **Open Settings** |
| No answer of iOS about notifications | Not a refusal. The alert is given to iOS, and only when iOS does not take it the receipt says that iOS did not answer | The service of iOS can stall, and the way to the Settings app then helps nobody. A reminder of a bill or a letter is set in the same case, iOS is asked again when Caboose opens, and the card says when notifications are off. A notice of a folder that iOS did not take comes with the next check |
| Allow Once | The question in the chat says which answer to pick, as long as iOS has not been asked | The permission is gone when the app is left, and iOS would say nothing |
| Level | Asks first. Android runs it by itself | There it ends after two hours and shows all the time that it is on |
| How close | 300 m, from 200 m to 20 km. Android starts at 50 m | iOS counts somebody as inside some way behind the edge and after 20 seconds there. [Apple's guide](https://developer.apple.com/library/archive/documentation/UserExperience/Conceptual/LocationAwarenessPG/RegionMonitoring/RegionMonitoring.html) says to assume about 200 m |
| End | On arrival, or with **End** under the answer, in Settings or by asking. No end by time | iOS has none for it, and Caboose does not run then |
| How many | Five. The same place again takes the place of the first | iOS watches [20 places](https://developer.apple.com/documentation/corelocation/monitoring-the-user-s-proximity-to-geographic-regions) for one app |
| Where they are kept | Only with iOS. The receipt and Settings read that list | A second list could say something else |
| A temporary chat | Does not have it | The notification leads back to the chat |

Apple replaces `CLCircularRegion`, which the trigger takes, with `CLCircularGeographicCondition` from iOS 27.3. The trigger itself has no other form yet. Read on 14 December 2026.

## What a run on the timetable can do

Android gives an app its position only while it is on the screen or runs a foreground service of the type location that was started from the screen. A scheduled run is neither. The other way is `ACCESS_BACKGROUND_LOCATION`: the user has to pick "Allow all the time" in the settings, and Google Play asks for a declaration and a video and may refuse it. A weather brief does not justify that, so it is not requested. A run is not offered `location_read` or `trip_follow`, and the draft of a run that needs a place asks for its name. A run is offered `weather` with a place name only: without one the tool says that a run has no position, see [Weather](weather.md).

## Following a trip

`trip_follow` starts a foreground service while Caboose is on the screen. The service compares each new position with one place, on the phone. Nothing goes to the server while it runs. It ends at the place, after two hours, or with Stop, and does not start again by itself.

It follows only the phone it runs on. Caboose has no source for where a flight or a train is. So a call has to say whether it is the user who comes close (`user_on_way`), and for a flight, a train or a person that they wait for the app starts nothing, asks nothing and answers what can be done: a connected service that follows it, else its times on the web and the plain word that nobody keeps checking.

Words in the description alone did not do. Two home models used the tool for the flight of a friend in 12 of 24 orders. With "never for a flight or a train" they used it for none, but also refused people who sat in a train themselves, in 3 of 16. With the answer in the call, everybody on their own way got their notice (66 of 66, three runs each), and nothing was started for others (0 of 90). One answer of those 90 still promised to tell when the flight lands, without a call.

While it runs, `location_read` also works with the screen off, so "am I there yet?" in Live is answered from the pocket.

## Left out

| Idea | Size | Note |
|---|---|---|
| Say the arrival aloud in Live | Small | Live is either listening or answering. It needs a way to break into the listening |
| Start a run on arriving at or leaving a place | Large | Needs `ACCESS_BACKGROUND_LOCATION`, a geofence for each place and the Play declaration |
| "Tell me when to turn" | Large | Needs a route. The maps app does this, with its own voice |
| A map in the chat | Medium | Needs map images from a third party, who would then learn the position |
