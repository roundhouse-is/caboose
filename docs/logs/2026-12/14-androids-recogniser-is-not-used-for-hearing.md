---
type: Log Entry
title: "Android's recogniser is not used for hearing"
description: "German and English both miss the mark, and some recordings hang the recogniser in a way no app can cure."
tags: [log, update]
kind: Update
status: stable
---

The measuring plan was run to the end of its recorded sets with Android's on-device recogniser. In quiet 10.1% of German and 10.4% of English words were wrong, where 8% is the mark. With noise it was 19.3% and 15.4%, where 15% is the mark. That is no pass and no fail. The wait, the change of language and English words in German passed, and no sound left the phone.

The hang from the [first run](14-german-on-the-phone-does-not-pass.md) came back. Three of 260 German recordings cause it, every time they are played, and only ending the process of Android System Intelligence cures it. An app cannot do that.

The recommendation is to measure a speech model of our own with the same recordings, and to let only the server hear on Android until one passes. [Speech on the phone](../../design/speech-on-the-phone.md#hearing-measured) has the numbers and what was not measured. Nothing was built.
