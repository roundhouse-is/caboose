import Foundation
import SwiftData

/// Shopping rows in a locked backup, keyed by `Folder.code` so both apps share one backup layout.
nonisolated struct ShopCopy: Codable, Sendable {
    struct Page: Codable, Sendable {
        var folderId: Int
        var role: String
        var parentId: Int
        var number: String
        var shop: String
        var findAsked: Int
        var paused: Bool
        var receivedAt: Int
        var keepingAt: Int
        var foundAt: Int
        var trackId: Int? = nil
        var missingAt: Int? = nil
        var lateAt: Int? = nil
        var kind: String? = nil
        var kindBy: String? = nil
        var kindAt: Int? = nil
        var sender: String? = nil
        var sortedAt: Int? = nil
        var receiptKey: String? = nil
    }

    struct Watch: Codable, Sendable {
        var id: Int
        var folderId: Int
        var url: String
        var host: String
        var title: String
        var currency: String
        var markCents: Int
        var state: String
        var createdAt: Int
        var checkedAt: Int
        var etag: String
        var modified: String
        var fault: String
        var faultSince: Int
        var groupId: Int? = nil
        var stillAt: Int? = nil
        var orderId: Int? = nil
        var pieces: Int? = nil
        var unit: String? = nil
        var piecesKnown: Bool? = nil
        var foundAt: Int? = nil
        var note: String? = nil
        var takesUsed: Int? = nil
    }

    /// What a person watches, with the names that Android gives to it. `Watch` is a page of it, which names it in `groupId`.
    struct Watched: Codable, Sendable {
        var id: Int
        var folderId: Int
        var name: String
        var words: String? = nil
        var link: String? = nil
        var targetCents: Int? = nil
        var targetCurrency: String? = nil
        var kind: String? = nil
        var state: String? = nil
        var createdAt: Int
        var more: Bool? = nil
        var nextDay: String? = nil
        var empty: Int? = nil
        var lookedAt: Int? = nil
        var fault: String? = nil
        var read: Int? = nil
        var stillAt: Int? = nil
        var orderId: Int? = nil
        var unit: String? = nil
    }

    struct Price: Codable, Sendable {
        var id: Int
        var watchId: Int
        var at: Int
        var cents: Int
        var deliveryCents: Int
        var listCents: Int
        var currency: String
        var source: String
        var stated30Cents: Int? = nil
        var ref: String? = nil
        var sold: Bool? = nil
    }

    struct Alert: Codable, Sendable {
        var id: Int
        var watchId: Int?
        var mailKey: String
        var sender: String
        var title: String
        var currency: String
        var state: String
        var cents: Int
        var at: Int
    }

    struct Gift: Codable, Sendable {
        var id: Int
        var folderId: Int
        var occasion: String
        var title: String
        var day: String
        var eventKey: String
        var person: String
        var idea: String
        var price: String
        var link: String
        var state: String
        var watchId: Int? = nil
        var createdAt: Int
        /// Absent in backups from before the gift idea had its own page.
        var look: String? = nil
    }

    struct Deal: Codable, Sendable {
        var id: Int
        var watchId: Int
        var priceId: Int
        var cents: Int
        var at: Int
        var toldAt: Int
        var lookedAt: Int
        var laterUntil: Int
        var gone: Bool
        var verdict: String
        var lowCents: Int? = nil
    }

    struct Waiting: Codable, Sendable {
        var folderId: Int
        var kind: String
        var key: String
        var since: Int
    }

    var pages: [Page] = []
    var watches: [Watch] = []
    var prices: [Price] = []
    var deals: [Deal] = []
    var alerts: [Alert]? = nil
    var gifts: [Gift]? = nil
    var waiting: [Waiting]? = nil
    /// Absent in backups from before a watch had a row of its own.
    var priceWatches: [Watched]? = nil

    @MainActor static func of(_ store: Store) -> ShopCopy? {
        let allPages = store.shopPages
        let allWatches = store.allShopWatches
        let allPrice = Array(store.priceWatches.reversed())
        let allDeals = store.allShopDeals
        let allGifts = store.allShopGifts
        guard !allPages.isEmpty || !allWatches.isEmpty || !allPrice.isEmpty || !allDeals.isEmpty || !allGifts.isEmpty else { return nil }

        let codeOf = Dictionary(store.shelf.map { ($0.id, $0.code) }, uniquingKeysWith: { a, _ in a })
        var out = ShopCopy()
        for p in allPages {
            guard let code = codeOf[p.folderId], code != 0 else { continue }
            let parentCode = p.parentId.flatMap { codeOf[$0] } ?? 0
            out.pages.append(Page(
                folderId: code,
                role: p.role,
                parentId: parentCode,
                number: p.number,
                shop: p.shop,
                findAsked: p.findAsked,
                paused: p.paused,
                receivedAt: p.receivedAt?.milliseconds ?? 0,
                keepingAt: p.keepingAt?.milliseconds ?? 0,
                foundAt: p.foundAt?.milliseconds ?? 0,
                trackId: p.trackId.flatMap { codeOf[$0] },
                missingAt: p.missingAt?.milliseconds,
                lateAt: p.lateAt?.milliseconds,
                kind: p.kind,
                kindBy: p.kindBy,
                kindAt: p.kindAt?.milliseconds ?? 0,
                sender: p.sender,
                sortedAt: p.sortedAt?.milliseconds ?? 0,
                receiptKey: p.receiptKey
            ))
        }

        var priceIds: [UUID: Int] = [:]
        out.priceWatches = []
        for (idx, w) in allPrice.enumerated() {
            guard let code = codeOf[w.folderId], code != 0 else { continue }
            priceIds[w.id] = idx + 1
            out.priceWatches?.append(Watched(id: idx + 1, folderId: code, name: w.name, words: w.words, link: w.link, targetCents: w.targetCents, targetCurrency: w.targetCurrency, kind: w.kind, state: w.state,
                createdAt: w.createdAt.milliseconds, more: w.more, nextDay: w.nextDay, empty: w.empty, lookedAt: w.lookedAt?.milliseconds ?? 0, fault: w.fault, read: w.read,
                stillAt: w.stillAt?.milliseconds ?? 0, orderId: w.orderId.flatMap { codeOf[$0] } ?? 0, unit: w.unit))
        }
        var watchIds: [UUID: Int] = [:]
        var priceKeyToId: [String: Int] = [:]
        var nextPriceId = 1
        for (idx, w) in allWatches.enumerated() {
            guard let code = codeOf[w.folderId], code != 0 else { continue }
            let wid = idx + 1
            watchIds[w.id] = wid
            out.watches.append(Watch(
                id: wid,
                folderId: code,
                url: w.url,
                host: w.host,
                title: w.title,
                currency: w.currency,
                markCents: w.markCents,
                state: w.state,
                createdAt: w.createdAt.milliseconds,
                checkedAt: w.checkedAt?.milliseconds ?? 0,
                etag: w.etag,
                modified: w.modified,
                fault: w.fault,
                faultSince: w.faultSince?.milliseconds ?? 0,
                groupId: w.groupId.flatMap { priceIds[$0] },
                stillAt: w.stillAt?.milliseconds,
                orderId: w.orderId.flatMap { codeOf[$0] },
                pieces: w.pieces,
                unit: w.unit,
                piecesKnown: w.piecesKnown,
                foundAt: w.foundAt?.milliseconds ?? 0,
                note: w.note,
                takesUsed: w.takesUsed
            ))
            for pr in w.prices {
                let pid = nextPriceId
                nextPriceId += 1
                priceKeyToId["\(w.id.uuidString):\(pr.id)"] = pid
                out.prices.append(Price(
                    id: pid,
                    watchId: wid,
                    at: pr.at.milliseconds,
                    cents: pr.cents,
                    deliveryCents: pr.deliveryCents,
                    listCents: pr.listCents,
                    currency: pr.currency,
                    source: pr.source,
                    stated30Cents: pr.stated30Cents ?? -1,
                    ref: pr.ref,
                    sold: pr.sold
                ))
            }
        }

        var nextDealId = 1
        for d in allDeals {
            guard let wid = watchIds[d.watchId] else { continue }
            let pid = priceKeyToId["\(d.watchId.uuidString):\(d.priceId)"] ?? 0
            let laterEpochDay = Day(d.laterUntil).map { Day("1970-01-01")!.days(to: $0) } ?? 0
            out.deals.append(Deal(
                id: nextDealId,
                watchId: wid,
                priceId: pid,
                cents: d.cents,
                at: d.at.milliseconds,
                toldAt: d.toldAt?.milliseconds ?? 0,
                lookedAt: d.lookedAt?.milliseconds ?? 0,
                laterUntil: max(0, laterEpochDay),
                gone: d.gone,
                verdict: d.verdict,
                lowCents: d.lowCents
            ))
            nextDealId += 1
        }
        var nextAlertId = 1
        out.alerts = []
        for a in store.allShopAlerts {
            guard let wid = a.watchId.flatMap({ watchIds[$0] }) else { continue }
            out.alerts?.append(Alert(id: nextAlertId, watchId: wid, mailKey: a.mailKey, sender: a.sender, title: a.title, currency: a.currency, state: a.state, cents: a.cents, at: a.at.milliseconds))
            nextAlertId += 1
        }
        var nextGiftId = 1
        out.gifts = []
        for g in allGifts {
            guard let code = codeOf[g.folderId], code != 0 else { continue }
            out.gifts?.append(Gift(id: nextGiftId, folderId: code, occasion: g.occasion, title: g.title, day: g.day, eventKey: g.eventKey,
                person: g.person, idea: g.idea, price: g.price, link: g.link, state: g.state,
                watchId: g.watchId.flatMap { priceIds[$0] }, createdAt: g.createdAt.milliseconds, look: g.look))
            nextGiftId += 1
        }
        out.waiting = store.allShopWaiting.compactMap { w in
            guard let code = codeOf[w.folderId], code != 0 else { return nil }
            return Waiting(folderId: code, kind: w.kind, key: w.key, since: w.since.milliseconds)
        }
        return out.pages.isEmpty && out.watches.isEmpty && (out.priceWatches?.isEmpty ?? true) && out.deals.isEmpty && (out.alerts?.isEmpty ?? true) && (out.gifts?.isEmpty ?? true) && (out.waiting?.isEmpty ?? true) ? nil : out
    }

    @MainActor func restore(into store: Store, folders: [Folder]) {
        for p in store.shopPages { store.context.delete(p) }
        for w in store.priceWatches { store.context.delete(w) }
        for w in store.allShopWatches { store.context.delete(w) }
        for d in store.allShopDeals { store.context.delete(d) }
        for a in store.allShopAlerts { store.context.delete(a) }
        for g in store.allShopGifts { store.context.delete(g) }
        for w in store.allShopWaiting { store.context.delete(w) }

        let byCode = Dictionary(folders.map { ($0.code, $0.id) }, uniquingKeysWith: { a, _ in a })
        for p in pages {
            guard let fid = byCode[p.folderId] else { continue }
            let parent = p.parentId != 0 ? byCode[p.parentId] : nil
            store.context.insert(ShopPage(
                folderId: fid,
                role: p.role,
                parentId: parent,
                number: p.number,
                shop: p.shop,
                findAsked: p.findAsked,
                paused: p.paused,
                receivedAt: p.receivedAt > 0 ? Date(milliseconds: p.receivedAt) : nil,
                keepingAt: p.keepingAt > 0 ? Date(milliseconds: p.keepingAt) : nil,
                foundAt: p.foundAt > 0 ? Date(milliseconds: p.foundAt) : nil,
                trackId: p.trackId.flatMap { byCode[$0] },
                missingAt: p.missingAt.flatMap { $0 > 0 ? Date(milliseconds: $0) : nil },
                lateAt: p.lateAt.flatMap { $0 > 0 ? Date(milliseconds: $0) : nil },
                kind: p.kind ?? "order",
                kindBy: p.kindBy ?? "",
                kindAt: p.kindAt.flatMap { $0 > 0 ? Date(milliseconds: $0) : nil },
                sender: p.sender ?? "",
                sortedAt: p.sortedAt.flatMap { $0 > 0 ? Date(milliseconds: $0) : nil },
                receiptKey: p.receiptKey ?? ""
            ))
        }

        let own = priceWatches ?? []
        var priceById: [Int: PriceWatch] = [:]
        for w in own {
            guard let fid = byCode[w.folderId] else { continue }
            let model = PriceWatch(folderId: fid, name: w.name, words: w.words ?? "", link: w.link ?? "", targetCents: w.targetCents ?? -1, targetCurrency: w.targetCurrency ?? "EUR", kind: w.kind ?? "", state: w.state ?? "on",
                createdAt: Date(milliseconds: w.createdAt), more: w.more ?? true, nextDay: w.nextDay ?? "", empty: w.empty ?? 0, lookedAt: (w.lookedAt ?? 0) > 0 ? Date(milliseconds: w.lookedAt!) : nil,
                fault: w.fault ?? "", read: w.read ?? 0, stillAt: (w.stillAt ?? 0) > 0 ? Date(milliseconds: w.stillAt!) : nil, orderId: w.orderId.flatMap { byCode[$0] }, unit: w.unit ?? "")
            store.context.insert(model)
            priceById[w.id] = model
        }
        var watchById: [Int: ShopWatch] = [:]
        var priceMap: [Int: Int] = [:]
        let pricesByWatch = Dictionary(grouping: prices, by: \.watchId)
        for w in watches {
            guard let fid = byCode[w.folderId] else { continue }
            let model = ShopWatch(
                folderId: fid,
                url: w.url,
                host: w.host,
                title: w.title,
                currency: w.currency,
                markCents: w.markCents,
                state: w.state,
                createdAt: Date(milliseconds: w.createdAt),
                checkedAt: w.checkedAt > 0 ? Date(milliseconds: w.checkedAt) : nil,
                etag: w.etag,
                modified: w.modified,
                fault: w.fault,
                faultSince: w.faultSince > 0 ? Date(milliseconds: w.faultSince) : nil,
                groupId: w.groupId.flatMap { priceById[$0]?.id },
                stillAt: w.stillAt.flatMap { $0 > 0 ? Date(milliseconds: $0) : nil },
                orderId: w.orderId.flatMap { byCode[$0] },
                pieces: w.pieces ?? 1,
                piecesKnown: w.piecesKnown ?? false,
                unit: w.unit ?? "",
                foundAt: (w.foundAt ?? 0) > 0 ? Date(milliseconds: w.foundAt!) : nil,
                note: w.note ?? "",
                takesUsed: w.takesUsed ?? -1
            )
            let wPrices = (pricesByWatch[w.id] ?? []).sorted { ($0.at, $0.id) < ($1.at, $1.id) }
            var decoded: [ShopPrice] = []
            for (idx, pr) in wPrices.enumerated() {
                let localId = idx + 1
                priceMap[pr.id] = localId
                decoded.append(ShopPrice(
                    id: localId,
                    at: Date(milliseconds: pr.at),
                    cents: pr.cents,
                    deliveryCents: pr.deliveryCents,
                    listCents: pr.listCents,
                    currency: pr.currency,
                    source: pr.source,
                    stated30Cents: pr.stated30Cents ?? -1,
                    ref: pr.ref ?? "",
                    sold: pr.sold ?? false
                ))
            }
            model.prices = decoded
            store.context.insert(model)
            watchById[w.id] = model
        }
        // A backup from before the watches had a row of their own: a page names the first page of its group.
        if own.isEmpty { for w in watches {
            guard let model = watchById[w.id], let gid = w.groupId, let group = watchById[gid], group.id != model.id else { continue }
            model.groupId = group.groupId ?? group.id
        } }
        for a in alerts ?? [] {
            guard let wid = a.watchId.flatMap({ watchById[$0] }) else { continue }
            store.context.insert(ShopAlert(watchId: wid.id, mailKey: a.mailKey, sender: a.sender, title: a.title, currency: a.currency, state: a.state, cents: a.cents, at: Date(milliseconds: a.at)))
        }
        for w in waiting ?? [] {
            guard let fid = byCode[w.folderId] else { continue }
            let since = Date(milliseconds: w.since)
            store.context.insert(ShopWaitItem(kind: w.kind, folderId: fid, key: w.key, since: since, failures: 0, nextAt: since, lastAt: nil))
        }

        for g in gifts ?? [] {
            guard let fid = byCode[g.folderId] else { continue }
            store.context.insert(ShopGift(id: UUID(), folderId: fid, occasion: g.occasion, title: g.title, day: g.day, eventKey: g.eventKey,
                person: g.person, idea: g.idea, price: g.price, link: g.link, state: g.state,
                watchId: g.watchId.flatMap { own.isEmpty ? watchById[$0]?.id : priceById[$0]?.id }, createdAt: Date(milliseconds: g.createdAt), look: g.look ?? ""))
        }
        let epoch = Day("1970-01-01")!
        for d in deals {
            guard let w = watchById[d.watchId] else { continue }
            let laterIso = d.laterUntil > 0 ? epoch.plus(days: d.laterUntil).iso : ""
            store.context.insert(ShopDeal(
                watchId: w.id,
                priceId: priceMap[d.priceId] ?? 0,
                cents: d.cents,
                at: Date(milliseconds: d.at),
                toldAt: d.toldAt > 0 ? Date(milliseconds: d.toldAt) : nil,
                lookedAt: d.lookedAt > 0 ? Date(milliseconds: d.lookedAt) : nil,
                laterUntil: laterIso,
                gone: d.gone,
                verdict: d.verdict,
                lowCents: d.lowCents ?? -1
            ))
        }
        try? store.context.save()
        store.settleWatches()
    }
}
