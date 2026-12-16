---
type: Architecture
title: Live vision
description: How Look takes a camera frame, bounds it, sends it with one Live turn and keeps nothing.
status: stable
tags: [live, vision, privacy, routing]
---

# Live vision

In the loop, Live records, has the words written down, chats and speaks, so there is no video stream. A [realtime](realtime-voice.md) session hands over to the loop when Look is turned on and the list does not state that its model reads images. A frame is a still image attached to one turn, built by the same function as a chat photo. Behaviour for the user is in [Look in Live](../usage/live-vision.md).

## Parts

| Part | Role |
|---|---|
| `vision/Look.kt` | Pure state and limits. `LookState` and `Look` decide what the indicator says, when a frame may be taken, when it expires. `Frame` holds the size and quality caps. The clock is passed in. |
| `vision/LookSession.kt` | Holds the state flow, the one in-memory frame and the shutter. Owns a one-second tick. |
| `vision/FrameEncoder.kt` | Decodes the camera JPEG with a power-of-two sample, rotates it upright, scales it and re-encodes it. |
| `ui/LiveCamera.kt` | CameraX preview and still capture, bound to the screen's lifecycle. |
| `ui/LiveLook.kt` | The indicator, preview, Look bar, camera button, consent sheet and receipt. |

## Rules in code

| Rule | Where |
|---|---|
| Nothing is sent unless the user tapped Look or turned on Every turn | `Look.captureForTurn` and `Look.heldFrameUsable` are the only two ways a frame joins a turn. |
| One frame per turn | `LookSession.takeForTurn` returns one frame and clears the held one. |
| Taps are rate limited | `Look.look` ignores a tap within 800 ms of the last or while a turn is sending. |
| A waiting frame lasts 60 s, an idle camera 5 min | `Look.tick`, run each second while the camera is on. |
| Size | Long edge 1024, never enlarged. Quality 80, stepping to 70, 60, 50 only while over 300 KB. |
| Metadata | Re-encoding from pixels drops EXIF. |
| Hidden without a vision model | `Caps.vision`, passed into `LiveScreen`. An unloaded list hides nothing. |
| Camera never in the background | The screen turns the camera off on `ON_STOP` and on dispose; CameraX also unbinds with the lifecycle. |

## Turn path

At the end of speech, before transcription, `takeForTurn` picks the frame: a fresh capture when Every turn is on, otherwise a waiting Look frame that has not expired. The indicator is Sending from then until the first streamed event. The user message is stored as the transcript plus the marker `[Looked at 1 frame]`. The request passes the image through the existing `lastUser` argument of `Agent.run`, built by `userImageMessage`, so `Agent.run` routes that turn with the vision action: the chat model if it reads images, otherwise the `vision` alias.

## What is not stored

The image exists only as the in-memory array and the request body. No file, `Message` row, thumbnail, backup entry or log line carries it. The stored marker is text, so replays carry a short line instead of an image, the system prompt and tool block are untouched (invariant 1), and the one stored tail of that turn is fixed when the turn is saved. Because no frame is stored, a turn with a frame leaves nothing beyond the marker line in the transcript. Live in a [temporary chat](temporary-chat.md) writes that transcript to the store in memory.

## On iPhone

`Voice/Look.swift` has the rules of `Look.kt`, and `LiveLookTests` its cases. `LookSession` in `Voice/LookCamera.swift` holds the one picture, and `LookCamera` the `AVCaptureSession`, whose work is on a queue of its own so that a stop never overtakes a start.

| Part | What differs |
|---|---|
| The request | `ChatModel.submit` takes the picture for one turn. The words with the marker go out beside it, so they are the same bytes in every later request |
| Size | ImageIO makes the small picture upright from the camera's JPEG, and it is encoded again from its points |
| Sound | The capture session may not set up the audio session, or it would change the sound of Live. The click of the shutter is off where iOS allows it. The lamp says that a picture is taken |
| Sending | The lamp goes back to CAMERA ON with the first thing that the server answers |
| Refused | `PhotoRefusal` is told as for a photo in a chat, and `Caps.vision` is off from then on |
| Leaving | `LiveModel.left` stops the session. iOS would stop it too, but start it again by itself on return |
