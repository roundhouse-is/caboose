import Foundation

/// What a folder has for the list by day and for the notices: its bookings and appointments, and what was cancelled with nothing in its place.
/// It is worked out once, and again when what it was worked out from changes.
nonisolated struct FolderDay: Sendable {
    struct From: Equatable, Sendable { let mails: Data, entries: Data, told: Set<String>, ended: Set<String>, looked: [Int: Int], cancels: [CancelTold], hidden: Bool, zone: TimeZone, day: Day }
    let from: From, booked: [Ahead.One], lost: [Ahead.One]

    init(_ id: UUID, _ from: From) {
        let s = FolderState(Folder.mails(from.mails), Folder.entries(from.entries), zone: from.zone, cancels: from.cancels), terms = AgreementTerms.of(s.given, mails: s.mails, zone: from.zone)
        self.from = from
        booked = Ahead.of(s, from.zone, cards: from.told, ended: from.ended, hidden: from.hidden, folder: id, terms: terms, looked: from.looked)
        lost = FolderTrip.of(s, from.zone, least: 1, doubts: false).map { MomentCard.cancelled($0, terms, now: .distantPast) }.map { l in l.map { Ahead.One(card: $0, hidden: from.hidden, folder: id) } } ?? []
    }
    @concurrent static func all(_ ids: [UUID: From]) async -> [UUID: FolderDay] { Dictionary(uniqueKeysWithValues: ids.map { ($0, FolderDay($0, $1)) }) }
}

/// Keeps the `FolderDay` of each folder.
@Observable final class FolderDays {
    struct Known: Equatable { var booked: [Ahead.One] = [], lost: [Ahead.One] = [] }
    /// What the screens draw. Nil until the folders were read for the first time.
    private(set) var known: Known?
    @ObservationIgnored private var kept: [UUID: FolderDay] = [:]
    @ObservationIgnored private var looking: Task<Void, Never>?
    @ObservationIgnored private var again = false
    @ObservationIgnored private unowned let app: AppModel
    init(_ app: AppModel) { self.app = app }

    /// The folders that count, with what each is worked out from. `all`: also those whose reminders are off, and `page` is open.
    private func folders(_ page: UUID?, _ all: Bool) -> [(id: UUID, kept: Bool, from: FolderDay.From)] {
        let shops = Set(app.store.shopPages.filter(\.isShopping).map(\.folderId)), locks = app.lock.isEnabled, letters = LetterBook(store: app.store).days
        let zone = TimeZone.current, day = Day(.now, zone)
        return app.store.folders.filter { (all || !$0.told.off || $0.id == page) && !shops.contains($0.id) }.map { f in
            (f.id, f.state == .kept, .init(mails: f.mailData, entries: f.entryData, told: letters[f.id]?.told ?? [], ended: letters[f.id]?.ended ?? [], looked: f.told.looked, cancels: f.told.cancels, hidden: locks && f.isHealth, zone: zone, day: day))
        }
    }
    private func day(_ id: UUID, _ from: FolderDay.From) -> FolderDay {
        if let k = kept[id], k.from == from { return k }
        let new = FolderDay(id, from)
        kept[id] = new
        return new
    }
    /// The bookings and appointments as they are now. What `ready` did not work out before is worked out here.
    func booked(page: UUID? = nil, all: Bool = false) -> [Ahead.One] { folders(page, all).flatMap { day($0.id, $0.from).booked } }
    /// What was cancelled with nothing in its place.
    func lost(_ now: Date) -> [Ahead.One] { folders(nil, true).filter(\.kept).flatMap { day($0.id, $0.from).lost }.filter { now < $0.card.past } }

    /// Works out beside the main thread what has changed.
    func ready() async {
        let now = folders(nil, true), new = now.filter { kept[$0.id]?.from != $0.from }
        if !new.isEmpty { kept.merge(await FolderDay.all(Dictionary(uniqueKeysWithValues: new.map { ($0.id, $0.from) }))) { _, b in b } }
        let there = Set(now.map(\.id))
        kept = kept.filter { there.contains($0.key) }
        let k = Known(booked: now.flatMap { kept[$0.id]?.booked ?? [] }, lost: now.filter(\.kept).flatMap { kept[$0.id]?.lost ?? [] })
        if known != k { known = k }
    }
    /// Brings `known` in line for a screen that shows it. One look at a time.
    func look() {
        again = true
        guard looking == nil else { return }
        looking = Task { while again { again = false; await ready() }; looking = nil }
    }
}
