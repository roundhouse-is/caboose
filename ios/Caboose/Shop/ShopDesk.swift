import Foundation
import SwiftData

/// Owns the shopping folder lifecycle, orders, watches, deals, and background look hooks.
@Observable final class ShopDesk {
    static let shoppingName = "Your shopping"

    @ObservationIgnored unowned let app: AppModel
    @ObservationIgnored private(set) lazy var chatOffers = ShopOrderOffers()
    var revision = 0

    init(_ app: AppModel) {
        self.app = app
    }

    func bump() { revision += 1 }

    var hasMailbox: Bool {
        !app.mail.all.filter(\.read).isEmpty
    }

    /// True when a mailbox is connected and the server's model list is either not loaded yet or has a chat model.
    var canFindOrders: Bool {
        guard hasMailbox else { return false }
        guard let list = app.list else { return true }
        return !list.models(for: .chat).isEmpty
    }

    var shoppingFolder: (folder: Folder, page: ShopPage)? {
        app.store.shoppingFolder()
    }

    /// Returns the existing Your shopping folder, or creates it kept with no guided steps.
    @discardableResult
    func openOrCreateShopping() -> Folder {
        if let existing = app.store.shoppingFolder() {
            return existing.0
        }
        let f = Folder(name: Self.shoppingName, at: .now)
        f.state = .kept
        app.store.context.insert(f)
        app.store.number(f)
        let page = ShopPage(folderId: f.id, role: "shopping")
        app.store.context.insert(page)
        try? app.store.context.save()
        bump()
        return f
    }

    struct FoundOrder: Identifiable, Sendable {
        var id: String
        var shopName: String
        var shopDomain: String
        var number: String
        var firstItem: String
        var orderedDay: Day?
        var mails: [FolderMail]
        var entries: [FolderEntry]
        var sure: Bool

        var title: String {
            firstItem.isEmpty ? (number.isEmpty ? shopName : "\(shopName) \(number)") : firstItem
        }
    }

    struct FindResult: Identifiable, Sendable {
        var id = UUID()
        var orders: [FoundOrder]
        var unsure: [FolderMail]
        var mailCount: Int
    }

    var finding = false
    var findResult: FindResult?
    var findFault = ""

    /// Searches the last 60 days of mail (at most 200 mails), runs `OrderRead`, groups by shop and order number, and joins carrier mails.
    func findOrders() async {
        guard hasMailbox, !finding else { return }
        finding = true
        findFault = ""
        defer { finding = false }

        do {
            let since = Day(.now, .current).plus(days: -60).iso
            let terms = ["order", "bestellung", "dispatch", "shipped", "versand", "parcel", "paket", "delivery", "lieferung", "tracking", "sendung", "refund", "return", "retoure"]
            let criteria = try terms.map { try ImapSearch.build(text: $0, after: since) }
            let (rawMails, _) = try await app.mail.desk.look(criteria, 30, only: nil)
            let unique = Array(rawMails.grouped(by: { $0.1.id.isBlank ? "\($0.0.id):\($0.1.uid)" : $0.1.id }).map { $0.all[0] }.prefix(200))

            let modelName = app.list?.helper ?? app.model(.chat)
            try await app.startModel(modelName) { _ in }
            let server = app.server
            let budget = app.budget(of: modelName)
            let maxOut = max(budget.maxOut, min(4_096, budget.window / 2))

            var byKey: [String: (shop: String, domain: String, number: String, mails: [FolderMail], entries: [FolderEntry], carrierDomains: Set<String>)] = [:]
            var keyOrder: [String] = []
            var carrierMails: [(mail: FolderMail, accepted: OrderRead.Accepted, answer: OrderRead.Answer)] = []
            var unsure: [FolderMail] = []
            var counted = 0

            for (box, m) in unique {
                var fm = Self.folderMail(box, m)
                fm.id = counted + 1
                counted += 1
                if fm.failed {
                    unsure.append(fm)
                    continue
                }
                if MailText.suspicious(fm.subject, fm.text) {
                    continue
                }
                let input = MailText.wrap(id: "m", from: fm.name.isBlank ? fm.sender : fm.name, subject: fm.subject, date: Day(fm.at, .current).iso, body: String(fm.text.prefix(4_000)))
                let raw = try await server.once(modelName, OrderRead.system, input, session: "shop-order", maxOut: maxOut, intent: "background").text
                guard let answer = OrderRead.decode(raw) else { continue }
                let kind = answer.kind.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
                guard !kind.isEmpty, kind != "none" else { continue }

                let accepted = OrderRead.accept(text: fm.text, sender: fm.sender, sentAt: fm.at, answer: answer, mailId: fm.id)
                if !accepted.doubt.isEmpty {
                    unsure.append(fm)
                    continue
                }

                let domain = Providers.domain(fm.sender).lowercased()
                let orderNo = accepted.kept.first { $0.kind == .number && $0.label == "order" }?.value ?? ""
                if !orderNo.isEmpty {
                    let key = "\(domain)|\(orderNo)"
                    if byKey[key] == nil {
                        keyOrder.append(key)
                        let shopName = answer.shop.isBlank ? (fm.name.isBlank ? domain : fm.name) : answer.shop
                        byKey[key] = (shopName, domain, orderNo, [], [], [])
                    }
                    fm.place = .inside
                    fm.number = orderNo
                    fm.read = true
                    fm.readAt = .now
                    byKey[key]?.mails.append(fm)
                    byKey[key]?.entries.append(contentsOf: accepted.kept)
                    for rawLink in MailOrderLinks.extract(from: fm.text) {
                        if let h = URLComponents(string: rawLink)?.host?.lowercased(), h != domain {
                            byKey[key]?.carrierDomains.insert(h)
                        }
                    }
                } else {
                    carrierMails.append((fm, accepted, answer))
                }
            }

            let fitOrders = keyOrder.compactMap { key -> OrderFit.Order? in
                guard let g = byKey[key] else { return nil }
                let parcel = g.entries.first { $0.kind == .number && $0.label == "tracking" }?.value ?? ""
                return OrderFit.Order(id: key, parcel: parcel, carrierDomains: Array(g.carrierDomains))
            }
            for item in carrierMails {
                let hit = OrderFit.carrier(sender: item.mail.sender, text: item.mail.text, orders: fitOrders)
                if !hit.isEmpty {
                    var cm = item.mail
                    cm.place = .inside
                    cm.byPerson = true
                    cm.read = true
                    cm.readAt = .now
                    byKey[hit]?.mails.append(cm)
                    byKey[hit]?.entries.append(contentsOf: item.accepted.kept)
                } else {
                    unsure.append(item.mail)
                }
            }

            let orders: [FoundOrder] = keyOrder.compactMap { key in
                guard let g = byKey[key] else { return nil }
                let firstItem = g.entries.first { $0.kind == .item }?.words ?? ""
                let ordered = g.entries.first { $0.kind == .stage && $0.value == "ordered" }?.at ?? g.mails.map(\.at).min()
                return FoundOrder(
                    id: key,
                    shopName: g.shop,
                    shopDomain: g.domain,
                    number: g.number,
                    firstItem: firstItem,
                    orderedDay: ordered.map { Day($0, .current) },
                    mails: g.mails,
                    entries: g.entries,
                    sure: true
                )
            }
            let matchedCount = orders.reduce(0) { $0 + $1.mails.count }
            findResult = FindResult(orders: orders, unsure: unsure, mailCount: matchedCount + unsure.count)
        } catch {
            findFault = app.told(error, "Could not search your mail for orders.")
        }
    }

    @discardableResult
    func keepFoundOrders(_ selected: Set<String>) -> (() -> Void) {
        guard let result = findResult else { return {} }
        let shopping = openOrCreateShopping()
        if let sp = app.store.shopPage(for: shopping.id) {
            sp.findAsked = 1
        }
        var createdIds: [UUID] = []
        for o in result.orders where selected.contains(o.id) {
            let f = createOrderFolder(
                shoppingId: shopping.id,
                shopName: o.shopName,
                shopDomain: o.shopDomain,
                orderNumber: o.number,
                firstItem: o.firstItem,
                mails: o.mails,
                entries: o.entries,
                foundAt: nil
            )
            createdIds.append(f.id)
        }
        findResult = nil
        try? app.store.context.save()
        bump()
        return { [weak self] in
            guard let self else { return }
            for id in createdIds {
                if let f = app.store.folder(id) { app.store.context.delete(f) }
                if let p = app.store.shopPage(for: id) { app.store.context.delete(p) }
            }
            try? app.store.context.save()
            bump()
        }
    }

    @discardableResult
    func createOrderFolder(
        shoppingId: UUID,
        shopName: String,
        shopDomain: String,
        orderNumber: String,
        firstItem: String,
        mails: [FolderMail],
        entries: [FolderEntry],
        foundAt: Date?
    ) -> Folder {
        let name = firstItem.isEmpty ? shopName : "\(shopName): \(firstItem)"
        let f = Folder(name: name, at: mails.map(\.at).min() ?? .now)
        f.state = .kept
        app.store.context.insert(f)
        app.store.number(f)

        var mailIdMap: [Int: Int] = [:]
        var remappedMails: [FolderMail] = []
        for m in mails {
            let newId = f.numbered()
            mailIdMap[m.id] = newId
            var copy = m
            copy.id = newId
            copy.place = .inside
            remappedMails.append(copy)
        }
        let remappedEntries = entries.map { e -> FolderEntry in
            var copy = e
            copy.id = f.numbered()
            if copy.mail > 0, let mapped = mailIdMap[copy.mail] {
                copy.mail = mapped
            }
            return copy
        }
        f.mails = remappedMails
        f.entries = remappedEntries
        f.said = Folder.none

        let page = ShopPage(
            folderId: f.id,
            role: "order",
            parentId: shoppingId,
            number: orderNumber,
            shop: shopDomain,
            foundAt: foundAt
        )
        app.store.context.insert(page)
        try? app.store.context.save()
        bump()
        return f
    }

    func markReceived(_ folder: Folder) {
        guard let page = app.store.shopPage(for: folder.id) else { return }
        page.receivedAt = .now
        try? app.store.context.save()
        bump()
    }

    func markKeeping(_ folder: Folder) {
        guard let page = app.store.shopPage(for: folder.id) else { return }
        page.keepingAt = .now
        try? app.store.context.save()
        bump()
    }

    /// Removes an auto-found order page (**Not an order**) and returns an Undo closure.
    @discardableResult
    func removeOrder(_ folder: Folder) -> (() -> Void) {
        let wasState = folder.state
        let oldPage = app.store.shopPage(for: folder.id)
        folder.state = .removed
        let oldFound = oldPage?.foundAt
        oldPage?.foundAt = nil
        try? app.store.context.save()
        bump()
        return { [weak self] in
            guard let self else { return }
            folder.state = wasState
            oldPage?.foundAt = oldFound
            try? app.store.context.save()
            bump()
        }
    }

    static func folderMail(_ b: Mailbox, _ m: Mail) -> FolderMail {
        let check = m.parsed.header("authentication-results")
        let refs = m.parsed.header("references") + " " + m.parsed.header("in-reply-to")
        var out = FolderMail()
        out.box = b.id
        out.uid = m.uid
        out.messageId = m.id
        out.refs = refs.split(whereSeparator: \.isWhitespace).map(String.init).grouped { $0 }.map(\.key)
        out.sender = m.from
        out.name = MailText.header(m.name)
        out.subject = MailText.header(m.subject)
        out.at = m.date ?? .distantPast
        out.text = MailText.clean(m.parsed.text)
        out.hosts = Array(m.parsed.links.compactMap { URLComponents(string: $0)?.host }.grouped { $0 }.map(\.key).prefix(40))
        out.own = m.from.lowercased() == b.address.lowercased() && check.isBlank
        out.newsletter = !m.parsed.header("list-id").isBlank || !m.parsed.header("list-unsubscribe").isBlank
        out.failed = FolderFit.failed(check)
        out.auto = Conversations.auto(m.parsed.header)
        return out
    }

    func dismissFindOrders() {
        guard let (_, page) = app.store.shoppingFolder() else { return }
        page.findAsked = 2
        try? app.store.context.save()
        bump()
    }
}
