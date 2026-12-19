import Foundation

extension ShopDesk {
    private func mailKey(_ m: FolderMail) -> String {
        !m.messageId.isEmpty ? "id:\(m.messageId)" : "u:\(m.box):\(m.uid):\(Int(m.at.timeIntervalSince1970))"
    }

    /// Reads one alert mail and joins, asks about, or drops it.
    func lookAlert(_ mail: FolderMail, now: Date = .now) async {
        guard let read = await ShopReads.alertRead(app, text: mail.text), read.cents >= 0 else { return }
        guard let (shopping, _) = app.store.shoppingFolder(), shopping.state == .kept else { return }
        let keptIds = Set(app.store.everyFolder.filter { $0.state == .kept }.map(\.id))
        let watches = app.store.allShopWatches.filter { $0.isOn && keptIds.contains($0.folderId) }
        guard !watches.isEmpty else { return }
        let remembered = app.store.allShopAlerts.filter { $0.state == "yes" || $0.state == "no" }.map { AlertMatch.Remembered(sender: $0.sender, title: $0.title, state: $0.state, watchId: $0.watchId?.uuidString ?? "") }
        let ws = watches.map { AlertMatch.Watch(id: $0.id.uuidString, title: $0.title, url: $0.url) }
        let first = AlertMatch.of(read: read, sender: mail.sender, subject: mail.subject, watches: ws, remembered: remembered)
        var modelId = "", modelScore = 0.0
        if first.state == "none" && first.reason != "no" {
            (modelId, modelScore) = await alertScore(mail: mail, read: read, watches: watches)
        }
        let res = AlertMatch.of(read: read, sender: mail.sender, subject: mail.subject, watches: ws, remembered: remembered, modelWatchId: modelId, modelScore: modelScore)
        switch res.state {
        case "joined":
            guard let watch = watches.first(where: { $0.id.uuidString == res.watchId }) else { return }
            if res.reason == "link" || res.reason == "remembered" {
                await addMailPrice(watch: watch, read: read, ref: mailKey(mail), at: mail.at, now: now)
            }
        case "asked":
            guard let wid = UUID(uuidString: res.watchId), watches.contains(where: { $0.id == wid }) else { return }
            if app.store.allShopAlerts.contains(where: { $0.title == mail.subject && $0.mailKey == mailKey(mail) }) { return }
            app.store.context.insert(ShopAlert(watchId: wid, mailKey: mailKey(mail), sender: mail.sender, title: mail.subject, currency: read.currency, state: "asked", cents: read.cents, at: mail.at))
            try? app.store.context.save()
            bump()
        default:
            break
        }
    }

    private func alertScore(mail: FolderMail, read: AlertRead.Result, watches: [ShopWatch]) async -> (String, Double) {
        let questions = watches.map { w in
            Question(name: "w\(w.id.uuidString)", words: "Is this price alert mail about the watched product \"\(String(w.title.prefix(160)))\"? Answer yes only when the alert names the same product, even in other words or another pack size.")
        }
        let state = JSON.obj(
            ("subject", .string(String(mail.subject.prefix(300)))), ("sender", .string(String(mail.sender.prefix(120)))),
            ("alert_product", .string(read.product)), ("alert_shop", .string(read.shop)), ("alert_price", .int(read.cents)),
            ("mail", .string(String(mail.text.prefix(2_000))))
        )
        let said = await app.decide(questions, state, seconds: 3)
        if case .of = said {
            let scored = watches.map { ($0.id.uuidString, said.chance("w\($0.id.uuidString)") ?? 0) }
            if let best = scored.max(by: { $0.1 < $1.1 }) { return (best.0, best.1) }
        }
        if let eq = watches.filter({ ShopNameSearch.sameName($0.title, read.product.isEmpty ? mail.subject : read.product) }).max(by: { $0.createdAt < $1.createdAt }) {
            return (eq.id.uuidString, 1.0)
        }
        return ("", 0)
    }

    func addMailPrice(watch: ShopWatch, read: AlertRead.Result, ref: String, at: Date, now: Date = .now) async {
        if !ref.isEmpty && watch.prices.contains(where: { $0.ref == ref }) { return }
        var list = watch.prices
        let nextId = (list.map(\.id).max() ?? 0) + 1
        list.append(ShopPrice(id: nextId, at: at, cents: read.cents, deliveryCents: -1, listCents: -1, currency: read.currency, source: "mail", stated30Cents: -1, ref: ref))
        watch.prices = list
        let deal = judge(watch, now: now)
        try? app.store.context.save()
        if let deal {
            _ = await ShopBell.notifyIfNeeded(deals: [(deal, watch.title)], defaults: app.defaults, now: now)
        }
        bump()
    }

    /// Judges the newest price row and adds a deal when it is one.
    @discardableResult
    func judge(_ watch: ShopWatch, now: Date = .now) -> ShopDeal? {
        guard let latest = watch.latestPrice else { return nil }
        let total = latest.totalCents
        let existing = app.store.shopDeals(for: watch.id)
        for d in existing where !d.gone && total > d.cents { d.gone = true }
        let points = watch.prices.map { Verdict.Point(day: Day($0.at, .current), cents: $0.cents, deliveryCents: $0.deliveryCents, source: $0.source) }
        let piece = orderPiece(watch.orderId)
        let v = Verdict.of(record: points, markCents: watch.markCents, listCents: latest.listCents, toldCents: existing.map(\.cents),
            stated30Cents: latest.stated30Cents, pieces: watch.pieces, unit: watch.unit,
            orderTotalCents: piece?.totalCents ?? -1, orderPieces: piece?.qty ?? 1, orderDay: piece?.day.iso ?? "")
        if v.deal {
            let deal = ShopDeal(watchId: watch.id, priceId: latest.id, cents: total, at: now, toldAt: now, verdict: v.verdict)
            app.store.context.insert(deal)
            return deal
        }
        return nil
    }

    func answerAlert(_ alert: ShopAlert, yes: Bool, now: Date = .now) async {
        if !yes {
            alert.state = "no"
            try? app.store.context.save()
            bump()
            return
        }
        guard let watch = alert.watchId.flatMap({ app.store.shopWatch($0) }) else { return }
        alert.state = "yes"
        if !alert.mailKey.isEmpty && !watch.prices.contains(where: { $0.ref == alert.mailKey }) {
            var list = watch.prices
            let nextId = (list.map(\.id).max() ?? 0) + 1
            list.append(ShopPrice(id: nextId, at: alert.at, cents: alert.cents, deliveryCents: -1, listCents: -1, currency: alert.currency, source: "mail", stated30Cents: -1, ref: alert.mailKey))
            watch.prices = list
        }
        let deal = judge(watch, now: now)
        try? app.store.context.save()
        if let deal {
            _ = await ShopBell.notifyIfNeeded(deals: [(deal, watch.title)], defaults: app.defaults, now: now)
        }
        bump()
    }
}
