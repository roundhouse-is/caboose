import Foundation

/// Routing rules for new order and carrier mails arriving after Your shopping is open.
nonisolated enum ShopLook {
    enum Route: Equatable, Sendable {
        case existing(UUID)
        case carrier(UUID)
        case newOrder(shopName: String, shopDomain: String, number: String, firstItem: String)
        case ignore
    }

    static func fitOrders(_ existing: [(Folder, ShopPage)]) -> [OrderFit.Order] {
        existing.compactMap { folder, page -> OrderFit.Order? in
            let parcel = folder.entries.first { $0.kind == .number && $0.label == "tracking" && !$0.gone }?.value ?? ""
            guard !parcel.isEmpty else { return nil }
            let shop = page.shop.lowercased()
            let carrierDomains = folder.mails.filter { !$0.own && !$0.failed }.flatMap { m -> [String] in
                let links = MailOrderLinks.extract(from: m.text)
                return links.compactMap { URLComponents(string: $0)?.host?.lowercased() }.filter { h in !shop.isEmpty && !TrackLink.hostMatches(h, domain: shop) }
            }
            return OrderFit.Order(id: folder.id.uuidString, parcel: parcel, carrierDomains: carrierDomains)
        }
    }

    /// A kept order as a piece of `OrderGroup`, by its folder id: the shop and item of its name, its number, first mail and parcel.
    static func piece(_ f: Folder, _ p: ShopPage) -> OrderGroup.Piece {
        let name = f.shown
        let shop = name.split(separator: ":", maxSplits: 1).first.map { String($0).trimmingCharacters(in: .whitespaces) } ?? name
        let item = name.contains(": ") ? String(name[name.range(of: ": ")!.upperBound...]).trimmingCharacters(in: .whitespaces) : ""
        let parcel = f.entries.last { $0.kind == .number && $0.label == "tracking" && !$0.gone }?.value ?? ""
        return OrderGroup.Piece(id: f.id.uuidString, shop: shop, number: p.number, item: item, day: Day(f.mails.map(\.at).min() ?? f.created, .current).iso, parcel: parcel)
    }

    static func route(
        mail: FolderMail,
        accepted: OrderRead.Accepted,
        answer: OrderRead.Answer,
        existing: [(Folder, ShopPage)]
    ) -> Route {
        let kind = answer.kind.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !kind.isEmpty, kind != "none" else { return .ignore }

        let orderNo = accepted.kept.first { $0.kind == .number && $0.label == "order" }?.value ?? ""
        let parcel = accepted.kept.first { $0.kind == .number && $0.label == "tracking" }?.value ?? ""
        let shop = ShopGate.shop(answer: answer.shop, mail: mail)
        let firstItem = accepted.kept.first { $0.kind == .item }?.words ?? ""
        // A new mail joins the kept order it is part of, by its number, its parcel, or its shop and item on close days.
        let me = OrderGroup.Piece(id: "", shop: shop.name, number: orderNo, item: firstItem, day: Day(mail.at, .current).iso, parcel: parcel, delivery: accepted.delivery)
        let kept = OrderGroup.group(existing.map { piece($0.0, $0.1) } + [me]).groups.first { $0.ids.contains("") }?.ids.first { !$0.isEmpty }
        if let kept, let id = UUID(uuidString: kept) { return accepted.delivery ? .carrier(id) : .existing(id) }

        if accepted.delivery {
            // A delivery update is no order of its own: it joins the order its parcel names, or is left out.
            return UUID(uuidString: OrderFit.carrier(sender: mail.sender, text: mail.text, orders: fitOrders(existing))).map { .carrier($0) } ?? .ignore
        }
        if !orderNo.isEmpty, !mail.failed, accepted.doubt.isEmpty {
            return .newOrder(shopName: shop.name, shopDomain: shop.domain, number: orderNo, firstItem: firstItem)
        }
        return .ignore
    }
}

extension ShopDesk {
    /// Checks new mails since Your shopping was last checked, routing updates and creating new order pages with `foundAt`.
    func lookForNewOrders() async {
        guard let (shopping, page) = app.store.shoppingFolder(), shopping.state == .kept, hasMailbox, app.ready else { return }
        mergeSameOrders()
        let start = Date.now
        let since = Day(shopping.checked, .current).plus(days: -2).iso
        let terms = ["order", "bestellung", "dispatch", "shipped", "versand", "parcel", "paket", "delivery", "lieferung", "tracking", "sendung", "refund", "return", "retoure", "alert", "alarm", "Preisalarm", "Preiswecker", "price"]
        guard let criteria = try? terms.map({ try ImapSearch.build(text: $0, after: since) }),
              let (rawMails, missed) = try? await app.mail.desk.look(criteria, 20, only: nil) else { return }

        let existing = app.store.orderPages(parent: shopping.id)
        var knownIds = Set(existing.flatMap { $0.0.mails.map(\.messageId) }.filter { !$0.isEmpty })
        let unique = rawMails.grouped(by: { $0.1.id.isBlank ? "\($0.0.id):\($0.1.uid)" : $0.1.id }).map { $0.all[0] }
        let modelName = app.list?.helper ?? app.model(.chat)
        guard (try? await app.startModel(modelName) { _ in }) != nil else { return }
        let server = app.server
        let budget = app.budget(of: modelName)
        let maxOut = max(budget.maxOut, min(4_096, budget.window / 2))

        for (box, m) in unique where !m.id.isBlank && !knownIds.contains(m.id) {
            guard !Task.isCancelled else { break }
            var fm = ShopGate.judged(Self.folderMail(box, m))
            fm.id = 1
            if MailText.suspicious(fm.subject, fm.text) { continue }
            let input = MailText.wrap(id: "m", from: fm.name.isBlank ? fm.sender : fm.name, subject: fm.subject, date: Day(fm.at, .current).iso, body: String(fm.text.prefix(4_000)))
            guard let raw = try? await server.once(modelName, OrderRead.system, input, session: "shop-look", maxOut: maxOut, intent: "background").text,
                  let answer = OrderRead.decode(raw) else { continue }
            let current = app.store.orderPages(parent: shopping.id)
            let checked = OrderFit.carrierChecked(sender: fm.sender, text: fm.text, failed: fm.failed, orders: ShopLook.fitOrders(current))
            if answer.kind.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == "alert" {
                await lookAlert(fm, now: Date.now)
                continue
            }
            if OrderRead.isBooking(answer) { continue }
            let accepted = OrderRead.accept(text: fm.text, sender: fm.sender, sentAt: fm.at, answer: answer, mailId: fm.id, carrierChecked: checked)
            switch ShopLook.route(mail: fm, accepted: accepted, answer: answer, existing: current) {
            case .existing(let folderId):
                guard let target = app.store.folder(folderId) else { continue }
                var copy = fm
                copy.id = target.numbered()
                copy.place = .inside
                copy.read = true
                copy.readAt = start
                target.mails = target.mails + [copy]
                target.entries += accepted.stored.map { e in var e = e; e.id = target.numbered(); e.mail = copy.id; return e }
                target.said = ""
                app.store.settleSpend(target)
                knownIds.insert(m.id)
            case .carrier(let folderId):
                guard let target = app.store.folder(folderId) else { continue }
                var copy = fm
                copy.id = target.numbered()
                copy.place = .inside
                copy.byPerson = true
                copy.why = nil
                copy.read = true
                copy.readAt = start
                target.mails = target.mails + [copy]
                target.entries += accepted.stored.map { e in var e = e; e.id = target.numbered(); e.mail = copy.id; return e }
                target.said = ""
                app.store.settleSpend(target)
                knownIds.insert(m.id)
            case .newOrder(let shopName, let shopDomain, let number, let firstItem):
                _ = createOrderFolder(
                    shoppingId: shopping.id,
                    shopName: shopName,
                    shopDomain: shopDomain,
                    orderNumber: number,
                    firstItem: firstItem,
                    mails: [fm],
                    entries: accepted.stored,
                    foundAt: start
                )
                knownIds.insert(m.id)
            case .ignore:
                break
            }
        }
        _ = page
        if missed.isEmpty {
            shopping.checked = start
        }
        try? app.store.context.save()
        bump()
    }

    /// Kept orders that are one order become one: the oldest takes the mails and what was read in them from the others, which are removed.
    /// An order kept before mails of one order were joined, and its updates kept as orders of their own, merges this way when the folder is read.
    func mergeSameOrders() {
        guard let (shopping, _) = app.store.shoppingFolder() else { return }
        let pages = app.store.orderPages(parent: shopping.id)
        let byId = Dictionary(pages.map { ($0.0.id.uuidString, $0) }, uniquingKeysWith: { a, _ in a })
        let groups = OrderGroup.group(pages.map { ShopLook.piece($0.0, $0.1) }).groups.filter { $0.ids.count > 1 }
        guard !groups.isEmpty else { return }
        func key(_ m: FolderMail) -> String { m.messageId.isEmpty ? "\(m.box):\(m.uid):\(m.at.timeIntervalSince1970):\(m.subject)" : m.messageId }
        for g in groups {
            guard let (keep, keepPage) = byId[g.ids[0]] else { continue }
            var known = Set(keep.mails.map(key))
            for id in g.ids.dropFirst() {
                guard let (other, otherPage) = byId[id] else { continue }
                var moved: [FolderMail] = [], map: [Int: Int] = [:]
                for m in other.mails where known.insert(key(m)).inserted {
                    var c = m
                    c.id = keep.numbered()
                    map[m.id] = c.id
                    moved.append(c)
                }
                keep.mails = keep.mails + moved
                keep.entries += other.entries.compactMap { e in
                    guard let n = map[e.mail] else { return nil }
                    var e = e
                    e.id = keep.numbered()
                    e.mail = n
                    return e
                }
                app.store.context.delete(other)
                app.store.context.delete(otherPage)
            }
            if keepPage.number.isEmpty, !g.number.isEmpty { keepPage.number = g.number }
            keep.said = ""
        }
        try? app.store.context.save()
        bump()
    }
}
