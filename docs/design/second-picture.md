---
type: Design
title: A picture with a second one
description: How a photo is used for the change of a picture in the chat, with a name under each picture that says what happens to it, on both phones.
status: stable
tags: [design, chat, images, accessibility, android, ios]
---

# A picture with a second one

A person makes a picture, attaches a photo of a face and asks to put it on someone in the picture. Before, the picture of the chat left without a word and the photo was the one that was changed. The mockups are in `design/second-picture/`. How it works for a person is in [Change a picture with a second one](../usage/rich-chat.md#change-a-picture-with-a-second-one), and the rules are in [Changing an image](../architecture/queue-and-ladder.md#changing-an-image).

## Decided

| Question | Decision |
|---|---|
| Which picture is changed | The one of the chat, since its chip said "Change this image" before anything was attached. One tap on another picture swaps them |
| How a person sees it | A name under each picture, **Is changed**, Is used or Not used, before the message is sent. The changed one has a ring too, so it does not depend on the ring alone |
| No number from the server | Several pictures go only to the model that the server names for changes. Another model drew a broken picture from two without an error, so waiting for an error would not help |
| The server refuses several | Nothing is drawn, the message and the pictures stay. One button goes on with one picture, the other tries again with all. Nothing is remembered: the refusal can also be about the words or about one picture, and one odd answer would take the feature away |
| An ordinary message | Nothing new shows. The words decide, and when they fit both pictures the answer asks |
| Largest text | The pictures stand one under the other, with the name beside in full size and the cross at the edge. What does not fit scrolls, so the text box stays on the screen |
| Settings | None, and no new button in the menu |

## What was tried

Six cases on one server and one through the app, with generated faces and one run each unless noted. The model behind `image-edit` was a Qwen image model.

| Case | Result |
|---|---|
| A woman's face on "the woman on the left" of a drawing | Right person and place. Hair and glasses alike, the features only roughly |
| The same, sent by the Android app | Right person and place, but the black top of the portrait came along and replaced the coat |
| A bearded man's face on the man on the right | Right |
| "The person in the middle" of a photo of three | Wrong in three tries: the face went to the men beside. Right in six of six since the app says in front of the words that image 1 is the one to change |
| Two faces at once, left and right | Right |
| The portrait as the picture to change, "put this person on the bench" | Right |
| The face sent first, the drawing second | Wrong: only the glasses came over, on both people. So the picture to change goes first |

No real face was tried, so how alike one stays is not known. OpenRouter states its number for each model and was not tried.
