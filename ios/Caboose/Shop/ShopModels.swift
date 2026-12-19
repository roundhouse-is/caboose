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
        lateAt: Date? = nil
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
    }

    var isShopping: Bool { role == "shopping" }
    var isOrder: Bool { role == "order" }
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
    /// `"page"`, `"same"`, or `"person"`.
    var source: String

    var totalCents: Int { deliveryCents >= 0 ? cents + deliveryCents : cents }
}

/// A product page watched once a day for price drops.
@Model final class ShopWatch {
    var id = UUID()
    var folderId = UUID()
    var url = ""
    var host = ""
    var title = ""
    var currency = "EUR"
    /// `-1` when the person left the target price empty.
    var markCents = -1
    /// `"on"`, `"stopped"`, or `"bought"`.
    var state = "on"
    var createdAt = Date.now
    var checkedAt: Date?
    var etag = ""
    var modified = ""
    /// Not `fault`: CoreData has an internal Bool `isFault` that collides with a `String` property named `fault` at runtime.
    var problem = ""
    var faultSince: Date?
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
        self.priceData = priceData
    }

    var prices: [ShopPrice] {
        get { ((try? JSONDecoder().decode([ShopPrice].self, from: priceData)) ?? []).sorted { ($0.at, $0.id) < ($1.at, $1.id) } }
        set { priceData = newValue.isEmpty ? Data() : (try? JSONEncoder().encode(newValue)) ?? priceData }
    }

    var latestPrice: ShopPrice? { prices.last }
    var isOn: Bool { state == "on" }
}

/// A verdict deal row produced when a watch check meets a mark or reaches a new lowest price.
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
    /// `"mark"` or `"lowest"`.
    var verdict = "mark"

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
        verdict: String = "mark"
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

    func shopWatches(for folderId: UUID) -> [ShopWatch] {
        allShopWatches.filter { $0.folderId == folderId }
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
}
