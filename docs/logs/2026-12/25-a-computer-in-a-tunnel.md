---
type: Log Entry
title: "A computer can be reached through a tunnel"
description: "A phone with Tailscale or a similar tunnel reaches your computer away from home, a file keeps its name, and a busy moment of the computer is waited out."
tags: [log, desktop, android, ios]
kind: Update
status: stable
---

[Your computer](../../design/your-computer.md) follows the newest contract of the desktop app on both phones. All of this is still hidden in a release.

| What | How it is now |
|---|---|
| The way | The phone tries the address at home and the one of a tunnel, and the one that answers wins. See [Away from home](../../design/your-computer.md#away-from-home) |
| Nothing answers | The page names the same Wi-Fi, or the tunnel app on at both. It said that there is no such computer in this network, which was wrong for a tunnel |
| Names of files | `.env` was shown as `env`. A name now stays as it is |
| A computer that has not caught up | The phone waits a second and asks again by itself. It said that it did not work |
| Chats, photos, voices, websites and a terminal of the computer | The app reads them and shows nothing of them yet |
