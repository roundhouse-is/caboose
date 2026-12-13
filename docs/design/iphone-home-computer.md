---
type: Design
title: My own computer on iPhone
description: How the iPhone works with a computer at home, what is still missing while it has one server, and why finding Lemonade needs a permission from Apple.
status: draft
tags: [design, ios, models, home]
---

# My own computer on iPhone

The iPhone's share of [effortless home models](effortless-home-models.md).
| Part | Now | Needed | With one server |
|---|---|---|---|
| The address, with the steps for each program | Built, see [on iPhone](../usage/own-computer.md#on-iphone) | Nothing | Yes |
| "Your computer is not answering" | Built. Another server than a program at home gets `Cannot reach the server.` | Nothing | Yes |
| The message waits | Built, for every server, see below | Nothing | Yes |
| Finding Lemonade | | Apple's permission, see below | Yes |
| Another server stands in | | More than one server. Then as on Android | No |

## The message that waits

The rules are [those of Android](../usage/rich-chat.md#without-a-gateway). These things are the iPhone's own:

- **A sleeping computer must not look like a slow one.** A request to a model may take ten minutes. So when Caboose looks for the server, a question without an answer within 5 seconds means that it is away, and the message waits.
- **It goes out only while the chat is open**, because iOS gives an app in the background no steady time. Caboose looks again when the app comes back, when the network changes and every 15 seconds in between.
- **It is not part of the thread yet.** It stands under it with a dashed edge, **Edit** and **Cancel**.
- **Nothing is sent twice.** A message goes back to waiting only when no word and no tool step of its answer arrived. After that, what arrived stays, with **Try again**.
- **Live, Image and another answer do not wait.** They say that the server is away.

## The question about the local network

iOS asks once, when the app first connects to an address at home [A1]. With a typed address that is after **Connect**, when the reason is clear. iOS can refuse this first try before anybody has answered [A1], and the page already tries again. The simulator does not ask [A1], so this needs a real iPhone.

## Finding Lemonade

Lemonade says where it is by a UDP broadcast.

| Apple says | So |
|---|---|
| Hearing a broadcast needs the entitlement `com.apple.developer.networking.multicast` [A1] [A2] | Without it the iPhone cannot hear Lemonade |
| Apple has to grant it, and it is requested on a form [A2] | The owner of the developer account decides whether to ask. Nothing was asked |
| Hearing a broadcast also needs the local network permission [A1] | Listening starts with a tap on **Look on my Wi-Fi**, not when the page opens. Else the question comes before anybody did anything |
| Looking for a Bonjour service by its name needs no entitlement, only the name in the app [A1] | The simple way, but Lemonade was not found to use Bonjour |

Trying every address needs no entitlement either. It stays out, as on Android.

**Recommended:** leave finding out for now, since the address is typed once. With the permission it works as on Android: what was found is a suggestion to tap.

## Sources

Read on 2026-12-12.

- [A1] [Apple, TN3179: Understanding local network privacy](https://developer.apple.com/documentation/technotes/tn3179-understanding-local-network-privacy)
- [A2] [Apple, com.apple.developer.networking.multicast](https://developer.apple.com/documentation/bundleresources/entitlements/com.apple.developer.networking.multicast)
