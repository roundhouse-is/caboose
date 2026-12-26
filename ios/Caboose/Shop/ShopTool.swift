import Foundation

/// The shop tool: fixed description, one action starts or checks and draws a card; never buys, pays or writes to a seller.
nonisolated enum ShopTool {
    static let name = "shop", label = "Help with shopping"

    static let description = "Shopping help. watch: when the user wants to hear when something gets cheaper, start a price watch from its page link or its name; it starts at once, finds the shops itself, checks them once a day, and the user can undo it on the card. Start a watch only when the user asks you to watch or to tell them. To a wish or a hope that something gets cheaper, or a question if a price is good, answer in words only; you may offer a watch. check: check a listing link from a marketplace or a shop for warning signs; the app shows the facts as a card. ideas: show gift ideas for one person as a card, each with a price range and maybe a link; the user keeps the ones they like. track: put the parcel number the user gives on a kept order in Your shopping, so its page can track the parcel; also to change or remove it. Never use it to buy, pay or write to a seller."

    static let schema: JSON = {
        let ideaProps = JSON.obj(
            ("idea", .obj(("type", .string("string")), ("description", .string("One gift idea")))),
            ("price", .obj(("type", .string("string")), ("description", .string("A price range, like 30 to 50 EUR")))),
            ("link", .obj(("type", .string("string")), ("description", .string("Optional: a product page's address, only as a web search or a page read in this chat gave it, never a guess or search page"))))
        )
        let ideas = JSON.obj(
            ("type", .string("array")),
            ("description", .string("Gift ideas for that person")),
            ("items", .obj(("type", .string("object")), ("properties", ideaProps)))
        )
        let props = JSON.obj(
            ("action", .obj(("type", .string("string")), ("enum", .array([.string("watch"), .string("check"), .string("ideas"), .string("track")])), ("description", .string("watch: start a price watch from a page link or from the words for a product or a kind of thing. check: check a listing link for warning signs. ideas: show gift ideas for one person as a card. track: set, change or remove the parcel number and carrier of a kept order, when the user gives one")))),
            ("link", .obj(("type", .string("string")), ("description", .string("The product page or listing link the user gave or shared. For track: the carrier's tracking link the user shared")))),
            ("order", .obj(("type", .string("string")), ("description", .string("For track: the kept order, by its product or shop as the user said it")))),
            ("parcel", .obj(("type", .string("string")), ("description", .string("For track: the parcel number, copied sign by sign from the user's message")))),
            ("carrier", .obj(("type", .string("string")), ("description", .string("For track: the carrier the user or their message names, like DHL")))),
            ("remove", .obj(("type", .string("boolean")), ("description", .string("For track: true to take out the parcel number the user gave")))),
            ("name", .obj(("type", .string("string")), ("description", .string("For watch without a link: the product or the kind of thing in the user's own words, with the size, colour or material they said")))),
            ("mark", .obj(("type", .string("string")), ("description", .string("The price the user named, with its currency code, like 90 EUR or 150 USD")))),
            ("for", .obj(("type", .string("string")), ("description", .string("Who the gift is for, as the user said it")))),
            ("ideas", ideas)
        )
        return .obj(("type", .string("object")), ("properties", props), ("required", .array([.string("action")])))
    }()

    static let tool = Tool(name: name, label: label, icon: "bag", description: description, usual: .auto, parameters: [], schema: schema) { a, c in
        try await c.shop(a, c)
    }
}

extension ChatModel {
    /// Runs one `shop` call: starts a watch or checks a listing, leaving a card after the answer.
    func shopAction(_ a: Arguments, found: (@MainActor () async -> FoundLinks.Known)? = nil, show: @MainActor (FactCard) -> Void = { _ in }, _ acted: @MainActor () -> Void = {}) async throws -> String {
        func sources() async -> FoundLinks.Known { if let found { await found() } else { await foundLinks() } }
        let action = a.text("action").trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let rawLink = a.text("link").trimmingCharacters(in: .whitespacesAndNewlines)
        let mark = ShopMoney.parseCents(a.text("mark")) ?? -1
        if action == "watch" {
            let given = ShopLinks.isLink(rawLink) ? ShopLinks.given(rawLink, await sources())?.url : nil, said = a.text("name").trimmingCharacters(in: .whitespacesAndNewlines)
            return await watch(given ?? "", said.isEmpty && !ShopLinks.isLink(rawLink) ? rawLink : said, asked: rawLink, ShopMoney.sum(a.text("mark"), home: ShopNameSearch.Home.of(SearchWhere.phone(app.settings.language).country).currency), show, acted)
        }
        if action == "check" {
            let link = ShopLinks.isLink(rawLink) ? rawLink : a.text("name").trimmingCharacters(in: .whitespacesAndNewlines)
            guard ShopLinks.isLink(link) else { return "Could not open this page." }
            guard let given = ShopLinks.given(link, await sources())?.url else { return "Nothing was checked: no search, page or message of this chat gave this link. Ask the user for the link of the listing." }
            let page: Web.Page
            do { page = try await app.plainPage(given) } catch { return "Could not open this page." }
            guard !page.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return "Caboose could not find a listing on this page." }
            guard let fields = await ShopReads.listingRead(app, title: page.title, text: page.text) else { return "Caboose could not find a listing on this page." }
            if fields.title.isEmpty && fields.priceCents < 0 && fields.seller.kind.isEmpty && fields.pay.isEmpty && fields.place.isEmpty { return "Caboose could not find a listing on this page." }
            var known = mark
            if known < 0 { known = app.shop.lowestWatchedPrice(matching: fields.title.isEmpty ? page.title : fields.title) ?? -1 }
            let host = Closed.host(of: page.url)
            let today = Day(.now, .current)
            let result = ListingCheck.of(fields, today: today.iso, knownCents: known, marketplace: ListingCheck.marketplace(host))
            let note = ShopListingNote(title: fields.title.isEmpty ? page.title : fields.title,
                price: fields.priceCents >= 0 ? ShopMoney.euro(fields.priceCents) : "", place: fields.place, host: host, url: page.url,
                lines: result.lines.map { ShopListingNote.Line(level: $0.level, text: $0.text.replacingOccurrences(of: ShopMoney.nbsp, with: " ")) }, at: Int64(Date.now.timeIntervalSince1970 * 1000))
            readShopCards.append((.shopListing, note.encode()))
            return "A listing card for \(note.title.isEmpty ? "this link" : note.title) is shown to the user. Nothing is bought or paid."
        }
        if action == "ideas" {
            let forWhom = a.text("for")
            let found = await sources()
            var leftOut = 0
            let ideas: [ShopIdeasNote.Idea] = (a.json["ideas"]?.items ?? []).compactMap { item in
                let idea = (item["idea"]?.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                guard !idea.isEmpty else { return nil }
                let price = (item["price"]?.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                let raw = (item["link"]?.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                let link = ShopLinks.given(raw, found).flatMap { GiftPage.web($0.url) ? $0 : nil }
                if link == nil, !raw.isEmpty { leftOut += 1 }
                return ShopIdeasNote.Idea(idea: String(idea.prefix(200)), price: String(price.prefix(80)), link: link?.url ?? "", from: link?.from.rawValue)
            }
            let capped = Array(ideas.prefix(12))
            guard !capped.isEmpty else { return "No gift ideas were shown. Ask the user what the person likes." }
            let target = self.chat.flatMap { GiftChats.of($0.id, app.links) } ?? GiftTarget()
            let note = ShopIdeasNote(kind: "ideas", forWhom: String(forWhom.prefix(120)), ideas: capped,
                occasion: target.occasion, title: target.title, day: target.day, eventKey: target.eventKey, person: target.person,
                at: Int64(Date.now.timeIntervalSince1970 * 1_000))
            readShopCards.append((.shopIdeas, note.encode()))
            acted()
            return "Gift ideas for \(forWhom.isEmpty ? "the person" : forWhom) are shown to the user. Prices are estimates, not deals. Nothing is kept until they tap Keep." + Self.leftOutLine(leftOut)
        }
        if action == "track" { return track(a, await sources(), acted) }
        return "Error: Use watch, check, ideas or track."
    }

    /// Starts the watch at once and draws its card, then waits for the first look, so that the answer can say what is watched.
    private func watch(_ link: String, _ name: String, asked: String, _ mark: ShopMoney.Sum?, _ show: @MainActor (FactCard) -> Void, _ acted: @MainActor () -> Void) async -> String {
        if link.isEmpty, name.isEmpty {
            return asked.isEmpty ? "Nothing is watched: ask the user what to watch." : "Nothing is watched: no message, web search or page in this chat gave that link. Call again with name, the product in the user's words."
        }
        scanning = "Looking in shops"
        defer { scanning = nil }
        let shop = app.shop, id = shop.startWatch(link.isEmpty ? name : link, target: mark)
        // The moment of the start names the watch, also after a backup went to another phone.
        var card = FactCard(FactCard.watch, at: app.store.priceWatch(id)?.createdAt ?? .now)
        card.title = name.isEmpty ? ShopName.of(Closed.host(of: link)) : name
        card.ref = id.uuidString; card.state = FactCard.set
        show(card)
        acted()
        await shop.lookDone(id)
        guard let s = shop.watchState(id) else {
            card.state = FactCard.out
            show(card)
            return "The user took the watch back. Nothing is watched."
        }
        return Self.said(s, searchOn: shop.canSearch)
    }

    private static func said(_ s: WatchState, searchOn: Bool) -> String {
        let w = s.watch
        let hears = w.targetCents >= 0 ? "The user hears when one costs \(WatchRules.money(w.targetCents, w.targetCurrency)) or less."
            + (s.apart.isEmpty ? "" : " But the shops found price in \(s.apart.joined(separator: ", ")), which Caboose does not compare with \(w.targetCurrency). Tell the user they can set a price in \(s.apart[0]).") : "The user hears when it is at least \(WatchRules.percent) percent under its lowest price so far."
        let now = switch s.shows(live: false, searchOn: searchOn) {
        case .items: "Caboose looks once a day. Now: \(s.chat). \(hears)"
        case .looking: "Caboose is still looking in shops."
        case .broad: "The words are very wide, so Caboose has not looked in shops yet. Ask the user for more exact words, or they can open the watch and tap Watch anyway."
        case .off: "Web search is off, so nothing was found yet. The watch stays and looks as soon as the user turns web search on."
        case .silent: "The web search does not answer right now, so nothing was found yet. The watch stays and tries again by itself."
        case .doubt: "Caboose is not sure that what it found fits, so nothing is watched yet. The user can open the watch and choose."
        case .link: WatchFaults.link(ShopCheck.PageFault(word: w.fault)) + " No price is watched yet. The user can open the watch and then the page."
        case .none: "Caboose found no shop with a price yet. The watch stays and looks again tomorrow. Other words may help."
        }
        return "The watch \"\(w.name)\" has started. " + now
    }

    private static func leftOutLine(_ n: Int) -> String {
        n == 0 ? "" : " \(n == 1 ? "1 link was" : "\(n) links were") left out: no web search or page read in this chat gave \(n == 1 ? "it" : "them"), or it was a page of search results. Do not give such a link in the answer."
    }

    /// The result says exactly what was set, or why nothing was, so the answer cannot claim a change that did not happen.
    func track(_ a: Arguments, _ links: FoundLinks.Known, _ acted: @MainActor () -> Void = {}) -> String {
        let named = a.text("order").trimmingCharacters(in: .whitespacesAndNewlines)
        let found = ShopTracking.find(named, in: app.store.orderPages())
        if found.isEmpty { return "Nothing was set: no kept order in Your shopping matches \"\(named)\". Ask the user which order it is." }
        if found.count > 1 { return "Nothing was set: several kept orders could be meant: " + found.map(\.shown).joined(separator: "; ") + ". Ask the user which one, then call again with order set to its name." }
        let f = found[0], name = f.shown
        if a.yes("remove") {
            guard app.shop.removeTracking(f) else { return "Nothing was taken out: the order \(name) has no parcel number the user gave." }
            acted()
            return "The parcel number the user gave is taken out of the order \(name)."
        }
        let parcel = a.text("parcel").trimmingCharacters(in: .whitespacesAndNewlines)
        if parcel.isEmpty { return "Nothing was set: give the parcel number, copied from the user's message." }
        let flat = parcel.filter { !$0.isWhitespace }
        let said = FolderTool.lines(entries).filter(\.mine).suffix(10)
        if !said.contains(where: { $0.text.filter { !$0.isWhitespace }.localizedCaseInsensitiveContains(flat) }) {
            return "Nothing was set: the parcel number \(parcel) is not in the user's messages. Ask them for it."
        }
        let raw = a.text("link").trimmingCharacters(in: .whitespacesAndNewlines), link = ShopLinks.given(raw, links)?.url ?? ""
        let carrier = ShopTracking.carrier(named: a.text("carrier"), number: parcel, link: link)
        let e = app.shop.setTracking(f, number: parcel, carrier: carrier, link: link)
        acted()
        let kept = !e.words.isEmpty
        let linkLine = !raw.isEmpty && !kept ? " The shared link was not kept: it is not the carrier's own tracking page for this number." : ""
        let track = kept || !carrier.isEmpty ? " The order page shows Track the parcel." : " No carrier is known, so the page shows the number to copy and no Track button."
        return "Parcel \(parcel)\(carrier.isEmpty ? "" : " with \(carrier)") is now on the order \(name).\(track)\(linkLine)"
    }
}
