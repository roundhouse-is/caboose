import Foundation
import SwiftData

/// Holds the one quiet gift offer under a chat answer until the person answers it.
@Observable final class ShopGiftOffers {
    struct Line: Equatable, Sendable { let answerId: UUID }
    private(set) var lines: [UUID: Line] = [:]

    func put(chatId: UUID, answerId: UUID) { lines[chatId] = Line(answerId: answerId) }
    func offer(for chatId: UUID, answerId: UUID) -> Line? {
        guard let l = lines[chatId], l.answerId == answerId else { return nil }
        return l
    }
    func hasLine(chatId: UUID, answerId: UUID) -> Bool { offer(for: chatId, answerId: answerId) != nil }
    func dismiss(chatId: UUID) { lines.removeValue(forKey: chatId) }
}

extension ChatModel {
    /// Looks at the newest answer beside the screen. A failure only means there is no offer.
    func offerGift() {
        guard !temporary, let chat else { return }
        Task { await lookForGiftOffer(chatId: chat.id) }
    }

    private func lookForGiftOffer(chatId: UUID) async {
        guard !temporary, app.settings.suggestionsOn, !app.settings.shopGifts else { return }
        guard let at = entries.lastIndex(where: { $0.role == .user }) else { return }
        let turn = entries[at].id
        let after = entries[(at + 1)...]
        guard let answer = after.last(where: { $0.role == .assistant && $0.kind == .text }) else { return }
        if app.shop.giftOffers.hasLine(chatId: chatId, answerId: answer.id) { return }
        let nowMs = Int64(Date.now.timeIntervalSince1970 * 1_000)
        guard SuggestionRules.mayConsider(ledger: app.settings.suggestionLedger, kind: .gifts,
            suggestionsEnabled: app.settings.suggestionsOn, nowMs: nowMs) else { return }
        let calendar = answer.steps.filter { $0.tool == "calendar_read" && $0.state == .done }.map(\.result).joined(separator: "\n")
        let hasCalendar = !calendar.isEmpty
        var questions = [Question(name: "gift_idea", words: "Does the message ask for a gift idea, such as a present for someone?")]
        if hasCalendar { questions.append(Question(name: "calendar_gift", words: "Does this answer name a birthday or Christmas from the calendar result?")) }
        var fields: [(String, JSON)] = [
            ("message", .string(String(entries[at].text.prefix(2_000)))),
            ("answer", .string(String(answer.text.prefix(2_000)))),
        ]
        if hasCalendar { fields.append(("calendar", .string(String(calendar.prefix(4_000))))) }
        let said = await app.decide(questions, .object(fields.map { JSON.Field($0.0, $0.1) }), seconds: 4)
        let askGift = (said.chance("gift_idea") ?? 0) >= 0.6
        let namedGift = hasCalendar && ((said.chance("calendar_gift") ?? 0) >= 0.6)
        guard askGift || namedGift else { return }
        guard entries.last(where: { $0.role == .user })?.id == turn else { return }
        app.shop.giftOffers.put(chatId: chatId, answerId: answer.id)
        app.settings.suggestionLedger = app.settings.suggestionLedger.recordShown(kind: SuggestionKind.gifts.rawValue,
            offeredAt: nowMs, chatId: chatId.uuidString, messageId: answer.id.uuidString)
    }
}

extension ShopDesk {
    func giftTail(_ target: GiftTarget) -> String {
        let rows = app.store.shoppingFolder().map { app.store.shopGifts(for: $0.0.id) } ?? []
        let name = GiftIdeas.whom(target), f = app.store.everyFolder.first { $0.isPeople && $0.state == .kept }
        let at = f.map { People.Book($0.entries, today: Day(.now, .current)).named(name, name) }
        // What somebody close to them likes stands on the page of the person, so it is not taken for theirs.
        return GiftIdeas.tail(target, rows: rows, likes: at?.close == nil ? at?.sure?.likes.map(\.words) ?? [] : [])
    }

    func refreshGiftEvents() async {
        if let seed = ShopDebug.giftEventsSeed { giftEvents = seed; bump(); PlannedNotices.soon(); return }
        guard app.settings.shopGifts, !app.settings.giftCalendars.isEmpty else { giftEvents = []; bump(); PlannedNotices.soon(); return }
        giftEvents = await CalendarRead.giftEvents(for: app.settings.giftCalendars)
        bump()
        PlannedNotices.soon()
    }

    func loadGiftCalendars() async -> [GiftCalendarInfo] {
        if let seed = ShopDebug.giftCalendarsSeed { return seed }
        if !CalendarRead.allowed { _ = await CalendarRead.ask() }
        guard CalendarRead.allowed else { return [] }
        return await CalendarRead.giftCalendars()
    }

    private func resolveGiftTarget(_ raw: GiftTarget, forWhom: String, folderId: UUID) -> GiftTarget {
        if !raw.title.isEmpty { return raw }
        let who = forWhom.trimmingCharacters(in: .whitespacesAndNewlines)
        let rows = app.store.shopGifts(for: folderId).filter { $0.state != ShopGift.skip && !$0.idea.isEmpty }
        let endOfYear = who.caseInsensitiveCompare("Christmas") == .orderedSame || who.caseInsensitiveCompare(GiftDays.endTitle) == .orderedSame
        if !who.isEmpty, let m = rows.first(where: {
            $0.title.caseInsensitiveCompare(who) == .orderedSame || $0.person.caseInsensitiveCompare(who) == .orderedSame ||
                ($0.occasion == ShopGift.christmas && endOfYear)
        }) {
            return GiftTarget(occasion: m.occasion, title: m.title, day: m.day, eventKey: m.eventKey, person: m.person)
        }
        if endOfYear { return GiftTarget(occasion: ShopGift.christmas, title: GiftDays.endTitle, day: "", eventKey: GiftDays.endKey, person: "") }
        let title = who.isEmpty ? GiftPage.list : who
        return GiftTarget(occasion: ShopGift.other, title: title, day: "", eventKey: "", person: title)
    }

    /// `byHand`: the person gave the link themselves.
    @discardableResult
    func addGiftIdea(target raw: GiftTarget, forWhom: String, idea: String, price: String, link: String, byHand: Bool = false) -> (gift: ShopGift, undo: () -> Void) {
        let folder = openOrCreateShopping()
        let t = resolveGiftTarget(raw, forWhom: forWhom, folderId: folder.id)
        let clean = idea.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmed = link.trimmingCharacters(in: .whitespacesAndNewlines)
        let safeLink = trimmed.hasPrefix("http://") || trimmed.hasPrefix("https://") ? trimmed : ""
        let gift = ShopGift(folderId: folder.id, occasion: t.occasion.isEmpty ? ShopGift.other : t.occasion, title: t.title, day: t.day,
            eventKey: t.eventKey, person: t.person, idea: clean, price: price.trimmingCharacters(in: .whitespacesAndNewlines), link: safeLink,
            look: safeLink.isEmpty ? "" : GiftLook(byHand: byHand).encode())
        app.store.context.insert(gift)
        try? app.store.context.save()
        bump()
        return (gift, { [weak self] in
            guard let self else { return }
            self.app.store.context.delete(gift)
            try? self.app.store.context.save()
            self.bump()
        })
    }

    @discardableResult
    func addGiftByHand(who: String, idea: String, price: String, link: String) -> (gift: ShopGift, undo: () -> Void) {
        addGiftIdea(target: GiftTarget(), forWhom: who, idea: idea, price: price, link: link, byHand: true)
    }

    func skipGift(_ target: GiftTarget) -> (() -> Void)? {
        let folder = openOrCreateShopping()
        let existing = app.store.shopGifts(for: folder.id)
        if existing.contains(where: { $0.state == ShopGift.skip && $0.eventKey == target.eventKey && $0.day == target.day }) { return nil }
        let gift = ShopGift(folderId: folder.id, occasion: target.occasion, title: target.title, day: target.day,
            eventKey: target.eventKey, person: target.person, idea: "", price: "", link: "", state: ShopGift.skip)
        app.store.context.insert(gift)
        try? app.store.context.save()
        bump()
        PlannedNotices.soon()
        return { [weak self] in
            guard let self else { return }
            self.app.store.context.delete(gift)
            try? self.app.store.context.save()
            self.bump()
            PlannedNotices.soon()
        }
    }

    /// Stops an occasion for good, kept with the gift lists so a locked backup carries it. Nil when it is stopped already.
    func stopGift(_ target: GiftTarget) -> (() -> Void)? {
        guard !target.eventKey.isEmpty else { return nil }
        if app.store.allShopGifts.contains(where: { $0.state == ShopGift.stop && $0.eventKey == target.eventKey }) { return nil }
        let folder = openOrCreateShopping()
        let gift = ShopGift(folderId: folder.id, occasion: target.occasion, title: target.title, day: "",
            eventKey: target.eventKey, person: GiftStop.person(target.title), state: ShopGift.stop)
        app.store.context.insert(gift)
        try? app.store.context.save()
        bump()
        PlannedNotices.soon()
        return { [weak self] in self?.remindAgain(gift) }
    }

    /// The occasions stopped for good, for Remind me again in Settings.
    var stoppedGifts: [ShopGift] {
        _ = revision
        return app.store.allShopGifts.filter { $0.state == ShopGift.stop }
            .sorted { GiftStop.of(occasion: $0.occasion, title: $0.title).listed.lowercased() < GiftStop.of(occasion: $1.occasion, title: $1.title).listed.lowercased() }
    }

    func remindAgain(_ gift: ShopGift) {
        app.store.context.delete(gift)
        try? app.store.context.save()
        bump()
        PlannedNotices.soon()
    }

    /// Deletes the row alone. An idea is taken out with `takeOutGift`, which ends its watch.
    func deleteGift(_ gift: ShopGift) -> (() -> Void)? {
        let id = gift.id, folderId = gift.folderId, occasion = gift.occasion, title = gift.title, day = gift.day
        let eventKey = gift.eventKey, person = gift.person, idea = gift.idea, price = gift.price, link = gift.link
        let state = gift.state, watchId = gift.watchId, createdAt = gift.createdAt, look = gift.look
        app.store.context.delete(gift)
        try? app.store.context.save()
        bump()
        return { [weak self] in
            guard let self else { return }
            let back = ShopGift(id: id, folderId: folderId, occasion: occasion, title: title, day: day, eventKey: eventKey,
                person: person, idea: idea, price: price, link: link, state: state, watchId: watchId, createdAt: createdAt, look: look)
            self.app.store.context.insert(back)
            try? self.app.store.context.save()
            self.bump()
        }
    }
}
