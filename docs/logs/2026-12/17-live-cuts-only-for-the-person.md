---
type: Log Entry
title: "Live stops an answer only for the person"
description: "Over the loudspeaker a realtime answer was still cut by its own echo. Now the echo guard turns the answer down and stops it only for a voice or words that are the person's, on both apps."
tags: [log, fix, android, ios, live, voice]
kind: Fix
status: stable
---

On a real phone over the loudspeaker, a realtime answer began and then stopped although nobody spoke. Live heard "In the name." while it said "…not provided in the conversation": its own voice, badly written down.

Two things could cut the answer on its echo alone. The guard that lets the microphone through opened on echo that came in bursts, and opening stopped the answer at once. And words only weakly close to the answer counted as the person's.

Now nothing stops an answer on sound alone, as [realtime voice](../../design/realtime-voice.md#echo-on-the-loudspeaker) describes. When the guard opens, the answer is turned down to a third and the microphone goes through. The answer stops once the guard hears a clear voice for 600 ms, or the words are a turn and not the echo. Echo, a fragment or words only weakly close to the answer turn it back up, and nothing is cut. A burst that was echo raises the bar for the next second, so the same burst does not open the guard again. A tap still stops the answer at once.

Debug builds write one line per answer with numbers only, so a log from a real phone can be shared, see [debug flags](../../reference/debug-flags.md).
