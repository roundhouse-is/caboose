---
type: Guide
title: Look in Live
description: Show Caboose what the camera sees during a Live session, when a frame is sent and how to stop it.
status: stable
tags: [live, vision, privacy]
---

# Look in Live

This page is about Android. What differs on the iPhone is [at its end](#on-iphone).

Look lets you show Caboose what the camera sees while you talk in Live. It adds a camera button, a preview and a Look button to the Live screen. It appears only when the server has a model that reads images, and it is never drawn while the model list has not loaded and might be wrong. See [Features follow the server](capabilities-follow-the-server.md).

## Use it

| Step | What happens |
|---|---|
| Tap the camera button | The first time, a sheet explains what is sent and asks for camera access. **Not now** leaves Live voice-only and does not ask again in that session. |
| Preview | A small live view takes the place of the turntable. Tap it to enlarge it or shrink it. The F button switches between the rear and the front camera. |
| Tap **Look** | One picture is taken. The chip reads "Picture ready. It goes with your next words." and the button reads **Replace**. Tap again to take a new one. |
| Speak | The picture goes with your words, at most one each time. |
| After the turn | A track stop reads "Looked at 1 picture". The saved chat says that a picture went along, and does not keep the picture. |

**Send a picture each time I speak** is a switch under the preview. When it is on, a picture is taken each time you finish speaking, and a picture from Look that is waiting is replaced by that one. It is off at the start of every session.

## What shows when

| Indicator | Meaning |
|---|---|
| none | The camera is closed. Nothing is sent. |
| CAMERA ON (red lamp) | The camera is open and the preview is live. Nothing leaves the phone yet. |
| CAMERA SENDING (amber lamp) | A frame is being taken or sent with this turn. |

The indicator is text and a lamp, stands at the right of the head and stays visible whenever the camera is open. Screen readers announce "Camera on", "Camera sending" and "Camera off".

## When the camera turns off

| Event | Result |
|---|---|
| You tap the camera button again, tap End, or leave Live | Camera off, any waiting frame dropped. |
| The app goes to the background or the screen turns off | Camera released, any waiting frame dropped. |
| Five minutes pass with no Look and no frame sent | Camera off. The note gives the number of frames that were sent since it came on |
| A Look frame waits 60 seconds without a turn | The frame is dropped with "Frame dropped, not sent". |
| The camera cannot open | "Camera unavailable". Live keeps working by voice. |

If you deny the camera permission, a row reads "Camera is blocked. Open settings." Voice Live is unaffected.

## What is kept

A frame is a JPEG with its long edge at most 1024 px, at quality 80 or a little lower if it is large. Location and other photo metadata are removed. It goes to your gateway in the model request and nowhere else. It is held in memory until the request is built and is never saved to the chat, the files, the database or a backup. Live does not log frame contents. If the Live model cannot read images, that turn is answered by the vision model.

## On iPhone

The rules, limits and words are the same, with these differences:

| | On iPhone |
|---|---|
| Where it is | The camera button stands before the microphone and the red button. It is there when the chat model can read images, because the iPhone app has no second model for photos |
| Turn the camera around | A round button in the corner of the preview |
| Camera refused | "The camera is off for Caboose." with **Open Settings**. You go on talking |
| Leaving Caboose or locking the iPhone | The camera goes off at once and a waiting picture is dropped. [Live goes on](chat.md#live-on-iphone) |
| The server refuses the picture | Live says that the model could not read it, and the camera button goes |
| Largest text | The preview stands in place of the turntable, and the switch scrolls with the words |
