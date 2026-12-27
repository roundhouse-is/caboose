import Foundation

/// Reads what `Insights` counts from the trips and Your bills, and keeps what comes of it in About me. All of it on the phone, without a request.
nonisolated enum InsightDesk {
    /// A folder as it is read beside the screen.
    struct Shelf: Sendable { let id: UUID, trip: Bool, mails: [FolderMail], entries: [FolderEntry], cancels: [CancelTold] }

    @concurrent static func find(_ shelves: [Shelf], zone: TimeZone, today: Day, gone: [String: Day], own: [String]) async -> [Insights.Finding] {
        let states = shelves.map { ($0, FolderState($0.mails, $0.trip ? $0.entries : $0.entries.map(BillVendor.free), zone: zone, today: today, cancels: $0.cancels)) }
        return Insights.find(states.flatMap { $0.trip ? rides($0.id, $1, zone) : [] }, states.flatMap { $0.trip ? [] : charges($0.id, BillCases.of($1, zone: zone, today: today)) }, today: today, gone: gone, own: Insights.own(own))
    }

    /// The rides of a trip that hold, with the mail they were booked with first. A mail that also sold a room or a car says no price of a ticket.
    static func rides(_ id: UUID, _ state: FolderState, _ zone: TimeZone) -> [Insights.Ride] {
        let stops = (FolderTrip.of(state, zone, least: 1, doubts: false)?.stops ?? []).filter { !$0.leg.cancelled }
        func root(_ e: FolderEntry) -> Int { e.mail <= 0 || e.said ? 0 : state.mail(e).map { ($0.part ?? 0) > 0 ? $0.part! : $0.id } ?? 0 }
        let from = stops.map { s in state.chain(s.entry).first { root($0) != 0 } }
        let mixed = Set(zip(stops, from).compactMap { s, e in s.leg.moves ? nil : e.map(root) })
        let paid = Dictionary(grouping: state.timeline.filter { $0.kind == .money && $0.label == "paid" && $0.current && root($0) != 0 }, by: root).mapValues { Set($0.map(\.value)) }
        return zip(stops, from).filter { $0.0.leg.moves }.map { s, e in
            let mail = e.map(root) ?? 0, sums = mixed.contains(mail) ? [] : paid[mail] ?? [], sum = sums.count == 1 ? sums.first.flatMap(Insights.paid) : nil
            return Insights.Ride(trip: id, type: s.leg.type, from: s.leg.from.name.isEmpty ? s.leg.from.code : s.leg.from.name, to: s.leg.to.name.isEmpty ? s.leg.to.code : s.leg.to.name, start: s.start, mail: mail,
                booked: e.map { x in state.day(state.mails.first { $0.id == mail }?.at ?? x.at).iso } ?? "", cents: sum?.cents,
                currency: sum?.currency ?? "", people: s.leg.people.map(\.name).filter { !$0.isBlank }, entry: s.entry.id)
        }
    }

    /// What is charged again and again. A medical bill is never read, and neither is one that asks the person something.
    static func charges(_ id: UUID, _ cases: [BillCase]) -> [Insights.Charge] {
        let names = Dictionary(grouping: cases, by: \.name).mapValues(provider)
        return cases.filter { $0.section == BillSections.subscriptions && !$0.medical && !$0.info.check && $0.question == nil && $0.rest == nil && $0.name != BillCases.nameless }.compactMap { c in
            guard let day = c.paid ?? c.due, let cents = BillTotals.cents(c.info.amount) else { return nil }
            return Insights.Charge(folder: id, payee: [names[c.name] ?? "", c.info.sub.provider].first { !$0.isEmpty } ?? c.name, kind: c.info.sub.kind ?? "", every: c.info.sub.billing, day: day.iso, cents: cents, currency: c.info.currency, entry: c.id)
        }
    }

    /// The one provider that the bills of one name give, the shortest when it is part of each, or blank: a bill read before has none, and it is the
    /// same company.
    private static func provider(_ l: [BillCase]) -> String {
        let all = Set(l.map(\.info.sub.provider).filter { !$0.isEmpty }).sorted { ($0.count, $0) < ($1.count, $1) }
        guard let a = all.first, all.allSatisfy({ $0.range(of: a, options: .caseInsensitive) != nil }) else { return "" }
        return a
    }
}

extension AppModel {
    /// Counts again. It is called when folders changed and when the page opens.
    func countInsights(now: Date = .now, zone: TimeZone = .current) async {
        guard !settings.aboutOff, settings.aboutCount else { return }
        let shelves = store.shelf.filter { $0.kindName == Folder.tripKind || $0.isBills }.map { InsightDesk.Shelf(id: $0.id, trip: !$0.isBills, mails: $0.mails, entries: $0.entries, cancels: $0.told.cancels) }
        let gone = settings.aboutGone.mapValues { Date(milliseconds: $0) }
        let found = await InsightDesk.find(shelves, zone: zone, today: Day(now, zone), gone: gone.mapValues { Day($0, zone) }, own: mail.all.map(\.address))
        // The person may have deleted one or stopped the counting in the meantime. The next look counts with that.
        guard !settings.aboutOff, settings.aboutCount, settings.aboutGone.mapValues({ Date(milliseconds: $0) }) == gone else { return }
        about.take(found, now: now)
    }
    /// Stops the counting or begins it again. What was counted goes. What the person set to Always or turned down stays so.
    func countInsights(on: Bool) async {
        settings.aboutCount = on
        if on { await countInsights() } else { about.dropFound() }
    }
}
