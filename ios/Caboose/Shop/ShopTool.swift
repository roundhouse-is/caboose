import Foundation

/// The shop tool: fixed description, one action drafts or checks and draws a card; never buys, pays or writes to a seller.
nonisolated enum ShopTool {
    static let name = "shop", label = "Help with shopping"

    static let description = "Shopping help. watch: draft a price watch for one product from its page link or its name; the app shows the draft and the user starts it with a tap. check: check a listing link from a marketplace or a shop for warning signs; the app shows the facts as a card. ideas: show gift ideas for one person as a card, each with a price range and maybe a link; the user keeps the ones they like. track: put the parcel number the user gives on a kept order in Your shopping, so its page can track the parcel; also to change or remove it. Never use it to buy, pay or write to a seller."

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
            ("action", .obj(("type", .string("string")), ("enum", .array([.string("watch"), .string("check"), .string("ideas"), .string("track")])), ("description", .string("watch: draft a price watch for one product from its page link or its name. check: check a listing link for warning signs. ideas: show gift ideas for one person as a card. track: set, change or remove the parcel number and carrier of a kept order, when the user gives one")))),
            ("link", .obj(("type", .string("string")), ("description", .string("The product page or listing link the user gave or shared. For track: the carrier's tracking link the user shared")))),
            ("order", .obj(("type", .string("string")), ("description", .string("For track: the kept order, by its product or shop as the user said it")))),
            ("parcel", .obj(("type", .string("string")), ("description", .string("For track: the parcel number, copied sign by sign from the user's message")))),
            ("carrier", .obj(("type", .string("string")), ("description", .string("For track: the carrier the user or their message names, like DHL")))),
            ("remove", .obj(("type", .string("boolean")), ("description", .string("For track: true to take out the parcel number the user gave")))),
            ("name", .obj(("type", .string("string")), ("description", .string("A product's name, for watch when the user named the product without a link")))),
            ("mark", .obj(("type", .string("string")), ("description", .string("The price the user named, like 90 EUR")))),
            ("for", .obj(("type", .string("string")), ("description", .string("Who the gift is for, as the user said it")))),
            ("ideas", ideas)
        )
        return .obj(("type", .string("object")), ("properties", props), ("required", .array([.string("action")])))
    }()

    static let tool = Tool(name: name, label: label, icon: "bag", description: description, usual: .auto, parameters: [], schema: schema) { a, c in
        try await c.shop(a, c.found, c.acted)
    }
}

extension ChatModel {
    /// Runs one `shop` call: drafts a watch or checks a listing, leaving a card after the answer.
    func shopAction(_ a: Arguments, found: (@MainActor () async -> FoundLinks.Known)? = nil, _ acted: @MainActor () -> Void = {}) async throws -> String {
        func sources() async -> FoundLinks.Known { if let found { await found() } else { await foundLinks() } }
        let action = a.text("action").trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let rawLink = a.text("link").trimmingCharacters(in: .whitespacesAndNewlines)
        let mark = ShopMoney.parseCents(a.text("mark")) ?? -1
        if action == "watch" {
            let given = ShopLinks.isLink(rawLink) ? ShopLinks.given(rawLink, await sources())?.url : nil, isLink = given != nil
            let said = a.text("name").trimmingCharacters(in: .whitespacesAndNewlines)
            let name = isLink ? "" : (said.isEmpty && !ShopLinks.isLink(rawLink) ? rawLink : said)
            let result: Result<AddWatchSheet.Draft, ShopCheck.PageFault>
            if let given {
                result = await app.shop.fetchDraft(urlString: given, markCents: mark, progress: { [weak self] line in self?.scanning = line })
            } else {
                if name.isEmpty { return "Ask the user for the product's link or its name." }
                if !app.shop.canSearch { return "No web search is set up, so a watch needs the product's link. Ask the user for it." }
                result = await app.shop.searchName(name, markCents: mark, progress: { [weak self] line in self?.scanning = line })
            }
            self.scanning = nil
            switch result {
            case .failure(let f):
                switch f {
                case .gone: return "The page says this is no longer listed. Tell the user; no watch was drafted."
                case .noPrice: return isLink ? "Caboose cannot read a price on this page, also not in its browser. The user can open the page and look." : "Caboose found no shop with a price for \(name). Ask the user for the product's link."
                case .search: return "The web search does not answer right now. Ask the user for the product's link."
                case .server: return isLink ? "Waiting for your server to read this page." : "The web search does not answer right now. Ask the user for the product's link."
                case .failed, .robots, .same: return "Caboose could not read this page, also not in its browser. The user can open the page and look."
                }
            case .success(let d):
                let note = ShopDraftNote.watch(title: d.title, product: d.name.isEmpty ? d.title : d.name, url: d.url, host: d.host, offer: d.offer, markCents: d.markCents,
                    picks: d.picks, orderId: d.orderId, pieces: d.pieces, piecesKnown: d.piecesKnown, unit: d.unit)
                readShopCards.append((.shopDraft, note.encode()))
                await app.shop.noteDraft(d)
                acted()
                return d.allPicks.count == 1 && !d.allPicks[0].doubt
                    ? "A draft watch for \(note.title) at \(note.host), \(ShopMoney.euro(note.picks[0].cents)) today, is shown to the user. Nothing is watched until they tap Watch it."
                    : "A draft watch for \(note.product) at \(note.allPicksCount) shops is shown to the user. Nothing is watched until they tap Watch it."
            }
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

extension ShopDraftNote {
    var allPicksCount: Int { picks.count }
}
extension ShopDesk {
    func noteDraft(_ draft: AddWatchSheet.Draft) {}
}
