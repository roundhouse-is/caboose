import Foundation

/// Routing rules for new order and carrier mails arriving after Your shopping is open.
nonisolated enum ShopLook {
    /// One list of search words for both phones, "Paket" included, expanded with ride, taxi, and food terms (#464). Shared cases: `lookTerms`.
    static let terms = ["order", "bestellung", "shipping", "shipped", "dispatch", "versand", "parcel", "paket", "delivery", "lieferung", "tracking", "sendung", "invoice", "receipt", "refund", "return", "retoure", "alert", "alarm", "preisalarm", "preiswecker", "price", "abholcode", "abholung", "packstation", "package", "pickup", "collect", "post office", "pakket", "colis", "point relais", "paquete", "pacco", "paczka", "ride", "taxi", "fahrt", "uber", "bolt", "food", "meal"]
    static let overlapDays = 2
    /// Start of the mailbox search: two days before the last look, by arrival, not the day in a mail's own header.
    static func since(last: Date, zone: TimeZone = .current) -> String { Day(last, zone).plus(days: -overlapDays).iso }

    enum Route: Equatable, Sendable {
        case existing(UUID)
        case carrier(UUID)
        case newOrder(shopName: String, shopDomain: String, number: String, firstItem: String)
        case unsure(FolderMail.Why)
        case ignore
    }

    static func fitOrders(_ existing: [(Folder, ShopPage)]) -> [OrderFit.Order] {
        existing.compactMap { folder, page -> OrderFit.Order? in
            let parcel = ShopTracking.numbers(FolderPapers.counted(folder.mails, folder.entries)).last?.value ?? ""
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
        let name = f.name, shop = ShopName.inName(name)
        let item = name.contains(": ") ? String(name[name.range(of: ": ")!.upperBound...]).trimmingCharacters(in: .whitespaces) : ""
        let parcel = ShopTracking.numbers(FolderPapers.counted(f.mails, f.entries)).last?.value ?? ""
        return OrderGroup.Piece(id: f.id.uuidString, shop: shop, number: p.number, item: item, day: Day(f.mails.map(\.at).min() ?? f.created, .current).iso, parcel: parcel, received: p.receivedAt.map { Day($0, .current).iso } ?? "")
    }

    static func route(
        mail: FolderMail,
        accepted: OrderRead.Accepted,
        answer: OrderRead.Answer,
        existing: [(Folder, ShopPage)],
        purchase: ShopPurchase.Verdict = .unknown
    ) -> Route {
        let kind = answer.kind.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !kind.isEmpty, kind != "none", !accepted.rejected else { return .ignore }
        if purchase == .hide { return .ignore }
        if mail.failed { return .unsure(.failed) }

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
        // Allow numberless same-day food and ride receipts (parity with Android ShopLook.kt).
        let numberlessSpend = accepted.mark == Spend.food || accepted.mark == Spend.ride
        if (!orderNo.isEmpty || numberlessSpend), accepted.doubt.isEmpty {
            return .newOrder(shopName: shop.name, shopDomain: shop.domain, number: orderNo, firstItem: firstItem)
        }
        if !ShopPurchase.allowsUnsure(mail: mail, kind: kind, order: orderNo, item: firstItem, verdict: purchase) {
            return .ignore
        }
        return .unsure(.unsure)
    }

    /// True when `existing` already holds a waiting mail from the same sender with the same reason.
    static func sameWaitingGroup(existing: FolderMail, mail: FolderMail, why: FolderMail.Why) -> Bool {
        guard let g = FolderFit.waitingGroup(existing), g.why == why else { return false }
        return g.sender == FolderFit.sender(mail.sender)
    }
}

extension ShopDesk {
    private static let dealtKey = "shop.look.dealt"
    private static let recheckedKey = "shop.look.rechecked"
    private static let dealtKeep: TimeInterval = 7 * 86_400

    private func recheckedSet() -> Set<String> {
        Set(app.defaults.stringArray(forKey: Self.recheckedKey) ?? [])
    }

    private func markRechecked(_ keys: [String]) {
        guard !keys.isEmpty else { return }
        var next = recheckedSet()
        next.formUnion(keys)
        app.defaults.set(Array(next), forKey: Self.recheckedKey)
    }

    /// Returns the decision model's purchase verdict for `fm`, or `.unknown` when none is configured or reachable.
    func purchaseVerdict(_ fm: FolderMail) async -> ShopPurchase.Verdict {
        if let lookPurchase { return await lookPurchase(fm) }
        guard app.tells else { return .unknown }
        let got = await app.decide([ShopPurchase.question], ShopPurchase.state(fm), seconds: FolderDesk.wait)
        return ShopPurchase.judge(got)
    }

    /// Re-evaluates existing waiting mails in Your shopping with `ShopPurchase`. A clear no stays hidden without setting `byPerson`.
    /// When a hidden representative has collapsed siblings, checks them oldest-first, hiding clear no's and promoting the first non-hidden sibling.
    @discardableResult
    func recheckWaiting() async -> Int {
        guard lookPurchase != nil || app.tells,
              let (shopping, _) = app.store.shoppingFolder(),
              shopping.state == .kept else { return 0 }
        let model = app.list?.decider ?? ""
        let checked = lookPurchase == nil ? recheckedSet() : []
        let snapshot = shopping.mails
        let waiting = snapshot.filter {
            !$0.isPaper && !$0.byPerson && $0.place == .waits &&
                ($0.why == .unsure || $0.why == .failed) &&
                (lookPurchase != nil || !checked.contains("\(ShopPurchase.gateVersion):\(model):\(ShopMailKey.dealtKey($0))"))
        }
        guard !waiting.isEmpty else { return 0 }
        var verdicts: [Int: ShopPurchase.Verdict] = [:]
        var keepKeys: [String] = []
        for rep in waiting {
            let v = await purchaseVerdict(rep)
            verdicts[rep.id] = v
            if lookPurchase == nil, v == .keep {
                keepKeys.append("\(ShopPurchase.gateVersion):\(model):\(ShopMailKey.dealtKey(rep))")
            }
            if v == .hide, let g = FolderFit.waitingGroup(rep) {
                let siblings = snapshot
                    .filter { FolderFit.isGroupedSibling($0, sender: g.sender, why: g.why) }
                    .sorted { ($0.at, $0.id) < ($1.at, $1.id) }
                for sib in siblings {
                    let sv = await purchaseVerdict(sib)
                    verdicts[sib.id] = sv
                    if lookPurchase == nil, sv == .keep {
                        keepKeys.append("\(ShopPurchase.gateVersion):\(model):\(ShopMailKey.dealtKey(sib))")
                    }
                    if sv != .hide { break }
                }
            }
        }
        guard let cur = app.store.shoppingFolder()?.0, cur.id == shopping.id, cur.state == .kept else { return 0 }
        let hidingIds = Set(waiting.filter { verdicts[$0.id] == .hide }.map(\.id))
        var hidden = 0
        var changed = false
        var handledSibs = Set<Int>()
        var next = cur.mails
        for rep in waiting where hidingIds.contains(rep.id) {
            guard let repWhy = rep.why,
                  let repIdx = next.firstIndex(where: { $0.id == rep.id }),
                  !next[repIdx].byPerson, next[repIdx].place == .waits, next[repIdx].why == repWhy else { continue }
            let repMail = next[repIdx]
            next[repIdx].place = .out
            next[repIdx].why = nil
            hidden += 1
            changed = true
            guard let g = FolderFit.waitingGroup(repMail) else { continue }
            let hasOtherRep = next.contains {
                !hidingIds.contains($0.id) && !$0.isPaper && $0.place == .waits &&
                    $0.why == g.why && FolderFit.sender($0.sender) == g.sender
            }
            if hasOtherRep { continue }
            let sibIndices = next.indices
                .filter { !handledSibs.contains(next[$0].id) && FolderFit.isGroupedSibling(next[$0], sender: g.sender, why: g.why) }
                .sorted { (next[$0].at, next[$0].id) < (next[$1].at, next[$1].id) }
            var promoted = false
            for idx in sibIndices {
                guard let sv = verdicts[next[idx].id] else { continue }
                handledSibs.insert(next[idx].id)
                if sv == .hide {
                    next[idx].place = .out
                    next[idx].why = nil
                    hidden += 1
                    changed = true
                } else if !promoted {
                    next[idx].place = .waits
                    next[idx].why = g.why
                    promoted = true
                    changed = true
                }
            }
        }
        if changed {
            cur.mails = next
            try? app.store.context.save()
            bump()
        }
        if lookPurchase == nil { markRechecked(keepKeys) }
        return hidden
    }

    private func dealtMap(now: Date) -> [String: Double] {
        let raw = app.defaults.dictionary(forKey: Self.dealtKey) as? [String: Double] ?? [:]
        let cutoff = now.timeIntervalSince1970 - Self.dealtKeep
        return raw.filter { $0.value >= cutoff }
    }

    func rememberDealt(_ keys: [String], now: Date) {
        guard !keys.isEmpty else { return }
        var map = dealtMap(now: now)
        let stamp = now.timeIntervalSince1970
        for key in keys { map[key] = stamp }
        app.defaults.set(map, forKey: Self.dealtKey)
    }

    /// True when `mail` carries at least one PDF attachment.
    static func hasPdfAttachment(_ mail: Mail) -> Bool {
        mail.parsed.attachments.contains { a in
            FolderFiles.paper(a) && (a.name.lowercased().hasSuffix(".pdf") || a.type.lowercased() == PaperFile.pdf)
        }
    }

    /// True when `mail` has PDF attachments and its body is sparse enough that receipts/invoices likely live in the PDF.
    static func needsPdfBeforeRead(mail: Mail, text: String) -> Bool {
        hasPdfAttachment(mail) && text.trimmingCharacters(in: .whitespacesAndNewlines).count < 300
    }

    /// Combines mail body text with extracted PDF page text for order reading and verification.
    static func combineMailAndPdfText(_ body: String, _ pageTexts: [[String]]) -> String {
        let pdfText = pageTexts.flatMap { $0 }
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
            .joined(separator: "\n\n")
        if pdfText.isEmpty { return body }
        let cleanBody = body.trimmingCharacters(in: .whitespacesAndNewlines)
        return cleanBody.isEmpty ? pdfText : "\(cleanBody)\n\n\(pdfText)"
    }

    /// Fetches attached PDFs of an order/ride mail, saves them inside the store, and extracts per-page text.
    func fetchOrderPdfs(box: Mailbox, mail: Mail, parent: FolderMail) async -> (papers: [FolderMail], pageTexts: [[String]]) {
        let pdfAttachments = mail.parsed.attachments.filter { a in
            FolderFiles.paper(a) && (a.name.lowercased().hasSuffix(".pdf") || a.type.lowercased() == PaperFile.pdf)
        }.prefix(4)
        guard !pdfAttachments.isEmpty else { return ([], []) }
        var papers: [FolderMail] = []
        var pageTexts: [[String]] = []
        for a in pdfAttachments {
            guard let data = try? await app.mail.desk.file(box.id, mail.uid, a),
                  FolderFiles.kind(data) == PaperFile.pdf,
                  let file = try? FolderFiles.put(app.store, data, PaperFile.pdf) else { continue }
            let pages = RidePdf.pdfPages(data)
            var p = FolderPapers.of(parent, a.name, file, nil, now: parent.at)
            p.text = pages.joined(separator: "\n\n")
            p.read = true
            p.readAt = .now
            p.part = parent.id
            papers.append(p)
            pageTexts.append(pages)
        }
        return (papers, pageTexts)
    }

    /// Runs deterministic multi-invoice ride PDF analysis against accepted receipt mail entries.
    static func ridePdfEntries(
        accepted: OrderRead.Accepted,
        answer: OrderRead.Answer,
        fm: FolderMail,
        pageTexts: [[String]]
    ) -> [FolderEntry] {
        let allPages = pageTexts.flatMap { $0 }
        guard !allPages.isEmpty else { return [] }
        let combinedText = allPages.joined(separator: "\n")
        guard accepted.mark == Spend.ride || answer.booking.lowercased() == Spend.ride || RidePdf.looksLikeRidePdf(combinedText) else {
            return []
        }
        let paidEntry = accepted.kept.last { $0.kind == .money && $0.label == "paid" }
        let mailCents = paidEntry.flatMap { ShopMoney.parseCents($0.value) }
        let mailCur = paidEntry.map { SpendSummary.currency($0.value) } ?? ""
        let mailMethod = paidEntry?.words ?? ""
        guard let linked = RidePdf.analyze(pages: allPages, mailTotalCents: mailCents, mailCurrency: mailCur, mailMethod: mailMethod) else {
            return []
        }
        return RidePdf.entries(from: linked, mailId: fm.id, at: fm.at)
    }

    /// Hands a `booking: subscription` mail from Shopping mailboxes to `Your bills` when it exists (#465).
    /// Returns true when the mail was handed over or already existed in `Your bills`.
    @discardableResult
    func handoffSubscription(_ fm: FolderMail, answer: OrderRead.Answer) -> Bool {
        guard answer.booking.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == "subscription",
              let bills = app.store.folders.first(where: { $0.isBills && $0.state == .kept }) else {
            return false
        }
        let key = fm.messageId.isEmpty ? "u:\(fm.box):\(fm.uid)" : "id:\(fm.messageId)"
        let alreadyThere = bills.mails.contains { existing in
            let ek = existing.messageId.isEmpty ? "u:\(existing.box):\(existing.uid)" : "id:\(existing.messageId)"
            return ek == key
        }
        if alreadyThere { return true }
        var copy = fm
        let assignedId = bills.numbered()
        copy.id = assignedId
        copy.place = .inside
        copy.read = false
        copy.readAt = nil
        bills.mails = bills.mails + [copy]
        bills.said = ""
        try? app.store.context.save()
        let rawLabel = [answer.items.first?.name ?? "", answer.shop, fm.name, fm.subject]
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .first { !$0.isEmpty } ?? "Subscription"
        let low = "\(rawLabel) \(fm.subject)".lowercased()
        let catHint = (low.contains("ai") || low.contains("cloud") || low.contains("software") || low.contains("pro") || low.contains("domain") || low.contains("hosting")) ? " (Software & cloud)" : ""
        let billsId = bills.id
        movedSubscription = (
            message: "\(rawLabel) moved to Your bills\(catHint).",
            undo: { [weak self] in
                guard let self, let target = self.app.store.folder(billsId) else { return }
                target.mails = target.mails.filter { $0.id != assignedId }
                try? self.app.store.context.save()
                self.movedSubscription = nil
                self.bump()
            }
        )
        app.folders.look(billsId, asked: false)
        bump()
        return true
    }

    /// Writes what one read mail says into the kept orders, or makes a new order. Answers the kind of row it touched.
    @discardableResult
    func applyLookMail(_ mail: FolderMail, accepted: OrderRead.Accepted, answer: OrderRead.Answer, start: Date, papers: [FolderMail] = [], extraEntries: [FolderEntry] = [], purchase: ShopPurchase.Verdict = .unknown) -> Bool {
        guard let (shopping, _) = app.store.shoppingFolder(), shopping.state == .kept else { return false }
        let current = app.store.orderPages(parent: shopping.id)
        let storedEntries = accepted.stored + extraEntries
        switch ShopLook.route(mail: mail, accepted: accepted, answer: answer, existing: current, purchase: purchase) {
        case .existing(let folderId):
            guard let target = app.store.folder(folderId) else { return false }
            var copy = mail
            copy.id = target.numbered()
            copy.place = .inside
            copy.read = true
            copy.readAt = start
            let remappedPapers = papers.map { p -> FolderMail in
                var x = p; x.id = target.numbered(); x.part = copy.id; x.place = .inside; return x
            }
            target.mails = target.mails + [copy] + remappedPapers
            target.entries += storedEntries.map { e in var e = e; e.id = target.numbered(); e.mail = copy.id; return e }
            target.said = ""
            app.store.settleSpend(target)
            return true
        case .carrier(let folderId):
            guard let target = app.store.folder(folderId) else { return false }
            var copy = mail
            copy.id = target.numbered()
            copy.place = .inside
            copy.byPerson = true
            copy.why = nil
            copy.read = true
            copy.readAt = start
            let remappedPapers = papers.map { p -> FolderMail in
                var x = p; x.id = target.numbered(); x.part = copy.id; x.place = .inside; return x
            }
            target.mails = target.mails + [copy] + remappedPapers
            target.entries += storedEntries.map { e in var e = e; e.id = target.numbered(); e.mail = copy.id; return e }
            target.said = ""
            app.store.settleSpend(target)
            return true
        case .newOrder(let shopName, let shopDomain, let number, let firstItem):
            let numberedPapers = papers.enumerated().map { idx, p -> FolderMail in
                var x = p; x.id = mail.id + idx + 1; x.part = mail.id; return x
            }
            _ = createOrderFolder(
                shoppingId: shopping.id,
                shopName: shopName,
                shopDomain: shopDomain,
                orderNumber: number,
                firstItem: firstItem,
                mails: [mail] + numberedPapers,
                entries: storedEntries,
                foundAt: start
            )
            return true
        case .unsure(let why):
            let k = ShopMailKey.dealtKey(mail)
            if !k.isEmpty, shopping.mails.contains(where: { ShopMailKey.dealtKey($0) == k }) { return false }
            let grouped = shopping.mails.contains { ShopLook.sameWaitingGroup(existing: $0, mail: mail, why: why) }
            var copy = mail
            copy.id = shopping.numbered()
            copy.place = grouped ? .out : .waits
            copy.why = grouped ? .grouped(why.rawValue) : why
            copy.fits = .unsure
            copy.byPerson = false
            copy.found = start
            shopping.mails = shopping.mails + [copy]
            try? app.store.context.save()
            bump()
            return true
        case .ignore:
            return false
        }
    }

    /// What the server says of the order in `fm`, as the prompt asks for it.
    func readOrder(_ fm: FolderMail, bodyOverride: String? = nil) async throws -> String? {
        let body = bodyOverride ?? fm.text
        let input = MailText.wrap(id: "m", from: fm.name.isBlank ? fm.sender : fm.name, subject: fm.subject, date: Day(fm.at, .current).iso, body: String(body.prefix(OrderRead.seen)))
        if let lookAsk { return try await lookAsk(OrderRead.system, input) }
        let modelName = app.list?.helper ?? app.model(.chat)
        let server = app.server, budget = app.budget(of: modelName)
        let maxOut = max(budget.maxOut, min(4_096, budget.window / 2))
        return try await server.once(modelName, OrderRead.system, input, session: "shop-look", maxOut: maxOut, intent: "background").text
    }

    /// Checks new mails since Your shopping was last checked, routing updates and creating new order pages with `foundAt`.
    func lookForNewOrders() async {
        guard let (shopping, _) = app.store.shoppingFolder(), shopping.state == .kept, hasMailbox, app.ready || lookMail != nil else { return }
        mergeSameOrders()
        await recheckWaiting()
        let start = Date.now
        let since = ShopLook.since(last: shopping.checked)
        let terms = ShopLook.terms
        let rawMails: [(Mailbox, Mail)], missed: [String]
        if let lookMail {
            guard let got = try? await lookMail(terms, 20) else { return }
            rawMails = got.found
            missed = got.missed
        } else {
            guard let criteria = try? terms.map({ try ImapSearch.build(text: $0, after: since) }),
                  let got = try? await app.mail.desk.look(criteria, 20, only: nil) else { return }
            rawMails = got.found
            missed = got.missed
        }
        if lookAsk == nil {
            let modelName = app.list?.helper ?? app.model(.chat)
            guard (try? await app.startModel(modelName) { _ in }) != nil else { return }
        }
        let unique = rawMails.grouped(by: { $0.1.id.isBlank ? "\($0.0.id):\($0.1.uid)" : $0.1.id }).map { $0.all[0] }
        let existing = app.store.orderPages(parent: shopping.id)
        let shoppingKeys = Set(shopping.mails.map(ShopMailKey.dealtKey).filter { !$0.isEmpty })
        let existingKeys = Set(existing.flatMap { $0.0.mails.map(ShopMailKey.dealtKey) }.filter { !$0.isEmpty }).union(shoppingKeys)
        let dealt = dealtMap(now: start)
        var known = existingKeys.union(dealt.keys)
        let pendingMails = app.store.allShopWaiting.filter { $0.kind == ShopWaitKind.mail }.compactMap { ShopMailKey.locator($0.key) }
        var handled: [String] = []
        var serverAway = false

        for (box, m) in unique where !m.id.isBlank {
            guard !Task.isCancelled else { break }
            let key = m.id.isEmpty ? "u:\(box.id):\(m.uid):\(Int((m.date ?? .distantPast).timeIntervalSince1970))" : "id:\(m.id)"
            if known.contains(key) { continue }
            if pendingMails.contains(where: { (!m.id.isEmpty && $0.messageId == m.id) || ($0.box == box.id && $0.uid == m.uid) }) { continue }
            var fm = ShopGate.judged(Self.folderMail(box, m))
            fm.id = 1
            if fm.own || fm.failed || MailText.suspicious(fm.subject, fm.text) { handled.append(key); continue }
            let canFetchPdf = lookMail == nil && Self.hasPdfAttachment(m)
            var prefetched: (papers: [FolderMail], pageTexts: [[String]])?
            if canFetchPdf, Self.needsPdfBeforeRead(mail: m, text: fm.text) {
                prefetched = await fetchOrderPdfs(box: box, mail: m, parent: fm)
            }
            var readText = Self.combineMailAndPdfText(fm.text, prefetched?.pageTexts ?? [])
            var raw: String?
            do {
                raw = try await readOrder(fm, bodyOverride: readText)
            } catch {
                if (error as? ServerError)?.kind == .unreachable { serverAway = true; break }
                if Task.isCancelled { break }
                raw = nil
            }
            var decoded = raw.flatMap(OrderRead.decode)
            let shouldRetry = decoded.map { OrderRead.refuses($0) && !OrderRead.isBooking($0) } ?? true
            if canFetchPdf, prefetched == nil, shouldRetry {
                let fetched = await fetchOrderPdfs(box: box, mail: m, parent: fm)
                prefetched = fetched
                let combined = Self.combineMailAndPdfText(fm.text, fetched.pageTexts)
                if combined != readText {
                    readText = combined
                    do {
                        raw = try await readOrder(fm, bodyOverride: readText)
                    } catch {
                        if (error as? ServerError)?.kind == .unreachable { serverAway = true; break }
                        if Task.isCancelled { break }
                        raw = nil
                    }
                    decoded = raw.flatMap(OrderRead.decode)
                }
            }
            guard raw != nil, let answer = decoded else {
                // The look goes on and marks its window done; the small list retries this mail.
                let wait = ShopMailKey.key(for: fm)
                if !app.store.allShopWaiting.contains(where: { $0.key == wait }) {
                    app.store.context.insert(ShopWaitItem(kind: ShopWaitKind.mail, folderId: shopping.id, key: wait, since: start, failures: 0, nextAt: start))
                    try? app.store.context.save()
                    app.shop.waiting.kick()
                }
                handled.append(key)
                continue
            }
            if answer.kind.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == "alert" {
                await lookAlert(fm, now: Date.now)
                handled.append(key)
                continue
            }
            if OrderRead.isBooking(answer) {
                if answer.booking.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == "subscription" {
                    handoffSubscription(fm, answer: answer)
                }
                handled.append(key)
                continue
            }
            if OrderRead.refuses(answer) {
                handled.append(key)
                continue
            }
            let current = app.store.orderPages(parent: shopping.id)
            let pdfs = prefetched != nil ? prefetched! : (canFetchPdf ? await fetchOrderPdfs(box: box, mail: m, parent: fm) : (papers: [], pageTexts: []))
            let acceptText = Self.combineMailAndPdfText(fm.text, pdfs.pageTexts)
            let checked = OrderFit.carrierChecked(sender: fm.sender, text: acceptText, failed: fm.failed, orders: ShopLook.fitOrders(current))
            let accepted = OrderRead.accept(text: acceptText, sender: fm.sender, sentAt: fm.at, answer: answer, mailId: fm.id, carrierChecked: checked)
            let extra = Self.ridePdfEntries(accepted: accepted, answer: answer, fm: fm, pageTexts: pdfs.pageTexts)
            let purchase = await purchaseVerdict(fm)
            applyLookMail(fm, accepted: accepted, answer: answer, start: start, papers: pdfs.papers, extraEntries: extra, purchase: purchase)
            handled.append(key)
            known.insert(key)
        }
        rememberDealt(handled + unique.filter { known.contains($0.1.id) }.map { "id:\($0.1.id)" }, now: start)
        if missed.isEmpty && !serverAway {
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
