---
type: Design
title: Help with shopping
description: A discovery for shopping help woven into chat, folders, Your turn, the Timetable, research, Connections and quiet suggestions. Orders, each on its own page with its step from the shop's and carrier's mails, tracking link and last day to return. Watching a product for a deal, used and refurbished items near the person, things bought again and again, gifts for occasions, and an evaluation of closed marketplaces such as Kleinanzeigen in the person's own session in the Android browser lane. What each source allows a phone app with no server of its own, how often a watch may look, how a real deal is judged, used-item risks, privacy, options, a phased plan, risks and open questions, the frozen build spec of phase 1 with orders, watches and the deal notice, and the frozen build spec of everything after it in rounds, for the rest of orders and watches, gifts, buy again, and used and refurbished items.
status: draft
tags: [design, shopping, folder, orders, timetable, suggestions, sources]
---

# Help with shopping

A discovery, with the build spec of phase 1 in [Phase 1 build](#phase-1-build) and of everything after it in [Remaining build](#remaining-build). The owner wants Caboose to be a good shopping assistant: watch a product for a deal, find used items near the person, notice a deal on what the person buys again and again, and help with gifts for a birthday or Christmas. This page asks where each of those lives in Caboose, what the sources allow an app that has no server of its own, and what stands in the way. Sources were read on 17 December 2026 and are listed at the end. Every person, brand, shop, product and price here is invented.

Mock: `design/mocks/shopping.html`, light and dark, at the normal and the largest text size.

## Recommendation

**No shopping screen. Shopping is woven into what exists: a chat starts everything, one shopping folder keeps it, the app's own code checks watches once a day, a deal is a row in Your turn and at most one notice a day, and gifts come in through the quiet suggestion rules once.** The sources are the ones that allow an app: a shop's own page, the alert and order mails the person already gets, a deal feed, and eBay only with the person's own key. Where a source forbids apps, Kleinanzeigen and Amazon first among them, Caboose opens it with the search ready and checks a listing the person shares. Whether the Android browser lane may search such a site in the person's own signed-in session is an evaluation first, not a feature, see [Closed marketplaces through the browser lane](#closed-marketplaces-through-the-browser-lane).

| | What | Why in this order |
|---|---|---|
| Phase 1 | Watch a product from a shared link or a name. A daily, polite check of the shop's page, Caboose's own price record, the deal card with the shop's own 30-day lowest price, alert mails from price comparison sites and shops matched to watches, one notice a day, a row in Your turn. **Check a listing** shared from any app | It needs only what is built: web pages, mail, the Timetable's background work, Your turn, the suggestion ledger. Every source in it allows an app, or is the person's own mail |
| Phase 2 | Gift lists and occasions: Christmas and birthdays from the calendar, offered once; gift ideas in a chat; an idea can become a watch | Calendar, suggestions and Your turn are built. Ideas are what models do well |
| Phase 3 | Buy again from order mails, and deals from the brand newsletters already in the mail, priced per piece | Needs a mailbox and careful reading of order mails; worth it once watches have proved quiet and right |
| Phase 4 | Used and refurbished: a used search near a postcode, refurbished shops by web search, a deal feed for chosen words, eBay with the person's own developer key, open-box stock at shops | The sources are the hardest: few allow apps, and the one that does well (eBay) gives production access to partners and forbids sharing its keys |
| Phase 4b: evaluate | Kleinanzeigen in Caboose's browser with the person's own sign-in, on Android: 30 days on a test account in the emulator, measured against a bar. Nothing ships in this phase | The owner asked for it. The terms of these sites forbid automated tools, so it is measured and read by a lawyer before anything is built |
| Phase 4c: build, only if 4b passes | A per-site switch in Connections, a one-time explanation, a search the person can watch, a used watch that uses it | Only after the bar and a lawyer's answer |
| Not planned | Caboose itself buying, paying, bidding or building a basket, Caboose signing in for the person, writing to sellers without the person's OK, affiliate links, reading Kleinanzeigen or Amazon pages by code in the background without the person's session | The owner's rules, and the terms of those sites [5][9][13] |
| A connected service's cart and checkout | A service the person added may offer a basket and checkout as its own tools. They are allowed like any service tool: one that changes something asks first by default, and the person may allow it for good or use auto mode. Caboose itself still builds no basket | The owner's decision of 21 December 2026, see [Set up from a link](set-up-from-link.md) and [ADR 0003](../adr/0003-approvals-are-the-users-to-set.md) |

## Who it is for

| Person | Wants | Example |
|---|---|---|
| Someone with one thing in mind | To pay less, without checking every day | A 2 TB SSD for an old laptop, under 90 € |
| Someone happy with used | A fair used one near home, without being cheated | A used SSD in Harrowmere, collected and tried |
| Someone loyal to a brand | To hear when the things they always buy are cheaper | Merino socks and boxers from a brand they like, a jacket each few years |
| Someone who buys gifts | To start early, with ideas, and not forget | A sister's birthday in January, a Christmas list for five |

## What exists today

Checked in the code on 17 December 2026. Android paths under `android/app/src/main/java/app/caboose/`, iPhone under `ios/Caboose/`.

| Piece | Android | iPhone | Use for shopping |
|---|---|---|---|
| Web search, several providers | `agent/WebSearch.kt`, `agent/SearchProviders.kt` | `Agent/Search.swift` | Finding a product's shops, refurbished offers and gift ideas. The decision model already counts prices as web questions (`agent/Wish.kt`) |
| Reading a web page | `agent/Web.kt`, own User-Agent, size cap | `Agent/Web.swift`, `Agent/WebPages.swift` | The shop page of a watch. **No robots rules and no conditional requests today**; a watch needs both |
| Parts on several sites at once | `delegate` in `agent/Tools.kt`, made for prices at named shops | Not built | Comparing three shops in one chat |
| In-app browser with approvals | `browser/`, asks before it buys, sends or posts | Not built | Showing a shop or a marketplace with the person watching. It never buys for the person |
| Charts in a chat | `agent/ChartData.kt`, line kind | `Agent/Charts.swift` | The price history on the deal card |
| Folders, kinds by a tap | `folders/`, a trip found from its entries; health chosen by a tap in [A folder for your health](health-folder.md) | `Folders/` | The shopping folder |
| Mail reading | `mail/` | `Mail/` | Alert mails, order mails, newsletters |
| Scheduled runs and background work | `work/Work.kt`, WorkManager and exact alarms | `Timetable/`, `BGAppRefreshTask` | The daily check of watches |
| Your turn | `actions/ActionRules.kt` | `Actions/ActionRules.swift` | A deal and a gift step are rows like any other |
| The suggestion ledger, kinds and budget | `suggestions/Suggestions.kt`, seven kinds | `Suggestions/Suggestions.swift`, the same | A new kind, `gifts` |
| Calendar reading | `calendar/CalendarRead.kt` | `Agent/CalendarRead.swift`; the birthday calendar is left out only of the clash check | Birthdays from the calendar |
| Research with checked claims | `agent/Research*.kt` | `Agent/DeepResearch.swift` | "Which hardshell jacket under 300 €?" is a research run, see [Deeper research](deep-research.md) |

Nothing shopping-specific is built: no watch, no price record, no listing check.

## What the sources allow, from public sources

### Marketplaces and shops

| Source | What an app may do | Meaning for Caboose | Source |
|---|---|---|---|
| **eBay Browse API** | Search listings, EBAY_DE supported. Every call needs an application token from a client ID and **secret**. Keys "must not be shared or exposed publicly" and may not be shared with users. Buy APIs are "Limited Release", production access through the eBay Partner Network, not guaranteed. 5,000 calls a day per method | A secret cannot ship inside an app. The only lane is the person's own eBay developer keys, entered like a key for Kagi. That is a technical step few people take. **Unknown** whether a personal key gets production access to Browse | [1][2][3][4] |
| eBay licence on data | Listings shown at most 6 hours older than eBay; data no longer public deleted; no use of eBay content "to suggest or model prices" | No eBay price history is kept. An eBay listing shows its price now and leaves | [3] |
| **Kleinanzeigen** | Terms in force since 17 February 2024 forbid crawlers, spiders, scrapers and other automated tools without written consent, and getting around measures that limit access; a breach can mean a warning or a temporary or lasting block. robots.txt blocks its RSS feeds and saved-search pages for all agents. No public API | Caboose does not read Kleinanzeigen by code in the background. It opens the app or site with the search ready, reads a listing the person shares, or one a search by name finds, as the person's own reading, and matches the saved-search mails the person already gets. A search in the person's own session in Caboose's browser is under evaluation, see [Closed marketplaces](#closed-marketplaces-through-the-browser-lane) | [5][6] |
| Kleinanzeigen saved searches | Push and mail alerts exist in its app; people report them late. Only secondary sources | The person sets one in Kleinanzeigen; its mails come in through mail | [7] |
| **Amazon** | The Product Advertising API was deprecated; its successor needs an Associates account with 10 sales in 30 days. The Amazon.de policy for mobile apps says an app "must not have price tracking and/or price alerting functionality". Its conditions of use forbid robots and data gathering tools and, since May 2025, ask agents to identify themselves; Amazon sued an AI browser for shopping in customers' own sessions | No Amazon interface. No Amazon page read in the background. One the person asked for is read as their visit; whether a watch on it is worth the risk of the mobile app policy above is open. Price history for Amazon comes from the person's own camelcamelcamel alert mails, or opens on that site. Last in line for the browser lane evaluation | [8][9][10][38][39] |
| **Vinted** | Terms in force since 5 October 2026 forbid external software tools, naming bots, scrapers, crawlers and spiders, unless Vinted allowed them, and data mining and screen scraping; remedies include a temporary or lasting block | As Kleinanzeigen: opened with the search ready, a shared listing checked. Second in line for the evaluation | [35] |
| **Facebook Marketplace** | Meta's terms, in force since 1 January 2025, forbid access to or collection of data by automated means without prior permission. Needs a Facebook account | Opened with the search ready. Not evaluated until the others are | [36] |
| **A shop's own product page** | No general rule. Many shops state the price on the page, and must state the lowest price of the last 30 days beside a reduction [16]. robots.txt is a request, not an access control | The universal source. Read once a day, robots rules kept, conditional requests, the person's link only | [15] |
| Affiliate feeds (Awin and others) | For approved publishers with a site, checked by the network and each advertiser | Not for a person on a phone, and Caboose takes no money from shops | [11] |

### Price comparison and history

| Source | What it has | What an app may do | Source |
|---|---|---|---|
| idealo | A price alarm by push or mail, price history over about 90 days | No reading interface: its partner service is for merchants uploading offers. Terms and robots.txt **unknown** (refused to load) | [12] |
| Geizhals | Price alarm, price history | robots.txt forbids search and filter pages for all agents. No public interface found. Terms **unknown** | [13] |
| camelcamelcamel | Amazon price history, also for amazon.de; mail alerts; an RSS feed per product | Its alert mails come through mail. Terms let it delete watches for "abuse or overuse". No public interface found | [14] |
| Keepa | Amazon price history | Paid interface only, about 49 € a month (secondary). Not worth it for one person, and Amazon's policy above | [10] |

**What follows: let these sites do the watching they are built for, and read their mail.** A person sets a price alarm at idealo, Geizhals or camelcamelcamel as they do today; Caboose matches each alert mail to its watch and shows it on the same deal card. No terms are broken, nothing is polled, and the history stays one tap away on the site that owns it.

### Deal communities and refurbished stock

| Source | What an app may do | Source |
|---|---|---|
| mydealz | RSS feeds for all, hot, deals and groups, and a personal keyword feed. Terms forbid copying and interfering, no bot clause; robots.txt does not block the feeds, but blocks named AI agents | [17][18] |
| eBay refurbished | Grades Certified, Excellent, Very good, Good; "refurbished by the seller" ended in July 2025. Reachable through Browse only | [19] |
| Back Market | Interface for sellers only; affiliate through Awin | [11][20] |
| Amazon's returned stock | Renamed Amazon Resale in 2024; the German name is not settled. No interface | [21] |
| B-Stock | Liquidation lots for businesses with a VAT number; not for a person | [22] |
| Refurbed, other shops | **Unknown**; reached by web search and their own pages | |

A deal feed is read once an hour with the person's own words. Caboose reads the feed, never the community's pages, and its User-Agent says it is an app.

### Polite checking

| Rule | Detail | Source |
|---|---|---|
| robots.txt | Read for every site a watch uses, cached at most a day. A 4xx means allowed, a 5xx or no answer means not now. It binds the daily check in the background: a page it forbids is not read there, and the watch says so. A page the person asked for is their visit, see [Pages the person asked for](#pages-the-person-asked-for) | [15] |
| How often | A shop page once a day at a random minute in the morning, and when the person opens the watch after more than 12 hours. A deal feed once an hour. An eBay search once a day per watch | |
| Unchanged pages | A conditional request with the ETag or the last date; an unchanged page is not sent to the server | [23] |
| What is read | The shop's structured price where the page has one (schema.org `Offer`), by code; the model only when there is none, and only on a changed page | |
| Android | Periodic work at least every 15 minutes, delayed by Doze. Fine for once a day | [24] |
| iPhone | `BGAppRefreshTask` has no promised time. A watch says when it last looked and checks when Caboose opens. A flash deal is not promised in time; an alert mail is the fast path | [25], [Scheduling](../architecture/scheduling.md#on-iphone) |

### A real deal

| Rule | Detail | Source |
|---|---|---|
| The lowest price of the last 30 days | A trader that announces a reduction must state its lowest total price of the last 30 days. Exceptions: steps of one reduction, individual reductions, perishable goods. In force in Germany since 28 May 2022 | [16][26] |
| The percentage | The CJEU held in 2024 that a stated reduction must be counted from that 30-day lowest price | [27] |
| How often it is broken | An EU check in March 2026: of 314 traders checked over Black Friday, 30 % showed discounts in a misleading way | [28] |
| A maker's list price | "UVP" is not a price anybody paid at that shop. A discount from it is not a reduction in the sense above | |

So the deal card judges by facts, in this order: the person's own mark; the shop's stated 30-day lowest price; Caboose's own record since the watch began; for a repeat buy, what the person paid last time, per piece; delivery included. It never says "great deal", never ranks shops by a guess, and never counts a discount from a list price as one.

| Verdict | When |
|---|---|
| **Under your mark** | Price with delivery at or below the person's mark |
| **The lowest Caboose has seen** | Lower than every price in Caboose's own record, with the days of the record |
| **Not lower than before** | A stated discount, but the shop's own 30-day lowest or Caboose's record is lower or the same |
| **Cheaper per pair than last time** | A repeat buy, per piece, against the last order mail |
| No verdict | Fewer than 7 days of record and no stated 30-day price: the price and its source only |

### Used items

| Risk | What public sources say | What Caboose does | Source |
|---|---|---|---|
| Fake payment links, fake "safe pay" pages, QR codes | The most named scams on classifieds in Germany | A listing or message with a link to pay is a **Stop** | [29][30] |
| PayPal "Friends and family" | No buyer protection | **Stop** when a listing asks for it | [29][30] |
| Triangle fraud | Goods paid by a third party who was cheated; the buyer is left with a claim | A price far under the usual used price is a **Stop**, with the price it is set against | [31] |
| Western Union, gift cards, crypto, changed bank details | Never safe | **Stop** | [30][32] |
| A new account with no ratings | Not proof, a reason to ask | **Ask** | |
| Paying outside the marketplace | Loses eBay buyer protection | Says so on every used listing | [32] |
| A private seller | No 14-day return, no legal guarantee; a marketplace must say whether a seller is a trader | Shown on every listing where the source says it | [33][34] |

The listing check is a set of rules in code over what the page shows, with the model only to read the page into fields. The safe ways are said in one box: collect, see it work and pay then, or pay inside the marketplace with its protection; never pay from a link sent in a message. Kleinanzeigen's own advice is the same [30].

## Design

### Where each job lives

| Job | Starts in | Kept in | Comes back through |
|---|---|---|---|
| Watch a product | A chat: a link shared from a shop, or "watch this for me" | The shopping folder, **Watching** | A row in Your turn, at most one notice a day |
| Compare or choose | A chat; a research run for a bigger question | The chat, or a document | |
| Find used or refurbished | A chat: "find a used 2 TB SSD near me" | The chat; **Watch for new ones** makes a watch | Same as a watch |
| Check a listing | The share sheet, from any app, or a link in a chat | The chat | |
| Keep what you bought | A chat about an order, or order and shipping mails | The shopping folder, **Orders**, a page per order | The delivery day and the last day to return in Your turn |
| Buy again | Found in order mails, kept after a yes | The shopping folder, **Buy again** | A deal card when a newsletter or a watch finds one |
| Occasions | A quiet suggestion after an answer that named a birthday, or the person's own words | The shopping folder, **Gift lists** | A step in Your turn two weeks ahead |
| Sources | Connections | | |

### Options

| | A. Chat and runs only | B. One shopping folder, watches by code (recommended) | C. A Shopping screen |
|---|---|---|---|
| What it is | A watch is a Timetable run with a prompt: "check this price and tell me" | A folder started by a tap, with Deals, Watching, Buy again and Gift lists. A watch is a small rule the app checks by code | A tab or a screen beside Library and the Timetable |
| Each check | A model run, each day, each watch | Code reads the price; the model only to set a watch up, read a page without a structured price, or check a listing | Same as B |
| Price history | None, or in chat text | Caboose's own record, kept on the phone | Same as B |
| Noise | One result notice per run per day | One notice a day for all watches, only on a verdict | Same as B |
| Fits what is there | Runs exist; the board fills with price runs | Folders, Your turn and the ledger exist; health set the pattern of a kind chosen by a tap | A new place to learn; a tab moves, as [Your turn](actions.md#where-it-lives) found |
| Small models | A missed or made-up price is likely | The price is read by code; the model never states it | Same as B |
| Cost | Least | A folder kind, a watch store, a check job, a card | B plus a screen |

**Why B.** A deal that is wrong is worse than no deal, and a price read by code from the shop's own page is right with any model. One check job for all watches keeps the Timetable's board for runs and the notices to one a day. The folder gives the person one place to see and stop everything, which the owner's consent rule needs. A gets things wrong on small models and fills the board. C buys a label at the cost of a new place.

### A watch

A watch starts with one tap or one sentence and finds its shops by itself: [Watch by one tap](watch-by-one-tap.md).

| Part | Rule |
|---|---|
| What | A product, with size and colour where they matter, or a used search with words, a postcode and a radius |
| Tell me when | At least 5 percent under the lowest price Caboose has seen, or a price of the person ("90 € or less"). Never a guessed "good price" |
| Where | The shop pages Caboose found or was given, alert mails that name the product, a deal feed for its words, eBay where the person added a key. Each listed on the watch |
| Until | Until stopped, at most 6 months, then one **Still want this?** in Your turn. A watch that found nothing for 3 months asks once too |
| Made | By a tap or a sentence of the person, at once, with Undo. A watch never starts by itself |
| Stopped | **Stop watching** on its page, or **Pause all watches** in the folder. **Bought it** stops it and keeps the price |
| Kept | On the phone: the rule, each price seen with its time and source, and nothing else from the page |

### How a deal reaches the person

A deal is the result of the person's own watch, so it is not a suggestion and is not counted in the suggestion budget. It still keeps the same spirit:

| Rule | Detail |
|---|---|
| Only on a drop | A price that is clearly under the lowest one, or at the price of the person, never a smaller change |
| Once | The same price at the same shop is never told twice |
| One notice a day | All watches gathered, the biggest drop by name: "Glass teapot Fjord: 31.50 €". None between 22:00 and 7:00; a deal found at night comes at 7:00, unless it ends before then |
| Locked phone | "A deal from your watches", no product, as the [widget](../usage/home-widget.md) shows no words of the person |
| Your turn | One row for each watch, **Cheaper: Tern NV2 2 TB, 80 €**, in **Today** with **Look** and **Later**. It leaves when looked at, or when the price goes back up |
| The widget | Counted with Your turn, as any row today |
| Notices off | The deal waits in Your turn and the folder |

### The deal on the page of its watch

A deal has no card of its own. The page of its watch shows **Cheaper today** first, with the biggest drop, its lowest price until now and **Open the shop**. The shop's own lowest price of 30 days stands there too, and a discount from a list price is named as one.

**Open the shop** opens the shop's page in the browser or its app. Nothing is put in a basket. A code from a newsletter is shown, never used.

### Used search with region and seller checks

| Step | Rule |
|---|---|
| Where | A postcode the person says, once, kept on the phone. The phone's position is not used; [Location](location.md) stays for its own jobs |
| Sources | eBay with the person's key, sorted into **collect within 30 km** and **sent with buyer protection**; refurbished shops by web search; a deal feed. Each card says its source |
| Kleinanzeigen | A card: "Kleinanzeigen does not let apps read it", **Open in Kleinanzeigen** with the words and the postcode ready. Share a listing back to check it. Only if phase 4c ships and the person turned on its switch: results from a search in Caboose's browser, in the person's own session, see [Closed marketplaces](#closed-marketplaces-through-the-browser-lane) |
| Order | By kind and then by distance or price, as the person asked. Never by a guess of which seller is best |
| A listing | **Check this listing**: Stop, Ask, Seen, each a fact from the page; the safe ways box; **Draft a question** writes a message to copy, Caboose sends nothing |
| Watch for new ones | A used watch: new matches once a day, told the same way as a deal |

### Buy again

| Step | Rule |
|---|---|
| Found | Order and shipping mails of the last two years in the connected mailbox; the same product or line from the same shop at least twice |
| Asked | "You ordered merino socks from Fjellbrook 3 times since March 2025. Keep an eye on them?" **Yes** or **No**, in the folder only, never as a notice |
| Kept | Product, size, last price per piece, last order day, the shop. From the mail; the person can put any field right, and their value wins |
| Deals | The brand's newsletter in the mail, a watch on the shop page, or a deal feed for the brand's words. Compared per piece, with delivery |
| Big items | A jacket is a watch with a size, colours and a mark, at several shops |
| Never | A guess of when socks run out. An order |

### Occasions

The onboarding rules say a suggestion comes only when the person just did something that needed it, never from a timer ([First run and quiet suggestions](onboarding.md#when-one-may-show)). A birthday coming is a timer. So the offer waits for the moment the person meets the birthday themselves.

| Step | Rule |
|---|---|
| The one offer | A new suggestion kind, `gifts`. It shows under an answer that named a birthday or Christmas from the calendar, or after the person asked for a gift idea. All five checks of the ledger hold, the budget and the **Suggestions** switch too |
| After **Turn it on** | Each birthday in the calendars the person picked becomes a step in Your turn 14 days ahead: **A gift for Mia**, by the day, with **Gift ideas** and **No gift this year**. Christmas on 1 December. These are the person's own steps now, not suggestions |
| Gift ideas | A chat with the occasion, the person's gift list for Mia and what was given before, and what the person keeps in memory about her. Ideas with an estimated price range, not a ranking. **Keep** puts an idea on her list; one tap on its page watches all that shops have for it |
| A gift list | One per occasion: a row per person with the idea, the price and where it stands. The last day to order is the shop's own words where it gives one |
| Off | Settings, under Your shopping. **No thanks** on the offer means never offered again |

Birthdays come from the picked calendars and from [Your people](your-people.md#birthdays-and-gifts). Contacts are not read for them. A birthday in both is one row, and someone born on 29 February has theirs on 28 February in other years. From the day before, a birthday of Your people has its own row in Your turn and no gift row.

### What is hidden when something is missing

| Missing | What shows |
|---|---|
| No server | Watches keep checking: that is code. A new watch, a listing check and gift ideas wait for the server, and say so |
| A server without tools | No watch from a chat. The folder's **Add a watch** takes words or a link |
| No web search | A watch from words waits until web search is on. A link works at once. No used or refurbished search, no gift price ranges |
| No mailbox | No alert mails, no Buy again, no newsletters. Those parts are not shown |
| No eBay key | No eBay card. Connections has no eBay row until a key is added from the sources screen |
| No calendar permission | No `gifts` offer from the calendar; a gift list by hand still works |
| A site forbids apps | "Its site asks apps not to read it. Not checked." on that shop's row |
| A page without a price Caboose can read | "Could not find the price on this page since Tuesday", in amber, the last price kept |
| No postcode | "Near me" asks for one, once |
| Notices off | Deals wait in Your turn and the folder |

### What Caboose never does

Never buys, pays, bids or fills a basket by itself; never signs in for the person, never sees or keeps a password (the person signs in by hand in Caboose's browser); never writes to a seller without the person's OK on the browser lane's own card (else a draft to copy); never uses a discount code; never shares the person's address with a seller; never adds affiliate links or takes money from a shop for showing it; never reads a site in the background by code whose terms or robots rules forbid it; never hides that its browser is an app's browser, solves a captcha or works around a block. The browser lane on Android keeps its own gate before a purchase, a message or a post; shopping adds nothing that passes it. A closed marketplace in the person's own session is under evaluation and not built, see [Closed marketplaces](#closed-marketplaces-through-the-browser-lane).

### Privacy

| Data | Stays on the phone | Goes to the person's server | Goes to a shop or source |
|---|---|---|---|
| Watches, prices seen, buy-again items, gift lists | Yes | Only in a chat that asks about them | Never |
| A shop page, a listing, a mail | Its price and fields | Its text, once, when the model has to read it | The page request, as when the person looks |
| Postcode | Yes | When a search names it | Only to a source for a search near it |
| A gift recipient | Name and ideas in the list | In a gift ideas chat | Never |
| eBay key | Sealed, as every key | Never | eBay |
| A marketplace sign-in (phase 4c only) | Its cookies, in the browser's own jar, out of backups. Never the password | Never the cookies. The text of result pages and listings the agent reads | The marketplace, as when the person browses |

Nothing goes to a server of ours. The person's server is trusted with private text, as everywhere in Caboose.

## Orders: what you bought

**Draft, 18 December 2026. Its recommended answers were accepted the same day, see [Decisions](#decisions).**

The owner, 18 December 2026, after asking Caboose for the latest on a graphics card order: "these items should appear in the shopping assistant as things I bought, with something like a sub folder with all the relevant details." The answer came from the mail: the order number, the product, the amount and how it was paid, the address it ships to, the shop's status "Packed and ready for dispatch", the carrier with a tracking number and the shop's tracking page. Caboose gave no link to the carrier's tracking page and called the address "Delivered to" while the parcel was still at the shop; that label is a bug of its own (#26). The examples below are invented: a graphics card, a Halden Arc 7700 16 GB, from a shop called Voltwerk, sent by a carrier called Parcelway.

**Recommendation: an order is a page inside the shopping folder, made by the folder engine that already reads mail for repairs and trips. One page per order, found from the order and shipping mails and from a chat, with every line drawn from a mail or from the person. Its step moves only on a mail from the shop or the carrier, or on the person's own I have it. The delivery day and the last day to return come to Your turn. No new screen, no new switch.**

A review mock of the folder with orders and of an order's page, light and dark, at the normal and the largest text size, is kept with the review; it joins `design/mocks/shopping.html` once the owner has read it.

### What exists today

| Piece | Android | iPhone | Use for orders |
|---|---|---|---|
| Folder engine: entries, sources, the truth rules, mail fitting | `folders/FolderRead.kt`, `FolderFit.kt`, `FolderCheck.kt`, `FolderWatch.kt` | `Folders/FolderRead.swift` and the same parts | The order page is a folder page with order fields |
| Numbers with a kind | `ui/FolderCard.kt`: order, tracking ("Parcel number"), address and others | `UI/FolderCard.swift`, the same kinds | Order number, tracking number and address are already read and copied. There is no carrier, no tracking link and no step |
| Trip day view from entries with a time and place | `folders/FolderTrip.kt` | `UI/TripPart.swift` | The pattern for a kind that the entries reveal, without a type to choose |
| Your turn rows from folders | `actions/ActionRules.kt` | `Actions/ActionRules.swift` | Delivery day and last day to return |
| A chat answer about an order | Mail search in chat | The same | Today it reads the mails well but keeps nothing, has no tracking link, and mislabels the address (#26) |

Nothing order-specific is built.

### Options

| | A. Rows in the shopping folder | B. A page per order inside the shopping folder (recommended) | C. A folder per order in Library |
|---|---|---|---|
| What it is | One row per order: shop, product, a status word | **Orders** in Your shopping; a tap opens the order's own page, made by the folder engine | Each order its own folder beside repairs and trips |
| Details | Only what fits a row | Everything, each line with its source | Everything |
| Library | One folder | One folder | Twelve folders after a Christmas, gone stale after the parcel came |
| Mail fitting | New rules | The folder engine's rules, with the order number as the number that decides | The same rules, but a new folder per order means a start card each time |
| Buy again and watches | Need their own read of the mail | Read from the order pages | Spread over many folders |

**Why B.** It is the "sub folder" the owner asked for, and the folder engine already does the hard part: mails fit by their number, each entry has a source, a later mail strikes the old value through, the person's word wins. A keeps too little to answer "where is my parcel" without a chat. C fills Library with folders that each matter for a week. An order that turns into a long dispute, a missing parcel or a broken card, gets **Keep track of this** on its page and becomes a folder of its own in Library, as any repair.

### Where orders show

| Place | What shows |
|---|---|
| Your shopping, on top under a deal that came in | **Orders**: the ones on the way and the ones still in their return time, newest first, at most five, then **All orders**. A row: product, shop, the step in words, and the next day that counts ("Parcelway expects it Tue 22 Dec", "Return until Mon 21 Dec"). Empty **Watching** and **Gift lists** cards are hidden and started from **Add** in the bar, so **Food and rides** sits directly below **Orders** |
| **All orders** | Every kept order by month, newest first; a search field from ten orders, which finds the name the person gave, the app's own name with the shop, the order number and the shop's site. Received orders past their return time stay here as the record of what was bought |
| The order's page | The parts below |
| Your turn | The delivery day, a step the carrier asks for, and the last day to return, see [Your turn and the Timetable](#your-turn-and-the-timetable) |
| A chat | The answer about an order shows its card, with **Open the order** once it is kept |

There is no Orders screen and no tab. The shopping folder is started by a tap as before; the first kept order starts it too.

### The order page

From the top, as the folder page: the answer first, the papers last. A part with nothing in it is left out. The app draws every line from entries, the two sentences too (see "Where it stands" under Slice 1a.1).

| Part | In the example | From |
|---|---|---|
| Where it stands, two sentences | "Packed at Voltwerk, not yet with Parcelway. Voltwerk expects delivery between Mon 21 and Wed 23 Dec." | Made from the entries, never from the last sentences, as in [Truth](dossiers.md#truth) |
| The step, with its own words | **Packed**, then the shop's words in quotes: "Packed and ready for dispatch". "Voltwerk's mail, Thu 17 Dec 14:02", **Open the mail** | The newest mail that states a step |
| The steps | Ordered, Paid, Packed, With the carrier, Out for delivery, Delivered. Each reached step with its day and source; a skipped one before it says "no mail about it"; the ones to come are one quiet line, "Next: packed, with the carrier, out for delivery, delivered" | Mails only |
| Buttons | **Track the parcel**, **I have it**. With no parcel number: **Add tracking** (left) and **I have it** (right) | |
| Shop | Voltwerk, voltwerk.example. "Not known" when no mail names the seller | The order mail. A payment service's receipt names the seller or marketplace paid, never itself |
| Order number | VW-418833, a tap copies | The order mail, sign by sign. Only an order or transaction number (`OrderRead.isId`), never a product title; no row without one |
| Ordered | Tue 15 Dec | The order mail |
| Items | Halden Arc 7700 16 GB graphics card, then "Quantity 1 · Price 549 €" | The order mail. The name on its line, quantity and price apart, the price in the phone's way of writing money. Shipping and fees are never items |
| Paid | 554.90 €, card ending 4417, Tue 15 Dec | The payment mail, or the order mail: the total it states, never a sum the app makes. The method as the mail prints it, never more of a card number than it prints |
| Delivery | 5.90 € | The delivery amount the mail states, when it states one |
| Ships to | Name, street, postcode and town, as the mail writes them | The order mail. The label is **Ships to** until a carrier's mail says delivered, then **Delivered to** |
| Carrier | Parcelway, parcel number PW 0148 2271 9935, a tap copies | The shop's dispatch mail or the carrier's own mail |
| Expected | "Mon 21 to Wed 23 Dec, Voltwerk's words". A later carrier mail replaces it, the old one struck through | Mails only. No day given: "No delivery day given yet" |
| Return | Before delivery: "30 days from the day it arrives, Voltwerk's order mail". After: "Return until Fri 22 Jan" | See [The last day to return](#the-last-day-to-return) |
| Invoice | The PDF from the mail, as a paper; or "Voltwerk keeps the invoice in your account" with **Open Voltwerk's order page** when the mail links one on the shop's own domain | The mail |
| Timeline | Newest first, every mail and every tap of the person, each with its source | |
| Papers and mails | Each opens | |

The details are a list of label and value. At the largest text the label stands above its value, the buttons stack, and nothing is cut: a long address or parcel number wraps.

### How orders are found

| From | What happens | Asks |
|---|---|---|
| **A chat**, as the owner's | The answer about an order shows the order card: shop, product, step, parcel number, **Track the parcel**. Under it one line, drawn by the app: "Keep this order in Your shopping?" with **Keep it** and **No**. It shows when the mails read in this chat carry an order number from one shop. Already kept: the line is "In Your shopping" with **Open the order** | No. Keeping adds to Caboose's own page; a receipt with **Undo** |
| After the first kept order | Once, on the folder: "Find your other orders in your mail?" **Yes** and **No**. **Yes** searches the order and shipping mails of the last 60 days and shows the start card: "4 orders, 13 mails", the sure ones ticked, the doubtful ones apart. **Keep these** | The start card holds the folder's one line about mail: "New order and shipping mails are read by your server until you close Your shopping." |
| **New mail**, once orders are kept | The folder's mail look, as for any folder, with one more question to the decision model: an order, a payment, a dispatch, a carrier, a return or a refund mail, or none. A new order makes a new page by itself, with a line on the folder: "New: Voltwerk order, from a mail of 15 Dec" and **Not bought by me** | No; **Not an order** takes it out with its entries |
| **Bought it** on a deal card or a watch | An order page with the person as its source: "You said you bought it at Pixelmarkt for 84.90 €." The order mail, when it comes, fills the rest; a differing value asks **Keep mine** or **Take theirs**, as everywhere | No |
| **Add**, **Receipt or invoice** on the folder | A photo or a PDF of a receipt is kept first as a waiting row, then read later by the small list: a purchase in a shop, with no delivery parts, Received only when the paper says so | No |
| A sentence in a chat: "put this order in my shopping" | The `folder` tool's `add`, as for any folder | No, by the folder decision of 17 December |

**What counts as one order.** Mails about one order, its confirmation, payment, packing, shipping and delivery, are one order that shows its latest step (`OrderGroup`, shared cases in `shopping.json`, `orderGroups`). The order number decides when both mails have one: the same number at the same shop is one order, two numbers are two. Otherwise one parcel number, or the same shop and item within 21 days, makes one order. A payment service is never the shop: its receipt names the shop that was paid. A carrier's notice joins the order its order or parcel number names and is left out otherwise. Orders kept as separate ones before this merge into the oldest when Your shopping is next read.

**No mailbox.** The Orders part shows only orders added by hand, by **Bought it** or from a receipt, and "Find your other orders" is not offered. Nothing is shown that can only fail.

### How the step moves

The step is a fact from a mail, never a guess.

| Seen | The step |
|---|---|
| A mail from the shop or the carrier that states a step | Moves to it, with the mail's own words in quotes and its time |
| A mail that states an earlier step than the one shown | Kept in the timeline; the step does not go back, unless the mail says something failed ("Delivery failed", "Returned to sender"), which it shows as it says |
| The expected day passes with no mail | The step stays. One line under it: "Voltwerk expected it by Wed 23 Dec. No mail since." The day after, a step in Your turn: **Ask Voltwerk about your order**, with a draft mail the person sends |
| The person taps **I have it** | **Received**, with its day and "You said you have it". It wins over every mail until **Not here yet**; a later "delivered" mail only joins the timeline |
| The carrier says delivered and the person never taps | **Delivered, Parcelway says**. That day counts for the return time |
| The person says it never came | **It did not come** in the menu: the step stays as the mails say, and a step in Your turn, **Tell Voltwerk it did not come**, with a draft mail |
| A cancel, a return label, a refund | **Cancelled**, **Return sent**, **Refunded 554.90 €, Voltwerk's mail of ...**. A refund is the shop's word, not a bank booking |

Caboose does not read the carrier's tracking page or the shop's order page to move a step. Those are opened by the person's tap on **Track the parcel**. Their pages change often, many forbid automated reading, and a mail is the record the person can open later.

**Words.** The app's step names are plain and in the app's language: Ordered, Paid, Packed, With the carrier, Out for delivery, Delivered, Received, Cancelled, Return sent, Refunded. The shop's own words stand beside them in the mail's language, so "Verpackt und versandbereit" is shown as written.

### The tracking link

| Rule | Detail |
|---|---|
| First choice | The tracking link in the carrier's mail, or in the shop's dispatch mail, when it points to the carrier's or the shop's own domain |
| Second | The carrier's public tracking page with the parcel number, from a short list of carriers kept in the app's code |
| None | No button. The parcel number with copy, and the carrier's name |
| A link to any other domain | Never the button. A shortened link or a link to a third site is not offered |
| The model | Never writes a tracking link. The app takes it from the mail or the list |
| Several parcels | One **Track** per parcel, "Parcel 1 of 2" |

**Track the parcel** opens the page in the browser the person uses, or in the carrier's app where Android or iOS sends that link. Nothing is read from it.

### Mails from strangers

Parcel mails are the most copied scam there is: "your parcel is held, pay 1.99 €". The folder's rules hold, with two more:

| Seen | What happens |
|---|---|
| A carrier mail with no parcel number of a kept order | Left out. It moves no step |
| A mail that asks for money, customs, a card, a new address or a sign-in, also from a known sender | **New. Check it**, in red words, with: "Your order with Voltwerk asks for nothing more. Check on Parcelway's own page." It moves no step and makes no Your turn row. The link in it is never a button |
| The provider's sender check fails | Waits, as for any folder |
| A customs charge from a carrier whose sender check passes and whose parcel number matches | A step in Your turn: **Parcelway asks for customs**, with **Track the parcel** to pay there. Caboose never pays and never opens the mail's link |

### The last day to return

| Case | Last day |
|---|---|
| The shop's mail states a return time ("30 days from delivery") | That time, from the day it arrived. Source: the mail |
| The shop states nothing, a trader in the EU sold it at a distance | 14 days, counted from the day after it arrived, the legal minimum for buying at a distance. Source: "The law, 14 days". Not when the mail says the item cannot be returned, such as made to order. A marketplace seller who is not a trader has no such time, and the page says "A private seller: no return by law" |
| Arrived day unknown | "30 days from the day it arrives". No day is set until the carrier says delivered or the person taps **I have it** |
| Christmas returns, a longer time printed in a later mail | The longer time, with its mail |
| Outside the EU, or not known | No day. "Voltwerk's return rules" with **Open** when the mail links them |

After the last day the order leaves the top of the folder and stays in **All orders**, with its invoice. A purchase with a guarantee "sleeps until something breaks", as [the folder page](dossiers.md#trips-and-others) says: **Keep track of this** on it starts a repair folder with the order's mails and papers.

### Your turn and the Timetable

| Row | When | Group | Buttons | Counted, notice |
|---|---|---|---|---|
| **Parcel from Voltwerk today**, with the carrier's time window | The carrier's or shop's mail names today | **Today** | **I have it**, **Track** | Not counted, no notice of its own. Nothing is owed; it is a day to know |
| **Parcelway asks for customs**, **Pick up at the parcel shop by Wed 23 Dec**, **Sign for it** | A checked carrier mail asks the person to act, with a day | By its day | **Track**, **Done** | Counted, in the morning notice |
| **Last day to return: merino socks, Mon 21 Dec** | Three days before the last day, for an order not marked kept | By its day | **Keeping it**, **Return it** | Counted, in the morning notice |
| **Ask Voltwerk about your order** | The day after the expected day passed with no mail | **Today**, then **Overdue** | **Write the mail**, **Later** | Counted |

**Keeping it** ends the return row for that order for good, also from the order page, where it stands beside the return day. **Return it** opens the shop's return page when the mail linked one on the shop's domain, else a chat with the order card and "Help me return this". A return on the shop's site in the browser lane keeps its own approval card. The Timetable has no calendar of its own: these rows are Your turn, which the Timetable opens on. The delivery day goes into the person's calendar only from **Add to calendar** on the order page, and that asks as the calendar always does.

On a locked phone the words are "A parcel today" and "A day to return something", never the product or the shop, as [Your turn](actions.md) and the [widget](../usage/home-widget.md) show no words of the person.

### Buy again and watches

| Link | Rule |
|---|---|
| **Bought it** on a deal card | Stops the watch, keeps its price record, and makes the order page as above |
| An order for a watched product, without **Bought it** | The watch says once: "You ordered this at Voltwerk on Tue 15 Dec. Stop watching?" **Stop** and **Keep watching**. A match of product names is a guess, so it asks |
| Buy again | Counted from the order pages: the same product or line from the same shop twice. No second read of two years of mail; "Find your other orders" may reach back two years when Buy again is first offered, and asks with its own start card |
| The price after buying | Not watched. Caboose does not tell that a bought thing got cheaper: nothing can be done with it in most shops, and it would be noise |

### What asks first

| Act | Asks | Why |
|---|---|---|
| Keep an order, add one, correct a field, mark received, **Keeping it**, take an order out | No. A receipt with **Undo** | Caboose's own page on the phone, by the folder decision of 17 December |
| Read order mails from now on | Once, on the start card of **Find your other orders** or of the shopping folder | The folder's one line about mail, as every folder |
| Open the tracking page or the shop's page | No | The person's own tap opens a link |
| Write to the shop about an order or a return | The mail draft asks before it sends, as [ADR 0003](../adr/0003-approvals-are-the-users-to-set.md) sets | It sends a message |
| Put the delivery day in the calendar | Asks, as the calendar does | It changes the phone's calendar |
| Start a return on the shop's site in Caboose's browser | The browser lane's approval card before a submit | It changes something at a service |
| Pay customs, follow a link from a parcel mail, change a delivery address | Never done by Caboose | |

### When something is missing

| Missing | What shows |
|---|---|
| No mailbox | Orders from **Bought it**, a receipt or a chat only; no "Find your other orders" |
| No server | Order pages read from the phone. New mails wait, and the page says "Mail checked today at 18:10", amber after a day |
| A mail with no carrier | "Voltwerk has not named a carrier yet" |
| A digital order, a pick-up in a shop | No Ships to, no carrier, no delivery row |
| A mail in another language | The step in the app's words, the shop's words as written |
| Several mailboxes | One order, its mails from both |

### Screen reader, largest text, light and dark

| Rule | How |
|---|---|
| A row | Read as one: "Halden Arc 7700 graphics card from Voltwerk. Packed. Parcelway expects it Monday 21 to Wednesday 23 December." |
| The steps | A list: "Step 3 of 6, Packed, Thursday 17 December, Voltwerk's mail." The grey steps are read as "not yet" |
| **New. Check it** | Read first, before the mail's subject |
| Copy | Order and parcel numbers have a copy action, said as "Copy parcel number" |
| Largest text | Label above value, buttons stacked, each 48 dp or 44 pt, numbers wrap at any sign |
| Colours | Theme colours only. A step and a warning always have words; a lamp is never the only sign |

### Privacy

The address, the items and the amounts stay on the phone in the order's entries. Each order mail goes to the person's server once, to be read, as every folder mail does; the reading request has no tools and follows no link. A chat about an order sends the order card. Nothing goes to a shop, a carrier or a server of ours; the tracking page sees only what the person's own browser sends when they open it.

### Where it fits in the phases

Orders need only what is built: mail reading, the folder engine, Your turn. They can come before watches in phase 1, and Buy again in phase 3 then counts from them.

### Decided on orders

The owner, 20 December 2026: take the recommended answers.

| Question | Decision |
|---|---|
| One page per order inside Your shopping, or a folder per order in Library? | A page inside Your shopping. **Keep track of this** makes a folder of one when an order turns into a dispute |
| Find past orders after the first one is kept? | Once, as a question on the folder, 60 days back. Two years only when Buy again is first offered |
| A new order from mail: kept by itself, or offered first? | Kept by itself after the folder's one OK, with **Not bought by me** to take it out, by the folder decision that adding does not ask |
| Read the carrier's tracking page to move the step? | No. Mails only; the page opens on a tap |
| A row for every last day to return? | Yes, three days ahead, unless **Keeping it**. A missed return costs money; one tap ends it |
| The delivery day in Your turn? | Yes in **Today**, not counted and with no notice of its own, since nothing is owed |
| The legal 14 days when the shop states nothing? | Yes in the EU for a trader, with "The law" as source. No day where the rule is not known |
| Orders before watches in phase 1? | Yes. They need nothing new to read and answer the question the owner already asked |

## Food and rides

**Built, 21 December 2026, on both phones, from the design the owner approved. The examples are invented.**

A food delivery or a ride is bought, paid and used within a day. It has no parcel, no carrier and no return, so the order steps, **Received**, **Track the parcel**, the return day, the New banner and the Your turn rows only get in the way. These purchases go to a quiet part of their own at the end of Your shopping.

### How a purchase is told apart

The order read already asks the decision model what a mail is about, and `ShopLook` includes ride, taxi, `fahrt` and food terms on both phones (keeping numberless food and ride mails on iPhone just as on Android). Its answer `booking` also takes `food` and `ride`, and a ride gives its `route`, from and to. Attached PDFs are read inside `readOrder` as well. The app then checks the structure, never a list of senders or words:

| Check | Then |
|---|---|
| No decision model, or the model says order | An order, as before |
| A parcel number or a carrier in the mails | An order: "Moved to Orders: Parcelway's mail names a parcel." |
| A return window stated | An order |
| Ordered, paid and used more than a day apart | An order |
| Otherwise, `food` or `ride` | **Food and rides**. Groceries delivered the same day count as food |
| `subscription` | Handed off from Shopping mailboxes to **Your bills** (for example "Toolforge Pro moved to Your bills (Software & cloud)" with **Undo**) |
| Shipped order with an unpaid invoice | Stored once in **Orders**; quiet link in **Your bills -> One-off bills** only while unpaid |

The person's word wins and is kept per sender: **This is a parcel** on a food page, or **Food or a ride** on an order page, moves it with Undo, and the next mail of that sender goes the same way. Food, rides and shipped retail receipts are excluded from `BillMail` triage so they do not bleed into **Your bills**.

### Taxi mail and multi-page invoice PDFs

A ride often arrives as a receipt mail plus a single two-page PDF holding two legally separate invoices (for example, carrier passenger invoice at 7% VAT and intermediary service fee invoice at 19% VAT, with different issuers). Using the invented HopRide example:

| Step | What happens in code |
|---|---|
| 1. Split by invoice header | `readOrder` reads the attached PDF and splits it whenever the invoice number changes on a later page (here `2026-88412-A` from Linden Taxi GmbH, 28.00 EUR at 7% VAT incl. 2.00 EUR tip, and `2026-88412-F` from UrbanLift GmbH, 1.50 EUR at 19% VAT) |
| 2. Link by shared ID | Links both invoices by shared `Tour ID` / `Fahrt ID` (`T4M9R-2`) with zero model arithmetic |
| 3. Verify sum and paid proof | Checks `28.00 + 1.50 = 29.50 EUR` to the cent against the mail receipt and inherits the printed payment method (`Google Pay`). If page 1 arrives alone or sums disagree, the ride stays in **Check** state rather than guessing paid |
| 4. One ride item | Shows one ride ("Ride to Uferweg 7", `29.50 EUR`, "Paid 30 Dec · Google Pay"), route (`Birkenallee 18, 10249 Auenfeld` to `Uferweg 7, 10557 Auenfeld`), breakdown (`26.00` fare, `2.00` tip, `1.50` fee), and both linked tax invoices tucked below. Private addresses and driver names stay out of the list row (driver name stays inside the PDF paper only). **Share for an expense claim** / **Share expense PDF** bundles both invoices with the exact VAT split |

Missing currency is never defaulted to `EUR`: **Food and rides** and shopping spend show `currency not read` instead.

### Where it shows

| Place | What shows |
|---|---|
| Your shopping, directly under Orders (Watches and Gifts appear only when non-empty) | **Food and rides**, one row for the newest month: "December: 2 food, 3 rides", "102.63 EUR so far" (or `currency not read` when missing) |
| The list | Months newest first, the open month's newest six, then "1 more in December"; clean 3-line rows with destination or merchant, day, paid lamp and total (no VAT split, Tour ID, private address or driver name). "Only amounts stated in mails or PDFs are counted." |
| The page of one | Total, paid proof with method, route (**From** and **To**) or **What**, fare/tip/fee breakdown, linked tax invoices and receipt mail, **Open receipt mail**, and **Share for an expense claim** / **Share expense PDF**. At the largest text, total, paid proof and route stay first and amounts wrap below labels |
| A trip | "Food and rides on this trip: 3, 56.80 EUR", for the trip's dates, opening the list of those only. Nothing is copied into the trip |
| Menu | **This is a parcel**, **Write to Dashly about it**, **Not bought by me** |

Nothing of Food and rides comes to Your turn or as a notice. The folder card counts orders only.

### Three fixes to order rows

| Before | Now |
|---|---|
| A number as the title when no item was read | "Order from Boltbox", or "Order of Thu 10 Dec" with no shop |
| The second line sometimes the payment | Always the shop and the step; the payment is on the page |
| Done on a Parcel today row wrote Received | Done only ends the row until after the expected day; "You said you have it" comes only from **I have it** |

**Not an order** is now **Not bought by me**.

### Subscriptions handoff

**Your bills** holds **Software & cloud** and other recurring plans ([Your bills](bills-folder.md)). Mails the shopping order look marks `subscription` are handed off from Shopping mailboxes to **Your bills** once **Your bills** exists, using the mailbox consent already given, with an inline confirmation ("Toolforge Pro moved to Your bills (Software & cloud)") and **Undo**. Empty **Watching** and **Gift lists** cards stay hidden on **Your shopping** until used; both start from **Add** in the bar.

## Pages the person asked for

Decided by the owner on 21 December 2026, after a search for a common product found no shop and a pasted listing was refused: a personal assistant that fetches a page at the person's word is not a crawler. It changes the rules above for a link the person gives and for a product's name they type. The background keeps its rules.

| Step | Rule |
|---|---|
| Search by name | Two searches side by side, the name and the name with a shopping word in the person's language, in their country. One page of each of at most 10 shops, read side by side |
| Which shops stay | The price is in the currency of the person's country, and a page that names no currency counts as that. The shop does not say it delivers only elsewhere, and the decision model says the page fits the words. When the model gives no answer, the shop stands under **Not sure about**, for the person to tick |
| Reading a page | A plain read first. Turned away, or drawn by scripts: Caboose's browser draws it, with its cookies and sign-ins. Structured data first, then the model on the visible text |
| A check for people | Never solved or got around. **Open the page** shows it in Caboose's browser, with one line on what to do and no steps, the person passes it there, and **Back to the watch** reads the page again by itself with the same session |
| Later checks of such a page | In the browser only, when the person opens Your shopping, at most once a day. The watch says so. The background never draws a page, nor reads a site whose terms forbid it |
| No longer listed | The page is gone, or says the item is sold for good or deleted: the watch says "No longer listed since" and the day |

| How Add a watch ends without a draft | Main button |
|---|---|
| "The web search does not answer right now. Nothing was read." | **Try again** |
| "Caboose found no shop with a price for ..." | **Add a link** |
| "Caboose could not read this page, also not in its browser." | **Open the page**, then **Back to the watch** |

## Closed marketplaces through the browser lane

The owner's comment on this page, 17 December 2026:

> For projects like Kleinanzeigen we need to note we might need browser based automation to make it work. We need some evaluations there, or even in some cases the user to have the agent's browser session signed in.

The fallback above (open with the search ready, check a shared listing, match saved-search mails) works but leaves the searching to the person. This section asks whether Caboose's own browser, in the person's own signed-in session, could search Kleinanzeigen, Vinted, Facebook Marketplace or Amazon for them, and what has to be measured before anyone builds it. **Recommendation: evaluate Kleinanzeigen first, on a test account in the emulator, against the bar below. Build nothing for the person until it passes and a lawyer has read the terms.**

### How it would work

Everything here rests on the Android browser lane as it is built (`android/app/src/main/java/app/caboose/browser/`, [In-app browser lane](../architecture/browser-lane.md)). The iPhone has no browser for the agent, only a web view that reads a page without cookies (`ios/Caboose/Page/`), so on the iPhone the fallback stays.

| Step | What happens | What exists today |
|---|---|---|
| Turn it on | Connections, Shopping sources: a switch per site, **Kleinanzeigen with your sign-in**, off. The first time, a one-time explanation (below), then the site's own sign-in page in Caboose's browser | The site list the agent may drive (`SiteList`, `BrowserStore.sites`); the per-site switch is new |
| Sign in | The person signs in by hand, in the panel, on the site's own page. Caboose never types, reads or keeps the password; a password field is never typed into by the agent, and a sign-in form makes it the person's turn | `BrowserPolicy.mayType`, `PageTurns` and `YourTurn.SignIn` |
| The session | The site's cookies stay in Caboose's own cookie jar on the phone (`app_webview_browser`), apart from Chrome and Firefox, out of cloud backup and phone-to-phone transfer. **Sign out** per site and **Clear all sign-ins** in Settings | `BrowserStore`, `backup_rules.xml`, `data_extraction_rules.xml` |
| Sign in with Google | Not offered: Google refuses its sign-in inside an embedded WebView [42]. The person uses the site's own e-mail sign-in | |
| Search | The agent opens the site's search with the words and the postcode, reads the result page and the listings it needs, at a human pace: one search when asked, a pause between pages, no parallel tasks on one site, at most the pages a person would open | One task per site at a time (`BrowserDesk`); the pace and the page cap are new |
| Watch | The task card in the chat, and the panel when the person opens it: the page, the trace, **Take over**, **Stop**. The person can watch every step | `BrowserCard`, `BrowserPanel`, `BrowserNotice` |
| Send, message, buy, post | The browser lane's own approval card, drawn by the app from the real call. It asks by default; the person's own **Always** and auto mode work as [ADR 0003](../adr/0003-approvals-are-the-users-to-set.md) sets them. Shopping adds no shortcut | `Act`, `ControlJudge`, the approval card in `BrowserPanel` |
| A captcha or a block | The person's turn, never solved or worked around by the agent. A block ends the task with the site's own words | `YourTurn.Captcha`; a block page is new |
| Honest browser | The WebView's own user agent, which carries the `wv` token that tells a site it is an app's browser [43]. Caboose sets none of its own (checked, no `setUserAgentString` in `browser/`) and never poses as Chrome | |
| Results | Each listing as a row with its source: "Kleinanzeigen, read in your session at 10:42". The listing check above runs on it | The listing check is new (phase 1) |

### What could go wrong

This is not legal advice. It says what the sources say and what a lawyer would need to read.

| Risk | What the public sources say | Source |
|---|---|---|
| The terms | Kleinanzeigen forbids crawlers, spiders, scrapers "or other automated mechanisms" to access its services without express written consent, and getting around measures that limit access (§ 5 Nr. 1). Vinted forbids external software tools including bots, unless it allowed them. Meta forbids access to data by automated means without prior permission. Amazon forbids robots and data gathering tools, and its agent terms ask agents to identify themselves and not to get around measures that block or limit them | [5][35][36][37] |
| What "automated" covers | None of these terms says whether a browser the person told to search, in the person's own session, at a person's pace, counts. In the one court test so far, Amazon sued Perplexity over its Comet browser shopping in customers' own sessions: Amazon said it did not identify itself and posed as Chrome. A district court granted a preliminary injunction in March 2026, finding access "with the Amazon user's permission but without authorization by Amazon". The Ninth Circuit reversed it in August 2026 under US computer-fraud law, holding that the user, not the maker, accessed Amazon. That is US law on one statute; a site's own contract terms and German law are separate questions | [38][39][40] |
| The person's account | Kleinanzeigen may warn, or block a person for a time or for good, and a blocked person may not use another account (§ 6). Vinted may block an account for a time or for good. The person, not Caboose, carries this | [5][35] |
| Bot detection | Kleinanzeigen blocks an IP range for about 15 to 60 minutes after too many requests, fast scrolling or parallel access, and often blocks VPNs (secondary). Captchas on sign-in are reported. Nothing public says how it treats a WebView | [41] |
| Page changes | The sites change their pages without notice. A reader that misses a change may report "nothing new" when it is broken | |
| Privacy | Result pages, listings and, where the person asks, the site's messages go to the person's model server as page text, as every browser task does. The server is trusted with this, as everywhere in Caboose. The cookies never leave the phone | |

**What a lawyer would need to read:** Kleinanzeigen's terms § 5 and § 6 [5]; Vinted's sections 6 and 7 [35]; Meta's section 3.2 [36]; Amazon's conditions of use with its agent terms [37]; the Comet orders [39][40]. The questions: is a browser the person drives through their own model, in their own session, an "automated mechanism" in those terms; does showing the steps and asking before each send change that; does the risk sit with the person, with the maker of the app, or both; and does a written request to Kleinanzeigen for consent help or hurt.

### Evaluation before anything ships

Kleinanzeigen first, then Vinted. On a **test account made for the evaluation**, made and signed in by a person by hand (no agent signs in to an account), in the Android emulator. Never the owner's account, never the owner's phone, never a real person's data.

| Measure | How | Pass |
|---|---|---|
| A search and a listing read work | One search a day with fixed words and a postcode, 30 days. Each result page and 3 listings compared field by field (title, price, place, date, seller kind) with what a person sees on the same page | 95 % of fields right, no price wrong |
| Captchas and blocks | Count each captcha, IP block, warning mail and account notice over the 30 days, at once a day and a human pace | No warning, no block of the account; at most 2 captchas in 30 days |
| Load | Requests per search, counted by path, against a person doing the same search by hand | No more than the person's own count |
| Session life | Days until the site asks to sign in again | A lapsed session is shown as the person's turn every time, never as an empty result. The median is written down for the explanation |
| A page change | A canary search that always has results; markup checked for the fields the reader needs | A broken reader says "Could not read Kleinanzeigen since Tuesday" and stops; it never says "nothing new" |
| Privacy | What reaches the server per search, and what reaches debug logs | Only page text of the pages read; logs carry hashes |
| Consent | Every send, message and post in a scripted run | Each shows the approval card first |
| The terms | A lawyer's written answer to the questions above | No answer that it breaches the terms, or written consent from the site |

**Pass:** every row. Then 4c may build the switch, the explanation and a search the person starts. A daily used watch in the background is a second step and needs its own week at that pace. **Fail:** any warning or block of the test account, more than 2 captchas, a wrong price, or a lawyer's no. Then the site stays as it is today: opened with the search ready, a shared listing checked, saved-search mails matched. The page records what failed and the date, so it is not tried again blind.

### What the person sees

| Moment | What shows |
|---|---|
| Before the first use | One explanation, once per site: "Caboose can search Kleinanzeigen for you in its own browser, signed in as you. You sign in yourself; Caboose never sees your password. Kleinanzeigen's terms forbid automated tools, and it can block your account. Caboose goes slowly, shows every step and asks before it sends anything. The pages it reads go to your server." **Sign in to Kleinanzeigen** and **Not now** |
| Connections | **Kleinanzeigen with your sign-in**, a switch, with "Signed in" or "Not signed in" and **Sign out**. Off removes the site from the agent's list; the cookies go with **Sign out** |
| A search | The task card: "Searching Kleinanzeigen as you, page 2 of 3", **Watch**, **Stop** |
| Results | Rows with "read in your session" and the time; the listing check on each |
| A captcha or a lapsed sign-in | The person's turn, with the site's page |
| Hidden | On the iPhone; in a build or on a server with no tool-capable model; before the person turned the switch on; and for every site until it passed the evaluation |

### Screen reader, largest text, light and dark

| Rule | How |
|---|---|
| Deal card | Read as one: "Tern NV2 2 TB, 84.90 euros with delivery at Pixelmarkt. The lowest Caboose has seen." |
| The chart | An image with its points as words; the facts below hold the same numbers |
| Listing check | Each line read with its level first: "Stop. The text asks for payment by PayPal Friends." |
| Largest text | Facts become label above value; buttons stack, each 48 dp or 44 pt; chips wrap |
| Colours | Theme colours only, measured. A verdict and a flag always have words; colour is never the only sign |

## Risks

| Risk | How it is handled |
|---|---|
| A wrong price told as a deal | Price read by code from the shop's structured data; the model never states a price; source and time on every number |
| Breaking a site's terms | A list of sites never read by code in the background (Kleinanzeigen, Amazon, Vinted, Facebook), robots rules for all others, one request a day, conditional requests, an honest User-Agent. The person's own session in the browser lane only after phase 4b and a lawyer's read |
| A person's marketplace account blocked | Phase 4b measures it on a test account first; one warning ends the evaluation. In 4c the explanation says it plainly before the first use |
| eBay access | Phase 4, with the person's own key. If personal keys do not get Browse in production, eBay stays a button that opens the search |
| Noise | Only on a verdict, once per price, one notice a day, watches that end |
| A scam slips through | The check states facts and levels, never "safe". The safe ways box is on every used listing |
| iPhone timing | Says when it last looked; alert mails as the fast path; no promise for flash deals |
| Fake discounts on the deal card itself | Never repeat a shop's percentage as a verdict; always the shop's 30-day price beside it |
| Too much from mail | Buy again asks before it keeps anything; newsletters only for kept items |

## Decisions

**18 December 2026: recommended answers accepted when the owner started the build.**

| Decided | As |
|---|---|
| Every row of [Decided](#decided) | Its recommended answer |
| Every row of [Decided on orders](#decided-on-orders) | Its recommended answer. Orders come before watches in phase 1 |
| What stays with the owner | The lawyer's written answer and the request to Kleinanzeigen for written consent, both before phase 4c. They cost money or speak in the owner's name |
| What is built first | [Phase 1 build](#phase-1-build), one worker per app |

## Phase 1 build

The frozen build spec for phase 1, written 18 December 2026. Two workers build it, one for Android and one for the iPhone, from `origin/main`. It covers only what is not built yet. The rest of this page holds where a rule here is silent; where the two differ, this section wins for phase 1. Every name, shop, carrier, product, price and address is invented.

### What phase 1 is

| In phase 1 | Phase 2 and later |
|---|---|
| **Your shopping** started by a tap; its page with **Deals**, **Orders** and **Watching** | **Buy again**, **Gift lists**, used and refurbished, eBay, a deal feed |
| An order page per order: the step with the shop's words, facts, carrier, **Track the parcel**, **I have it**, the last day to return | Model-written sentences on an order page, the invoice part, **Keep track of this** on an order, **Add to calendar**, **It did not come** |
| Orders from mail: **Find your orders** (60 days), new order mails on each mail look, carrier mails joined by parcel number | A receipt photo as an order, the folder tool's `add` for orders, two years back |
| **Keep this order in Your shopping?** under a chat answer that read an order mail | An order card in the chat with **Track the parcel** |
| Your turn: **Parcel from Voltwerk today**, **Last day to return**, **A deal** | **Ask Voltwerk about your order**, customs, pick up by, **Still want this?** after 6 months |
| **Add a watch** in the folder from a pasted link, read by code once a day with robots rules and a conditional request | A watch from the share sheet, from a chat ("watch this for me", needs a tool), from a product name, at several shops |
| The price, delivery and a stated earlier price read by code from the page's structured data | The model reading a page without structured data; the shop's stated 30-day lowest price, which pages print as words |
| Verdicts **Under your mark** and **The lowest Caboose has seen**, a red flag for a discount from a list price | **Cheaper per pair than last time**, alert mails matched to watches |
| One deal notice a day at most, never 22:00 to 7:00 | **Check this listing** |

Slices land in order. Each slice is whole on its own: tests, screens, docs. A worker short of time stops after a finished slice and says which.

### Slice 1: Your shopping, started by a tap

**What the person gets.** One shopping folder, started with one tap, that holds everything below and can be closed like any folder.

| Screen | Exact words and rules |
|---|---|
| New folder, step 1 | Under the three examples, one button **Your shopping**, with the note "Orders, deliveries and prices you watch". With Your shopping already there the button reads **Open Your shopping** and opens it. The tap makes the folder at once, named "Your shopping", state kept, with no step 2 or 3, and opens its page |
| Your shopping, top | The name, then one line about mail, only with a mailbox: "New order and shipping mails are read by your server until you close Your shopping." |
| Parts, in this order | **A deal came in today** (slice 6), **Orders** (slices 2 to 4), **Watching** (slice 5), then the folder's usual parts (Papers, Mails, Timeline). A part with nothing in it is left out, except as below |
| Empty, with a mailbox and a server | One card: "Find your orders in your mail?" **Find them** and **No**. Shown once; **No** never shows it again |
| Empty, without a mailbox | "Add a watch to hear when a price drops." and **Add a watch**. No Orders part, no word about mail |
| Library | One row "Your shopping", as any folder. Order pages are not rows of their own |
| Menu | Rename, **Close Your shopping**, Delete, as for any folder. Closing stops the mail reading for orders and the watch checks |

**Data, Android.** Room version 23, migration 22 to 23 in `app.caboose.shop.MIGRATION_22_23`. The 21 to 22 step belongs to the health build, see [Building beside health](#building-beside-health). No column is added to `folders`. All tables below are in this one migration; later slices only use them.

| Table | Columns |
|---|---|
| `shop_pages` | `folderId` INTEGER PRIMARY KEY NOT NULL, foreign key to `folders.id` ON DELETE CASCADE; `role` TEXT NOT NULL (`shopping` or `order`); `parentId` INTEGER NOT NULL (0 for `shopping`, the shopping folder for `order`); `number` TEXT NOT NULL (the order number, sign by sign); `shop` TEXT NOT NULL (the shop's sender domain); `findAsked` INTEGER NOT NULL (0 not yet, 1 yes, 2 no); `paused` INTEGER NOT NULL (Pause all watches); `receivedAt` INTEGER NOT NULL (I have it, 0 for not); `keepingAt` INTEGER NOT NULL (Keeping it, 0 for not); `foundAt` INTEGER NOT NULL (a new order from mail, for the "New" line, 0 once seen). Index on `parentId` |
| `shop_watches` | `id` INTEGER PRIMARY KEY AUTOINCREMENT; `folderId` INTEGER NOT NULL, foreign key to `folders.id` ON DELETE CASCADE; `url`, `host`, `title`, `currency` TEXT NOT NULL; `markCents` INTEGER NOT NULL (-1 for none); `state` TEXT NOT NULL (`on`, `stopped`, `bought`); `createdAt`, `checkedAt` INTEGER NOT NULL; `etag`, `modified` TEXT NOT NULL; `fault` TEXT NOT NULL (blank, `robots`, `noprice`, `answered`); `faultSince` INTEGER NOT NULL. Index on `folderId` |
| `shop_prices` | `id` INTEGER PRIMARY KEY AUTOINCREMENT; `watchId` INTEGER NOT NULL, foreign key to `shop_watches.id` ON DELETE CASCADE; `at`, `cents`, `deliveryCents` (-1 not stated), `listCents` (-1 none) INTEGER NOT NULL; `currency`, `source` (`page`, `same`, `person`) TEXT NOT NULL. Index on `watchId` |
| `shop_deals` | `id` INTEGER PRIMARY KEY AUTOINCREMENT; `watchId` INTEGER NOT NULL, foreign key to `shop_watches.id` ON DELETE CASCADE; `priceId`, `cents`, `at`, `toldAt`, `lookedAt`, `laterUntil` (epoch day, 0 none), `gone` INTEGER NOT NULL; `verdict` TEXT NOT NULL (`mark`, `lowest`). Index on `watchId` |
| `shop_robots` | `host` TEXT PRIMARY KEY NOT NULL; `status`, `at` INTEGER NOT NULL; `body` TEXT NOT NULL |

`MigrationTest` gets `theShopTablesAreTheOnesRoomExpects`, as for bills. The shopping rows join the locked backup beside folders, as one nullable field (`shop`) in `BackupCodec`, empty in an unlocked backup, as bills are.

**Data, iPhone.** SwiftData has no numbered steps: new `@Model` classes are a lightweight change. Add `ShopPage`, `ShopWatch` and `ShopDeal`, appended at the end of `Store.schema`. They hold the same fields as above, with folder ids as `UUID`; a watch keeps its prices as a JSON `Data` array (`priceData`), as `Folder` keeps its entries, and the robots cache lives in `UserDefaults` under `shop.robots.<host>`. They join the locked backup the way folders do.

**Hidden.** Nothing here needs a model. The **Find them** card needs a mailbox and a server whose model list is known to have a chat model; while the list has not loaded it shows.

### Slice 2: An order page, and orders from mail

**What the person gets.** Each order as its own page inside Your shopping, with where it stands and every fact from its mails, and the orders of the last 60 days found with one tap.

**The order page is a folder.** Each order is a `Folder` row (state kept) with a `shop_pages` row, role `order`, `parentId` the shopping folder, `number` the order number. The folder engine does the rest as for any folder: its key is the shop's sender and the order number, so the shop's later mails fit by number; the person's word wins; a later mail strikes an older value through. Its name is "<Shop>: <first item>", for example "Voltwerk: Halden Arc 7700 16 GB".

**Reading an order mail.** For an order page, the engine's reading request is replaced by one order reading, `OrderRead`, in `app.caboose.shop` and `Shop/OrderRead.swift`. It is a model request without tools, a fixed system text and the mail as data, like `FolderRead`. It answers JSON:

```json
{"kind": "order|payment|dispatch|carrier|return|refund|cancel|none",
 "order": "", "shop": "", "step": "ordered|paid|packed|carrier|out|delivered|failed|cancelled|return_sent|refunded|none",
 "words": "", "items": [{"name": "", "qty": 1, "amount": "549.00 EUR"}], "paid": {"amount": "", "method": ""},
 "expected": {"from": "", "to": ""}, "return": {"days": 0, "from": "delivery|order|", "none": false},
 "carrier": "", "parcel": "", "asks": "money|customs|card|address|signin|"}
```

The app keeps a field only when it can be checked against the mail: `order`, `parcel` and each amount must stand in the mail sign by sign (`FolderCheck.has`); `words` must be a quote found in the mail; a day must parse. Anything else is dropped. When the mail prints a status line, `OrderMail.of` (built for #26) gives the shop's words and they win over `words`. The address is `OrderMail.of(...).address`. Each kept field is a `FolderEntry` with its quote and the mail as source:

| Entry kind | Holds |
|---|---|
| `number`, label `order` / `tracking` / `address` | Order number; parcel number with `value` the number and `who` the carrier; the address as the mail writes it |
| `stage` | `value` the step key, `quote` the shop's own words |
| `item` | `words` the name, `value` the amount, `label` the quantity |
| `money`, label `paid` | Amount with delivery, and the method as the mail prints it, never more of a card number than it prints |
| `expect` | `value` the first day, `due` the last day |
| `returns` | `value` the days, `label` `delivery`, `order` or `none` |

A mail with `asks` set moves no step and makes no Your turn row: its entries get `doubt = NEW` and the page shows **New. Check it** in red words with "Your order with Voltwerk asks for nothing more. Check on Parcelway's own page." Its links are never buttons.

**The step.** A pure function `OrderStep.of(stages, receivedAt)`:

| Seen | Shown |
|---|---|
| Stages from mails, by mail time | The furthest of Ordered, Paid, Packed, With the carrier, Out for delivery, Delivered. A later mail with an earlier step joins the timeline only |
| `failed` | Shown as the mail says it, with its words, above the furthest step |
| `cancelled`, `return_sent`, `refunded` | **Cancelled**, **Return sent**, **Refunded 554.90 €, Voltwerk's mail of Thu 7 Jan**. These end the list |
| `receivedAt` set | **Received**, with its day and "You said you have it". It wins until **Not here yet** |
| `delivered` from a carrier mail, no `receivedAt` | **Delivered, Parcelway says** |

**The order part,** on top of the order's folder page, above the engine's Timeline, Papers and Mails. The engine's summary, numbers and people parts are not shown on an order page.

| Line | Example | Rule |
|---|---|---|
| Where it stands | "Packed at Voltwerk, not yet with Parcelway. Voltwerk expects delivery between Mon 21 and Wed 23 Dec." | Two sentences by the app from the entries, `OrderWords.of`. No model in phase 1 |
| The step | **Packed**, then "Packed and ready for dispatch" in quotes, then "Voltwerk's mail, Thu 17 Dec 14:02" and **Open the mail** | Newest mail that states a step |
| The steps | Ordered, Paid, Packed, With the carrier, Out for delivery, Delivered: reached ones with day and source, skipped ones "no mail about it", the rest one line "Next: ..." (`OrderStep.nextLine`). A row each that only said "not yet" repeated one fact four times (H4) | |
| Buttons | **Track the parcel** (only with a link, see below; "Track parcel 1 of 2" for several), **I have it** (until received) | |
| Shop | "Voltwerk, voltwerk.example" | The domain only when the mail came from the shop itself; "Not known" when no mail names the seller, never a payment service or an address |
| Order number | "VW-418833", tap copies | Only when a mail states an order or transaction number (`OrderRead.isId`) |
| Ordered | "Tue 15 Dec" | |
| Items | "Halden Arc 7700 16 GB graphics card", then "Quantity 1 · Price 549 €" | Name, then quantity and price apart, so a condition word, a count and a price never run together as "Neu, 1, 350 €" |
| Paid | "554.90 €, card ending 4417, Tue 15 Dec" | The total as the mail states it. "with delivery" is gone: a total with fees is not item plus delivery |
| Ships to | The address as written. The label is **Ships to** until a carrier's mail says delivered or the person taps **I have it**, then **Delivered to** | The #26 rule |
| Carrier | "Parcelway, parcel number PW 0148 2271 9935", tap copies | No carrier yet: "Voltwerk has not named a carrier yet" |
| Expected | "Mon 21 to Wed 23 Dec, Voltwerk's words" | None: "No delivery day given yet" |
| Return | "30 days from the day it arrives, Voltwerk's order mail", then "Return until Fri 22 Jan" with **Keeping it** | See slice 4 |
| A new order | "New: Voltwerk order, from a mail of 15 Dec" with **Not bought by me** | While `foundAt` is set and the page not yet opened |

Details are label and value. At the largest text the label stands above its value, the buttons stack, numbers wrap at any sign.

**The tracking link,** `TrackLink.of(mailLinks, senderDomains, carrier, parcel)`: first a link from a mail of this order whose host is, or is under, the sender domain of a mail of this order that passed the sender check (the shop's or the carrier's own), and that holds the parcel number or the order number, spaces taken out of both; else the `Tracking` table from #26 for the carrier and parcel number; else none, and no button. Never a shortened link or a third site. The model never writes a link.

**Find your orders.** **Find them** on the empty card, or once on the folder after the first kept order: "Find your other orders in your mail?" **Find them** and **No**.

| Step | Rule |
|---|---|
| Candidates | Mails of the last 60 days from the mailboxes, found with the folder engine's mail search. Search words only narrow what is read; `OrderRead`'s `kind` decides what is an order. At most 200 mails read |
| Groups | One order per group of `OrderGroup` (above). A carrier mail joins by order or parcel number (below) |
| Start card | "4 orders, 13 mails", counting the rows shown and their mails, a row per order (shop, first item, ordered day), each with a tick the person can change: the sure ones ticked, an order with no number, a mail with `asks` or a failed sender check unticked under "Not sure these are orders". The mail line of slice 1. **Keep these** and **Not now**. On **Keep these** the card gives way at once to "Keeping 2 orders" with its lamp, told to a screen reader, and then in the same place "2 orders kept", with **Undo** and **Done** on both phones |
| Kept | Each ticked order becomes an order page; a receipt "4 orders kept" with **Undo** |

**Carrier mails.** `OrderFit.carrier(mail, orders)`: a mail whose sender domain is a `Tracking` carrier host, or the domain of a carrier link an order's shop mail gave, joins the order whose parcel number stands in it sign by sign. It goes in with `byPerson = true` and `why = "parcel"`, so the engine's sender rule does not move it back; the person can still take it out. Any other carrier mail is left out and moves no step.

**Hidden.** No mailbox: no **Find them**, no mail line. No server: order pages read from the phone; new mails wait and the page shows "Mail checked today at 18:10", amber after a day, as every folder.

### Slice 3: New order mails, and keeping an order from a chat

**New mail.** After each pass of the folder mail look (`FolderWatch.pass` on Android, the same job on the iPhone), `ShopLook` runs once for an open Your shopping: the mails since its last look go through slice 2's candidate step. A mail with a known order number goes to that page (the engine already does this); a carrier mail joins by parcel number; a new order number from a shop makes a new order page by itself, with the "New" line and **Not bought by me**. **Not an order** removes the page with its entries and keeps a receipt with **Undo**. The shopping folder itself has no mail look of its own: `FolderWatch` skips a folder whose `shop_pages.role` is `shopping`.

**From a chat.** Under an answer whose turn opened a mail (`FolderOffer.seen`), the app reads the newest opened mail with `OrderRead`. When `kind` is not `none` and it has an order number from one shop, one line is drawn by the app in place of the usual folder offer:

| State | Line and buttons |
|---|---|
| Not kept | "Keep this order in Your shopping?" **Keep it** and **No**. Under it, only when Your shopping is not yet started, the mail line of slice 1 |
| Already kept | "In Your shopping" and **Open the order** |
| After **Keep it** | Your shopping is started when it is not there, the order page made from the mails of this chat with that number, a receipt "Kept in Your shopping" with **Undo** |

**No** hides the line for this chat. Nothing is added to the prompt: the line is the app's, under the answer, never sent to the model.

### Slice 4: Your turn and the last day to return

**What the person gets.** The day a parcel comes and the last day to send something back, in Your turn, so a return is never missed.

**The last day,** `ReturnDay.of(returns, arrived, region, today)`:

| Case | Last day and source |
|---|---|
| A `returns` entry with days from delivery, arrived known | Arrived plus the days. "Voltwerk's order mail" |
| From the order day | Ordered plus the days |
| Nothing stated, the phone's region in the EU, no `none` | 14 days counted from the day after it arrived. "The law, 14 days" |
| `none` | No day. "Voltwerk says it cannot be returned" |
| Arrived unknown | No day. "30 days from the day it arrives" or "14 days from the day it arrives, the law" |
| Outside the EU, or not known | No day, no line |

Arrived is the day of `receivedAt`, else the day of a carrier's delivered mail.

**Rows,** three new kinds in `ActionRules` on both apps, with cases added to `actions.json`:

| Kind | Title | When | Group | Buttons | Counted | Locked-phone words |
|---|---|---|---|---|---|---|
| `parcel_today` | "Parcel from Voltwerk today", with the carrier's window when a mail gives one | A mail names today as the delivery day, not received | **Today** | **I have it**, **Track** (with a link) | No, and no notice of its own | "A parcel today" |
| `return_day` | "Last day to return: Halden Arc 7700, Fri 22 Jan" | From three days before the last day until it, no **Keeping it** | By its day | **Keeping it**, **Return it** | Yes, in the morning notice | "A day to return something" |
| `deal` | "A deal: Tern NV2 2 TB" | Slice 6 | **Today** | **Look**, **Later** | Yes | "A deal from your watches" |

`parcel_today` is the first kind in Today that the count leaves out; the widget count follows the same rule. **Keeping it** sets `keepingAt` and ends the row for good, also from the order page. **Return it** opens the shop's return page when a mail of the order links one on the shop's domain, else a new chat with the order page attached and the words "Help me return this" in the composer, not sent.

### Slice 5: Watches

**What the person gets.** A price watched once a day on a shop page they chose, with the price Caboose saw each day.

**Add a watch,** on Your shopping, in **Watching** and on the empty card:

| Step | Words |
|---|---|
| The sheet | "Link to the product page" (a field), "Tell me when it costs" (a field, optional, in the phone's currency) with the note "Leave empty to hear when it is the lowest Caboose has seen". **Read the page** |
| Reading | "Reading the page..." The robots rules first, then the page, as below |
| Draft | "A watch", **Draft**. Title from the page. "Today: 104.90 € at bytehaus.example", "Delivery: 4.90 €" or "Delivery not stated on the page". "Tell me when: it costs 90 € or less with delivery" or "Tell me when: it is the lowest Caboose has seen". "Where Caboose looks: this page, once a day". "Until: you stop it". **Watch it** and **Cancel** |
| Robots forbid it | "Its site asks apps not to read it. Caboose cannot watch this page." Only **Close** |
| No price by code | "Caboose cannot read a price on this page yet." Only **Close** |
| Not a web page, or no answer | "Could not open this page." Only **Close** |

A watch is made only by **Watch it**. The first price is its first record row.

**The check,** `ShopCheck`, one job for all watches, never a Timetable run:

| Rule | Detail |
|---|---|
| When | Android: unique periodic work `shop-watch`, 24 hours, needs a network, first run at a random minute between 07:00 and 10:00. iPhone: a `BGAppRefreshTask` `is.roundhouse.caboose.shop`, added to `BGTaskSchedulerPermittedIdentifiers`, asked for the next morning after each run. Both: when Your shopping opens and a watch was last checked more than 12 hours ago |
| Who it says it is | The app's own agent (`Rh.agent` / `WebSearch.AGENT` on Android, `Web.appAgent` on the iPhone), never the browser-like one. Robots group token `Caboose` |
| Robots | `Robots.allows(body, status, path)`, RFC 9309: the group for `Caboose`, else `*`; the longest match wins, `Allow` wins a tie; `$` and `*` as the RFC says. A 4xx is allowed, a 5xx or no answer is "not now" and the watch is not read today. Cached a day per host |
| The request | `If-None-Match` with the kept ETag and `If-Modified-Since` with the kept date. A 304 adds a record row with `source = same` and the last price, and reads nothing. Redirects and the address check as `Web.page` does |
| The price | `PriceRead.of(html)` by code, no model: JSON-LD `Product` with `offers` (`Offer`, or `AggregateOffer` `lowPrice`), `price` and `priceCurrency`; `shippingDetails.shippingRate.value` for delivery; a `priceSpecification` of type `ListPrice` or `StrikethroughPrice` as `listCents`; else microdata `itemprop="price"` with `content`. Several products on the page: the one whose `url` or `@id` is the page, else none |
| Faults | No price: `fault = noprice`, the watch shows "Could not find the price on this page since Tue 22 Dec" in amber, the last price kept. Robots: "Its site asks apps not to read it. Not checked." An answer of 4xx or 5xx: "The shop's page did not answer since Tue 22 Dec", amber. A fault clears on the next good read |
| Kept | The rule, each price with its time and source, ETag and date. Nothing else from the page |

**Watching,** on Your shopping: a row per watch that is on: the title, "84.90 € now. You said 90 €" or "84.90 € now", "Checked 07:15" or the fault line. A tap opens the watch's card (slice 6's deal card without a verdict line when there is none). Menu and long press: **Stop watching**. Under the list **Pause all watches**, which sets `paused`, and then reads **Watch again**. A stopped watch leaves the list and keeps its record.

**The shop on an order row, and Watching with no watch.** The shop is the one the decision model names in `shop` of the order question. A mail from a payment service names the shop that was paid, or no shop: the sender's name or domain never stands in for it, and no address is ever shown. With no shop the row says how it was paid ("Paid with PayPal", from `paid_with`, the payment service the model names) or only the step. The return line then says "The mail says it cannot be returned" instead of naming a shop. With no watch, **Watching** is hidden and started from **Add** in the bar (approved 30 December 2026).

**Bought it,** on a watch's card: sets the watch `bought`, keeps its record, and makes an order page with the person as source: "You said you bought it at bytehaus.example for 84.90 €." A later order mail with that shop fills the rest by slice 3; a differing value asks **Keep mine** or **Take theirs**, as every folder.

**Hidden.** A watch needs no model and no mailbox, so **Add a watch** shows without either. Without a network the check waits for one.

### Slice 6: The verdict and the one notice a day

**What the person gets.** Word of a real deal, judged by facts, at most once a day.

**The verdict,** `Verdict.of(record, mark, now)`, the newest price against the rest of the record:

| Verdict | When | Words |
|---|---|---|
| `mark` | The price with delivery at or under the mark. Delivery not stated: the price alone | "Under your 90 €." and, without delivery, "Delivery not stated on the page." |
| `lowest` | No mark hit, at least 7 days of record, and lower than every earlier price | "The lowest Caboose has seen since it began watching on Thu 3 Dec." |
| none | Fewer than 7 days and no mark hit, or not lower | Price and source only |
| Red flag, never a deal | A `listCents` on the page | "The discount is from a list price, not from an earlier price at this shop." When Caboose's record holds a price at or under today's: "Not lower than before. Caboose saw 239 € here on Sat 28 Nov." |

A verdict makes a `shop_deals` row only when that watch never had a deal at that price; the same price is never told twice. The deal is `gone` when the next check finds the price higher.

**The deal card,** opened from **Look**, the notice, a deal row or a watch:

| Line | Example |
|---|---|
| Price | "84.90 €", "with delivery, Pixelmarkt" |
| Verdict | As above, in words, never "great deal" |
| History | Chart of the record, a line from Caboose's checks, as the existing line chart. Read as its points in words for the screen reader |
| Checked | "pixelmarkt.example, 07:15" |
| Buttons | **Open the shop**, **Bought it**, **Keep watching**, **Stop watching** |

**Open the shop** opens the page in the person's browser. Nothing is put in a basket. **Keep watching** closes the card and sets `lookedAt`.

**The notice,** `DealNotice.plan(deals, lastNoticeDay, now)`:

| Rule | Detail |
|---|---|
| How many | At most one a day for all watches, kept as `shop.noticeDay` in `Prefs` / `UserDefaults` |
| Words | "A deal from your watches" for one, "2 deals from your watches" for more; the body names the first product. Locked phone: "A deal from your watches", no product, in the same way as the morning notice |
| When | At once, unless between 22:00 and 7:00, then at 7:00 |
| Where | A channel "Deals from your watches" on Android. Notices off: the deal waits in Your turn and in the folder |
| Tap | Opens Your shopping at the deal |

### Tools and the prompt

Phase 1 changes no system prompt, no tool and no tool description. `OrderRead` is a separate request with its own fixed system text, the mail as data, and no tools, as `FolderRead`. The keep line is drawn by the app under an answer and never sent to the model. A chat about an order sees the order page only through what the existing folder tool returns, as a tool result at the tail. Nothing with a date or a changing list is added anywhere before the newest user message.

### What asks first

| Act | Asks |
|---|---|
| Start Your shopping, keep an order, **Keep these**, **I have it**, **Keeping it**, **Not bought by me**, **Bought it**, **Stop watching**, **Pause all watches** | No: changes to Caboose's own pages. A receipt with **Undo** where something is added or taken out |
| Read order mails from now on | Once, by the mail line on the start, the empty card or the keep line |
| A watch reading a shop's page each day | **Watch it** on the draft is the person's yes |
| **Track the parcel**, **Open the shop**, **Open the mail**, **Return it** | The person's own tap opens a link or a chat. Nothing is sent |
| A deal notice | The phone's notification permission, as for every notice |

Nothing in phase 1 sends a message, pays, or changes a connected service, so no approval card is new.

### Tests that must fail first

Shared vectors in `android/app/src/test/resources/shopping.json`, read by `ShopTest` on Android (`javaClass.getResource("/shopping.json")`) and `ShopTests` on the iPhone (`vectors("shopping")`, which finds the file because `ios/project.yml` bundles that folder into the test target). **The vectors are given with this spec and frozen**: both workers use them as they are, and a change is a commit of its own that says why. Each section's `about` line names the function and its rules. All invented: shops on `.example` domains, carriers from the #26 table or on `.example` domains. Each case has `name` and its inputs and expected outputs.

| Section | Covers |
|---|---|
| `orderReads` | A mail text and a model answer to the accepted entries: an order number not in the mail dropped, a quote not in the mail dropped, `asks` gives `NEW` and no `stage`, a status line wins |
| `steps` | Stages and `receivedAt` to the shown step: no going back, failed shown, received wins, a carrier's delivered |
| `words` | Entries to the two sentences |
| `track` | Links, sender domains, carrier and parcel to the button URL or none: own domain, `Tracking` table, a shortened link refused, a third site refused |
| `carrier` | Sender, text and orders' parcel numbers to the order or none |
| `returns` | Entries, arrived, region and today to the last day and its source, or none |
| `robots` | Body, status and path to allowed, refused or not now, after RFC 9309 |
| `offers` | Small invented HTML to cents, currency, delivery and list price, or none: JSON-LD, `AggregateOffer`, microdata, several products, none |
| `verdicts` | A record and a mark to the verdict and its words, the red flag, never twice the same price |
| `notices` | Deals, the last notice day and now to send now, hold until 07:00, or not today |

`actions.json` has a new array `shopBoardCases`, in the shape of `boardCases`, for `parcel_today` (in Today, not counted), `return_day` and `deal`, with `shopButtons` and `shopLocked` beside it for their buttons and locked-phone words. A new array keeps the other app's existing test untouched while only one side is built. Also, on Android with `app.caboose.MockWebServer`, on the iPhone with its URL protocol stub: a second check sends `If-None-Match` and a 304 adds a `same` row without reading; robots is fetched once a day per host; a 503 robots means not now. No test reaches the real web. One Compose test and one iPhone UI test: tap **Your shopping** on step 1 and see the page; open the seeded order page and see **Track the parcel** and **I have it** at the largest text size.

Each test is seen failing before the code that makes it pass, and once more by breaking the code on purpose.

### Debug seeds

| Android extra `seed_shop` / iPhone `CABOOSE_SEED_SHOP` | Seeds and opens |
|---|---|
| `start` | New folder, step 1, with **Your shopping** |
| `empty` | Your shopping, empty, a mailbox and a server, the **Find them** card |
| `find` | The start card "3 orders, 9 mails" |
| `folder` | Your shopping with a deal today, three orders and two watches |
| `order` | The Voltwerk order page: Halden Arc 7700 16 GB, packed, Parcelway PW 0148 2271 9935 with a tracking link on `parcelway.example`, expected Mon 21 to Wed 23 Dec |
| `delivered` | A Fjellbrook order of merino socks, delivered, "Return until" three days ahead |
| `chat` | A chat answer about the Voltwerk order with **Keep this order in Your shopping?** |
| `draft` | **Add a watch** with the draft for "Tern NV2 2 TB" at bytehaus.example, 104.90 € |
| `deal` | The deal card for Tern NV2 2 TB, 84.90 € with delivery at Pixelmarkt, 15 days of record |
| `turn` | Your turn with the three new rows |

The look is set with `seed_shop_theme` / `CABOOSE_SEED_THEME` (`light` or `dark`). Both go into `docs/reference/debug-flags.md`. Seeds are debug only; the release build carries a stub, as for the order seed.

### Acceptance screenshots

Every seed above, each in light and dark, at the normal and the largest text size, plus the deal notice on a locked phone (`deal`, Android only, the notice shade). At the largest size nothing is cut, labels stand above values, buttons stack and are 48 dp or 44 pt high, and text stands on solid theme surfaces.

### Docs

`docs/usage/` gets a page "Your shopping" (orders, tracking, returns, watches, the notice, what is never done), listed in its index. The worker who lands first writes it; the second adds its app's differences. Each worker adds a log entry under `docs/logs/2026-12/`.

### Building beside health

The health folder ([A folder for your health](health-folder.md)) is built at the same time, in other worktrees.

| Shared | Rule |
|---|---|
| Room versions on Android | Main is at 21. Health takes 21 to 22 (version 22). Shopping takes 22 to 23 (version 23). Until health has landed, the shopping branch carries a `Migration(21, 22)` that runs nothing, with a comment that it holds the number for health, so its own build and tests run. Health lands first; on rebase the stand-in is dropped for health's. If shopping is ready first, it waits, or the lead renumbers before landing. Never two branches on main with the same number |
| The folder kind | Shopping adds no column to `folders` and does not read a kind column. Its pages are known by `shop_pages`. A kind column that health adds is not used by shopping in phase 1 |
| New folder, step 1 | Shopping adds one button under the examples. With **Your health** there, **Your shopping** comes after it |
| The iPhone store | Shopping appends its classes at the end of `Store.schema`; on a conflict both stay |
| Other shared files | Each with the smallest hook: `Db.kt` (entities, version, migration lines), the Library folder list (order pages left out), the folder page (the shop and order parts on top), the folder reading (`OrderRead` for an order page), `FolderWatch` (skip the shopping folder, run `ShopLook`), the backup codec (one field), `ActionRules` and `actions.json` (three kinds), `docs/reference/debug-flags.md` (rows). New code lives in `app.caboose.shop` and `ios/Caboose/Shop/` |

## Remaining build

The frozen build spec for everything of this page that phase 1 left out, written 19 December 2026 from the code as it landed. It is cut into rounds; each round is built by one worker per phone, from `origin/main`, in a few hours, and lands before the next one starts. Inside a round, slices land in order and each one is whole: tests, screens, docs. A worker short of time stops after a finished slice and says which. [Phase 1 build](#phase-1-build) and the rest of this page hold where a rule here is silent; where they differ, this section wins. Every name, shop, carrier, product, price and address is invented.

**Not built here.** Phase 4b and 4c, Kleinanzeigen in the person's own session, stay with the owner: they need a lawyer's written answer and a request to Kleinanzeigen in the owner's name. Nothing here costs money, writes to a marketplace, or takes money from a shop.

### The rounds

| Round | What the person gets | Needs |
|---|---|---|
| 1a: Orders, the rest | Sentences by the model on an order page, the invoice, **Add to calendar**, **Keep track of this**, **It did not come**, **Ask Voltwerk about your order**, customs, pick up by, the order card in the chat with **Track the parcel**, a receipt photo as an order, the `folder` tool's `add` for orders, orders from two years back | Phase 1 |
| 1b: Watches, the rest | A watch from the share sheet, from a chat ("watch this for me"), from a product name, at several shops; **Still want this?**; the model reading a page without structured data; the shop's stated 30-day lowest price; **Cheaper per pair than last time**; alert mails matched to watches; **Check this listing** | Phase 1. Independent of 1a, except that one migration step follows the other |
| 2: Gifts | Gift lists and occasions: the `gifts` offer, birthday and Christmas steps in Your turn, gift ideas in a chat, an idea kept and watched | 1b (the `shop` tool, the watch draft) |
| 3: Buy again | Things bought again found in the order pages, asked once, kept; deals from the brand's newsletters priced per piece | 1a (two years back), 1b (per piece, the alert reading) |
| 4: Used and refurbished | A used search near a postcode by web search, refurbished shops by web search, open-box stock, a deal feed for chosen words, eBay with the person's own developer key under Connections, Kleinanzeigen as an **Open in Kleinanzeigen** card, a used watch | 1b, 2 (the postcode in Settings) |

### For every round

| Rule | Detail |
|---|---|
| Room versions on Android | Main is at 24 today. Each round adds one migration step, its statements in a list named by content in `app.caboose.shop` (`MIGRATION_SHOP_1A`, `MIGRATION_SHOP_1B`, `MIGRATION_SHOP_GIFTS`, `MIGRATION_SHOP_AGAIN`, `MIGRATION_SHOP_USED`), as `MIGRATION_BILLS` is, and wired in `data/Db.kt` to the next free number when it lands: on today's main 24 to 25 for round 1a. A branch that finds the number taken on rebase renumbers before landing, as [Building beside health](#building-beside-health) says. Never two branches on main with the same number. Every new column is `NOT NULL` with a `DEFAULT`, so old rows need no work. `MigrationTest` checks each step, as `theShopTablesAreTheOnesRoomExpects` does |
| The iPhone store | A new field on `ShopPage` or `ShopWatch` has a default, which SwiftData takes as a lightweight change. A new field of the `ShopPrice` struct decodes with `decodeIfPresent` and a default, so the `priceData` already kept still reads. A new `@Model` class is appended at the end of `Store.schema` (`Data/Store.swift`) |
| Backup | New tables join `ShopCopy` (Android `shop/Shop.kt`, iPhone `Shop/ShopCopy.swift`) and with it the locked backup, empty in an unlocked one, as phase 1 does. A backup from before a round restores with the new lists empty |
| Where code lives | `app.caboose.shop` and `ios/Caboose/Shop/`. Shared files get the smallest hook, as in phase 1 |
| Reading by a model | Each new read (`PageRead`, `AlertRead`, `ListingRead`, `ReceiptRead`, `NewsRead`) is a request of its own with a fixed system text, the mail, page or paper as data inside its markers, and no tools, as `OrderRead` is. It runs on the model for short jobs that `OrderRead` uses. A value is kept only when it stands in the source sign by sign (`FolderCheck.has`, `FolderCheck.find`); a day only when it parses. The model never writes a price, a link or a day that the source does not hold |
| Matching by meaning | Where two names have to be the same product, the decision model is asked, with a score and a threshold, the way `Sensor` asks it (`agent/Sensor.kt`, `Agent/Sensor.swift`). Without it, only names equal after case and spaces count. A match changes nothing by itself: it asks the person, or a code rule (a link, an order number, a parcel number) decides |
| The prompt prefix | No round changes the system prompt. The one new tool, `shop`, has a fixed text that names no product, shop or day, see [The shop tool](#the-shop-tool). Cards and lines under an answer are drawn by the app and never sent to the model. What a chat needs to know about an order, a watch or a gift comes as a tool result, or at the tail of the newest user message |
| What asks first | Changes to Caboose's own pages do not ask and leave a receipt with **Undo** where something is added or taken out. A message to anyone is a draft the person sends from their own mail app, or the existing `email_draft` and `email_send` with their approval card. The phone's calendar asks as the calendar does. Nothing pays, bids, signs in or writes to a seller |
| Plain words | Each label is what the person gets. The exact words in the tables are frozen; a worker who must change one says why in the commit |
| Screen reader, largest text, light and dark | As phase 1: a row is read as one sentence; levels and steps always have words; at the largest text the label stands above its value, buttons stack at 48 dp or 44 pt, numbers wrap at any sign, nothing is cut; theme colours on solid surfaces, measured contrast |
| Tests | Shared vectors in `android/app/src/test/resources/shopping.json`, new sections per round, read by `ShopTest` and `ShopTests`. The round's first commit adds its sections, frozen; both workers use them as they are, and a change is a commit of its own that says why. Each test is seen failing before the code that makes it pass, and once more by breaking the code on purpose. No test reaches the real web or a real mailbox |
| Debug seeds | New values of `seed_shop` / `CABOOSE_SEED_SHOP`, added to `docs/reference/debug-flags.md`. Debug only; the release build carries the stub |
| Screenshots | Every new seed, light and dark, at the normal and the largest text size |
| Docs | Each round updates the usage page "Your shopping" in `docs/usage/` and adds a log entry under `docs/logs/` |

### The shop tool

One new built-in tool, added in round 1b and grown by one action in rounds 2 and 4. It is how a chat starts a watch, checks a listing, shows gift ideas and runs a used search. It never buys, pays, keeps or sends anything: each action ends in a card the app draws under the answer, and only the person's tap on the card changes anything.

| Part | Rule |
|---|---|
| Name and label | `shop`, label "Help with shopping" (`agent/ToolNames.kt`; `label:` on the iPhone) |
| Where it is listed | At the end of `Builtins.all` in `agent/Tools.kt` and at the end of `Tools.all` in `Agent/Tools.swift`, whose comment says a new tool goes at the end. Group "Cards, documents and parts" (`agent/ToolGroups.kt`, `App/SelfHelpDesk.swift`). A card tool in `Caps.cardTools` and its iPhone twin. Kept in the chat (`agent/KeptTurn.kt`, `Data/Kept.swift` `whole`): its results are public pages and the person's own lists. Attended only: a Timetable run does not get it (`surfaces/RunTools.kt`, `Timetable/RunTools.swift`). Every list a test checks for being complete (`KeepRules`, `Parts.kt`, `Agent/Sub.swift`) names it |
| How a chat gets it | As every built-in: in the base set on a large window, else added by the decision model, the word rules (`agent/Plan.kt`: watch, price, deal, listing, gift, used, refurbished, and their German words) or `more_tools`. The chat's tool set only grows, in registry order. Nothing filters it per turn |
| Risk and level | Reads only, level **auto** by default, switchable as any tool. It makes drafts and cards; the person's tap does the rest |
| Description, round 1b | "Shopping help. watch: draft a price watch for one product from its page link or its name; the app shows the draft and the user starts it with a tap. check: check a listing link from a marketplace or a shop for warning signs; the app shows the facts as a card. Never use it to buy, pay or write to a seller." |
| Description, round 2 | Round 1b's text, with before its last sentence: "ideas: show gift ideas for one person as a card, each with a price range and maybe a link; the user keeps the ones they like." |
| Description, round 4 | Round 2's text, with before its last sentence: "used: search used, refurbished or open-box offers near the user's postcode and show them as a card." |
| Schema | `action` (enum `watch`, `check`, then `ideas`, then `used`); `link`; `name` (a product name, for watch or used); `mark` ("The price the user named, like 90 EUR"); round 2 adds `for` (who the gift is for, as the user said it) and `ideas` (an array of `{idea, price, link}`, price and link optional); round 4 adds `kind` (enum `used`, `refurbished`, `openbox`) |
| Results | Short and fixed in form, at the tail as every tool result: "A draft watch for Tern NV2 2 TB at bytehaus.example, 104.90 € today, is shown to the user. Nothing is watched until they tap Watch it." Faults are plain: "Its site asks apps not to read it.", "No web search is set up, so a watch needs the product's link. Ask the user for it." |

The description changes only with an app version, never with what the person has, so within a chat the tool block stays the same byte for byte. The `ToolRegistry.spec` tiers trim it as any other.

### Round 1a: Orders, the rest

#### Data, round 1a

| Phone | Change |
|---|---|
| Android | `MIGRATION_SHOP_1A`: `shop_pages` gets `trackId` INTEGER NOT NULL DEFAULT 0 (the Library folder made by **Keep track of this**), `missingAt` INTEGER NOT NULL DEFAULT 0 (**It did not come**), `lateAt` INTEGER NOT NULL DEFAULT 0 (the person wrote to the shop about a late order, or said **Not now**). New entry kinds need no column: `act` (a carrier asks the person to do something, `value` `customs`, `pickup` or `sign`, `due` the day, `quote` the mail's words) and `invoice` (`value` the link, `label` `pdf` or `link`) |
| iPhone | `ShopPage` gets `trackId: UUID?`, `missingAt: Date?`, `lateAt: Date?`. The entry kinds as on Android |

#### Slice 1a.1: More on an order page

**What the person gets.** The two sentences written for the order as for any folder, the invoice, the delivery day in the calendar, and a folder of its own when an order turns into trouble.

| Part | Rule and words |
|---|---|
| Where it stands | `OrderWords.of` writes them from the entries, as in phase 1: "Paid on Mon 14 Dec. Waiting for Marktfeld to send it." The engine's `Folder.said` is not shown on an order page: the facts of an order are few and known, and a model's sentences there spoke in the wrong voice and against the step ("you may be in touch as the seller completes it. No money or return has happened yet." under **Paid**). The step line, the steps and the facts stay drawn by the app |
| Invoice | A PDF attached to an order mail whose name or first page says invoice, Rechnung or receipt goes in as a paper, as the engine adds mail papers, and shows under **Invoice** with **Open**. Else, when `OrderRead`'s new field `invoice` gives a link that stands in the mail and whose host is, or is under, the shop's sender domain: "Voltwerk keeps the invoice in your account" with **Open Voltwerk's order page**. Any other link is never a button |
| `OrderRead` | Gains `"invoice": {"link": ""}` and `"act": {"what": "customs|pickup|sign|", "by": "", "words": ""}` in its answer. The phase 1 fields keep their meaning |
| Add to calendar | A text button beside **Expected**, only when the expected day is known, not received, and the phone can write a calendar (`CalendarRead.canWrite`; `calendarWrite` on the iPhone). It opens the calendar sheet that folders use (`ReceiptActions` in `ui/FolderCard.kt`, `TripCalendar` in `UI/FolderCard.swift`) with an all-day event "Parcel from Voltwerk" on the first expected day, and asks as the calendar always does |
| Keep track of this | In the order page's menu. Makes a Library folder from the order's mails with the engine's start from a mail (`FolderDesk.keepTrack` and `FolderWork.from` on both phones), then adds the order's other mails and papers as the `folder` tool's `add` does. Its name is the order page's name. The order page gets `trackId` and one line on top: "Kept as its own folder too: Voltwerk: Halden Arc 7700 16 GB" with **Open the folder**. The menu item then reads **Open its folder**. The order page stays; both read the same new mails |

| Add tracking | With no parcel number, not received and not a receipt, **Add tracking** stands left of **I have it**. Its sheet takes a parcel number and a carrier from the `Tracking` table, or **Not sure**. `Tracking.guess` picks the carrier when the number without spaces fits one carrier's format only, and says "from the number's format"; else the person picks. **Save** keeps a `number` entry labelled `tracking` as the person's own (`OrderParcel.set`), and **Track the parcel** follows the rules of [The tracking link](#the-tracking-link) with the carrier table. **Change tracking** in the menu opens it again with **Remove tracking**. A mail-read parcel number is not changed here |
| Tracking from a chat | The `shop` tool's `track` (order, parcel, carrier, link, remove) goes through `OrderParcel` as the sheet does. The parcel number must stand in the person's own messages. A shared link is kept only when it is on a carrier's own domain and holds the number. The result says what was set or why nothing was, so an answer cannot claim a change the tool did not make. The folder tool's `note` says that it sets no parcel number, and the decision model leaves out of a note a sentence that asks the assistant to do something (`FolderRead.REQUEST`), so "can you update my shopping folder" is never a step in Your turn |

**Hidden.** **Add to calendar** without calendar write access. **Keep track of this** without a mailbox, since a folder of one order needs its mails.

#### Slice 1a.2: When a parcel needs the person

**What the person gets.** A step in Your turn when a parcel is late, never came, or the carrier asks for something, with a mail to the shop ready to send from their own mail app.

| Kind in `ActionRules` | Title | When | Group | Buttons | Counted | Locked-phone words |
|---|---|---|---|---|---|---|
| `order_late` | "Ask Voltwerk about your order" | The day after the last expected day passed with no mail moving the step, not received, `lateAt` 0 | **Today**, then **Overdue** | **Write the mail**, **Later** | Yes | "An order to ask about" |
| `order_missing` | "Tell Voltwerk it did not come" | `missingAt` set, until a later mail or **Done** | **Today** | **Write the mail**, **Done** | Yes | "An order to ask about" |
| `carrier_asks` | "Parcelway asks for customs", "Pick up at the parcel shop by Wed 23 Dec", "Sign for it" | An `act` entry from a carrier mail that passed the sender check and holds a kept parcel number sign by sign | By its `due` day, else **Today** | **Track**, **Done** | Yes, in the morning notice | "A parcel needs you" |

Cases go into a new array `shopTurnCases` in `actions.json`, with `shopTurnButtons` and `shopTurnLocked` beside it, in the shape of phase 1's `shopBoardCases`.

**The order page.** Under the step, once the expected day passed with no mail: "Voltwerk expected it by Wed 23 Dec. No mail since." In the menu, **It did not come**: sets `missingAt`, keeps the step as the mails say, and adds "You said it did not come, Thu 24 Dec" to the timeline. **I have it** later clears it.

**Customs and strangers.** Phase 1 marks every mail with `asks` as **New. Check it**. Now one case is let through: `asks` is `customs` and the mail is from a carrier whose sender check passed and holds the parcel number of a kept order. Then it is an `act` entry and a `carrier_asks` row. Every other mail with `asks` stays **New. Check it**, moves no step and makes no row. **Track** opens the tracking link of phase 1; the mail's own link is never a button. Caboose never pays.

**Write the mail,** `OrderMailDraft.of(order, kind)`, by code, no model:

| Part | Rule |
|---|---|
| To | The Reply-To of the newest mail from the shop on the order, else its sender. A sender whose local part is noreply, no-reply, donotreply or similar is not used: the draft opens with no address and the line "Voltwerk's mail came from an address that takes no replies. Add the shop's address." |
| Subject | "Order VW-418833" |
| Body, late | "Hello, my order VW-418833 of Tue 15 Dec has not arrived. You expected delivery between Mon 21 and Wed 23 Dec. Parcelway parcel number PW 0148 2271 9935. Please tell me where it is. Thank you." Lines with no fact are left out |
| Body, missing | The same, with "Parcelway says it was delivered on Tue 22 Dec, but I did not receive it." when a carrier said delivered |
| How | Opens the person's mail app on the draft (`ACTION_SENDTO` with a `mailto:` on Android, the mail compose sheet on the iPhone). Caboose sends nothing. Opening it sets `lateAt` for `order_late` |

**Hidden.** No mailbox: no `order_late`, since no mail can move the step. Without a mail app the button reads **Copy the mail** and copies subject and body.

#### Slice 1a.3: More ways in for orders

**What the person gets.** The order shown as a card in the chat that asked about it, receipts from a shop kept as orders, an order put in by asking, and orders found as far back as two years.

| Way in | Rule and words |
|---|---|
| The order card in a chat | Under an answer whose turn opened an order mail, above phase 1's keep line, the app draws the order card from `OrderRead` and the mails of this chat: the shop, the first item, the step in the app's words with the shop's words, the parcel number with copy, and **Track the parcel** when `TrackLink.of` gives a link. Kept already: **Open the order** beside it. The card is never sent to the model |
| A receipt | Your shopping's **Add** has **Receipt or invoice**: a photo or a PDF, taken in as a paper as the folder engine does (`FolderWork.addPaper` on both phones). `ReceiptRead` reads it: `{"shop": "", "day": "", "items": [{"name": "", "qty": 1, "amount": ""}], "total": "", "method": ""}`, each value checked against the paper's words. It makes an order page with no delivery parts: no Ships to, no carrier, no delivery row. Its step is **Received** on the receipt's day, its source "Your receipt". The return rule of phase 1 does not apply to a purchase in a shop; the page says "Bought in the shop: the shop's own return rules". A receipt with **Undo** |
| The `folder` tool's `add` | When `add` names Your shopping, or no folder and the mails it adds read as an order, each mail goes through `OrderRead` and joins the order page with the same shop sender and order number, or makes a new one, with a receipt "Kept in Your shopping: Voltwerk order" and **Undo**. Its result to the model names the order page as any folder result does. The tool's text does not change |
| Two years back | At the end of **All orders**: **Look further back** with the note "Orders from the last two years". It runs phase 1's find with 730 days and at most 600 mails read, and shows the same start card. Shown once the 60-day find has run or was declined. It also serves round 3 |

**Hidden.** **A receipt** where the server has no model that reads pictures, the same rule the folder's photo add uses; a PDF with text still works. **Look further back** without a mailbox.

#### Tests, round 1a

New sections of `shopping.json`: `orderReads2` (an invoice link on the shop's domain kept, on a third site dropped; an `act` with a day kept; customs from a checked carrier with a matching parcel becomes `act`, from anyone else `NEW`), `mailDrafts` (order facts and kind to address, subject and body; a no-reply sender gives no address), `receipts` (paper words and an answer to the accepted fields), `lates` (expected days, stages, received, `lateAt` and today to `order_late` or none). `actions.json` gains `shopTurnCases`. One Compose test and one iPhone UI test: the seeded late order shows **Ask Voltwerk about your order** in Your turn and **Write the mail** at the largest text size.

#### Debug seeds, round 1a

| Value | Seeds and opens |
|---|---|
| `order_more` | The Voltwerk order page with sentences by the model, an invoice PDF, **Add to calendar** and the "Kept as its own folder too" line |
| `late` | Your turn with `order_late`, `order_missing` and a customs row |
| `chat_card` | A chat answer about the Voltwerk order with the order card and **Track the parcel** |
| `receipt` | An order page from a receipt photo of a shop called Kornhaus |

### Round 1b: Watches, the rest

#### Data, round 1b

| Phone | Change |
|---|---|
| Android | `MIGRATION_SHOP_1B`. `shop_watches` gets `groupId` INTEGER NOT NULL DEFAULT 0 (the watches of one product at several shops share the `id` of the first, 0 for one shop), `stillAt` INTEGER NOT NULL DEFAULT 0 (when **Still want this?** was answered), `orderId` INTEGER NOT NULL DEFAULT 0 (the order page it was bought on last), `pieces` INTEGER NOT NULL DEFAULT 1, `unit` TEXT NOT NULL DEFAULT '' (pair, piece, pack, as the page or mail writes it). `shop_prices` gets `stated30Cents` INTEGER NOT NULL DEFAULT -1 and `ref` TEXT NOT NULL DEFAULT '' (the alert mail's key); `source` takes two new values, `model` and `mail`. `shop_deals.verdict` takes `piece`. A new table `shop_alerts`: `id` INTEGER PRIMARY KEY AUTOINCREMENT; `watchId` INTEGER NOT NULL (0 while unmatched); `mailKey`, `sender`, `title`, `currency`, `state` (`asked`, `yes`, `no`) TEXT NOT NULL; `cents`, `at` INTEGER NOT NULL. Index on `watchId`. `ShopWatch.fault` takes `server` |
| iPhone | The same fields on `ShopWatch` (`groupId: UUID?`, `stillAt: Date?`, `orderId: UUID?`, `pieces = 1`, `unit = ""`) and on the `ShopPrice` struct (`stated30Cents = -1`, `ref = ""`). A new `@Model` `ShopAlert` with the fields above |

#### Slice 1b.1: Watches from more places

**What the person gets.** A watch started from any app's share button, from a sentence in a chat, from a product's name, and at several shops at once.

| From | Rule and words |
|---|---|
| The share sheet | When the shared text holds exactly one web link, the chat opens with the draft as today (`ShareActivity` and `Handoff.start` on Android; `Share/ShareController.swift`, `Inbox` and `Router.receive` on the iPhone), and the app draws one row above the composer: **Watch its price** and **Check this listing**. **Watch its price** opens phase 1's **Add a watch** sheet with the link in it, and needs no server. **Check this listing** sends "Check this listing: " and the link as the person's message, so the `shop` tool's `check` runs (slice 1b.4). The row leaves once either is tapped or the person types |
| A chat | The `shop` tool's `watch`, with a link or a name. The app reads as **Add a watch** does and draws the draft card under the answer, phase 1's draft with **Watch it** and **Cancel**. A chat with no Your shopping yet starts it on **Watch it** |
| A product name | On the sheet the field reads "Link or product name". A name runs the web search the chat uses (`WebSearch.hits` on Android, `app.find` on the iPhone), takes the first 8 result links whose host is not on the closed list (below), and reads each as a watch reads, with robots rules, at most 5 pages. The draft lists each shop that gave a price: "104.90 € at bytehaus.example", "99.00 € at pixelmarkt.example, delivery not stated", each with a tick, the cheapest with delivery ticked. Shops with no price read are not listed. The words: "Caboose found 3 shops with a price for Tern NV2 2 TB. Untick any that is not the same product." |
| Several shops | **Watch it** makes one `shop_watches` row per ticked shop, all with the first row's `id` as `groupId`. **Watching** shows one row per group: the title, "84.90 € at Pixelmarkt now, 3 shops", the mark. The card lists each shop with its price and check time. **Add a shop** on the card takes another link for the same group |
| The closed list | In code, the hosts whose terms forbid reading by apps: Kleinanzeigen, Amazon, Vinted, Facebook. A link to one of them is never read by a watch: "Its site asks apps not to read it. Caboose cannot watch this page." |

**Still want this?** A row `watch_still` in Your turn, "Still want Tern NV2 2 TB?", when a group is 6 months old, or 3 months passed with no deal, and `stillAt` is 0 or older than that span. Buttons **Keep watching** (sets `stillAt`) and **Stop watching**. Not counted, no notice of its own. Locked-phone words "A watch to look at".

**Hidden.** A name, without web search: the field reads "Link to the product page" and the note "Turn on web search to start from a product's name." The `shop` tool's `watch` with a name and no search answers its fixed fault line.

#### Slice 1b.2: Reading more of a page

**What the person gets.** A price from shops whose pages have no structured data, and the shop's own lowest price of the last 30 days on the deal card.

**`PageRead`.** A model read of the page's visible text (`WebText` on Android, `WebPages` on the iPhone), at most 24,000 characters. Answer: `{"title": "", "price": "", "currency": "", "delivery": "", "list": "", "stated30": "", "stated30words": "", "pieces": 0, "unit": ""}`. `price`, `delivery`, `list` and `stated30` are kept only when they stand in the text sign by sign; `stated30` only when `stated30words` is a quote found in the text. It runs:

| When | Why |
|---|---|
| `PriceRead.of` gives no price, on a page that changed (not a 304) | The price, source `model` |
| `PriceRead.of` gives a price with a list or strike price, on a page that changed | Only `stated30`: the shops print it in words, not in structured data |
| Never on a 304, never twice for the same ETag | A page is sent to the server only when it changed |

Without a server the watch keeps its last price and shows "Waiting for your server to read this page" (fault `server`), amber after a day. A watch whose every price came by `model` says so on its card: "Price read from the page's words".

**The verdict, `Verdict.of`,** gains the shop's stated 30-day lowest:

| Seen | Words |
|---|---|
| A deal, and `stated30Cents` above today's price | The verdict's words and "15 € under the shop's own lowest price of the last 30 days." |
| A list or strike price, and `stated30Cents` at or under today's price | Red flag, never a deal: "Not lower than before. The shop's own lowest price of the last 30 days was 79.90 €." |

The deal card's chart gets a dashed line at the stated 30-day lowest, read by the screen reader as "The shop's lowest price of the last 30 days, 79.90 euros".

#### Slice 1b.3: Cheaper than last time, and alert mails

**What the person gets.** A watch on something bought before that tells when it is cheaper per piece than last time, and the price alerts they already get by mail shown on the same watch.

**Watch its price on an order.** Each item row of an order page gets **Watch its price** in its menu. It opens **Add a watch** with the item's product link when an order mail holds one on the shop's domain, else empty, and one more field "Pieces in one pack", from `PageRead`'s `pieces` where known, else 1. The watch keeps `orderId`, `pieces` and `unit`.

| Verdict | When | Words |
|---|---|---|
| `piece` | No mark hit and no `lowest`; the watch has `orderId`; today's price with delivery divided by `pieces` is under the order item's amount divided by its quantity | "Cheaper per pair than last time: 4.97 € a pair. You paid 5.83 € on Tue 3 Mar." with `unit` as written, "piece" when blank |

**Alert mails,** in `ShopLook` after each folder mail look:

| Step | Rule |
|---|---|
| Which mails | `OrderRead`'s `kind` gains `alert`: a price alert from a comparison site or a shop. Such a mail goes to `AlertRead`: `{"product": "", "price": "", "currency": "", "shop": "", "link": ""}`, each checked against the mail |
| Matched by a link | The alert's link, without its query, equals a watched page's address: it joins that watch |
| Matched by the person | Else, when the decision model says it is about one watch over the threshold: a `shop_alerts` row `asked`, and on the watch's row and card "Is this price alert from idealo.example about your watch?" **Yes** and **No**. **Yes** joins it and remembers the sender and title, so the next alert with both joins by code. **No** never asks for that pair again |
| Kept | A price row with `source = mail` and `ref` the mail's key, judged by the same verdict. The card says "Found in a price alert mail from idealo.example at 07:12. Caboose has not seen it on the shop's page yet." until the next check |
| Never | An alert that matches nothing is not shown. No comparison site's page is read |

**Hidden.** Without a mailbox: no alerts, no word about them.

#### Slice 1b.4: Check this listing

**What the person gets.** A shared listing checked against the scams named in [Used items](#used-items), with each warning a fact from the page.

| Step | Rule |
|---|---|
| Start | The `shop` tool's `check` with a link, from the share row or a sentence in a chat |
| Read | The page is read as the chat reads a page (`Web.page`, the person's own reading of a link they shared), and then by `ListingRead`: `{"title": "", "price": "", "currency": "", "seller": {"kind": "private|trader|", "since": "", "ratings": "", "sold": ""}, "place": "", "ship": "collect|send|both|", "pay": [{"way": "paypal_friends|paypal_protected|bank|cash|marketplace|link|gift_card|crypto|money_transfer", "words": ""}], "returns": ""}`. A `pay` way counts only with `words` found in the page |
| Check | `ListingCheck.of(fields, today, knownCents)` in code. **Stop**: a link to pay; PayPal Friends; gift cards, crypto or a money transfer service; a price under half of `knownCents`, with that price named. **Ask**: a seller since less than 30 days, or no ratings. **Seen**: private seller or trader as the page says, "A private seller: no 14-day return and no legal guarantee"; collect or send; "Paying outside the marketplace loses its buyer protection" on every listing from a marketplace |
| `knownCents` | The `mark` the model passed from the user's words, else the lowest price of a watch the person opened the check from. Never a guess |
| The card | The title, price and place; the lines, each with its level first; the safe ways box: "Collect it, see it work and pay then. Or pay inside the marketplace with its protection. Never pay from a link sent in a message."; **Open the listing**. Never "safe", never a score |
| Faults | "Could not open this page." A page with nothing to check: "Caboose could not find a listing on this page." |

**Hidden.** **Check this listing** needs a server whose model calls tools; without one the share row shows only **Watch its price**.

#### Tests, round 1b

New sections of `shopping.json`: `pageReads` (page text and an answer to the kept price and `stated30`; a number not in the text dropped), `verdicts2` (the stated 30-day lowest, `piece`, a `model` price), `alerts` (alert mail, answer and watches to joined, asked or none), `listings` (fields and page text to lines and levels), `closed` (hosts to closed or open), `still` (watches and today to `watch_still` or none). `actions.json` gains `watch_still` in `shopTurnCases`. With `MockWebServer` and the iPhone's URL stub: a 304 never calls `PageRead`; a name search reads at most 5 pages and none on the closed list. One Compose test and one iPhone UI test: share a link, see **Watch its price**, and open the sheet with the link in it.

#### Debug seeds, round 1b

| Value | Seeds and opens |
|---|---|
| `share` | A chat with a shared link and the **Watch its price** row |
| `shops` | A draft from the name "Tern NV2 2 TB" with three shops |
| `group` | A watch at three shops, its card with the dashed 30-day line |
| `piece` | The deal card "Cheaper per pair than last time" for merino socks from Fjellbrook |
| `alert` | A watch asking "Is this price alert from idealo.example about your watch?" |
| `listing` | A listing card with one **Stop**, one **Ask** and two **Seen** lines |

### Round 2: Gifts

**What the person gets.** Birthdays and Christmas in Your turn two weeks ahead, gift ideas in a chat, and one gift list per occasion. Offered once, as [Occasions](#occasions) says, never by a timer.

#### Data, round 2

| Phone | Change |
|---|---|
| Android | `MIGRATION_SHOP_GIFTS`: a new table `shop_gifts`: `id` INTEGER PRIMARY KEY AUTOINCREMENT; `folderId` INTEGER NOT NULL, foreign key to `folders.id` ON DELETE CASCADE (Your shopping); `occasion` TEXT NOT NULL (`birthday`, `christmas`); `title` TEXT NOT NULL (the calendar event's title as written, or "Christmas"); `day` TEXT NOT NULL (this year's day); `eventKey` TEXT NOT NULL (calendar and event id, blank by hand); `person` TEXT NOT NULL (for Christmas, the name the person typed); `idea`, `price`, `link` TEXT NOT NULL; `state` TEXT NOT NULL (`idea`, `bought`, `given`, `skip`, and `stop` with a blank `day` for an occasion stopped for good, see [Stopped for good](#stopped-for-good)); `watchId` INTEGER NOT NULL DEFAULT 0; `createdAt` INTEGER NOT NULL. Index on `folderId`. `SuggestionKind` gains `Gifts("gifts")`. Prefs: `shop.gifts` (on or off) and `shop.giftCalendars` (calendar ids) |
| iPhone | `ShopGift`, a new `@Model` with the same fields. `SuggestionKind` gains `gifts`. `Settings` gains the same two values |

#### Slice 2.1: The offer and the steps

| Part | Rule and words |
|---|---|
| The offer | Under an answer that named a birthday or Christmas from `calendar_read`, or after the person asked for a gift idea (the decision model's question "asks for a gift idea", no word list), the app evaluates the `gifts` kind with the shared rules (`SuggestionRules.evaluate`): once, **No thanks** forever, the budget, quiet while answering, off with **Suggestions**. The card: "Caboose can remind you of birthdays and end-of-year gifts ahead of time, with gift ideas." **Turn it on** and **No thanks** |
| Turn it on | A sheet: "Which calendars hold the birthdays?" with each calendar the phone shows, those with yearly all-day events ticked; on the iPhone the Birthdays calendar is ticked. **Done** keeps the choice. Contacts are never read |
| The steps | A row `gift` in Your turn 14 days before each yearly all-day event in the picked calendars: "A gift: Mia's birthday, Sat 16 Jan", the event's title as written. The end of the year from 1 December: "End-of-year gifts", with "By Fri 25 Dec" under it; a birthday row has no second line, its title says it all. Buttons **No gift this year** on the left (state `skip` for this year) and **Gift ideas** on the right; the row menu stops it for good, see [Stopped for good](#stopped-for-good). Counted, in the morning notice, or its own notice from 09:00 when it is the only morning item. Notices are planned when the app runs, and on iPhone only after the gift calendar has been read in that run; until then its pending gift notices stay. The first morning is remembered only when it was planned with notices allowed, and is forgotten when the row is taken back. Locked-phone words "A gift to think about" |
| Settings | A section **Your shopping** in Settings (`ui/Settings.kt`, `UI/SettingsView.swift`) with the switch **Birthday and end-of-year reminders** and **Calendars for birthdays**. Off ends the rows; the lists stay. Under them, **No reminders for** lists what was stopped for good, each with **Remind me again** |

#### Stopped for good

Added on 21 December 2026 after the owner found no way to say "never remind me about this person". The person sees no Christmas: the row, the menu, the settings and the ideas chat say "end of the year", and its timing stays 1 to 25 December. The stored key and occasion stay `christmas`, so lists kept before keep their place.

| Part | Rule and words |
|---|---|
| The choice | In the row menu, never a third button: **No gifts for Mia** when the title reads `<name>'s birthday` (straight or curly apostrophe, any case, as the iPhone Birthdays calendar writes it); **Stop reminding me about this** for any other title, a bare name included, since nothing says it is a person; **Stop end-of-year reminders** on the end-of-year row. `GiftStop.of(occasion, title)`, tested against `shopping.json["giftStop"]` |
| After it | The row goes and the undo line says "No more gift reminders for Mia", "No more gift reminders for this" or "No more end-of-year reminders", with **Undo** |
| The key | The event's own key: `<calendar>:<series id>`, or `<calendar>:title:<lowercased title>` when the calendar gives no id (`GiftDays.key`). Events with the same person on the same day are one birthday, and a stop of one holds for all of them. The same title on another day still makes its row. The end-of-year row's key is `christmas` |
| Where it is kept | A `shop_gifts` row with `state` `stop`, a blank `day`, the title and the person, beside the skips. No new store and no migration: a locked backup carries it with the gift lists, and a restore brings it back |
| Undo it later | Settings, **Your shopping**, under the switch and **Calendars for birthdays**: **No reminders for**, a row per stop with the person, the title or "End-of-year gifts", and **Remind me again**, which deletes the stop |

#### Slice 2.2: Gift ideas and the gift lists

| Part | Rule and words |
|---|---|
| Gift ideas | **Gift ideas** opens a new chat and sends "Gift ideas for Mia's birthday on Sat 16 Jan" as the person's message, with the gift list for that occasion, the ideas given before and the state of each at the tail of that message, as an attachment is. The model may use web search and memory as in any chat, and shows ideas with the `shop` tool's `ideas` |
| The ideas card | One row per idea: the idea, the price range as the model gave it, **Open** when it has a link, and **Keep**. The range says "from a web search" only when a search of the chat gave the link, else "About 30 to 40 EUR, an estimate". Prices on this card are the model's, so they are labelled as such and are never a deal or a verdict |
| Keep | Adds a `shop_gifts` row `idea` to the occasion's list, a receipt with **Undo** |
| Gift lists | A part **Gift lists** on Your shopping, after **Watching**, hidden when empty (start one from **Add** in the bar): one block per occasion, newest day first, a row per idea with one second line, see [A gift idea's own page](#a-gift-ideas-own-page). The row opens that page. A row's menu: **Bought it**, **Given**, **Take it out**. **Add an idea** by hand |
| A gift list by hand | Works without calendar access and without a server |

The last day to order is not built in this round: nothing reads a shop's last day yet, and a guessed day is worse than none.

**Hidden.** No calendar access: no offer from the calendar and no steps; lists by hand still work. No server: **Gift ideas** waits, as every chat. No web search: ideas without price ranges, and an idea's page offers only what works without it.

#### A gift idea's own page

A tap on an idea says what the person wants: to see where it can be bought. So the page looks in shops at once, without a question first.

```mermaid
flowchart LR
  tap["Tap on the idea"] --> once{"Looked before?"}
  once -- yes --> page["The page, from the idea's row"]
  once -- no --> wide{"Only a wide kind of gift?"}
  wide -- yes --> ideas["Get gift ideas, or look anyway"]
  wide -- "no, or no answer" --> look["The search by name of a watch"]
  look --> row["Kept with the idea"] --> page
```

| Part | Rule and words |
|---|---|
| The row's second line | One of: "Watched, 44 € at Millstreet" with an amber lamp, "Bought" or "Given" with a green one, "From 36.90 € at Teehausnord" with the day when that is not today, "About 30 to 70 EUR" when the idea came with a number. Never an estimate beside a found price, and nothing when nothing is known |
| What goes to the web search | The words of the idea alone, with the person's name taken out, whole or in part (`GiftPage.names`, `GiftPage.words`). Never the person, the occasion or the day. A birthday whose title does not have the form "Mia's birthday" gives all its words as names, so "Geburtstag von Mia" takes "Mia" out too. In Chinese, Japanese, Thai, Korean, Arabic and Hebrew a name goes also where other letters touch it. What the person types into **Look again** goes as typed; the field starts with the words without the name |
| What the name filter cannot do | A name bent in another way stays, such as the Russian "Миши" for "Миша". Of a name with one capital, such as "mia Schmidt", the part in small letters stays when it stands alone: "Teapot for mia". A small word that stood before the name is left over: "Teekanne für". A birthday title that does not say which word is the name takes all its words out of the idea: with "Birthday tea with Mia", "Tea pot" becomes "pot". Capitals do not tell the name apart, because people also type "mia", and a name kept in is worse than a poor search. The person can type other words in Look again |
| A wide idea | One question to the decision model on the first look (`GiftPage.BROAD_QUESTION`), no word list: "Something for the garden" is offered gift ideas first, with **Look in shops anyway** below. Without a model or an answer it looks. An idea with a link is not asked about |
| The search | The search by product name of [Add a watch](#round-1b-watches-the-rest), which reports the pages it has read. A shop's words are cut to one plain line without control or direction signs, and only `http` and `https` links open |
| How often | Once by itself, also when **Not bought** makes an idea of one that nobody opened before. After that only a tap looks again. It goes on when the page is left; one that the phone cut short says so and waits for **Try again** |
| Whose link | An address from the assistant is kept only when the chat really has it ([Where an address may come from](../architecture/found-links.md)) and it is no page of search results (`ShopLinks.given`, `ShopLinks.isSearch`). The answer of the tool says how many were left out. The same holds for the link of a watch, which goes by the product's name then. A link that the person typed stays theirs, whatever it is |
| First on the page | The watched product, else the page behind the idea's own link, else the cheapest that fits, delivery included. A page from the assistant counts only with a price; one that the person typed stands there without a price too. The first alone is a card, with **Watch its price** and **Open the shop**. The others are rows that open the shop, with **Watch its price** and **Bought this one** in a menu. **Not sure these fit** stands apart and never has a card |
| Watching | One tap, with **Undo**. One product for each idea: another moves the watch, and **Undo** brings back the former one with its open deal. The watch starts with the price and its day as the page shows them, so a price of an earlier day is checked at the next check |
| When a watch ends | A page is watched once, also for two ideas or when the person watches it already. **Stop watching**, **Bought it**, **Given**, **Take it out** and a move end the watch only when a gift idea started it and no other idea uses it. Else they only take it off this idea, and the line says "Its price is still watched". A watch from before this page counts as the person's own. **Undo** brings back what was, each time |
| **Bought it** | Asks which one, unless there is nothing to choose from. The page is quiet then: what was bought, its shop and its price then. **Not bought** brings the shops back, **Undo** the watch too |
| A look that failed | "The web search does not answer" is never "No shop with a price found". A failed second look keeps the earlier prices with their day |
| The day of a price | The line under the products says it for all. A price of another day says its own, "Price from Sat 19 Dec, 09:10": the page behind the link that did not answer this time, or a watched price |
| No web search | **Add a link** reads one page. On Android **Search in the browser** stands before it and hands the words to the phone's own web search, where it has one. The iPhone has no documented address for that, so it is not offered there |

What a look found is kept with the idea in one field, `look`, on both phones: JSON with the words, the products with shop, link, price, delivery and time, the pages read, the last look and its fault, the kept page, what was bought, in `own` whether a gift idea started its watch, and in `byHand` whether the person typed the link. Without that mark the link counts as the assistant's. On Android it is a column of `shop_gifts` added by `MIGRATION_SHOP_GIFT_LOOK`. A locked backup carries it, and one from before opens without it.

The rules of the row and the page are pure, `GiftPage` on both phones, and tested against `gift-idea.json`.

#### Tests, round 2

New sections of `shopping.json`: `giftDays` (events, picked calendars, states and today to the `gift` rows), `giftOffer` (ledger, context and now to shown or not, in the shape of `offers.json`). `offers.json` gains `gifts` cases. `actions.json` gains `gift` in `shopTurnCases`. One UI test per phone: **Turn it on**, pick a calendar, see "A gift: Mia's birthday" in Your turn.

#### Debug seeds, round 2

`gift_offer` (the offer under an answer), `gift_turn` (the row and the calendar sheet), `gift_ideas` (a chat with the ideas card), `gift_lists` (Your shopping with two lists). On the iPhone also `gift_page` (an idea for each state of its page) and `gift_page_off` (the same without web search).

### Round 3: Buy again

**What the person gets.** The things they buy again and again noticed in their own order pages, asked once, and a deal from the brand's newsletter when one is cheaper per piece than last time.

#### Data, round 3

| Phone | Change |
|---|---|
| Android | `MIGRATION_SHOP_AGAIN`: a new table `shop_again`: `id` INTEGER PRIMARY KEY AUTOINCREMENT; `folderId` INTEGER NOT NULL, foreign key to `folders.id` ON DELETE CASCADE; `shop`, `name`, `size`, `unit`, `currency`, `lastDay`, `orders` (order page ids, comma separated), `state` (`asked`, `kept`, `no`), `mine` (JSON of the fields the person set) TEXT NOT NULL; `pieces`, `lastPieceCents`, `watchId` INTEGER NOT NULL. Index on `folderId` |
| iPhone | `ShopAgain`, a new `@Model` with the same fields |

#### Slice 3.1: Found, asked, kept

| Step | Rule and words |
|---|---|
| Found | `AgainFind.of(orders)`, run after each new order page: items of order pages from the same shop sender, the same product when the decision model says so over the threshold, else names equal after case and spaces. Twice or more makes a candidate. The sizes stay apart: socks 39 to 42 and socks 43 to 46 are two |
| The first time | Once, on Your shopping, with a mailbox: "Look back two years for things you buy again?" **Look** runs round 1a's **Look further back**; **No** never asks again |
| Asked | A part **Buy again** on Your shopping: "You ordered merino socks from Fjellbrook 3 times since March 2025. Keep an eye on them?" **Yes** and **No**. In the folder only, never a notice, never in Your turn |
| Kept | Product, size, last price per piece, last order day and the shop, each with its order mail. A tap on a field changes it; the person's value wins and is kept in `mine`. A row's menu: **Stop**, which sets `no` |
| A watch | **Yes** makes a `ShopWatch` for the item: its product link from the last order mail when it is on the shop's domain, else no link, a watch that only listens to mail. A watch with no link is never fetched. `orderId`, `pieces` and `unit` come from the last order, so the `piece` verdict of round 1b applies |
| Never | A guess of when something runs out. An order. A notice about a candidate |

#### Slice 3.2: Newsletters priced per piece

| Step | Rule and words |
|---|---|
| Which mails | Mails whose sender is the shop of a kept Buy again item, in `ShopLook`. `OrderRead`'s `kind` gains `newsletter` |
| Read | `NewsRead`: `{"offers": [{"name": "", "price": "", "pieces": 0, "unit": "", "code": "", "ends": ""}], "delivery": ""}`, each value found in the mail |
| Matched | An offer joins a kept item when the decision model says it is the same product over the threshold, else it is dropped. Size is matched only when the mail names it |
| Judged | A price row with `source = mail`, compared per piece with delivery as `piece` says; delivery not stated: "Delivery not stated in the mail." A deal row and the one notice a day of phase 1 |
| The card | "Cheaper per pair than last time: 4.97 € a pair in Fjellbrook's mail of Fri 8 Jan. You paid 5.83 €." A code is shown with "Use it at the shop", never used. "Ends Sun 10 Jan" when the mail says so |

**Hidden.** No mailbox: no Buy again part at all, as an item can only be found in order pages from mail.

#### Tests, round 3

New sections of `shopping.json`: `again` (order pages to candidates: two shops apart, two sizes apart, the person's value wins), `news` (mail text and answer to offers kept and dropped, per piece verdicts). One UI test per phone: the seeded candidate, **Yes**, and the item in **Buy again**.

#### Debug seeds, round 3

`again_ask` (the question on Your shopping), `again_list` (three kept items), `news_deal` (the deal card from a newsletter with a code).

### Round 4: Used and refurbished

**What the person gets.** Used, refurbished and open-box offers near them from sources that allow apps, a deal feed for their own words, eBay with their own key, and Kleinanzeigen one tap away with the search ready.

#### Data, round 4

| Phone | Change |
|---|---|
| Android | `MIGRATION_SHOP_USED`. `shop_watches` gets `kind` TEXT NOT NULL DEFAULT 'page' (`page`, `search`), `words` TEXT NOT NULL DEFAULT '', `radiusKm` INTEGER NOT NULL DEFAULT 0, `sources` TEXT NOT NULL DEFAULT '' (`web`, `ebay`, `feed`, comma separated). New table `shop_seen`: `watchId` INTEGER NOT NULL, foreign key to `shop_watches.id` ON DELETE CASCADE; `url` TEXT NOT NULL; `at` INTEGER NOT NULL; primary key (`watchId`, `url`). New table `shop_feeds`: `id` INTEGER PRIMARY KEY AUTOINCREMENT; `url`, `words`, `etag`, `modified`, `fault` TEXT NOT NULL; `checkedAt` INTEGER NOT NULL. Prefs `shop.postcode`. The eBay client id and secret are sealed with the Keystore as the other keys are (`Vault`), in a store the backup rules leave out |
| iPhone | The same fields on `ShopWatch`; new `@Model` classes `ShopSeen` and `ShopFeed`; `Settings.shopPostcode`; the eBay id and secret in the Keychain, this device only, in a new drawer `ebay` of `Keychain.Drawer` |

#### Slice 4.1: Used, refurbished and open box by web search

| Step | Rule and words |
|---|---|
| Postcode | Asked once, the first time a search says near: "Your postcode, to find offers near you" and a field. Kept on the phone, changed in Settings, **Your shopping**. The phone's position is never used |
| Start | The `shop` tool's `used`, with `name`, `kind` and the postcode. The app runs the web search with the words, the town of the postcode as the person typed it, and for `refurbished` "refurbished", for `openbox` "open box" and "B-Ware" |
| Results | The first 10 links whose host is not on the closed list, read as a watch reads, with robots rules. A page's condition is read from `itemCondition` where it has one (used, refurbished, damaged, new) and shown as the page says it. A row: title, price, condition, the shop, "from a web search at 10:42", **Check this listing**, **Open**. Grouped **Collect near you** when the page names a place within the radius the person said, else **Sent**. Ordered by price within each group. Never by a guess of which seller is best |
| Kleinanzeigen | Always a card at the end: "Kleinanzeigen does not let apps read it." **Open in Kleinanzeigen** opens the app or site on its own search with the words. Its search address is built in code from the form the site's own search uses; when the postcode cannot go in it, the card adds "Put in your postcode there." A listing shared back is checked by **Check this listing** |
| Watch for new ones | Under the results. A watch of kind `search`: the same search once a day by the check job, new links (not in `shop_seen`) told as a deal is, "2 new used offers for Tern NV2 2 TB". Ends and asks as a watch does |

#### Slice 4.2: A deal feed for chosen words

| Step | Rule and words |
|---|---|
| Add | Connections, **Shopping sources**, **Add a deal feed**: a field for the feed's link (RSS or Atom) and a field for the words. The note: "A deal community's feed for your own words, read once an hour." |
| Read | Once an hour, by code, robots rules and conditional requests, the app's own User-Agent. Items whose title holds every word of the person, case ignored. Each item once (`shop_seen`) |
| Told | A deal row "From the deal feed: Tern NV2 2 TB for 79 €", with the item's link on **Open**, the price as the item's title writes it. In the one notice a day. A watch's `sources` gains `feed` when its words are the feed's |
| Faults | "The feed did not answer since Tue 22 Dec", amber. A feed the robots rules forbid: "Its site asks apps not to read it." and it is not read |

#### Slice 4.3: eBay with the person's own key

| Step | Rule and words |
|---|---|
| Add | Connections, **Shopping sources**, **eBay with your developer key**: "eBay lets apps search it only with a developer key. You can make one on eBay's developer site." Fields **Client ID** and **Client secret**, **Check the key** |
| Check | An application token with the client credentials grant and the public scope, as eBay's authorization guide sets [1]; then one search on EBAY_DE. Works: "eBay, your key, works". Refused: eBay's words, and the key is not kept |
| Search | In `used` and in a used watch when a key works: the Browse search with the words, the marketplace EBAY_DE, and its pickup filters for the postcode and radius where eBay offers them. Rows **Collect within 30 km** and **Sent with buyer protection**, each "eBay, 10:42" |
| Kept | Nothing of eBay's listings beyond the day: shown with eBay's price now, a seen link kept only to tell new ones, no eBay price in any record or chart, as eBay's licence asks [3]. At most one search a day per watch |
| Remove | **Remove the key** deletes it from the phone |

The key never leaves the phone except to eBay, never goes to the person's server, and is out of backups. Without a key there is no eBay row and no eBay word anywhere.

#### Tests, round 4

New sections of `shopping.json`: `usedQueries` (name, kind and postcode to the search words), `conditions` (small invented HTML to the condition), `feeds` (feed XML and words to new items), `ebay` (an invented Browse answer to rows, with no price kept). With `MockWebServer` and the iPhone's URL stub: the feed is read once an hour with `If-None-Match`; a closed-list host is never fetched; the eBay token is asked once and its secret never appears in a log line. One UI test per phone: the seeded results with the Kleinanzeigen card at the largest text size.

#### Debug seeds, round 4

`used` (results with both groups and the Kleinanzeigen card), `feed` (Connections with a deal feed), `ebay` (Connections with a working invented key, shown masked).

### Design review of the remaining build

The screens are in `design/mocks/shopping-remaining.html`, drawn on 19 December 2026. Its review changed the spec as below. Where a row here and a slice above differ, this row wins.

| Round | Change |
|---|---|
| 1a | A late order row offers **Write the mail** and **I have it**, with **Later** in the row's menu |
| 1a | A missing order row offers **I have it**, not **Done**. It also clears "did not come" on the order page |
| 1a | **Write the mail** marks the order as asked when the mail app opens, and the order page then shows the receipt "Marked as asked" with **Undo** |
| 1a | "Add the shop's address" is a banner in Caboose shown as the mail app opens, never a line in the mail body |
| 1a | **Add to calendar** makes one all-day event across every expected day the shop gave |
| 1b | Several shops: every shop the decision model counts as the same product is ticked. Only a doubtful match is left unticked, under "Not sure about" |
| 1b | On the Watching list, the alert question names the product: "Is this price alert from idealo.example about Tern NV2 2 TB?" |
| 1b | "Pieces in one pack" shows only when the page gave no number, and then empty, never 1 |
| 2 | The gift row offers **Gift ideas** and **Done**, with **No gift this year** in the row's menu |
| 2 | Gift ideas from a chat with no birthday or Christmas are kept in a list the person names ("Dad"), with no day |
| 3 | The Buy again question reads "Tell me when they are cheaper per pair than last time?" |
| 3 | On a kept Buy again item, only the name and the size can be changed |
| 4 | Used results use one pair of groups, "Collect near you" and "Sent", for every source, with the source on each row |
| 4 | A deal feed is added by its words: Caboose builds a known deal community's word feed from them. A feed link moves under **Another feed** |

## Decided

The owner, 20 December 2026: take the recommended answers.

| Question | Decision |
|---|---|
| One shopping folder, or watches on the Timetable board? | One folder, started by a tap, like Your health. The board stays for runs |
| May a watch read a shop's page every day? | Yes, once a day, with robots rules and conditional requests, and only pages the person gave or confirmed |
| Kleinanzeigen? | Not by code in the background. Open it with the search ready, check a listing the person shares, and match its saved-search mails. Its search in the person's own session in Caboose's browser is evaluated in phase 4b and built only if it passes |
| When does the browser lane evaluation run? | Start it as soon as phase 1 ships, beside phase 2. It builds nothing for the person and needs 30 days of measuring; the build stays at 4c |
| Ask Kleinanzeigen for written consent? | Yes, before 4c. Its terms allow automated access with written consent, and a yes removes the largest risk. A no, or no answer, keeps the fallback |
| A daily used watch on Kleinanzeigen in the background? | Not in the first build. A search the person starts and can watch comes first; a daily one only if 4b showed no block at that pace and the lawyer saw no difference between the two |
| Which sites after Kleinanzeigen? | Vinted, then Facebook Marketplace. Amazon last or never: its agent terms and its lawsuit against an AI browser make it the highest risk, and alert mails already cover its prices |
| eBay with the person's own developer key? | Yes, in phase 4, as a key under Connections. Not in phase 1: it is a technical step for few people and its production access is unclear |
| Deals in the suggestion budget? | No. A deal is the person's own watch. It has its own limit: one notice a day, only on a verdict |
| Birthdays offered by a timer? | No. The `gifts` suggestion shows once under an answer that met a birthday; after **Turn it on**, birthday steps are the person's own |
| Price history from comparison sites? | Not read. Their own alert mails are matched; the history opens on their site. Caboose keeps its own record from the day a watch begins |
| Affiliate links to earn money? | No. They tie Caboose to shops, need a publisher account, and Amazon forbids price alerts in such apps |
| Fill a basket in the browser lane? | No. **Open the shop** and stop there |
| Message a seller from the browser lane? | Only in 4c, and only through the browser lane's own Send card, which asks by default as ADR 0003 sets it. Shopping adds no shortcut past it |

## Sources

| | Source | Date |
|---|---|---|
| 1 | [eBay, Browse API search](https://www.edp.ebay.com/api-docs/buy/browse/resources/item_summary/methods/search) and [authorization guide](https://developer.ebay.com/develop/guides/authorization.md) | read 17 Dec 2026 |
| 2 | [eBay, Buy API requirements](https://www.developer.ebay.com/api-docs/buy/buy-requirements.html), [eBay Partner Network, Buy API](https://partnernetwork.ebay.com/page/ebay-buy-api), [supported marketplaces](https://www.developer.ebay.com/api-docs/buy/ref-marketplace-supported.html) | read 17 Dec 2026 |
| 3 | [eBay API License Agreement](https://developer.ebay.com/develop/api-license-agreement), sections 3.2, 4.2, 8.1, 9.5 | read 17 Dec 2026 |
| 4 | [eBay, API call limits](https://developer.ebay.com/develop/api/buy/api_call_limits) | read 17 Dec 2026 |
| 5 | [Kleinanzeigen, terms of use](https://themen.kleinanzeigen.de/nutzungsbedingungen/), § 5 | in force 17 Feb 2024 |
| 6 | [Kleinanzeigen, robots.txt](https://www.kleinanzeigen.de/robots.txt) | read 17 Dec 2026 |
| 7 | [mydealz discussion on late Kleinanzeigen alerts](https://www.mydealz.de/diskussion/kleinanzeigen-suchbenachrichtigungen-kommen-zu-spat-welche-alternativen-nutzt-ihr-2851145), secondary | read 17 Dec 2026 |
| 8 | [Amazon, PA-API 5 deprecation](https://affiliate-program.amazon.com/creatorsapi/docs/en-us/paapiv5-deprecation), [Creators API](https://affiliate-program.amazon.com/creatorsapi/docs/en-us/introduction), from search results in part | read 17 Dec 2026 |
| 9 | [Amazon.de PartnerNet, mobile application policy](https://partnernet.amazon.de/help/operating/mobileapps), (d) and (e) | read 17 Dec 2026 |
| 10 | [Keepa API pricing, secondary](https://revenuegeeks.com/software/keepa/api) | read 17 Dec 2026 |
| 11 | [Awin, joining as a publisher](https://success.awin.com/articles/en_US/Knowledge/How-do-I-join-Awin-as-a-Publisher), [application process](https://www.awin.com/gb/compliance-and-regulations/application-process-and-joining-fee) | read 17 Dec 2026 |
| 12 | [idealo Partner Web Service](https://idealo.github.io/partner-web-service/docs/v2); price alarm and history from [dealdoktor](https://www.dealdoktor.de/magazin/idealo-app-merkzettel-preiswecker/), secondary | read 17 Dec 2026 |
| 13 | [Geizhals, robots.txt](https://geizhals.de/robots.txt) | read 17 Dec 2026 |
| 14 | [camelcamelcamel, features](https://au.camelcamelcamel.com/features), [terms](https://uk.camelcamelcamel.com/tos) from a snippet | read 17 Dec 2026 |
| 15 | [RFC 9309, Robots Exclusion Protocol](https://www.rfc-editor.org/rfc/rfc9309.html) | September 2022 |
| 16 | [§ 11 PAngV](https://www.gesetze-im-internet.de/pangv_2022/__11.html) | as in force, read 17 Dec 2026 |
| 17 | [mydealz, notifications and RSS](https://www.mydealz.de/faq-benachrichtigungen), [terms](https://www.mydealz.de/seite/agb) | terms of 16 June 2026 |
| 18 | [mydealz, robots.txt](https://www.mydealz.de/robots.txt) | read 17 Dec 2026 |
| 19 | [eBay.de refurbished](https://pages.ebay.de/refurbished-kategorie), [seller news July 2025](https://www.ebay.de/verkaeuferportal/news/seller-news/2025-juli/refurbished) | July 2025 |
| 20 | [Back Market on apis.io](https://apis.io/providers/back-market/), [Awin merchant profile](https://ui.awin.com/merchant-profile/25209) | read 17 Dec 2026 |
| 21 | [Digital Commerce 360, Amazon Resale](https://www.digitalcommerce360.com/2024/08/20/amazon-resale-replaces-warehouse-with-rebrand/) | 20 August 2024 |
| 22 | [B-Stock, Amazon customer returns](https://bstock.com/blog/amazon-customer-returns-uk) | read 17 Dec 2026 |
| 23 | [RFC 9110, HTTP Semantics](https://www.rfc-editor.org/rfc/rfc9110), section 13 | June 2022 |
| 24 | [Android, PeriodicWorkRequest](https://developer.android.com/reference/androidx/work/PeriodicWorkRequest) | read 17 Dec 2026 |
| 25 | [Apple forums on BGAppRefreshTask](https://developer.apple.com/forums/thread/724506), quoting Apple's documentation | read 17 Dec 2026 |
| 26 | [IHK Osnabrück, PAngV from May 2022](https://www.ihk.de/osnabrueck/recht-und-fair-play/handel-und-gewerbe/gewerberecht/pangvo-ab-mai-2022-5384446) | read 17 Dec 2026 |
| 27 | [CJEU press release, C-330/23 Aldi Süd](https://curia.europa.eu/jcms/upload/docs/application/pdf/2024-09/cp240152en.pdf) | 26 September 2024 |
| 28 | [European Commission, EU check on misleading sales](https://commission.europa.eu/news-and-media/news/eu-check-reveals-misleading-sales-practices-online-2026-03-26_en) | 26 March 2026 |
| 29 | [Verbraucherzentrale, scams on classifieds](https://www.verbraucherzentrale.de/wissen/digitale-welt/onlinehandel/betrug-mit-kleinanzeigen-diese-maschen-sollten-sie-kennen-110389) | 23 September 2025 |
| 30 | [Kleinanzeigen, safety advice](https://themen.kleinanzeigen.de/sicherheitshinweise/) | read 17 Dec 2026 |
| 31 | [Polizei-Beratung, triangle fraud](https://www.polizei-beratung.de/themen-und-tipps/sicher-handeln/onlinebetrug-maschen/dreiecksbetrug/) | read 17 Dec 2026 |
| 32 | [eBay.de, fraudulent seller behaviour](https://www.ebay.de/help/buying/resolving-issues-sellers/betrgerisches-verkuferverhalten-erkennen-und-verhindern?id=4024) | read 17 Dec 2026 |
| 33 | [Omnibus Directive, marketplaces, Herbert Smith Freehills Kramer](https://www.hsfkramer.com/notes/tmt/2020-07/omnibus-directive-a-new-deal-for-eu-consumers-part-3), secondary | July 2020 |
| 34 | [DSA and online marketplaces, Freshfields](https://www.freshfields.com/en/our-thinking/blogs/technology-quotient/dsa-decoded-9-the-dsa-and-online-marketplaces-102lx12), secondary | read 17 Dec 2026 |
| 35 | [Vinted, terms and conditions](https://www.vinted.de/terms_and_conditions), sections 6 and 7 | in force 5 Oct 2026, read 17 Dec 2026 |
| 36 | [Meta, terms of service](https://www.facebook.com/terms.php), sections 3.2 and 4.2 | in force 1 Jan 2025, read 17 Dec 2026 |
| 37 | [Amazon, conditions of use](https://www.amazon.com/gp/help/customer/display.html?nodeId=508088), refused to load (503); wording from [ConductAtlas, agent transparency](https://conductatlas.com/platform/amazon/amazon-conditions-of-use/agent-transparency-and-access-requirements/) and [data mining](https://conductatlas.com/platform/amazon/amazon-conditions-of-use/provision/CA-P-018441/prohibition-on-data-mining-and-scraping-tools/), secondary | read 17 Dec 2026 |
| 38 | [Retail Dive, Amazon sues Perplexity](https://www.retaildive.com/news/amazon-sues-perplexity-ai-shopping-agents/804871/); [complaint](https://storage.courtlistener.com/recap/gov.uscourts.cand.459191/gov.uscourts.cand.459191.1.0_1.pdf), not read in full | 6 Nov 2025 |
| 39 | [Search Engine Journal, preliminary injunction against Comet](https://www.searchenginejournal.com/amazon-wins-preliminary-injunction-against-perplexitys-comet/569256/), secondary | 10 Mar 2026 |
| 40 | [Engadget, Ninth Circuit reverses the injunction](https://www.engadget.com/2230471/), secondary; the opinion itself was not found | 4 Aug 2026 |
| 41 | [GIGA, Kleinanzeigen blocks an IP range](https://www.giga.de/tech/kleinanzeigen-sperrt-euch-aus-so-loest-ihr-das-nervige-ip-problem-sofort--01KAB79060F23DJX7J6D6JB3N2), secondary | 18 Nov 2025 |
| 42 | [Google, OAuth in embedded webviews](https://developers.googleblog.com/en/upcoming-security-changes-to-googles-oauth-20-authorization-endpoint-in-embedded-webviews/) | 29 June 2021 |
| 43 | [Android Developers, user agent reduction on WebView](https://android-developers.googleblog.com/2024/12/user-agent-reduction-on-android-webview.html) | December 2024 |
