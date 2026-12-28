---
type: Design
title: The wave of Live
description: The bars in the turntable of Live show the last two seconds of the loudness that is heard, with one shape for each state, by one rule on both phones.
status: stable
tags: [design, live, voice, accessibility, android, ios]
---

# The wave of Live

The bars in the middle of the turntable used to follow one loudness, so they jumped together, and while Caboose thought they formed a cone. Now the last two seconds of real sound run through them, and every bar has a height of its own.

## What it shows

| State | Shape |
|---|---|
| Quiet, the microphone listens | One row of low bars that breathes once in 4 s |
| The person speaks | One row. The voice comes in from the right |
| Caboose thinks or starts | Equal dots on a slow swell. No bars, so no voice |
| Caboose speaks | Two rows, open in the middle. They run the other way, from the left |
| Microphone off | One flat line, and the turntable stands still. An answer that is being spoken keeps its two rows, and only the red ring goes dim |

The shape alone tells the state, without colour or words. One state melts into the next in 0.3 s. The ring grows and shrinks with the mean of the last 0.6 s.

There are 15 bars. A turntable under 170 across has 9 wider ones: beside the camera, in a small window or with large text.

## The rule

`LiveWave` takes a time, a loudness and a state, and gives the boxes to draw. It knows no clock, no screen and no microphone. Both phones have it, and `live-wave.json` holds them to the same pictures. The file also holds the loudness of spoken sentences, soft and loud, and of rooms with noise, against which the numbers were chosen.

| Number | Value | Why |
|---|---|---|
| From one bar to the next | 0.12 s | 15 bars are the last 1.7 s. A bar shows the mean of its own 0.12 s |
| Lowest and highest bar | -48 and -12 dBFS | How loud somebody speaks is measured in decibels. On a straight scale a soft voice was a row of dots, and Caboose's voice was at the top nearly half of the time |
| Syllables | amplitude to the power of 1.8, under a peak that falls 4 dB a second | With decibels alone a voice was a block of equal bars, and a loud one near the phone nearly so with 1.4. A bar grows out of the dots within 3 dB |
| A voice is louder than the room by | 2.2 times | The quietest 0.12 s of the last 3 s in which the person had the turn is the room. It is never less than 20 dB under the voice, or somebody who starts at once would be the room |
| A steady sound is the room at once | 0.36 s within 30 percent, 0.6 s after the first second | A fan or a train gives bars for half a second at the start, and for less than a second when it goes on later. A long vowel is shorter |
| Pictures in a second | 30 | More is not seen, and costs battery |

**Loudness as it is heard.** The words of Caboose reach the phone long before they sound. Each part given to the player is noted with the place where it starts, and the wave asks what is at the place that plays now. The microphone counts only while Caboose does not speak.

**Cost.** On the iPhone the turntable is made of shapes, because a canvas painted anew for each picture took more processor time. Only the drawing reads the wave, so nothing else on the screen is laid out anew for it. Nothing is drawn while the screen is off, another app is in front, or Live is not on the screen.

## Without motion

With reduced motion the turntable, the ring and the bars stand still, and each state has one fixed picture. It changes only when somebody begins or stops. A slim bar under the turntable shows how loud it is, on both phones. A screen reader passes over all of it, because the state is in words below.

The bars are thin, and all of them at their highest cover about a quarter of the middle, so a loud word is no flash.
