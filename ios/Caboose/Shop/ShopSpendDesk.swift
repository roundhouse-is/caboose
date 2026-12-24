import Foundation

/// Food and rides on the desk: the once re-sort of orders already kept, and the person's corrections with Undo.
extension ShopDesk {
    /// Reads the first mail of every kept order once more with the order question, so orders kept before food and rides were known
    /// are sorted, by themselves and once. Without a decision model nothing is guessed and it waits for the next time.
    func sortOnce() async {
        guard !sorting, !skipAutoCheck, let (shopping, sp) = app.store.shoppingFolder(), sp.sortedAt == nil, shopping.state == .kept else { return }
        let todo = app.store.parcelPages(parent: shopping.id).filter { f, p in p.kindBy.isEmpty && !f.entries.contains { $0.kind == .spend } }
        if todo.isEmpty { sp.sortedAt = .now; try? app.store.context.save(); return }
        guard let list = app.list, !list.models(for: .chat).isEmpty else { return }
        sorting = true
        defer { sorting = false }
        let modelName = list.helper ?? app.model(.chat)
        guard (try? await app.startModel(modelName) { _ in }) != nil else { return }
        let server = app.server
        let budget = app.budget(of: modelName)
        let maxOut = max(budget.maxOut, min(4_096, budget.window / 2))
        var moved: [UUID] = []
        for (f, _) in todo {
            guard !Task.isCancelled else { return }
            guard let m = f.mails.filter({ $0.place == .inside && !$0.isPaper && !$0.own }).min(by: { $0.at < $1.at }) else { continue }
            let seen = ShopGate.judged(m)
            let input = MailText.wrap(id: "m", from: seen.name.isBlank ? seen.sender : seen.name, subject: seen.subject, date: Day(m.at, .current).iso, body: String(m.text.prefix(4_000)))
            guard let raw = try? await server.once(modelName, OrderRead.system, input, session: "shop-sort", maxOut: maxOut, intent: "background").text else { return }
            guard let answer = OrderRead.decode(raw) else { continue }
            let accepted = OrderRead.accept(text: m.text, sender: seen.sender, sentAt: m.at, answer: answer, mailId: m.id)
            guard !accepted.rejected, let spend = accepted.spend else { continue }
            f.entries += ([spend] + accepted.kept.filter { $0.kind == .route }).map { e in var e = e; e.id = f.numbered(); return e }
            if app.store.settleSpend(f) { moved.append(f.id) }
        }
        sp.sortedAt = .now
        try? app.store.context.save()
        if !moved.isEmpty { sortedMoved = moved }
        bump()
    }

    /// An earlier version kept the sender of a mail as the shop of its order, so a payment service became the shop. Such orders are read once
    /// more, quietly. The shop changes only when the mail names another one, or when the payment service that it names sent it and it names none. A
    /// name that the person gave stays. An order whose answer cannot be read goes behind the others, and after three tries it is left as it is. A
    /// server that fails is no try of the order. It only goes behind the others for the next time, so that orders at which the server always fails
    /// hold up none. `read` is the order question about one mail, nil when its answer cannot be read.
    func sellersAgain(_ read: ((FolderMail) async throws -> OrderRead.Answer?)? = nil) async {
        guard !sorting, let (shopping, _) = app.store.shoppingFolder(), shopping.state == .kept else { return }
        let todo = app.store.orderPages(parent: shopping.id).filter { $0.0.state != .removed && !$0.0.told.sellerRead }
            .enumerated().map { (told: $0.element.0.told, at: $0.offset, order: $0.element) }
            .sorted { ($0.told.sellerFails, $0.told.sellerTries, $0.at) < ($1.told.sellerFails, $1.told.sellerTries, $1.at) }.map(\.order)
        guard !todo.isEmpty else { return }
        sorting = true
        defer { sorting = false }
        guard let ask = if let read { read } else { await orderQuestion() } else { return }
        var failed = false
        for (f, page) in todo {
            let shop = String(f.name.prefix { $0 != ":" }).trimmingCharacters(in: .whitespaces), rest = f.name.drop { $0 != ":" }
            if let m = f.mails.filter({ $0.place == .inside && !$0.isPaper && !$0.own }).min(by: { $0.at < $1.at }),
               ShopGate.stoodIn(shop, ShopGate.view(subject: m.subject, sender: m.sender, name: m.name, text: m.text)) {
                let answer: OrderRead.Answer?
                do { answer = try await ask(m) } catch {
                    // One failure can be about this mail, so the next order has its turn. After two in a row the rest waits for the next time.
                    if Task.isCancelled { break }
                    f.told.sellerFails += 1
                    try? app.store.context.save()
                    if failed { break }
                    failed = true
                    continue
                }
                guard !Task.isCancelled else { break }
                failed = false
                guard let answer else {
                    f.told.sellerTries += 1
                    f.told.sellerRead = f.told.sellerTries >= 3
                    try? app.store.context.save()
                    continue
                }
                let seen = ShopGate.judged(m), now = ShopGate.shop(answer: answer.shop, mail: m)
                let rejected = OrderRead.accept(text: m.text, sender: seen.sender, sentAt: m.at, answer: answer, mailId: m.id).rejected
                // Who was paid with, a card for example, is not who sent the mail.
                let service = !answer.paidWith.isBlank && !ShopGate.shopDomain(view: ShopGate.view(subject: m.subject, sender: m.sender, name: m.name, text: m.text), shop: answer.paidWith).isEmpty
                if !rejected, !now.name.isEmpty || service, now.name.lowercased() != shop.lowercased() {
                    f.name = (now.name.isEmpty ? ShopName.unknown : now.name) + rest
                    page.shop = now.domain
                }
            }
            f.told.sellerRead = true
            try? app.store.context.save()
        }
        bump()
    }
    /// The order question about one mail, asked of the helper model. Nil when there is no model, and it throws when the server is away.
    private func orderQuestion() async -> ((FolderMail) async throws -> OrderRead.Answer?)? {
        guard !skipAutoCheck, let list = app.list, !list.models(for: .chat).isEmpty else { return nil }
        let modelName = list.helper ?? app.model(.chat)
        guard (try? await app.startModel(modelName) { _ in }) != nil else { return nil }
        let server = app.server, budget = app.budget(of: modelName), maxOut = max(budget.maxOut, min(4_096, budget.window / 2))
        return { m in
            let seen = ShopGate.judged(m)
            let input = MailText.wrap(id: "m", from: seen.name.isBlank ? seen.sender : seen.name, subject: seen.subject, date: Day(m.at, .current).iso, body: String(m.text.prefix(4_000)))
            return OrderRead.decode(try await server.once(modelName, OrderRead.system, input, session: "shop-seller", maxOut: maxOut, intent: "background").text)
        }
    }

    /// Undo of the once re-sort: they are orders again, and code does not move them again.
    func undoSort() {
        for id in sortedMoved {
            guard let p = app.store.shopPage(for: id) else { continue }
            p.kind = Spend.order
            p.kindBy = Spend.kept
        }
        sortedMoved = []
        try? app.store.context.save()
        bump()
    }

    /// The person's word on one purchase: it is a parcel order, or food or a ride. Later mails of that sender follow it. Returns Undo.
    func setKind(_ folder: Folder, to kind: String) -> (() -> Void)? {
        guard let page = app.store.shopPage(for: folder.id), page.isOrder else { return nil }
        let old = (page.kind, page.kindBy, page.kindAt, page.foundAt)
        page.kind = kind
        page.kindBy = Spend.person
        page.kindAt = .now
        if kind != Spend.order { page.foundAt = nil }
        try? app.store.context.save()
        bump()
        return { [weak self] in
            guard let self, let p = app.store.shopPage(for: folder.id) else { return }
            (p.kind, p.kindBy, p.kindAt, p.foundAt) = old
            try? app.store.context.save()
            bump()
        }
    }

    /// Food or a ride, from what the mails of the purchase said: a ride when rides outnumber food.
    static func spendKind(_ folder: Folder) -> String {
        let marks = folder.entries.filter { $0.kind == .spend && !$0.gone }.map(\.value)
        return marks.filter { $0 == Spend.ride }.count > marks.filter { $0 == Spend.food }.count ? Spend.ride : Spend.food
    }
}
