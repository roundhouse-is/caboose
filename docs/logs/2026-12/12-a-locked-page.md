---
type: Log Entry
title: "HTML that a model wrote can be shown in a locked page, without script and without any way to the network."
description: "HTML that a model wrote can be shown in a locked page, without script and without any way to the network."
tags: [log, update]
kind: Update
status: stable
---

HTML that a model wrote can be shown in a locked page, without script and without any way to the network. Nothing uses it yet, documents come first. A test tried about 85 ways out. Two of them passed every lock of the design and are now closed. With script on, WebRTC and name lookups still pass, so pages with script stay shut. The app also no longer closes when the process that draws web pages dies while its browser is in use.
