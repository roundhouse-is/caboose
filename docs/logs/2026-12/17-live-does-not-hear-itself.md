---
type: Log Entry
title: "Live no longer hears itself"
description: "Over the loudspeaker a realtime Live took its own answer for the person and looped. The call path, a measured echo guard and an echo rule on the input transcript stop it, on both apps."
tags: [log, fix, android, ios, live, voice]
kind: Fix
status: stable
---

On a real phone over the loudspeaker, a realtime Live heard its own answer, wrote it down as "Stand." or "San is a", cut the answer and answered that, again and again. The phone said it had an echo canceller, but the answer did not play on the call path that the canceller listens to.

Three layers now keep it out, described in [realtime voice](../../design/realtime-voice.md#echo-on-the-loudspeaker). Android plays the answer as a call, with the call mode and the loudspeaker, and restores the mode after. Both apps measure how much of the answer comes back to the microphone and let it through only where the person is clearly louder, else they talk in turns. Words that are still the answer heard back are deleted from the session, and nothing they started is played, run or saved. The echo no longer stops the answer either: over the loudspeaker the server is asked not to cut an answer on its own, and the app cuts it only for a voice clearly louder than the echo or words that are not the echo. With a headset Live listens all the time, as before. [Live](../../usage/chat.md#live) says what you see.
