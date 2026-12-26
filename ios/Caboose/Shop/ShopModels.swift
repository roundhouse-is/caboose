import Foundation
import SwiftData

/// Metadata for a shopping or order folder page. Stored separately so `Folder` gains no new properties.
@Model final class ShopPage {
    var folderId = UUID()
    /// `"shopping"` or `"order"`.
    var role = "shopping"
    /// Nil for `"shopping"`, the shopping folder's id for `"order"`.
    var parentId: UUID?
    /// Order number, sign by sign.
    var number = ""
    /// The shop's sender domain.
    var shop = ""
    /// 0 not yet asked, 1 yes, 2 no.
    var findAsked = 0
    /// Pause all watches on the shopping folder.
    var paused = false
    /// When the person tapped I have it.
    var receivedAt: Date?
    /// When the person tapped Keeping it.
    var keepingAt: Date?
    /// When a new order was found from mail; nil once seen or for orders kept by hand.
    var foundAt: Date?
    /// The Library folder made by Keep track of this.
    var trackId: UUID?
    /// When the person said It did not come.
    var missingAt: Date?
    /// When the person wrote to the shop about a late order, or said Not now.
    var lateAt: Date?
    /// `order`, `food` or `ride` (`Spend`). An order page with no decision model stays an order.
    var kind = "order"
    /// Who set `kind`: empty for code, `person`, `parcel` when a parcel mail moved it, `kept` after Undo of the once re-sort.
    var kindBy = ""
    /// When the person gave their word on `kind`.
    var kindAt: Date?
    /// The mail domain of the purchase's first mail, so the person's word follows later mails of that sender.
    var sender = ""
    /// Of the shopping page: when orders already kept were sorted once into food and rides.
    var sortedAt: Date?
    /// The hash of the file the person gave for a receipt, kept after its reading so the same file is one receipt.
    var receiptKey = ""

    init(
        folderId: UUID,
        role: String,
        parentId: UUID? = nil,
        number: String = "",
        shop: String = "",
        findAsked: Int = 0,
        paused: Bool = false,
        receivedAt: Date? = nil,
        keepingAt: Date? = nil,
        foundAt: Date? = nil,
        trackId: UUID? = nil,
        missingAt: Date? = nil,
        lateAt: Date? = nil,
        kind: String = "order",
        kindBy: String = "",
        kindAt: Date? = nil,
        sender: String = "",
        sortedAt: Date? = nil,
        receiptKey: String = ""
    ) {
        self.folderId = folderId
        self.role = role
        self.parentId = parentId
        self.number = number
        self.shop = shop
        self.findAsked = findAsked
        self.paused = paused
        self.receivedAt = receivedAt
        self.keepingAt = keepingAt
        self.foundAt = foundAt
        self.trackId = trackId
        self.missingAt = missingAt
        self.lateAt = lateAt
        self.kind = kind
        self.kindBy = kindBy
        self.kindAt = kindAt
        self.sender = sender
        self.sortedAt = sortedAt
        self.receiptKey = receiptKey
    }

    var isShopping: Bool { role == "shopping" }
    var isOrder: Bool { role == "order" }
    /// An order page that is a parcel order, not food or a ride.
    var isParcel: Bool { isOrder && kind == Spend.order }
    var isSpend: Bool { isOrder && kind != Spend.order }
}

/// One recorded price check on a watch. Stored as JSON in `ShopWatch.priceData`.
nonisolated struct ShopPrice: Codable, Equatable, Identifiable, Sendable {
    var id: Int
    var at: Date
    var cents: Int
    /// `-1` when delivery was not stated on the page.
    var deliveryCents: Int
    /// `-1` when no list/strikethrough price was stated on the page.
    var listCents: Int
    var currency: String
    /// `"page"`, `"same"`, `"person"`, `"model"` or `"mail"`.
    var source: String
    /// The shop's stated lowest price of the last 30 days, `-1` when not stated.
    var stated30Cents: Int
    /// The alert mail's key for a price from mail.
    var ref: String
    /// The shop said that it is sold out.
    var sold = false

    var totalCents: Int { deliveryCents >= 0 ? cents + deliveryCents : cents }

    init(id: Int, at: Date, cents: Int, deliveryCents: Int, listCents: Int, currency: String, source: String, stated30Cents: Int = -1, ref: String = "", sold: Bool = false) {
        self.id = id; self.at = at; self.cents = cents; self.deliveryCents = deliveryCents; self.listCents = listCents
        self.currency = currency; self.source = source; self.stated30Cents = stated30Cents; self.ref = ref; self.sold = sold
    }

    private enum CodingKeys: String, CodingKey { case id, at, cents, deliveryCents, listCents, currency, source, stated30Cents, ref, sold }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(Int.self, forKey: .id)
        at = try c.decode(Date.self, forKey: .at)
        cents = try c.decode(Int.self, forKey: .cents)
        deliveryCents = try c.decode(Int.self, forKey: .deliveryCents)
        listCents = try c.decode(Int.self, forKey: .listCents)
        currency = try c.decode(String.self, forKey: .currency)
        source = try c.decode(String.self, forKey: .source)
        stated30Cents = try c.decodeIfPresent(Int.self, forKey: .stated30Cents) ?? -1
        ref = try c.decodeIfPresent(String.self, forKey: .ref) ?? ""
        sold = try c.decodeIfPresent(Bool.self, forKey: .sold) ?? false
    }
}

/// What the person watches: a product or a kind of thing. Its pages are the `ShopWatch` rows that name it in `groupId`, and a gift idea
/// names it in `watchId`. It can stand here before its first page.
@Model final class PriceWatch {
    var id = UUID()
    var folderId = UUID()
    var name = ""
    /// The words that go to the web search. Empty: nothing is searched.
    var words = ""
    /// The page of a link of the person, when the watch began with one.
    var link = ""
    var targetCents = -1
    /// The currency the person named with `targetCents`. Pages in another one are not compared with it.
    var targetCurrency = "EUR"
    /// `WatchRules.one`, `WatchRules.each`, or empty while nobody answered.
    var kind = ""
    /// `"on"`, `"stopped"` or `"bought"`.
    var state = "on"
    var createdAt = Date.now
    /// Looks for more shops by itself. False for a link and for a watch from before, until the person asks for it.
    var more = true
    /// The day of the next look, as 2027-01-09.
    var nextDay = ""
    /// How many looks in a row found nothing.
    var empty = 0
    /// The last look that a web search answered.
    var lookedAt: Date?
    /// How the last look ended, see `fault`.
    var problem = ""
    /// Pages read by the last look.
    var read = 0
    var stillAt: Date?
    /// The order of something bought before, whose price for each piece is compared.
    var orderId: UUID?
    var unit = ""

    /// Empty, `WatchRules.stopped`, `.nothing`, `.silent`, `.broad`, `.off`, or why the page of `link` cannot be read. Not a stored name: Core
    /// Data has an `isFault` of its own.
    var fault: String { get { problem } set { problem = newValue } }
    var isOn: Bool { state == "on" }

    init(id: UUID = UUID(), folderId: UUID, name: String, words: String = "", link: String = "", targetCents: Int = -1, targetCurrency: String = "EUR", kind: String = "", state: String = "on", createdAt: Date = .now,
         more: Bool = true, nextDay: String = "", empty: Int = 0, lookedAt: Date? = nil, fault: String = "", read: Int = 0, stillAt: Date? = nil, orderId: UUID? = nil, unit: String = "") {
        self.id = id; self.folderId = folderId; self.name = name; self.words = words; self.link = link; self.targetCents = targetCents; self.targetCurrency = targetCurrency; self.kind = kind; self.state = state
        self.createdAt = createdAt; self.more = more; self.nextDay = nextDay; self.empty = empty; self.lookedAt = lookedAt; problem = fault; self.read = read; self.stillAt = stillAt
        self.orderId = orderId; self.unit = unit
    }
}

/// One shop page of a `PriceWatch`, read once a day.
@Model final class ShopWatch {
    var id = UUID()
    var folderId = UUID()
    var url = ""
    var host = ""
    var title = ""
    var currency = "EUR"
    /// Only in rows and backups from before `PriceWatch`, as is `stillAt`.
    var markCents = -1
    /// `"on"`, `"stopped"`, or one of the two below.
    var state = "on"
    /// The person took it out. It never comes back by itself.
    static let out = "out"
    /// Found, but not sure that it fits. It waits for the person and is not checked.
    static let doubt = "doubt"
    var createdAt = Date.now
    var checkedAt: Date?
    var etag = ""
    var modified = ""
    /// Not `fault`: CoreData has an internal Bool `isFault` that collides with a `String` property named `fault` at runtime.
    var problem = ""
    var faultSince: Date?
    /// The `PriceWatch` it belongs to.
    var groupId: UUID?
    /// When Still want this? was last answered Keep watching.
    var stillAt: Date?
    /// The order page it was bought on last.
    var orderId: UUID?
    /// How many pieces are in one pack, 1 when unknown.
    var pieces = 1
    /// The page or the person said how many pieces are in one pack.
    var piecesKnown = false
    /// The shop's word for one piece, like pair or piece.
    var unit = ""
    /// When a later look found it. Nil: it is there from the start, or the person added it.
    var foundAt: Date?
    /// What the person named and the page does not state, like Size not checked.
    var note = ""
    /// 1: the page may sell a used one, because the person asked for one or gave such a page. 0: only a new one. -1: from before, so the
    /// next check tells.
    var takesUsed = -1
    @Attribute(.externalStorage) var priceData = Data()

    var fault: String {
        get { problem }
        set { problem = newValue }
    }

    init(
        id: UUID = UUID(),
        folderId: UUID,
        url: String,
        host: String,
        title: String,
        currency: String = "EUR",
        markCents: Int = -1,
        state: String = "on",
        createdAt: Date = .now,
        checkedAt: Date? = nil,
        etag: String = "",
        modified: String = "",
        fault: String = "",
        faultSince: Date? = nil,
        groupId: UUID? = nil,
        stillAt: Date? = nil,
        orderId: UUID? = nil,
        pieces: Int = 1,
        piecesKnown: Bool = false,
        unit: String = "",
        foundAt: Date? = nil,
        note: String = "",
        takesUsed: Int = -1,
        priceData: Data = Data()
    ) {
        self.id = id
        self.folderId = folderId
        self.url = url
        self.host = host
        self.title = title
        self.currency = currency
        self.markCents = markCents
        self.state = state
        self.createdAt = createdAt
        self.checkedAt = checkedAt
        self.etag = etag
        self.modified = modified
        self.problem = fault
        self.faultSince = faultSince
        self.groupId = groupId
        self.stillAt = stillAt
        self.orderId = orderId
        self.pieces = pieces
        self.piecesKnown = piecesKnown
        self.unit = unit
        self.foundAt = foundAt
        self.note = note
        self.takesUsed = takesUsed
        self.priceData = priceData
    }

    var prices: [ShopPrice] {
        get { ((try? JSONDecoder().decode([ShopPrice].self, from: priceData)) ?? []).sorted { ($0.at, $0.id) < ($1.at, $1.id) } }
        set { priceData = newValue.isEmpty ? Data() : (try? JSONEncoder().encode(newValue)) ?? priceData }
    }

    var latestPrice: ShopPrice? { prices.last }
    var isOn: Bool { state == "on" }
}

/// A price that a check found cheaper, by the rules of `WatchRules.drops`.
@Model final class ShopDeal {
    var id = UUID()
    var watchId = UUID()
    var priceId = 0
    var cents = 0
    var at = Date.now
    var toldAt: Date?
    var lookedAt: Date?
    /// ISO day `YYYY-MM-DD`, empty when not snoozed.
    var laterUntil = ""
    var gone = false
    /// `mark`, `lowest` or `piece`.
    var verdict = "mark"
    /// The price without delivery of the lowest check before this one, or -1.
    var lowCents = -1
    static let mark = "mark", lowest = "lowest", piece = "piece"

    init(
        id: UUID = UUID(),
        watchId: UUID,
        priceId: Int,
        cents: Int,
        at: Date = .now,
        toldAt: Date? = nil,
        lookedAt: Date? = nil,
        laterUntil: String = "",
        gone: Bool = false,
        verdict: String = "mark",
        lowCents: Int = -1
    ) {
        self.id = id
        self.watchId = watchId
        self.priceId = priceId
        self.cents = cents
        self.at = at
        self.toldAt = toldAt
        self.lookedAt = lookedAt
        self.laterUntil = laterUntil
        self.gone = gone
        self.verdict = verdict
        self.lowCents = lowCents
    }
}

/// A price alert mail matched to a watch, or waiting to be asked about.
@Model final class ShopAlert {
    var id = UUID()
    /// The watch the alert was matched to; nil while unmatched.
    var watchId: UUID?
    var mailKey = ""
    var sender = ""
    var title = ""
    var currency = "EUR"
    /// `"asked"`, `"yes"` or `"no"`.
    var state = "asked"
    var cents = 0
    var at = Date.now

    init(id: UUID = UUID(), watchId: UUID? = nil, mailKey: String, sender: String, title: String, currency: String = "EUR", state: String = "asked", cents: Int, at: Date = .now) {
        self.id = id; self.watchId = watchId; self.mailKey = mailKey; self.sender = sender; self.title = title
        self.currency = currency; self.state = state; self.cents = cents; self.at = at
    }
}

extension Folder {
    /// An order page made from a receipt paper the person added, with no mail of its own.
    var isReceiptOrder: Bool {
        !mails.isEmpty && mails.allSatisfy(\.isPaper) && mails.contains(where: \.added)
    }
}

extension Store {
    var shopPages: [ShopPage] {
        (try? context.fetch(FetchDescriptor<ShopPage>())) ?? []
    }

    func shopPage(for folderId: UUID) -> ShopPage? {
        try? context.fetch(FetchDescriptor<ShopPage>(predicate: #Predicate { $0.folderId == folderId })).first
    }

    func shopPage(withReceiptKey key: String) -> ShopPage? {
        guard !key.isEmpty else { return nil }
        return shopPages.first { $0.isOrder && $0.receiptKey == key && folder($0.folderId)?.state == .kept }
    }

    func shoppingFolder() -> (Folder, ShopPage)? {
        for page in shopPages where page.isShopping {
            if let f = folder(page.folderId), f.state == .kept || f.state == .closed {
                return (f, page)
            }
        }
        return nil
    }

    func orderFolderIds() -> Set<UUID> {
        Set(shopPages.filter(\.isOrder).map(\.folderId))
    }

    func orderPages(parent parentId: UUID? = nil) -> [(Folder, ShopPage)] {
        let pages = shopPages.filter { $0.isOrder && (parentId == nil || $0.parentId == parentId) }
        return pages.compactMap { p in
            guard let f = folder(p.folderId), f.state == .kept || f.state == .closed else { return nil }
            return (f, p)
        }.sorted { $0.0.created > $1.0.created }
    }

    var allShopWatches: [ShopWatch] {
        (try? context.fetch(FetchDescriptor<ShopWatch>(sortBy: [SortDescriptor(\.createdAt)]))) ?? []
    }

    /// Every watch of the person, the newest first.
    var priceWatches: [PriceWatch] {
        (try? context.fetch(FetchDescriptor<PriceWatch>(sortBy: [SortDescriptor(\.createdAt, order: .reverse), SortDescriptor(\.id)]))) ?? []
    }

    func priceWatch(_ id: UUID?) -> PriceWatch? {
        guard let id else { return nil }
        return try? context.fetch(FetchDescriptor<PriceWatch>(predicate: #Predicate { $0.id == id })).first
    }

    /// The pages of a watch, also those that stopped, were taken out or wait for the person.
    func pages(of id: UUID) -> [ShopWatch] {
        (try? context.fetch(FetchDescriptor<ShopWatch>(predicate: #Predicate { $0.groupId == id }, sortBy: [SortDescriptor(\.createdAt), SortDescriptor(\.id)]))) ?? []
    }

    /// The pages that are checked: those that are on, of a watch that is on.
    var watched: [ShopWatch] {
        let on = Set(priceWatches.filter(\.isOn).map(\.id))
        return allShopWatches.filter { $0.isOn && ($0.groupId.map(on.contains) ?? false) }
    }

    /// The drops of the running watches that nobody looked at yet, the newest first.
    var openDeals: [ShopDeal] {
        let ids = Set(watched.map(\.id))
        return allShopDeals.filter { !$0.gone && $0.lookedAt == nil && ids.contains($0.watchId) }
    }

    /// Gives every watch from before a row of its own, under the id that its pages know it by. It looks for no new shops until the person
    /// asks. Also after a backup from before. Nothing changes when all have one.
    func settleWatches() {
        let all = allShopWatches
        let known = Set(priceWatches.map(\.id)), bare = all.filter { w in w.groupId.map { !known.contains($0) } ?? true }
        guard !bare.isEmpty else { return }
        for (id, pages) in Dictionary(grouping: bare, by: { $0.groupId ?? $0.id }) {
            guard let first = pages.first(where: { $0.id == id }) ?? pages.first else { continue }
            let state = pages.contains { $0.state == "on" } ? "on" : pages.contains { $0.state == "bought" } ? "bought" : "stopped"
            context.insert(PriceWatch(id: id, folderId: first.folderId, name: first.title, words: first.title, targetCents: first.markCents, targetCurrency: first.currency, kind: WatchRules.one, state: state,
                createdAt: pages.map(\.createdAt).min() ?? first.createdAt, more: false, stillAt: first.stillAt, orderId: first.orderId, unit: first.unit))
            for p in pages {
                p.groupId = id
                // The old form asked for the pieces in a pack of something bought before.
                if p.orderId != nil { p.piecesKnown = true }
                // A model may have read a day of delivery as its price, and it read pages in the browser too. So nobody knows what delivery
                // cost there, nor on the days after without a change, and such a page is read again, even when it did not change.
                var all = p.prices, read = false
                if all.contains(where: { $0.source == "model" }) { p.etag = ""; p.modified = "" }
                for i in all.indices {
                    if all[i].source != "same" { read = ["model", "browser"].contains(all[i].source) }
                    if read { all[i].deliveryCents = -1 }
                }
                p.prices = all
            }
        }
        let watchOf = Dictionary(all.compactMap { w in w.groupId.map { (w.id, $0) } }, uniquingKeysWith: { a, _ in a })
        for g in allShopGifts { if let w = g.watchId, !known.contains(w) { g.watchId = watchOf[w] } }
        try? context.save()
    }


    func shopWatch(_ id: UUID) -> ShopWatch? {
        try? context.fetch(FetchDescriptor<ShopWatch>(predicate: #Predicate { $0.id == id })).first
    }

    var allShopDeals: [ShopDeal] {
        (try? context.fetch(FetchDescriptor<ShopDeal>(sortBy: [SortDescriptor(\.at, order: .reverse)]))) ?? []
    }

    func shopDeals(for watchId: UUID) -> [ShopDeal] {
        allShopDeals.filter { $0.watchId == watchId }
    }

    func shopDeal(_ id: UUID) -> ShopDeal? {
        try? context.fetch(FetchDescriptor<ShopDeal>(predicate: #Predicate { $0.id == id })).first
    }

    var allShopAlerts: [ShopAlert] {
        (try? context.fetch(FetchDescriptor<ShopAlert>(sortBy: [SortDescriptor(\.at), SortDescriptor(\.id)]))) ?? []
    }

    func shopAlert(_ id: UUID) -> ShopAlert? {
        try? context.fetch(FetchDescriptor<ShopAlert>(predicate: #Predicate { $0.id == id })).first
    }

    func shopAlerts(for watchId: UUID) -> [ShopAlert] {
        allShopAlerts.filter { $0.watchId == watchId }
    }
}


/// One gift list row: an idea, a skip for one occasion and year, or a stop for good.
@Model final class ShopGift {
    var id = UUID()
    var folderId = UUID()
    var occasion = ""
    var title = ""
    var day = ""
    var eventKey = ""
    var person = ""
    var idea = ""
    var price = ""
    var link = ""
    var state = "idea"
    var watchId: UUID?
    var createdAt = Date.now
    /// What the looks in shops found for the idea, as the JSON of `GiftLook`. Empty until its page was opened.
    var look = ""

    static let birthday = "birthday", christmas = "christmas", other = "other"
    static let idea = "idea", bought = "bought", given = "given", skip = "skip", stop = "stop"

    init(id: UUID = UUID(), folderId: UUID, occasion: String, title: String, day: String = "", eventKey: String = "", person: String = "",
         idea: String = "", price: String = "", link: String = "", state: String = "idea", watchId: UUID? = nil, createdAt: Date = .now, look: String = "") {
        self.id = id; self.folderId = folderId; self.occasion = occasion; self.title = title; self.day = day
        self.eventKey = eventKey; self.person = person; self.idea = idea; self.price = price; self.link = link
        self.state = state; self.watchId = watchId; self.createdAt = createdAt; self.look = look
    }
}

extension Store {
    var allShopGifts: [ShopGift] {
        (try? context.fetch(FetchDescriptor<ShopGift>(sortBy: [SortDescriptor(\.createdAt), SortDescriptor(\.id)]))) ?? []
    }
    func shopGifts(for folderId: UUID) -> [ShopGift] { allShopGifts.filter { $0.folderId == folderId } }
    func shopGift(_ id: UUID) -> ShopGift? { allShopGifts.first { $0.id == id } }
}
