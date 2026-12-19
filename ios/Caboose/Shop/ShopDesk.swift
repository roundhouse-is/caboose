import Foundation
import SwiftData

/// Owns the shopping folder lifecycle, orders, watches, deals, and background look hooks.
@Observable final class ShopDesk: Woken {
    static let shoppingName = "Your shopping"

    @ObservationIgnored unowned let app: AppModel
    @ObservationIgnored private(set) lazy var chatOffers = ShopOrderOffers()
    @ObservationIgnored lazy var checker = ShopCheck(defaults: app.defaults)
    @ObservationIgnored private var wakeTask: Task<Void, Never>?
    var revision = 0
    var skipAutoCheck = false
    #if DEBUG
    var seedWatchDraft: AddWatchSheet.Draft?
    #endif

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

    /// Searches the last `days` of mail (at most `maxMails` mails read), runs `OrderRead`, groups by shop and order number, and joins carrier mails.
    func findOrders(days: Int = 60, maxMails: Int = 200, only: Set<Int>? = nil) async {
        guard hasMailbox, !finding else { return }
        finding = true
        findFault = ""
        defer { finding = false }

        do {
            let since = Day(.now, .current).plus(days: -days).iso
            let terms = ["order", "bestellung", "dispatch", "shipped", "versand", "parcel", "paket", "delivery", "lieferung", "tracking", "sendung", "refund", "return", "retoure"]
            let criteria = try terms.map { try ImapSearch.build(text: $0, after: since) }
            let perTerm = max(30, (maxMails + terms.count - 1) / terms.count)
            let use = only ?? app.store.shoppingFolder()?.0.boxIds ?? Set(app.mail.all.filter(\.read).map(\.id))
            if use.isEmpty {
                findResult = FindResult(orders: [], unsure: [], mailCount: 0)
                return
            }
            let (rawMails, _) = try await app.mail.desk.look(criteria, perTerm, only: use)
            let unique = Array(rawMails.grouped(by: { $0.1.id.isBlank ? "\($0.0.id):\($0.1.uid)" : $0.1.id }).map { $0.all[0] }.prefix(maxMails))

            let modelName = app.list?.helper ?? app.model(.chat)
            try await app.startModel(modelName) { _ in }
            let server = app.server
            let budget = app.budget(of: modelName)
            let maxOut = max(budget.maxOut, min(4_096, budget.window / 2))

            var byKey: [String: (shop: String, domain: String, number: String, mails: [FolderMail], entries: [FolderEntry], carrierDomains: Set<String>)] = [:]
            var keyOrder: [String] = []
            var carrierPending: [(mail: FolderMail, answer: OrderRead.Answer)] = []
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
                let domain = Providers.domain(fm.sender).lowercased()
                let orderNo = accepted.kept.first { $0.kind == .number && $0.label == "order" }?.value ?? ""
                if orderNo.isEmpty {
                    carrierPending.append((fm, answer))
                    continue
                }
                if !accepted.doubt.isEmpty {
                    unsure.append(fm)
                    continue
                }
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
            }

            let fitOrders = keyOrder.compactMap { key -> OrderFit.Order? in
                guard let g = byKey[key] else { return nil }
                let parcel = g.entries.first { $0.kind == .number && $0.label == "tracking" }?.value ?? ""
                return OrderFit.Order(id: key, parcel: parcel, carrierDomains: Array(g.carrierDomains))
            }
            for item in carrierPending {
                let checked = OrderFit.carrierChecked(sender: item.mail.sender, text: item.mail.text, failed: item.mail.failed, orders: fitOrders)
                let accepted = OrderRead.accept(text: item.mail.text, sender: item.mail.sender, sentAt: item.mail.at, answer: item.answer, mailId: item.mail.id, carrierChecked: checked)
                if !accepted.doubt.isEmpty {
                    unsure.append(item.mail)
                    continue
                }
                let hit = OrderFit.carrier(sender: item.mail.sender, text: item.mail.text, orders: fitOrders)
                if !hit.isEmpty {
                    var cm = item.mail
                    cm.place = .inside
                    cm.byPerson = true
                    cm.read = true
                    cm.readAt = .now
                    byKey[hit]?.mails.append(cm)
                    byKey[hit]?.entries.append(contentsOf: accepted.kept)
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
        f.said = ""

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
        page.missingAt = nil
        page.lateAt = nil
        let old = folder.entries
        folder.entries = old.filter { !Self.didNotCome($0) }
        if folder.entries.count != old.count { folder.settle() }
        try? app.store.context.save()
        bump()
    }

    static func didNotCome(_ e: FolderEntry) -> Bool {
        e.kind == .event && e.mail == 0 && e.words.hasPrefix("You said it did not come")
    }

    /// Marks that the person wrote to the shop, with an Undo that puts the order back in Your turn.
    @discardableResult
    func markAsked(_ folder: Folder) -> (() -> Void)? {
        guard let page = app.store.shopPage(for: folder.id), page.lateAt == nil else { return nil }
        page.lateAt = .now
        try? app.store.context.save()
        bump()
        return { [weak self] in
            guard let self else { return }
            if let p = app.store.shopPage(for: folder.id) {
                p.lateAt = nil
                try? app.store.context.save()
            }
            bump()
        }
    }

    func clearAsked(_ folder: Folder) {
        guard let page = app.store.shopPage(for: folder.id), page.lateAt != nil else { return }
        page.lateAt = nil
        try? app.store.context.save()
        bump()
    }

    /// Adds a receipt paper as an order page with no delivery parts. Gives the page and an Undo that removes it.
    @discardableResult
    func addReceipt(_ data: [Data], how: FolderPaper, name: String = "") async throws -> (folder: Folder, undo: () -> Void) {
        let shopping = openOrCreateShopping()
        let folder = createOrderFolder(
            shoppingId: shopping.id,
            shopName: "Receipt",
            shopDomain: "",
            orderNumber: "",
            firstItem: "",
            mails: [],
            entries: [],
            foundAt: nil
        )
        do {
            let work = app.folders.work
            try await work.addPaper(folder.id, how, data, name: name)
            _ = try? await work.keepPapers(folder.id)
            try await work.read(folder.id)
        } catch {
            if let f = app.store.folder(folder.id) {
                f.state = .removed
                app.store.context.delete(f)
            }
            if let p = app.store.shopPage(for: folder.id) { app.store.context.delete(p) }
            try? app.store.context.save()
            FolderFiles.tidy(app.store)
            bump()
            throw error
        }
        try? app.store.context.save()
        bump()
        let id = folder.id
        return (folder, { [weak self] in
            guard let self else { return }
            if let f = app.store.folder(id) {
                f.state = .removed
                app.store.context.delete(f)
            }
            if let p = app.store.shopPage(for: id) { app.store.context.delete(p) }
            try? app.store.context.save()
            FolderFiles.tidy(app.store)
            bump()
        })
    }

    /// Marks the order as not arrived and notes it on the timeline.
    @discardableResult
    func markMissing(_ folder: Folder) -> (() -> Void)? {
        guard let page = app.store.shopPage(for: folder.id), page.missingAt == nil else { return nil }
        let prev = page.missingAt
        let oldEntries = folder.entries
        page.missingAt = .now
        let stamp = Date.now
        var e = FolderEntry(kind: .event, words: "You said it did not come, \(ActionRules.dayText(Day(stamp, .current)))", quote: "", mail: 0, at: stamp)
        e.id = folder.numbered()
        e.fix = .mine
        e.fixed = .now
        folder.entries = folder.entries + [e]
        folder.settle()
        try? app.store.context.save()
        bump()
        return { [weak self] in
            guard let self else { return }
            page.missingAt = prev
            folder.entries = oldEntries
            folder.settle()
            try? app.store.context.save()
            bump()
        }
    }

    func markKeeping(_ folder: Folder) {
        guard let page = app.store.shopPage(for: folder.id) else { return }
        page.keepingAt = .now
        try? app.store.context.save()
        bump()
    }

    /// Makes a Library folder from the order's mails and papers as Keep track of this, named as the order page and joined to it.
    @discardableResult
    func keepTrack(of orderFolder: Folder) async throws -> Folder {
        guard let page = app.store.shopPage(for: orderFolder.id) else { throw ToolFault("This order is no longer here.") }
        guard hasMailbox else { throw ToolFault("Connect a mailbox to keep this order in its own folder.") }
        let orderMails = orderFolder.mails.filter { !$0.isPaper && !$0.own && $0.box > 0 && $0.uid > 0 }
        guard let seed = orderMails.max(by: { $0.at < $1.at }) else { throw ToolFault("This order has no mail to start a folder with.") }
        guard let box = app.mail.all.first(where: { $0.id == seed.box }), let mail = try await app.mail.desk.whole(seed.box, seed.uid) else {
            throw ToolFault("This order's mail is no longer in your mailbox.")
        }
        let work = app.folders.work
        guard let tracked = try await work.from(box, mail) else { throw ToolFault("No folder could be made from this order's mail.") }
        tracked.state = .kept
        tracked.name = orderFolder.shown
        tracked.given = ""
        let known = Set(tracked.mails.filter { !$0.messageId.isEmpty }.map(\.messageId))
        for fm in orderMails where !known.contains(fm.messageId) && fm.messageId != seed.messageId {
            guard app.mail.desk.reads(fm.box), let got = try? await app.mail.desk.whole(fm.box, fm.uid),
                  let b = app.mail.all.first(where: { $0.id == fm.box }) else { continue }
            _ = try? await work.addMail(tracked, b, got)
        }
        for paper in orderFolder.mails where paper.isPaper && paper.added && paper.place == .inside {
            var copy = paper
            copy.id = tracked.numbered()
            tracked.mails = tracked.mails + [copy]
        }
        try await work.read(tracked.id)
        _ = try? await work.keepPapers(tracked.id)
        try await work.read(tracked.id)
        page.trackId = tracked.id
        try? app.store.context.save()
        bump()
        return tracked
    }

    func untrackOrder(_ orderFolder: Folder, trackedId: UUID) {
        if let page = app.store.shopPage(for: orderFolder.id), page.trackId == trackedId { page.trackId = nil }
        if let tracked = app.store.folder(trackedId) {
            tracked.state = .removed
            app.store.context.delete(tracked)
        }
        try? app.store.context.save()
        FolderFiles.tidy(app.store)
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
        out.replyTo = m.parsed.header("reply-to").isBlank ? nil : MailText.header(m.parsed.header("reply-to"))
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

    // MARK: Watches

    func stopWatch(_ watch: ShopWatch) {
        if let gid = watch.groupId {
            for w in app.store.allShopWatches where w.id == gid || w.groupId == gid {
                w.state = "stopped"
                for d in app.store.shopDeals(for: w.id) where !d.gone { d.gone = true }
            }
        } else {
            watch.state = "stopped"
            for d in app.store.shopDeals(for: watch.id) where !d.gone { d.gone = true }
        }
        try? app.store.context.save()
        bump()
    }

    func togglePauseWatches() {
        guard let (_, page) = app.store.shoppingFolder() else { return }
        page.paused.toggle()
        try? app.store.context.save()
        if !page.paused {
            ShopCheck.scheduleNext()
        }
        bump()
    }

    /// Marks a watch as bought and creates an order page with the person as source.
    @discardableResult
    func boughtWatch(_ watch: ShopWatch, now: Date = .now) -> Folder {
        watch.state = "bought"
        let shopping = openOrCreateShopping()
        let latest = watch.latestPrice
        let priceText = latest.map { ShopMoney.euro($0.totalCents) } ?? ""
        let note = priceText.isEmpty
            ? "You said you bought it at \(watch.host)."
            : "You said you bought it at \(watch.host) for \(priceText)."
        var entries: [FolderEntry] = [
            FolderEntry(id: 1, kind: .item, label: "1", words: watch.title, value: priceText, quote: note, mail: 0, at: now, doubt: nil, fix: .mine, fixed: now),
            FolderEntry(id: 2, kind: .stage, label: "", value: "ordered", quote: note, mail: 0, at: now, doubt: nil, fix: .mine, fixed: now),
        ]
        if let latest {
            entries.append(FolderEntry(id: 3, kind: .money, label: "paid", words: note, value: "\(latest.totalCents / 100).\(String(format: "%02d", abs(latest.totalCents % 100))) \(latest.currency)", quote: note, mail: 0, at: now, doubt: nil, fix: .mine, fixed: now))
        }
        let shopName = watch.host.split(separator: ".").first.map { String($0).capitalized } ?? watch.host
        let folder = createOrderFolder(
            shoppingId: shopping.id,
            shopName: shopName,
            shopDomain: watch.host,
            orderNumber: "",
            firstItem: watch.title,
            mails: [],
            entries: entries,
            foundAt: nil
        )
        watch.orderId = folder.id
        try? app.store.context.save()
        bump()
        return folder
    }

    func checkWatchesIfStale(now: Date = .now) async {
        guard !skipAutoCheck else { return }
        guard let (folder, page) = app.store.shoppingFolder(), folder.state == .kept, !page.paused else { return }
        let stale = app.store.shopWatches(for: folder.id).filter { w in
            guard w.isOn else { return false }
            guard let last = w.checkedAt else { return true }
            return now.timeIntervalSince(last) > ShopCheck.staleSeconds
        }
        guard !stale.isEmpty else { return }
        await checkWatches(stale, now: now)
    }

    func checkAllWatches(now: Date = .now) async {
        guard let (folder, page) = app.store.shoppingFolder(), folder.state == .kept, !page.paused else { return }
        let active = app.store.shopWatches(for: folder.id).filter(\.isOn)
        guard !active.isEmpty else { return }
        await checkWatches(active, now: now)
        ShopCheck.scheduleNext(now: now)
    }

    func checkWatches(_ watches: [ShopWatch], now: Date = .now, zone: TimeZone = .current) async {
        var newDeals: [(deal: ShopDeal, watchTitle: String)] = []
        for watch in watches where !Task.isCancelled {
            let changed = await checker.check(watch, now: now, zone: zone) { [app] text in
                await ShopReads.pageRead(app, text: text)
            }
            guard changed, let latest = watch.latestPrice else { continue }
            let total = latest.totalCents
            let existingDeals = app.store.shopDeals(for: watch.id)
            for d in existingDeals where !d.gone && total > d.cents {
                d.gone = true
            }
            let points = watch.prices.map { Verdict.Point(day: Day($0.at, zone), cents: $0.cents, deliveryCents: $0.deliveryCents, source: $0.source) }
            let toldCents = existingDeals.map(\.cents)
            let piece = orderPiece(watch.orderId)
            let v = Verdict.of(record: points, markCents: watch.markCents, listCents: latest.listCents, toldCents: toldCents,
                stated30Cents: latest.stated30Cents, pieces: watch.pieces, unit: watch.unit,
                orderTotalCents: piece?.totalCents ?? -1, orderPieces: piece?.qty ?? 1, orderDay: piece?.day.iso ?? "")
            if v.deal {
                let deal = ShopDeal(watchId: watch.id, priceId: latest.id, cents: total, at: now, toldAt: now, verdict: v.verdict)
                app.store.context.insert(deal)
                newDeals.append((deal, watch.title))
            }
        }
        try? app.store.context.save()
        if !newDeals.isEmpty {
            _ = await ShopBell.notifyIfNeeded(deals: newDeals, defaults: app.defaults, now: now, zone: zone)
        }
        bump()
    }

    func stopStillWatch(groupId: UUID) {
        for w in app.store.allShopWatches where w.id == groupId || w.groupId == groupId {
            w.state = "stopped"
            for d in app.store.shopDeals(for: w.id) where !d.gone { d.gone = true }
        }
        try? app.store.context.save()
        bump()
    }

    func markDealLooked(_ deal: ShopDeal) {
        deal.lookedAt = .now
        try? app.store.context.save()
        bump()
    }

    // MARK: Woken

    func serve() async {
        let task = Task { await checkAllWatches() }
        wakeTask = task
        await task.value
        wakeTask = nil
    }

    func timeUp() {
        wakeTask?.cancel()
        wakeTask = nil
    }
}
