---
type: Design
title: Help with shopping
description: A discovery for shopping help woven into chat, folders, Your turn, the Timetable, research, Connections and quiet suggestions. Watching a product for a deal, used and refurbished items near the person, things bought again and again, gifts for occasions, and an evaluation of closed marketplaces such as Kleinanzeigen in the person's own session in the Android browser lane. What each source allows a phone app with no server of its own, how often a watch may look, how a real deal is judged, used-item risks, privacy, options, a phased plan, risks and open questions.
status: draft
tags: [design, shopping, folder, timetable, suggestions, sources]
---

# Help with shopping

A discovery, not a build spec. The owner wants Caboose to be a good shopping assistant: watch a product for a deal, find used items near the person, notice a deal on what the person buys again and again, and help with gifts for a birthday or Christmas. This page asks where each of those lives in Caboose, what the sources allow an app that has no server of its own, and what stands in the way. Sources were read on 17 December 2026 and are listed at the end. Every person, brand, shop, product and price here is invented.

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
| Not planned | Buying, paying, bidding, a basket, Caboose signing in for the person, writing to sellers without the person's OK, affiliate links, reading Kleinanzeigen or Amazon pages by code in the background without the person's session | The owner's rules, and the terms of those sites [5][9][13] |

## Who it is for

| Person | Wants | Example |
|---|---|---|
| Someone with one thing in mind | To pay less, without checking every day | A 2 TB SSD for an old laptop, under 90 € |
| Someone happy with used | A fair used one near home, without being cheated | A used SSD in Leipzig, collected and tried |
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
| **Kleinanzeigen** | Terms in force since 17 February 2024 forbid crawlers, spiders, scrapers and other automated tools without written consent, and getting around measures that limit access; a breach can mean a warning or a temporary or lasting block. robots.txt blocks its RSS feeds and saved-search pages for all agents. No public API | Caboose does not read Kleinanzeigen by code in the background. It opens the app or site with the search ready, reads a listing the person shares as the person's own reading, and matches the saved-search mails the person already gets. A search in the person's own session in Caboose's browser is under evaluation, see [Closed marketplaces](#closed-marketplaces-through-the-browser-lane) | [5][6] |
| Kleinanzeigen saved searches | Push and mail alerts exist in its app; people report them late. Only secondary sources | The person sets one in Kleinanzeigen; its mails come in through mail | [7] |
| **Amazon** | The Product Advertising API was deprecated; its successor needs an Associates account with 10 sales in 30 days. The Amazon.de policy for mobile apps says an app "must not have price tracking and/or price alerting functionality". Its conditions of use forbid robots and data gathering tools and, since May 2025, ask agents to identify themselves; Amazon sued an AI browser for shopping in customers' own sessions | No Amazon interface. No Amazon page read by code. Price history for Amazon comes from the person's own camelcamelcamel alert mails, or opens on that site. Last in line for the browser lane evaluation | [8][9][10][38][39] |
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
| robots.txt | Read for every site a watch uses, cached at most a day. A 4xx means allowed, a 5xx or no answer means not now. A page it forbids is not read, and the watch says so | [15] |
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

| Part | Rule |
|---|---|
| What | A product, with size and colour where they matter, or a used search with words, a postcode and a radius |
| Tell me when | A mark ("90 € or less with delivery"), or "the lowest in 90 days", or both. Never a guessed "good price" |
| Where | The shop pages Caboose found or was given, alert mails that name the product, a deal feed for its words, eBay where the person added a key. Each listed on the watch |
| Until | Until stopped, at most 6 months, then one **Still want this?** in Your turn. A watch that found nothing for 3 months asks once too |
| Made | Only after **Watch it** on its draft card. A watch never starts by itself |
| Stopped | **Stop** on the watch, the notice, the deal card, or **Pause all watches** in the folder. **Bought it** stops it and keeps the price |
| Kept | On the phone: the rule, each price seen with its time and source, and nothing else from the page |

### How a deal reaches the person

A deal is the result of the person's own watch, so it is not a suggestion and is not counted in the suggestion budget. It still keeps the same spirit:

| Rule | Detail |
|---|---|
| Only on a verdict | A price that meets the mark or a new lowest, never a change that does not |
| Once | The same price at the same shop is never told twice |
| One notice a day | All watches gathered: "2 deals from your watches". None between 22:00 and 7:00; a deal found at night comes at 7:00, unless it ends before then |
| Locked phone | "A deal from your watches", no product, as the [widget](../usage/home-widget.md) shows no words of the person |
| Your turn | A row **A deal: Tern NV2 2 TB** in **Today** with **Look** and **Later**. It leaves when looked at, or when the price goes back up |
| The widget | Counted with Your turn, as any row today |
| Notices off | The deal waits in Your turn and the folder |

### The deal card

| Line | Example | From |
|---|---|---|
| Price now, with delivery | 84.90 € with delivery, Pixelmarkt | The shop's page, by code |
| Verdict | The lowest Caboose has seen. 15 € under the lowest price in the shops' last 30 days | The rules above |
| History | A line of Caboose's own checks, and a dashed line at the shop's stated 30-day lowest | Caboose's record, the shop's words |
| Seller | A shop, or a marketplace seller with its ratings, sold and sent by whom | The page |
| Delivery, return | Free, 2 to 3 days; 14 days | The page |
| Found in, checked | A price alert mail from a comparison site at 07:12; the shop's page at 07:15 | Every number with its source and time |
| Red flags | "The 40 % is from the maker's list price" | Rules |
| Buttons | **Open the shop**, **Bought it**, **Keep watching** | |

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
| Gift ideas | A chat with the occasion, the person's gift list for Mia and what was given before, and what the person keeps in memory about her. Ideas with a price range from a web search, not a ranking. **Keep** puts an idea on her list; a kept idea can become a watch |
| A gift list | One per occasion: a row per person with the idea, the price and where it stands. The last day to order is the shop's own words where it gives one |
| Off | Settings, under Your shopping. **No thanks** on the offer means never offered again |

Birthdays come from the calendar only. Contacts are not read: Caboose does not ask for that permission, and the calendars the phone already shows birthdays in are enough.

### What is hidden when something is missing

| Missing | What shows |
|---|---|
| No server | Watches keep checking: that is code. A new watch, a listing check and gift ideas wait for the server, and say so |
| A server without tools | No watch from a chat. The folder's **Add a watch** takes a link |
| No web search | A watch starts only from a shared link. No used or refurbished search, no gift price ranges |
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

None yet. This page waits for the owner's review.

## Open questions

| Question | Recommended answer |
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
