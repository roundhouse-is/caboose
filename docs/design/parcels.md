---
type: Design
title: A parcel to pick up
description: A mail that says a parcel waits at a shop, a branch or a locker becomes one thing to do, with or without a kept order. Which mails count, the last day by the table, the code kept on the phone and shown large, two notices at most, mail masks and mails that are not sure.
status: draft
tags: [design, shopping, parcels, actions, mail]
---

# A parcel to pick up

Every person, shop, carrier, number and code on this page is invented.

**One parcel is one thing to do. It waits as one quiet row, becomes the first card on Chats on its last day, and shows its code with one tap. Its mail never puts a link, a payment or a sign-in on the card.**

Builds on [Your shopping](shopping.md), [On the ball](on-the-ball.md), [Your turn](actions.md), [A trip folder](trip-folder.md) (the code page) and [Mail reading](mail-reading.md).

```mermaid
flowchart LR
  M[Mail in a mailbox that may be read] --> Q[Server reads its words]
  Q --> C{Code finds the words in the mail}
  C -- no --> X[Left out]
  C -- yes --> S{Who sent it}
  S -- known and confirmed, or likely --> P[One parcel]
  S -- not known, or asks for money --> U[Not sure: a row, no card, no notice]
  P --> R[Row under Today]
  R --> L[Card on Chats and notices]
  L --> E[Picked up, with Undo]
```

Caboose looks for these mails in every mailbox that may be read, also without Your shopping. Each mail is read once. When the server is away it stays on the list. Each mailbox has its own last look: one that needs a sign-in or cannot be reached was not looked at, and a mailbox added later is looked at from 14 days back, about as long as a parcel is kept.

## When it shows, how loud, when it goes

| Moment | What happens |
|---|---|
| The mail is read | One row under Today. No notice, unless the last open hour is within a day: then at once, between 08:00 and 21:00 |
| A later mail for the same carrier and number | Changes the record. Never a second row |
| 18:00 on the evening before the last day the shop is open | Notice |
| The last day | Card on top of Chats, count 1, and "Pick up a parcel" on the home screen. A booking whose time to go has come stands before it |
| Two hours before the shop closes, 19:00 at the latest, 16:00 without known hours | Notice, only while the parcel still waits |
| **Picked up**, on the card, the code page or the notice | It goes, with **Undo**. The order becomes Received |
| **I have it** on the order | All its parcels go too |
| A mail says picked up or sent back | It goes, when the number fits, the sender is as good as before, and a second look with other words says the same |
| A mail may say so, but not surely | The row stays and says "A newer mail may say that it went back". A newer mail that says it waits takes that away |
| The shop has closed on the last day, or the day after | "Did you pick up your parcel?" for one day. Never overdue in red |
| No last day is known | One notice the next evening. The row goes after 14 days |

A record is dropped 60 days after the last thing that happened to it.

## The last day

The mail gives a date or a number of hours, days or weeks, also as a word ("zwei Wochen"), and code works out the day from these words: the day of the mail plus n minus 1. The number that the model gives only says which of two spans is meant. A date in words beats a count, a count beats the rule of the service. Of two counts the earlier wins, of two dates the newer mail. A worked-out day says "about", and on that day "Probably the last day today". Holidays the phone knows count as closed for shops, not for lockers.

| The mail says | Mail of | Last day | Shown as | Why |
|---|---|---|---|---|
| "bis zum 14.01.2027 abholen" | Thu 7 Jan | Thu 14 Jan | until Thu 14 Jan | A date in the mail counts as it is, once code finds it there |
| "liegt 7 Kalendertage bereit" | Thu 7 Jan | Wed 13 Jan | until about Wed 13 Jan | The day of the mail is day 1, the earlier reading |
| Then the reminder: "liegt 2 Kalendertage bereit" | Tue 12 Jan | Wed 13 Jan | until about Wed 13 Jan | Same parcel, one row. Of two counts the earlier wins |
| Reminder with 2 days, mail of Mon 11 Jan | Mon 11 Jan | Tue 12 Jan | until about Tue 12 Jan | The later mail may make the time shorter |
| "extended until 20 January" | Wed 13 Jan | Wed 20 Jan | until Wed 20 Jan | A newer date in words beats a count and an older date |
| "7 Werktage" (working days) | Thu 7 Jan | Thu 14 Jan | until about Thu 14 Jan | Sundays do not count, Saturdays do. Holidays are not added |
| "You have 3 days to collect" | Fri 8 Jan | Sun 10 Jan | until about Sun 10 Jan | As above. A locker is open on Sunday |
| No days, known service | Thu 7 Jan | By its own rule | until about Wed 13 Jan, with "Parcelway usually keeps it 7 days" | The rule stands in our list with its page and the day it was read |
| No days, unknown service | Thu 7 Jan | None | "The mail does not say how long" | No day is made up. One notice the next evening, then quiet |
| The last day is a Sunday, shop closed | Mon 11 Jan | Sun 17 Jan | Go on Sat 16 Jan, open until 14:00 | The last hour the shop is open is what counts |
| "48 hours", mail of 09:00 | Thu 7 Jan | Fri 8 Jan | until about Fri 8 Jan | The hours run from the mail. The last twelve do not count, so that no shop has to open before they end |
| "zwei Wochen" | Thu 7 Jan | Wed 20 Jan | until about Wed 20 Jan | 14 days, the day of the mail is day 1 |
| "5 to 7 days", "one month", or another time that code does not understand | Thu 7 Jan | None | The mail says: "..." | The words are shown as they are, and no rule of a service takes their place |
| The model says a day that is not in the mail |  | Thrown away | as if no date | Only words of the mail count |

The rules of the services stand in `ParcelServices` with their page and the day it was read. Where the pages of one service differ, the shorter time stands there, or none.

## The code

1. The reader of the phone looks at the pictures inside the mail, at most 10, without a model. It keeps the one whose code holds the parcel number, else one that is no web address.
2. The picture of the mail is shown. When it is too small or blurred it is drawn again from its bytes, and only when the same reader reads the same bytes back. The original is one tap away.
3. A picture that the mail only links to is loaded when the mail is read, for a checked sender without a mask, over https and up to 2 MB. By itself this never goes on to another host. Otherwise it waits for **Get the code**. A mail that is not sure offers it only after **It is real**.
4. What the code says is never opened, never sent to the model and never logged. It is in the backup only when that is locked with a password.
5. A locker gives a number to type. Without any code the page shows the parcel number in large type.

The page is bright, keeps the screen on and needs no network.

## Which mails count

| Mail | In or out | Why |
|---|---|---|
| de: "Ihr Paket liegt im Paketshop bereit" | In | Waits, with a place |
| de: "Im Pickup Paketshop wartet noch Ihr Paket" | In, same parcel | Reminder: carrier and number are the same |
| de: "Ihr Abholcode für die Packstation: 482 915" | In, locker | A number to type instead of a picture |
| en: "Your parcel is ready to collect" | In | Waits, with a place |
| en: "We have your item at the Post Office. Bring this card and ID" | In | Waits. The card and identity card are named |
| nl: "Je pakket ligt klaar bij het punt" | In | Waits, with a place |
| fr: "Votre colis est disponible en point relais" | In | Waits, with a place |
| es, it, pl: "paquete", "pacco", "paczka" | In | Waits, with a place |
| "We left it with your neighbour, No. 14" | In, small | A row "At your neighbour, No. 14". No days, no code, no notice |
| "Choose a parcel shop near you" | Out | Nothing waits yet |
| "Click and collect: we tell you when it is ready" | Out until the next mail | Not ready |
| "Your order is ready in our shop" | In | Same card, the shop is the seller |
| "You picked up your parcel" | Closes the row | Only by the same number, a sender as good as before and two looks. A mail that still gives days, or that names a neighbour, closes nothing |
| "Your parcel is on its way back" | Closes the row, by the same rules | No notice after that |
| "If nobody comes, it goes back" | In | A reminder. It still waits |
| "Pay 1.95 EUR, then pick up" | "New. Check it" | Money, a sign-in, a new address or card data: never a card or a notice |
| "Your parcel comes tomorrow. Redirect it to a shop, kept there 7 days" | Out | It still comes to the door |
| "Your meal is ready to pick up" | Out | No parcel |
| "Drop your return at the parcel shop" | Out | The other way round. This is a return |

## Who sent it

| What is known | Counts as | What it says | What is held back |
|---|---|---|---|
| The provider of the mailbox confirms the sender, and he is a carrier on our list or the shop of a kept order | Checked | Nothing. All is well | Nothing |
| A real relay brought it, names a known carrier, and the number fits a kept order | As good as checked | "Came through your mask for Voltwerk (Firefox Relay). The parcel number fits your order." | A linked picture waits for a tap |
| A real relay passes on its own check of the first sender | Checked | "Came through your mask (addy.io)." | As above |
| A real relay names a known carrier, no order fits | Likely | "The mask names Parcelway as the sender, but Caboose cannot check that." | As above |
| Confirmed, not on our list, and the number fits a kept order | Likely | Nothing | As above |
| The provider writes no check, and the carrier is known | Likely | "Your mail provider did not say whether the sender is real." | As above |
| Not confirmed, not known, or a carrier named by somebody else | Not sure | "The mail names Parcelway, but Caboose does not know the address it came from, and no order has this number. Check the number with Parcelway before you go." | No card on Chats, no notice, no picture from the net |
| Somebody sent the mail on | Not sure | "This mail was sent on to you, so Caboose cannot check who wrote it first." | The same |
| The check failed | Out | Nothing | All |
| Asks for money, card data, a sign-in or an address | New. Check it | "Do not pay from the mail. Check with Parcelway first." | All but the words |

**It is real** and **Not mine** stand on the page of a mail that is not sure. After "It is real" the parcel has its card, notices and code like any other, and the page says "You said that this one is real." It counts for that sender only, and only until he asks for something new.

A relay counts only when the mail comes from the domain of that relay and the check of that domain passed.

### The senders on our list

A carrier counts only with a domain that a source names as his. A domain left out makes a mail "Not sure", never false.

| Sender | Domains | Checked at, on 26 December 2026 |
|---|---|---|
| DPD | also dpd.com.pl | The documents of DPD Poland. dpd.pl belongs to a charity and dpd.it does not answer, so both are left out |
| DHL | also dhl.at, dhl.es, dhl.fr, dhl.it, dhl.nl, dhl.pl, dpdhl.com, dhl-news.com | The DHL page on fraud, and the mail policy record of each domain |
| La Poste, Colissimo | laposte.fr, colissimo.fr | Their own sites. Not laposte.net, where anybody can have a mailbox |
| Chronopost | chronopost.fr, network.pickup.fr | Its page on scams |
| Correos, Correos Express | correos.es, correos.com, correosexpress.com | Their own sites |
| SEUR | seur.com, seur.net | Its own site |
| Poste Italiane | poste.it, posteitaliane.it | Its own site |
| BRT | brt.it | Its own site |
| bpost | bpost.be | Its page on phishing |
| Austrian Post | post.at | Its page on online risks |
| Swiss Post | post.ch | Its page on phishing |
| Poczta Polska | poczta-polska.pl | Its own news page |
| Amazon | amazon.com, .de, .at, .co.uk, .fr, .it, .es, .nl, .pl, .se, .com.be | Its help page, and the mail policy record of each domain |
| Vinted | vinted.com, .co.uk, .de, .fr, .it, .es, .nl, .pl | Its help page on real mails |

Amazon and Vinted sell and let others carry, so their mail may name another carrier. The other carriers stand in `ParcelServices` with their page.

## What goes where

| Where | What |
|---|---|
| Your server | The words of the mail. Not the picture, not what the code says, not the addresses of linked pictures |
| The phone | The picture, the code, the days, the state |
| The site of a linked picture | Your internet address, when the picture is loaded |
| Your maps app | The address, when you tap Directions |
| Locked phone and home screen | "A parcel to pick up", never where or from whom |

## What each limit costs

| Limit | What it costs you | Why it stays |
|---|---|---|
| The earlier of two readings of the last day | You may go a day before you must | A parcel that went back costs far more |
| No links, phone numbers or payments of the mail on the card | To move the parcel to another shop you open the mail | This is all a fake mail wants |
| A linked picture through a mask needs one tap | One tap, once | You use a mask to stay unknown |
| A row closes only after two looks that agree | A parcel you have may stay as a row until you tap **Picked up** | One wrong reading would lose a parcel that still waits |
| A linked picture does not go on to another host by itself | One tap for services whose pictures lie elsewhere | That host would learn of you without a yes |
| A mail that is not sure makes no notice | A parcel of an unknown service shows only as a row until you tap **It is real** | Otherwise anybody can ring your phone with a mail |

## In code

| Part | Android | iPhone |
|---|---|---|
| Rules, days, trust, plan | `parcel/Parcel.kt` | `Parcel/Parcel.swift` |
| Store, look and notices | `ParcelDesk`, `ParcelLook`, `ParcelWatch` | `ParcelDesk`, `ParcelBell` |

Both read the same cases: `parcels.json` for the rules, `parcel-mails.json` for whole mails.
