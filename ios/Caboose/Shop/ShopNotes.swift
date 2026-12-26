import Foundation

/// A watch as a draft card of an old chat holds it. `picks` are its pages.
nonisolated struct WatchDraft: Equatable, Sendable {
    var title = "", host = "", url = ""
    var offer: PriceRead.Offer
    var markCents = -1
    var picks: [ShopNameSearch.Pick] = []
    var orderId: UUID?
    var pieces = 1, piecesKnown = false, unit = ""
    var name = ""

    var allPicks: [ShopNameSearch.Pick] { picks.isEmpty ? [ShopNameSearch.Pick(host: host, url: url, title: title, offer: offer)] : picks }
}

/// The watch draft card that a chat of an earlier version made, kept as JSON in an Entry's text.
nonisolated struct ShopDraftNote: Codable, Equatable, Sendable {
    struct Pick: Codable, Equatable, Sendable {
        var host = ""
        var url = ""
        var title = ""
        var cents = 0
        var deliveryCents = -1
        var listCents = -1
        var currency = "EUR"
        var etag = ""
        var modified = ""
        var ticked = true
        var doubt = false
        var source = "page"
        var stated30Cents = -1
    }

    var kind = "watch"
    var title = ""
    var product = ""
    var url = ""
    var host = ""
    var markCents = -1
    var picks: [Pick] = []
    var orderId: String?
    var pieces = 1
    var unit = ""
    var piecesKnown = false
    var state = "draft"
    var at: Int64 = 0

    func encode() -> String {
        let e = JSONEncoder(); e.outputFormatting = [.sortedKeys]
        return (try? e.encode(self)).map { String(decoding: $0, as: UTF8.self) } ?? "{}"
    }
    static func decode(_ text: String) -> ShopDraftNote? { try? JSONDecoder().decode(ShopDraftNote.self, from: Data(text.utf8)) }

    var draft: WatchDraft {
        let first = picks.first
        let offer = PriceRead.Offer(cents: first?.cents ?? 0, currency: first?.currency ?? "EUR", deliveryCents: first?.deliveryCents ?? -1, listCents: first?.listCents ?? -1, title: title)
        let p = picks.map { x in
            ShopNameSearch.Pick(host: x.host, url: x.url, title: x.title.isEmpty ? title : x.title,
                offer: PriceRead.Offer(cents: x.cents, currency: x.currency, deliveryCents: x.deliveryCents, listCents: x.listCents, title: x.title),
                etag: x.etag, modified: x.modified, ticked: x.ticked, doubt: x.doubt, source: x.source, stated30Cents: x.stated30Cents)
        }
        return WatchDraft(title: title, host: host, url: url, offer: offer, markCents: markCents,
            picks: p, orderId: orderId.flatMap(UUID.init(uuidString:)), pieces: pieces, piecesKnown: piecesKnown, unit: unit, name: product)
    }
    static func watch(title: String, product: String, url: String, host: String, offer: PriceRead.Offer, markCents: Int, picks: [ShopNameSearch.Pick] = [], orderId: UUID? = nil, pieces: Int = 1, piecesKnown: Bool = false, unit: String = "") -> ShopDraftNote {
        let all = picks.isEmpty ? [ShopNameSearch.Pick(host: host, url: url, title: title, offer: offer)] : picks
        return ShopDraftNote(kind: "watch", title: title, product: product, url: url, host: host, markCents: markCents,
            picks: all.map { p in Pick(host: p.host, url: p.url, title: p.title, cents: p.offer.cents, deliveryCents: p.offer.deliveryCents, listCents: p.offer.listCents,
                currency: p.offer.currency, etag: p.etag, modified: p.modified, ticked: p.ticked, doubt: p.doubt, source: p.source, stated30Cents: p.stated30Cents) },
            orderId: orderId?.uuidString, pieces: pieces, unit: unit, piecesKnown: piecesKnown, state: "draft", at: Int64(Date.now.timeIntervalSince1970 * 1000))
    }
}

/// The listing check card drawn under an answer.
nonisolated struct ShopListingNote: Codable, Equatable, Sendable {
    struct Line: Codable, Equatable, Sendable { var level = "", text = "" }
    var title = "", price = "", place = "", host = "", url = ""
    var lines: [Line] = []
    var at: Int64 = 0
    func encode() -> String {
        let e = JSONEncoder(); e.outputFormatting = [.sortedKeys]
        return (try? e.encode(self)).map { String(decoding: $0, as: UTF8.self) } ?? "{}"
    }
    static func decode(_ text: String) -> ShopListingNote? { try? JSONDecoder().decode(ShopListingNote.self, from: Data(text.utf8)) }
}
