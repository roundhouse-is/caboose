---
type: Log Entry
title: "A model that only edits is not asked to draw"
description: "With OpenRouter the app takes an image model that can draw from words, and leaves those that need a picture for changes."
tags: [log, update]
kind: Update
status: stable
---

Some image models at OpenRouter only change a picture. The Android app took the first image model by name, and where that was one of these every drawing failed. It now reads from OpenRouter which models need a picture. They are not offered as the image model and are not taken to draw, but they can still change a picture.

A model you chose yourself stays. Settings says under it that it only changes pictures. See [Changing an image](../../architecture/queue-and-ladder.md#changing-an-image).

When OpenRouter is added beside another server, the image model it starts with is the app's pick and not kept as your choice.
