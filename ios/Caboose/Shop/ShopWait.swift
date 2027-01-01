import BackgroundTasks
import Foundation
import SwiftData

/// One thing the server still has to read: what it is, since when, how often it failed and when it is next. Never the request.
@Model final class ShopWaitItem {
    var id = UUID()
    var kind = "receipt"
    var folderId = UUID()
    /// One entry for the same file or mail. For mail this holds where the mail is, never its text.
    var key = ""
    var since = Date.now
    var failures = 0
    /// Nil once the item stopped after its last failure.
    var nextAt: Date?
    var lastAt: Date?

    init(id: UUID = UUID(), kind: String = "receipt", folderId: UUID, key: String, since: Date = .now, failures: Int = 0, nextAt: Date? = nil, lastAt: Date? = nil) {
        self.id = id; self.kind = kind; self.folderId = folderId; self.key = key
        self.since = since; self.failures = failures; self.nextAt = nextAt; self.lastAt = lastAt
    }
}

nonisolated enum ShopWaitKind {
    static let receipt = "receipt"
    static let mail = "mail"
}

/// Where a mail that waits is in the mailbox. Only where, never its text.
nonisolated struct ShopMailLocator: Codable, Equatable, Sendable {
    var box: Int
    var uid: Int
    var messageId: String
    var atMs: Int64
}

nonisolated enum ShopMailKey {
    static func key(for m: FolderMail) -> String {
        let locator = ShopMailLocator(box: m.box, uid: m.uid, messageId: m.messageId, atMs: Int64(m.at.timeIntervalSince1970 * 1000))
        let data = (try? JSONEncoder().encode(locator)) ?? Data()
        return "mail:" + data.base64EncodedString()
    }
    static func locator(_ key: String) -> ShopMailLocator? {
        guard key.hasPrefix("mail:"), let data = Data(base64Encoded: String(key.dropFirst(5))) else { return nil }
        return try? JSONDecoder().decode(ShopMailLocator.self, from: data)
    }
    /// The key of one mail as handled, for the look's dealt set.
    static func dealtKey(_ m: FolderMail) -> String { m.messageId.isEmpty ? "u:\(m.box):\(m.uid):\(Int(m.at.timeIntervalSince1970))" : "id:\(m.messageId)" }
}

extension Store {
    var allShopWaiting: [ShopWaitItem] { (try? context.fetch(FetchDescriptor<ShopWaitItem>())) ?? [] }
    func shopWaiting(for folderId: UUID) -> ShopWaitItem? { allShopWaiting.first { $0.folderId == folderId } }
    func shopWaiting(id: UUID) -> ShopWaitItem? { allShopWaiting.first { $0.id == id } }
}

/// Pure retry rules, shared by both phones in `shopping.json["waiting"]`.
nonisolated enum ShopWaitRules {
    static let hour: TimeInterval = 3_600
    static let day: TimeInterval = 86_400
    static let maxFailures = 3

    /// A bad item is tried again after an hour, then after a day, then it stops.
    static func retryDelay(failures: Int) -> TimeInterval { failures <= 0 ? hour : day }
    static func afterNoUse(failures: Int, now: Date) -> (failures: Int, nextAt: Date?) {
        let next = failures + 1
        if next >= maxFailures { return (maxFailures, nil) }
        return (next, now.addingTimeInterval(retryDelay(failures: failures)))
    }
    static func due(failures: Int, nextAt: Date?, now: Date) -> Bool {
        guard failures < maxFailures, let nextAt else { return false }
        return nextAt <= now
    }
    /// What the person gave before what was found, oldest first.
    struct OrderInput: Equatable { let kind: String, since: Date, id: UUID }
    static func ordered(_ items: [OrderInput]) -> [UUID] {
        items.sorted {
            let a = $0.kind == "receipt" ? 0 : 1, b = $1.kind == "receipt" ? 0 : 1
            if a != b { return a < b }
            if $0.since != $1.since { return $0.since < $1.since }
            return $0.id.uuidString < $1.id.uuidString
        }.map(\.id)
    }
}

/// The one job that reads what waits, run by the app on events and by BGTaskScheduler in the background.
@Observable final class ShopWait: Woken {
    nonisolated static let wakeId = "\(Bundle.main.bundleIdentifier ?? "").waiting"
    enum Outcome { case done(() -> Void), away, noUse }

    @ObservationIgnored unowned let app: AppModel
    @ObservationIgnored private var task: Task<Void, Never>?
    @ObservationIgnored private var retryTask: Task<Void, Never>?
    @ObservationIgnored private var reading = Set<UUID>()
    @ObservationIgnored private var again = false
    /// A test puts its own short check and reader here.
    @ObservationIgnored var reachable: () async -> Bool
    @ObservationIgnored var read: ((ShopWaitItem) async -> Outcome)?
    /// A test watches the background wake request here.
    @ObservationIgnored var wake: (Date?) -> Void = { date in WaitingWake.ask(date, id: ShopWait.wakeId) }
    private static let ladder: [TimeInterval] = [60, 300, 900, 3600, 21_600]
    static let limit: TimeInterval = 90

    init(_ app: AppModel) {
        self.app = app
        reachable = { [weak app] in
            guard let app else { return false }
            await app.refresh(quiet: true)
            return app.link == .ok
        }
    }

    var items: [ShopWaitItem] { app.store.allShopWaiting }
    func pending(for folderId: UUID) -> ShopWaitItem? { app.store.shopWaiting(for: folderId) }

    /// Adds one entry for a kept file. The same key is one entry. True when it was added.
    @discardableResult
    func enqueue(kind: String = "receipt", folderId: UUID, key: String, now: Date = .now) -> Bool {
        let all = app.store.allShopWaiting
        if all.contains(where: { $0.key == key && $0.kind == kind }) { return false }
        if kind == ShopWaitKind.receipt, all.contains(where: { $0.folderId == folderId && $0.kind == kind }) { return false }
        app.store.context.insert(ShopWaitItem(kind: kind, folderId: folderId, key: key, since: now, failures: 0, nextAt: now))
        try? app.store.context.save()
        schedule()
        kick()
        return true
    }

    func dropWaiting(for folderId: UUID) {
        if let w = app.store.shopWaiting(for: folderId) {
            app.store.context.delete(w)
            try? app.store.context.save()
        }
    }

    /// Starts a round on the next turn while one is not already going.
    func kick() {
        if task != nil {
            again = true
            return
        }
        task = Task { [weak self] in
            guard let self else { return }
            repeat {
                self.again = false
                await self.runDue()
            } while self.again && !Task.isCancelled
            self.task = nil
        }
    }

    private func start() -> Task<Void, Never> {
        kick()
        return task ?? Task {}
    }

    private func ordered(_ items: [ShopWaitItem]) -> [ShopWaitItem] {
        let order = ShopWaitRules.ordered(items.map { .init(kind: $0.kind, since: $0.since, id: $0.id) })
        let byId = Dictionary(uniqueKeysWithValues: items.map { ($0.id, $0) })
        return order.compactMap { byId[$0] }
    }

    /// A copy of [w] for Undo after Take it out. While a read of it is going on, the counted try is not carried into the copy.
    func undoSnapshot(_ w: ShopWaitItem) -> ShopWaitItem {
        let mid = reading.contains(w.id) && w.failures > 0
        return ShopWaitItem(kind: w.kind, folderId: w.folderId, key: w.key, since: w.since,
            failures: mid ? w.failures - 1 : w.failures,
            nextAt: mid ? (w.lastAt ?? w.since) : w.nextAt,
            lastAt: mid ? nil : w.lastAt)
    }

    /// One round: a short server check first, then due items oldest first. A server that is away ends it with no failure.
    func runDue(now: Date = .now) async {
        guard !Task.isCancelled else { schedule(); return }
        let all = items.filter { ShopWaitRules.due(failures: $0.failures, nextAt: $0.nextAt, now: now) }
        let due = ordered(all)
        guard !due.isEmpty else { schedule(); return }
        guard await reachable() else { away(now: now); return }
        resetAway()
        for item in due {
            guard !Task.isCancelled else { schedule(); return }
            let id = item.id
            let kind = item.kind
            let folderId = item.folderId
            guard item.modelContext != nil else { continue }
            // Counted before the work starts, so a crash or a cancelled run still counts one failure.
            let old = (item.failures, item.nextAt, item.lastAt)
            let next = ShopWaitRules.afterNoUse(failures: old.0, now: now)
            item.failures = next.failures; item.nextAt = next.nextAt; item.lastAt = now
            try? app.store.context.save()
            reading.insert(id)
            let out: Outcome
            if let read { out = await read(item) }
            else { out = await readItem(item) }
            reading.remove(id)
            if Task.isCancelled {
                // iOS ended the run: give the try back and ask for the next one. The entry may be gone now.
                if let cur = app.store.shopWaiting(id: id) {
                    cur.failures = old.0; cur.nextAt = old.1; cur.lastAt = old.2
                    try? app.store.context.save()
                }
                schedule()
                return
            }
            switch out {
            case .done(let write):
                guard app.store.shopWaiting(id: id) != nil else { break }
                let folderOk = kind == ShopWaitKind.receipt
                    ? app.store.folder(folderId)?.state == .kept
                    : app.store.shoppingFolder()?.0.state == .kept
                guard folderOk else { break }
                write()
                if let cur = app.store.shopWaiting(id: id) { app.store.context.delete(cur) }
                try? app.store.context.save()
            case .away:
                if let cur = app.store.shopWaiting(id: id) {
                    cur.failures = old.0; cur.nextAt = old.1; cur.lastAt = old.2
                    try? app.store.context.save()
                }
                away(now: .now); return
            case .noUse:
                try? app.store.context.save()
            }
        }
        schedule()
        app.shop.bump()
    }

    private func readItem(_ item: ShopWaitItem) async -> Outcome {
        if item.kind == ShopWaitKind.mail { return await readMail(item) }
        return await readReceipt(item)
    }

    private func readReceipt(_ item: ShopWaitItem) async -> Outcome {
        let folderId = item.folderId
        let key = item.key
        guard let folder = app.store.folder(folderId), folder.state == .kept,
              let page = app.store.shopPage(for: folderId) else { return .done({}) }
        guard let paper = folder.mails.filter({ $0.isPaper && $0.added && $0.place == .inside }).max(by: { $0.at < $1.at }) else { return .noUse }
        if !FolderPapers.terms(paper) {
            let at = Date.now
            folder.mails = folder.mails.map { m in var o = m; if o.id == paper.id { o.read = true; o.readAt = at }; return o }
            try? app.store.context.save()
            return .done({})
        }
        let work = app.folders.work
        if paper.text.isBlank {
            _ = await work.readOnePaper(folderId, paperId: paper.id)
            guard let read = app.store.folder(folderId)?.mails.first(where: { $0.id == paper.id }), !read.text.isBlank else {
                // The picture could not be read. If the server went away, that is no failure of the receipt.
                return await reachable() ? .noUse : .away
            }
        }
        guard let cur = app.store.folder(folderId)?.mails.first(where: { $0.id == paper.id }), !cur.text.isBlank else { return .noUse }
        let model: FolderModel
        do { model = try await app.folders.shortModel() } catch {
            if Task.isCancelled { return .noUse }
            return (error as? ServerError)?.kind == .unreachable ? .away : .noUse
        }
        let input = ReceiptRead.input(cur.text)
        let raw: String?
        do { raw = try await askLimited(model, ReceiptRead.system, input) } catch {
            if Task.isCancelled { return .noUse }
            return (error as? ServerError)?.kind == .unreachable ? .away : .noUse
        }
        guard let raw, let answer = ReceiptRead.decode(raw) else { return .noUse }
        let accepted = ReceiptRead.accept(text: cur.text, answer: answer, at: cur.at, zone: .current, mailId: cur.id)
        guard !accepted.entries.isEmpty || !accepted.shop.isEmpty else { return .noUse }
        let orderNo = accepted.entries.first { $0.kind == .number && $0.label == "order" }?.value ?? ""
        let target = orderNo.isEmpty ? nil : app.store.orderPages(parent: page.parentId).first { $0.0.id != folderId && $0.1.number == orderNo }
        return .done { [app] in
            guard let folder = app.store.folder(folderId), folder.state == .kept else { return }
            let at = Date.now
            if let (to, toPage) = target {
                var paperCopy = cur
                paperCopy.id = to.numbered()
                paperCopy.place = .inside
                paperCopy.read = true
                paperCopy.readAt = at
                to.mails = to.mails + [paperCopy]
                to.entries = to.entries + accepted.entries.map { e in
                    var e = e
                    e.id = to.numbered()
                    e.mail = paperCopy.id
                    return e
                }
                if toPage.number.isEmpty { toPage.number = orderNo }
                if toPage.receiptKey.isEmpty { toPage.receiptKey = key }
                folder.state = .removed
            } else {
                folder.entries = folder.entries + accepted.entries.map { e in var e = e; e.id = folder.numbered(); return e }
                let firstItem = accepted.entries.first { $0.kind == .item }?.words ?? ""
                let shop = accepted.shop.isEmpty ? "Receipt" : accepted.shop
                folder.name = firstItem.isEmpty ? shop : "\(shop): \(firstItem)"
                folder.said = Folder.none
                folder.mails = folder.mails.map { m in var m = m; if m.id == cur.id || (m.isPaper && m.place == .inside) { m.read = true; m.readAt = at }; return m }
                if !orderNo.isEmpty { page.number = orderNo }
            }
        }
    }

    private func askLimited(_ model: FolderModel, _ system: String, _ input: String) async throws -> String? {
        let work = Task { try await model.ask(system, input) }
        do { return try await patiently(Self.limit, work) } catch {
            work.cancel()
            throw error
        }
    }

    private func readMail(_ item: ShopWaitItem) async -> Outcome {
        let key = item.key
        guard let loc = ShopMailKey.locator(key), let box = app.mail.all.first(where: { $0.id == loc.box }) else { return .noUse }
        let mail: Mail?
        do { mail = try await app.mail.desk.whole(loc.box, loc.uid) } catch {
            if Task.isCancelled { return .noUse }
            if let fault = error as? MailFault, fault.kind == .offline { return .away }
            return .noUse
        }
        guard let mail else { return .noUse }
        var fm = ShopGate.judged(ShopDesk.folderMail(box, mail))
        fm.id = 1
        if fm.own || fm.failed || MailText.suspicious(fm.subject, fm.text) { return .done({}) }
        let model: FolderModel
        do { model = try await app.folders.shortModel() } catch {
            if Task.isCancelled { return .noUse }
            return (error as? ServerError)?.kind == .unreachable ? .away : .noUse
        }
        let hasPdf = ShopDesk.hasPdfAttachment(mail)
        var prefetched: (papers: [FolderMail], pageTexts: [[String]])?
        if ShopDesk.needsPdfBeforeRead(mail: mail, text: fm.text) {
            prefetched = await app.shop.fetchOrderPdfs(box: box, mail: mail, parent: fm)
        }
        var readText = ShopDesk.combineMailAndPdfText(fm.text, prefetched?.pageTexts ?? [])
        func askMail(_ body: String) async throws -> String? {
            let input = MailText.wrap(id: "m", from: fm.name.isBlank ? fm.sender : fm.name, subject: fm.subject, date: Day(fm.at, .current).iso, body: String(body.prefix(OrderRead.seen)))
            return try await askLimited(model, OrderRead.system, input)
        }
        var raw: String?
        do { raw = try await askMail(readText) } catch {
            if Task.isCancelled { return .noUse }
            return (error as? ServerError)?.kind == .unreachable ? .away : .noUse
        }
        var decoded = raw.flatMap(OrderRead.decode)
        let shouldRetry = decoded.map { OrderRead.refuses($0) && !OrderRead.isBooking($0) } ?? true
        if hasPdf, prefetched == nil, shouldRetry {
            let fetched = await app.shop.fetchOrderPdfs(box: box, mail: mail, parent: fm)
            prefetched = fetched
            let combined = ShopDesk.combineMailAndPdfText(fm.text, fetched.pageTexts)
            if combined != readText {
                readText = combined
                do { raw = try await askMail(readText) } catch {
                    if Task.isCancelled { return .noUse }
                    return (error as? ServerError)?.kind == .unreachable ? .away : .noUse
                }
                decoded = raw.flatMap(OrderRead.decode)
            }
        }
        guard raw != nil, let answer = decoded else { return .noUse }
        if answer.kind.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == "alert" {
            await app.shop.lookAlert(fm, now: .now)
            return .done({})
        }
        if OrderRead.isBooking(answer) {
            if answer.booking.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == "subscription" {
                return .done { [app] in
                    app.shop.handoffSubscription(fm, answer: answer)
                }
            }
            return .done({})
        }
        if OrderRead.refuses(answer) { return .done({}) }
        let current = app.store.orderPages(parent: app.store.shoppingFolder()?.0.id)
        let pdfs = prefetched != nil ? prefetched! : (hasPdf ? await app.shop.fetchOrderPdfs(box: box, mail: mail, parent: fm) : (papers: [], pageTexts: []))
        let acceptText = ShopDesk.combineMailAndPdfText(fm.text, pdfs.pageTexts)
        let checked = OrderFit.carrierChecked(sender: fm.sender, text: acceptText, failed: fm.failed, orders: ShopLook.fitOrders(current))
        let accepted = OrderRead.accept(text: acceptText, sender: fm.sender, sentAt: fm.at, answer: answer, mailId: fm.id, carrierChecked: checked)
        let extra = ShopDesk.ridePdfEntries(accepted: accepted, answer: answer, fm: fm, pageTexts: pdfs.pageTexts)
        let purchase = await app.shop.purchaseVerdict(fm)
        return .done { [app] in
            app.shop.applyLookMail(fm, accepted: accepted, answer: answer, start: .now, papers: pdfs.papers, extraEntries: extra, purchase: purchase)
        }
    }

    private func away(now: Date) {
        let key = "shop.waiting.away"
        let old = app.defaults.integer(forKey: key)
        let step = min(max(old, 0), Self.ladder.count - 1)
        app.defaults.set(step + 1, forKey: key)
        schedule(now: now)
    }

    private func resetAway() { app.defaults.set(0, forKey: "shop.waiting.away") }

    /// Asks iOS for the next background run at the next due item, or on the away ladder, and sets an in-app timer for it.
    func schedule(now: Date = .now) {
        retryTask?.cancel()
        let live = items.filter { $0.failures < ShopWaitRules.maxFailures }
        guard let next = live.compactMap(\.nextAt).min() else {
            wake(nil)
            return
        }
        let step = app.defaults.integer(forKey: "shop.waiting.away")
        let delay = step > 0 ? Self.ladder[min(step - 1, Self.ladder.count - 1)] : max(0, next.timeIntervalSince(now))
        wake(now.addingTimeInterval(delay))
        retryTask = Task { [weak self] in
            try? await Task.sleep(for: .seconds(delay))
            guard !Task.isCancelled else { return }
            self?.kick()
        }
    }

    func resume() async {
        _ = app.shop.repairWaitingReceipts()
        if items.isEmpty { WaitingWake.ask(nil, id: Self.wakeId); return }
        await start().value
    }
    /// Woken by BGTaskScheduler.
    func serve() async {
        await start().value
    }
    func timeUp() { task?.cancel() }
}

/// The one background request of the waiting list, kept by iOS.
nonisolated enum WaitingWake {
    static func ask(_ at: Date?, id: String) {
        guard let at else { BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: id); return }
        let r = BGAppRefreshTaskRequest(identifier: id)
        r.earliestBeginDate = at
        try? BGTaskScheduler.shared.submit(r)
    }
}
