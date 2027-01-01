import Foundation
import SwiftData

/// Owns the shopping folder lifecycle, orders, watches, deals, and background look hooks.
@Observable final class ShopDesk: Woken {
    static let shoppingName = "Your shopping"

    @ObservationIgnored unowned let app: AppModel
    @ObservationIgnored private(set) lazy var chatOffers = ShopOrderOffers()
    @ObservationIgnored private(set) lazy var giftOffers = ShopGiftOffers()
    @ObservationIgnored private(set) lazy var waiting = ShopWait(app)
    @ObservationIgnored lazy var checker = ShopCheck(defaults: app.defaults)
    @ObservationIgnored private var wakeTask: Task<Void, Never>?
    var revision = 0
    var skipAutoCheck = false
    /// The page as the browser draws it, up to the moment its structured data has the price. Tests put their own.
    @ObservationIgnored var draw: (URL) async -> String? = { url in await PageDrawer.html(url) { PriceRead.of(html: $0, pageUrl: url.absoluteString) != nil } }
    /// The mailbox look and model ask for the order look. Tests put their own; nil uses the real mailbox and server.
    @ObservationIgnored var lookMail: (([String], Int) async throws -> (found: [(Mailbox, Mail)], missed: [String]))?
    @ObservationIgnored var lookAsk: ((String, String) async throws -> String)?
    @ObservationIgnored var lookPurchase: ((FolderMail) async -> ShopPurchase.Verdict)?
    /// The yearly all-day gift events for the picked calendars, and the calendars the phone shows.
    var giftEvents: [GiftDays.Event] = [] { didSet { giftEventsRead = true } }
    var giftCalendars: [GiftCalendarInfo] = []
    /// The looks in shops under way, by the gift idea they are for.
    var giftLive: [UUID: GiftLive] = [:]
    /// True once the gift calendar has been read in this run, so gift rows are planned only after it.
    private(set) var giftEventsRead = false
    /// The one morning chosen for each row that rings once, during the last plan.
    @ObservationIgnored var rowFirstChosen: [String: Day] = [:]
    /// The day of the morning notice that each such row was given, so that a gift or a parcel that is found late speaks once and not every morning.
    static let rowFirstKey = "shop.giftFirst"
    /// One from before `least` is of an earlier version, or of a day that has changed since.
    func rowFirst(_ row: String, least: Day?, _ choose: () -> Day) -> Day {
        let all = app.defaults.dictionary(forKey: Self.rowFirstKey) as? [String: String] ?? [:]
        return all[row].flatMap { Day($0) }.flatMap { d in least.map { d >= $0 } ?? true ? d : nil } ?? choose()
    }
    /// Keeps the morning only for rows whose notice was planned.
    func rememberRowFirst(_ days: [String: Day]) {
        guard !days.isEmpty else { return }
        var all = app.defaults.dictionary(forKey: Self.rowFirstKey) as? [String: String] ?? [:]
        for (row, day) in days { all[row] = day.iso }
        app.defaults.set(all, forKey: Self.rowFirstKey)
    }
    /// Forgets the first mornings of rows that are gone or taken back.
    func forgetRowFirst(except rows: Set<String>) {
        let all = app.defaults.dictionary(forKey: Self.rowFirstKey) as? [String: String] ?? [:]
        let kept = all.filter { rows.contains($0.key) }
        guard kept.count != all.count else { return }
        app.defaults.set(kept, forKey: Self.rowFirstKey)
    }
    /// The calendar choice sheet, from the gift offer or Settings.
    var showGiftCalendars = false
    /// The order page whose Add tracking sheet is open.
    var tracking: UUID?
    /// The orders the once re-sort moved to Food and rides, for its receipt and Undo.
    var sortedMoved: [UUID] = []
    /// Receipt with Undo when a subscription mail is handed off from Shopping to Your bills (#465).
    var movedSubscription: (message: String, undo: () -> Void)? = nil
    var sorting = false
    /// The looks of price watches under way, by watch, see `PriceWatches.swift`.
    var watchLive: [UUID: WatchLive] = [:]
    @ObservationIgnored var watchJobs: [UUID: Task<Void, Never>] = [:]
    @ObservationIgnored var watchNet: WatchNet?
    @ObservationIgnored private var checking = false
    /// A watch that a tap elsewhere has just started: its page offers the Undo.
    @ObservationIgnored var begun: UUID?
    /// What was done with a watch, for the Undo in Your shopping.
    var ended: GiftMarked?
    /// The pages that a check reads now, which must stay until it ends.
    @ObservationIgnored var pagesRead: Set<UUID> = []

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
        /// The mail provider says the sender may be forged.
        var forged = false

        var title: String {
            firstItem.isEmpty ? (number.isEmpty ? shopName : "\(shopName) \(number)") : firstItem
        }
    }

    /// Every row of the card: sure orders and the ones it is not sure about. `mailCount` counts the mails of these rows.
    struct FindResult: Identifiable, Sendable {
        var id = UUID()
        var orders: [FoundOrder]
        var mailCount: Int
    }

    /// One mail as the order question read it.
    struct Read: Sendable {
        var mail: FolderMail, answer: OrderRead.Answer, accepted: OrderRead.Accepted, shop: (name: String, domain: String)
    }

    /// The card of found orders: mails about one order are one row, a parcel notice joins the order it matches or is left out, and a
    /// mail the provider says may be forged is a row of its own that is not sure.
    static func found(_ reads: [Read], forged: [FolderMail]) -> FindResult {
        var reads = reads
        let number: (Read) -> String = { r in r.accepted.kept.first { $0.kind == .number && $0.label == "order" }?.value ?? "" }
        let parcel: (Read) -> String = { r in r.accepted.kept.first { $0.kind == .number && $0.label == "tracking" }?.value ?? "" }
        // A carrier that names an order's parcel may ask for customs: that is no doubt.
        let fit = reads.filter { !$0.accepted.delivery && !parcel($0).isEmpty }.map { r in
            OrderFit.Order(id: "", parcel: parcel(r), carrierDomains: MailOrderLinks.extract(from: r.mail.text).compactMap { URLComponents(string: $0)?.host?.lowercased() }.filter { $0 != r.shop.domain })
        }
        for i in reads.indices where reads[i].accepted.delivery {
            let r = reads[i]
            let checked = OrderFit.carrierChecked(sender: r.mail.sender, text: r.mail.text, failed: r.mail.failed, orders: fit)
            reads[i].accepted = OrderRead.accept(text: r.mail.text, sender: r.mail.sender, sentAt: r.mail.at, answer: r.answer, mailId: r.mail.id, carrierChecked: checked)
        }
        let pieces = reads.enumerated().map { i, r in
            OrderGroup.Piece(id: "\(i)", shop: r.shop.name, number: number(r), item: r.accepted.kept.first { $0.kind == .item }?.words ?? "",
                             day: Day(r.mail.at, .current).iso, parcel: parcel(r), delivery: r.accepted.delivery, doubt: !r.accepted.doubt.isEmpty)
        }
        var orders: [FoundOrder] = OrderGroup.group(pieces).groups.map { g in
            let rs = g.ids.compactMap { Int($0) }.map { reads[$0] }
            let own = rs.filter { !$0.accepted.delivery }.isEmpty ? rs : rs.filter { !$0.accepted.delivery }
            let mails = rs.map { r -> FolderMail in
                var m = r.mail
                m.place = .inside
                m.number = g.number
                m.read = true
                m.readAt = .now
                if r.accepted.delivery { m.byPerson = true; m.why = nil }
                return m
            }
            return FoundOrder(
                id: "g\(rs[0].mail.id)",
                shopName: g.shop.isBlank ? own[0].shop.name : g.shop,
                shopDomain: own.first { !$0.shop.domain.isEmpty }?.shop.domain ?? "",
                number: g.number,
                firstItem: g.item.isBlank && g.number.isBlank ? own[0].mail.subject : g.item,
                orderedDay: Day(g.day),
                mails: mails,
                entries: rs.flatMap(\.accepted.stored),
                sure: !g.doubt
            )
        }
        orders += forged.map { m in
            FoundOrder(id: "f\(m.id)", shopName: ShopGate.view(subject: m.subject, sender: m.sender, name: m.name, text: m.text).seller, shopDomain: "",
                       number: "", firstItem: m.subject.isBlank ? "No subject" : m.subject, orderedDay: Day(m.at, .current), mails: [m], entries: [], sure: false, forged: true)
        }
        return FindResult(orders: orders, mailCount: Set(orders.flatMap { $0.mails.map(\.id) }).count)
    }

    var finding = false
    var findResult: FindResult?
    /// How many found orders are being kept right now; the card says so and takes no more taps.
    var keepingFound = 0
    var findFault = ""

    /// Searches the last `days` of mail (at most `maxMails` mails read), runs `OrderRead`, and makes one row of the mails about one order.
    func findOrders(days: Int = 60, maxMails: Int = 200, only: Set<Int>? = nil) async {
        guard hasMailbox, !finding else { return }
        finding = true
        findFault = ""
        defer { finding = false }

        do {
            let since = Day(.now, .current).plus(days: -days).iso
            let terms = ShopLook.terms
            let criteria = try terms.map { try ImapSearch.build(text: $0, after: since) }
            let perTerm = max(30, (maxMails + terms.count - 1) / terms.count)
            let use = only ?? app.store.shoppingFolder()?.0.boxIds ?? Set(app.mail.all.filter(\.read).map(\.id))
            if use.isEmpty {
                findResult = FindResult(orders: [], mailCount: 0)
                return
            }
            let (rawMails, _, _) = try await app.mail.desk.look(criteria, perTerm, only: use)
            let unique = Array(rawMails.grouped(by: { $0.1.id.isBlank ? "\($0.0.id):\($0.1.uid)" : $0.1.id }).map { $0.all[0] }.prefix(maxMails))

            let modelName = app.list?.helper ?? app.model(.chat)
            try await app.startModel(modelName) { _ in }
            let server = app.server
            let budget = app.budget(of: modelName)
            let maxOut = max(budget.maxOut, min(4_096, budget.window / 2))

            var reads: [Read] = []
            var forged: [FolderMail] = []
            var attachedByMail: [Int: [FolderMail]] = [:]
            var counted = 0
            var nextPaperId = maxMails + 1_000

            for (box, m) in unique {
                var fm = ShopGate.judged(Self.folderMail(box, m))
                fm.id = counted + 1
                counted += 1
                if fm.failed {
                    if await purchaseVerdict(fm) != .hide { forged.append(fm) }
                    continue
                }
                if MailText.suspicious(fm.subject, fm.text) {
                    continue
                }
                let hasPdf = Self.hasPdfAttachment(m)
                var prefetched: (papers: [FolderMail], pageTexts: [[String]])?
                if Self.needsPdfBeforeRead(mail: m, text: fm.text) {
                    prefetched = await fetchOrderPdfs(box: box, mail: m, parent: fm)
                }
                var readText = Self.combineMailAndPdfText(fm.text, prefetched?.pageTexts ?? [])
                var input = MailText.wrap(id: "m", from: fm.name.isBlank ? fm.sender : fm.name, subject: fm.subject, date: Day(fm.at, .current).iso, body: String(readText.prefix(OrderRead.seen)))
                var raw = try await server.once(modelName, OrderRead.system, input, session: "shop-order", maxOut: maxOut, intent: "background").text
                var answer = OrderRead.decode(raw)
                let shouldRetry = answer.map { OrderRead.refuses($0) && !OrderRead.isBooking($0) } ?? true
                if hasPdf, prefetched == nil, shouldRetry {
                    let fetched = await fetchOrderPdfs(box: box, mail: m, parent: fm)
                    prefetched = fetched
                    let combined = Self.combineMailAndPdfText(fm.text, fetched.pageTexts)
                    if combined != readText {
                        readText = combined
                        input = MailText.wrap(id: "m", from: fm.name.isBlank ? fm.sender : fm.name, subject: fm.subject, date: Day(fm.at, .current).iso, body: String(readText.prefix(OrderRead.seen)))
                        raw = try await server.once(modelName, OrderRead.system, input, session: "shop-order", maxOut: maxOut, intent: "background").text
                        answer = OrderRead.decode(raw)
                    }
                }
                guard let answer else { continue }
                if answer.booking.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == "subscription" {
                    handoffSubscription(fm, answer: answer)
                    continue
                }
                guard !OrderRead.refuses(answer) else { continue }
                let purchase = await purchaseVerdict(fm)
                if purchase == .hide { continue }
                let pdfs = prefetched != nil ? prefetched! : (hasPdf ? await fetchOrderPdfs(box: box, mail: m, parent: fm) : (papers: [], pageTexts: []))
                let acceptText = Self.combineMailAndPdfText(fm.text, pdfs.pageTexts)
                let accepted = OrderRead.accept(text: acceptText, sender: fm.sender, sentAt: fm.at, answer: answer, mailId: fm.id)
                let orderNo = accepted.kept.first { $0.kind == .number && $0.label == "order" }?.value ?? ""
                let firstItem = accepted.kept.first { $0.kind == .item }?.words ?? ""
                let numberlessSpend = accepted.mark == Spend.food || accepted.mark == Spend.ride
                if !accepted.delivery, orderNo.isEmpty, !numberlessSpend,
                   !ShopPurchase.allowsUnsure(mail: fm, kind: answer.kind, order: orderNo, item: firstItem, verdict: purchase) {
                    continue
                }
                let extra = Self.ridePdfEntries(accepted: accepted, answer: answer, fm: fm, pageTexts: pdfs.pageTexts)
                let numberedPapers = pdfs.papers.map { p -> FolderMail in
                    var x = p
                    x.id = nextPaperId
                    nextPaperId += 1
                    x.part = fm.id
                    return x
                }
                var fullAccepted = accepted
                if !extra.isEmpty { fullAccepted.kept += extra }
                reads.append(Read(mail: fm, answer: answer, accepted: fullAccepted, shop: ShopGate.shop(answer: answer.shop, mail: fm)))
                if !numberedPapers.isEmpty {
                    attachedByMail[fm.id] = numberedPapers
                }
            }
            findResult = Self.found(reads, forged: forged)
            if let res = findResult, !attachedByMail.isEmpty {
                var enriched = res
                for idx in enriched.orders.indices {
                    let extras = enriched.orders[idx].mails.flatMap { attachedByMail[$0.id] ?? [] }
                    if !extras.isEmpty { enriched.orders[idx].mails.append(contentsOf: extras) }
                }
                findResult = enriched
            }
        } catch {
            findFault = app.told(error, "Could not search your mail for orders.")
        }
    }

    @discardableResult
    func keepFoundOrders(_ selected: Set<String>) -> (() -> Void) {
        defer { keepingFound = 0 }
        guard let result = findResult else { return {} }
        let shopping = openOrCreateShopping()
        if let sp = app.store.shopPage(for: shopping.id) {
            sp.findAsked = 1
        }
        let left = result.orders.filter { !selected.contains($0.id) }
        if !left.isEmpty { rememberDealt(left.flatMap { $0.mails.map(ShopMailKey.dealtKey) }, now: .now) }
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
        // The sheet stays up to say they are kept; closing it lets the result go.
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
        let label = shopName.isEmpty ? ShopName.unknown : shopName
        let name = firstItem.isEmpty ? label : "\(label): \(firstItem)"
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
            // The model read it already and gave entries for it, so the folder does not send it to the model again. One without entries is asked again,
            // and so is one that was longer than the first reading saw: its total can stand at the end.
            if !copy.read, m.id > 0, m.text.count <= OrderRead.seen, entries.contains(where: { $0.mail == m.id }) { copy.read = true; copy.readAt = foundAt ?? .now }
            remappedMails.append(copy)
        }
        for idx in remappedMails.indices {
            if let oldPart = remappedMails[idx].part, let mapped = mailIdMap[oldPart] {
                remappedMails[idx].part = mapped
            }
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
        f.told.sellerRead = true

        let page = ShopPage(
            folderId: f.id,
            role: "order",
            parentId: shoppingId,
            number: orderNumber,
            shop: shopDomain,
            foundAt: foundAt
        )
        app.store.context.insert(page)
        app.store.settleSpend(f)
        try? app.store.context.save()
        bump()
        return f
    }

    /// Marks an order received and clears did not come. The Undo brings back the page, its entries and its parcels.
    @discardableResult
    func markReceived(_ folder: Folder) -> (() -> Void)? {
        guard let page = app.store.shopPage(for: folder.id) else { return nil }
        let at = Date.now, was = Arrival(page), notCome = folder.entries.filter { Self.didNotCome($0) }
        page.receivedAt = at
        let parcels = app.parcels.received(folder.id, at: at)
        page.missingAt = nil
        page.lateAt = nil
        let old = folder.entries
        folder.entries = old.filter { !Self.didNotCome($0) }
        if folder.entries.count != old.count { folder.settle() }
        try? app.store.context.save()
        bump()
        return { [weak self] in
            guard let self else { return }
            parcels()
            if !notCome.isEmpty { folder.entries += notCome; folder.settle() }
            put(folder.id, was)
        }
    }

    /// The person says that a received order is not here: it is back at the step of its mails, and its parcels wait again. The Undo takes that back.
    @discardableResult
    func notHere(_ folder: Folder) -> (() -> Void)? {
        guard let page = app.store.shopPage(for: folder.id), let at = page.receivedAt else { return nil }
        let was = Arrival(page)
        put(folder.id, Arrival(received: nil, missing: nil, late: nil))
        let parcels = app.parcels.notHere(folder.id, at: at)
        return { [weak self] in
            parcels()
            self?.put(folder.id, was)
        }
    }

    /// What the page of an order knows of its arrival.
    private struct Arrival {
        let received: Date?, missing: Date?, late: Date?
        init(received: Date?, missing: Date?, late: Date?) { self.received = received; self.missing = missing; self.late = late }
        init(_ p: ShopPage) { self.init(received: p.receivedAt, missing: p.missingAt, late: p.lateAt) }
    }

    private func put(_ id: UUID, _ a: Arrival) {
        guard let p = app.store.shopPage(for: id) else { return }
        p.receivedAt = a.received; p.missingAt = a.missing; p.lateAt = a.late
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

    /// The same file already on the phone as a kept receipt row, by the hash kept since it was added.
    private func receiptFileAlready(_ key: String) -> Folder? {
        if let page = app.store.shopPage(withReceiptKey: key), let f = app.store.folder(page.folderId), f.state == .kept { return f }
        if let same = app.store.allShopWaiting.first(where: { $0.kind == "receipt" && $0.key == key }),
           let f = app.store.folder(same.folderId), f.state == .kept { return f }
        return nil
    }

    /// Rows whose receipt is still being added right now, so repair does not take them for half-made.
    @ObservationIgnored private var adding = Set<UUID>()

    /// Puts back rows that a kill during adding left half made: an empty receipt row goes, a kept file without its waiting entry gets one.
    @discardableResult
    func repairWaitingReceipts() -> Int {
        var changed = 0
        for page in app.store.shopPages where page.isOrder {
            guard let f = app.store.folder(page.folderId), f.state == .kept, !adding.contains(f.id) else { continue }
            let papers = f.mails.filter { $0.isPaper && $0.added && $0.place == .inside }
            let receipt = !page.receiptKey.isEmpty || (f.name == "Receipt" && f.mails.allSatisfy(\.isPaper))
            guard receipt else { continue }
            if app.store.shopWaiting(for: f.id) != nil { continue }
            if papers.isEmpty {
                if f.entries.isEmpty && f.mails.isEmpty {
                    f.state = .removed
                    app.store.context.delete(f)
                    app.store.context.delete(page)
                    changed += 1
                }
            } else if papers.allSatisfy({ !$0.read }) {
                let key = page.receiptKey.isEmpty ? "repair:\(f.id.uuidString)" : page.receiptKey
                let at = papers.map(\.at).max() ?? f.created
                app.store.context.insert(ShopWaitItem(kind: "receipt", folderId: f.id, key: key, since: at, failures: 0, nextAt: at))
                changed += 1
            }
        }
        if changed > 0 {
            try? app.store.context.save()
            FolderFiles.tidy(app.store)
            bump()
        }
        return changed
    }

    /// Adds a receipt paper as an order page with no delivery parts. The file is kept first and its reading waits in the small list.
    @discardableResult
    func addReceipt(_ data: [Data], how: FolderPaper, name: String = "") async throws -> (folder: Folder, existed: Bool, undo: () -> Void) {
        let shopping = openOrCreateShopping()
        let key = HealthBring.sha256(Data(data.joined()))
        if let same = receiptFileAlready(key) { return (same, true, {}) }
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
        adding.insert(folder.id)
        defer { adding.remove(folder.id) }
        do {
            if let page = app.store.shopPage(for: folder.id) { page.receiptKey = key }
            try? app.store.context.save()
            try await app.folders.work.addPaper(folder.id, how, data, name: name)
            guard let cur = app.store.folder(folder.id), cur.mails.contains(where: \.isPaper) else {
                throw ToolFault("Nothing was kept. Make some room, then add it again.")
            }
            guard app.store.shopWaiting(for: cur.id) == nil else {
                return (cur, true, {})
            }
            app.store.context.insert(ShopWaitItem(kind: "receipt", folderId: cur.id, key: key, since: .now, failures: 0, nextAt: .now))
            try? app.store.context.save()
            app.shop.waiting.schedule()
            app.shop.waiting.kick()
            bump()
            let id = cur.id
            return (cur, false, { [weak self] in
                guard let self else { return }
                if let f = app.store.folder(id) { f.state = .removed; app.store.context.delete(f) }
                if let p = app.store.shopPage(for: id) { app.store.context.delete(p) }
                self.app.shop.waiting.dropWaiting(for: id)
                try? self.app.store.context.save()
                FolderFiles.tidy(self.app.store)
                self.bump()
            })
        } catch {
            if let f = app.store.folder(folder.id) {
                f.state = .removed
                app.store.context.delete(f)
            }
            if let p = app.store.shopPage(for: folder.id) { app.store.context.delete(p) }
            try? app.store.context.save()
            FolderFiles.tidy(app.store)
            bump()
            if let tf = error as? ToolFault {
                if (tf.errorDescription ?? "").contains("too little free space") {
                    throw ToolFault("Nothing was kept. Make some room, then add it again.")
                }
                throw error
            }
            throw ToolFault("Nothing was kept. Make some room, then add it again.")
        }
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

    /// Takes a waiting receipt and its file out on its page, with Undo that restores the row and its waiting entry.
    @discardableResult
    func takeOutWaiting(_ folder: Folder) -> (() -> Void)? {
        guard let w = app.store.shopWaiting(for: folder.id), folder.state == .kept, folder.mails.allSatisfy(\.isPaper) else { return nil }
        let was = folder.state
        let saved = app.shop.waiting.undoSnapshot(w)
        folder.state = .removed
        app.store.context.delete(w)
        try? app.store.context.save()
        FolderFiles.tidy(app.store)
        bump()
        return { [weak self] in
            guard let self else { return }
            folder.state = was
            self.app.store.context.insert(saved)
            try? self.app.store.context.save()
            self.app.shop.waiting.kick()
            self.bump()
        }
    }

    /// Removes an auto-found order page (**Not bought by me**) and returns an Undo closure.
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
        let relayed = m.relayed(to: b)
        out.sender = relayed?.sender ?? m.from
        out.name = MailText.header(relayed?.name ?? m.name)
        out.subject = MailText.header(m.subject)
        out.at = m.date ?? .distantPast
        out.text = MailText.clean(m.parsed.text)
        out.look = m.parsed.look.isEmpty ? nil : m.parsed.look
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

    func togglePauseWatches() {
        guard let (_, page) = app.store.shoppingFolder() else { return }
        page.paused.toggle()
        try? app.store.context.save()
        if !page.paused {
            ShopCheck.scheduleNext()
            resumeWatches()
        } else { RunLog.shared.forget(.watch) }
        bump()
    }

    /// Ends the watch of the page `watch` as bought there, and creates an order page with the person as source.
    @discardableResult
    func boughtWatch(_ watch: ShopWatch, now: Date = .now) -> Folder {
        app.store.priceWatch(watch.groupId)?.state = "bought"
        let shopping = openOrCreateShopping()
        let latest = watch.latestPrice, watched = app.store.priceWatch(watch.groupId), item = watched?.kind == WatchRules.one ? watched!.name : watch.title
        let priceText = latest.map { ShopMoney.euro($0.totalCents) } ?? ""
        let note = priceText.isEmpty
            ? "You said you bought it at \(watch.host)."
            : "You said you bought it at \(watch.host) for \(priceText)."
        var entries: [FolderEntry] = [
            FolderEntry(id: 1, kind: .item, label: "1", words: item, value: priceText, quote: note, mail: 0, at: now, doubt: nil, fix: .mine, fixed: now),
            FolderEntry(id: 2, kind: .stage, label: "", value: "ordered", quote: note, mail: 0, at: now, doubt: nil, fix: .mine, fixed: now),
        ]
        if let latest {
            entries.append(FolderEntry(id: 3, kind: .money, label: "paid", words: note, value: "\(latest.totalCents / 100).\(String(format: "%02d", abs(latest.totalCents % 100))) \(latest.currency)", quote: note, mail: 0, at: now, doubt: nil, fix: .mine, fixed: now))
        }
        let shopName = ShopName.of(watch.host)
        let folder = createOrderFolder(
            shoppingId: shopping.id,
            shopName: shopName,
            shopDomain: watch.host,
            orderNumber: "",
            firstItem: item,
            mails: [],
            entries: entries,
            foundAt: nil
        )
        watch.orderId = folder.id
        try? app.store.context.save()
        bump()
        return folder
    }

    /// The person opened Your shopping.
    func checkWatchesIfStale(now: Date = .now) async {
        guard !skipAutoCheck else { return }
        await checkWatches(now: now, open: true)
    }

    func checkAllWatches(now: Date = .now) async {
        app.store.settleWatches()
        guard await checkWatches(now: now) else { return }
        ShopCheck.scheduleNext(now: now)
    }

    /// Checks the watched pages that wait for one, tells what got cheaper, and looks for more shops for one watch. False when nothing is watched.
    @discardableResult func checkWatches(now: Date = .now, open: Bool = false) async -> Bool {
        let watches = runningWatches
        guard !watches.isEmpty, !checking else { return !watches.isEmpty }
        checking = true
        defer { checking = false }
        resumeWatches()
        let ids = Set(watches.map(\.id)), due = app.store.watched.filter { w in
            guard ids.contains(w.groupId ?? w.id) else { return false }
            let visit = ShopCheck.byVisit(w)
            return (open || !visit) && w.checkedAt.map { now.timeIntervalSince($0) > (visit ? ShopCheck.daySeconds : ShopCheck.staleSeconds) } ?? true
        }
        let timed = due.isEmpty ? nil : RunLog.shared.took(.watch, way: app.away.open() ? .app : .background, now: now)
        await checkWatches(due, now: now, open: open)
        if !Task.isCancelled { await findMore(now: now) }
        if let timed { RunLog.shared.end(timed, Task.isCancelled ? .cut : .done) }
        return true
    }

    /// Shops read side by side.
    private static let side = 4

    /// `open`: the person has Your shopping open. Only then is a page read in the browser: a watch that was read there before, or on a site
    /// whose terms forbid background reads, at most once a day, and one the plain check could not read. The background never does.
    func checkWatches(_ watches: [ShopWatch], now: Date = .now, zone: TimeZone = .current, open: Bool = false) async {
        // Several watches can hold the same page: it is read once, but apart when only one of them takes a used one.
        var left = Dictionary(grouping: watches) { "\($0.takesUsed) \($0.url)" }.values.sorted { ($0[0].checkedAt ?? .distantPast) < ($1[0].checkedAt ?? .distantPast) }[...]
        let workers = (0..<Self.side).map { _ in Task { @MainActor in
            while !Task.isCancelled, let same = left.popFirst() { await check(same, now: now, zone: zone, open: open) }
        } }
        await withTaskCancellationHandler { for w in workers { await w.value } } onCancel: { workers.forEach { $0.cancel() } }
        for id in Set(watches.compactMap(\.groupId)) { if let w = app.store.priceWatch(id) { judge(w, now: now, zone: zone) } }
        try? app.store.context.save()
        await tellDrops(now: now, zone: zone)
        bump()
    }

    /// One check of a page, for each watch that holds it.
    private func check(_ same: [ShopWatch], now: Date, zone: TimeZone, open: Bool) async {
        let watch = same[0], visit = ShopCheck.byVisit(watch)
        if visit, !open { return }
        pagesRead.formUnion(same.map(\.id))
        defer { pagesRead.subtract(same.map(\.id)); for w in same where app.store.priceWatch(w.groupId) == nil { app.store.context.delete(w) } }
        let read: (String) async -> String? = { [app] text in await ShopReads.pageRead(app, text: text) }
        var changed = visit ? false : await checker.check(watch, now: now, zone: zone, read: read)
        if visit || (open && !changed && ShopCheck.browserFaults.contains(watch.fault)) { changed = await checker.visit(watch, now: now, read: read, draw: draw) }
        let price = changed ? watch.latestPrice : nil
        for w in same {
            if w.id != watch.id {
                w.checkedAt = watch.checkedAt; w.fault = watch.fault; w.faultSince = watch.faultSince; w.etag = watch.etag; w.modified = watch.modified; w.takesUsed = watch.takesUsed
                if var p = price { var all = w.prices; p.id = (all.map(\.id).max() ?? 0) + 1; all.append(p); w.prices = all }
            }
            if price != nil { goneAbove(w) }
            if w.fault == "gone", let since = w.faultSince, WatchRules.leaves(goneSince: Day(since, zone).iso, today: Day(now, zone).iso) { w.state = "stopped" }
        }
    }

    /// A drop that the page no longer has is over. A page that changed its currency has none left.
    func goneAbove(_ watch: ShopWatch) {
        let two = watch.prices.suffix(2)
        guard let last = two.last else { return }
        let total = two.first?.currency == last.currency ? last.totalCents : Int.max
        for d in app.store.shopDeals(for: watch.id) where !d.gone && total > d.cents { d.gone = true }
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
