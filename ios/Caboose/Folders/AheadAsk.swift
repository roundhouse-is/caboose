import Foundation

/// The one question that the evening notice asks about a booking, and only when its time is missing or two times or two places are told for
/// it. Never what a mail that is there answers, and never what the person wrote. Pure: the question goes when its answer stands in the
/// folder, so nothing has to be remembered. The Android app has the same rules, and both read ahead-ask.json.
nonisolated enum AheadAsk {
    /// `words` stand in the notice, blank where its title asks already. `picks` are its buttons, or with `typed` a time is entered. `entry` is
    /// the booking it is about.
    struct Ask: Equatable, Sendable { let words: String, picks: [BookingCompare.Choice], typed: Bool, entry: FolderEntry }

    static let time = "Which time is right?", place = "Which place is right?", when = "At what time is it?"
    static let enter = "Enter the time", again = "Enter a time such as 14:30."
    /// Android shows no more buttons than this.
    private static let most = 3

    /// The question about `c`, or nil. `looked`: the newest mail that the folder was looked through with, by booking, see `FolderWork.lookAhead`.
    static func of(_ c: MomentCard.Card, _ s: FolderState, _ looked: [Int: Int] = [:]) -> Ask? {
        let all = s.given.filter { c.sources.contains($0.id) }
        guard let e = all.first(where: { $0.id == c.entryId }), !c.closed, !c.cancelled, !all.contains(where: \.mine) else { return nil }
        if c.asks {
            return s.rentalAsks.first { c.sources.contains($0.rental.id) && FolderCheck.date($0.entry.value) == c.day }.map { a in
                Ask(words: "", picks: [.init(label: RentalEnd.isReturn, entry: a.entry, part: Leg.partEnd), .init(label: RentalEnd.otherCar, entry: a.entry, part: Leg.partOwn)], typed: false, entry: a.entry)
            }
        }
        if let n = BookingCompare.card(c, s) { return Ask(words: c.places.count > 1 ? place : time, picks: Array(n.choices.prefix(most)), typed: false, entry: e) }
        // A room is open all day, and so is what a ticket without an hour is for, such as a museum.
        if c.timed || c.legType == Leg.stay || c.legType == Leg.event || c.legType == Leg.flight || !clear(c, e, s, looked) { return nil }
        return Ask(words: when, picks: [], typed: true, entry: e)
    }

    /// Whether no mail that is there can answer: the folder was looked through since the newest of them, or none about the booking has a time at all.
    private static func clear(_ c: MomentCard.Card, _ e: FolderEntry, _ s: FolderState, _ looked: [Int: Int]) -> Bool {
        let l = AheadLook.about(c, e, s)
        guard let newest = l.map(\.id).max() else { return true }
        return looked[e.id] ?? 0 >= newest || !l.contains { AheadLook.timed($0.text) }
    }

    /// The one time of day in `text` as a person types it: "19:30", "7.30 pm", "1930" or "19 Uhr". Nil when there is none, or more than one.
    static func time(_ text: String) -> String? {
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if let m = t.wholeMatch(of: /([0-9]{1,2})(?:\s*(?:h|uhr|o'clock))?/.ignoresCase()), let h = Int(m.1) { return h < 24 ? FolderTrip.shown(h * 60) : nil }
        if let m = t.wholeMatch(of: /([0-9]{1,2})([0-9]{2})/), let h = Int(m.1), let min = Int(m.2) { return h < 24 && min < 60 ? FolderTrip.shown(h * 60 + min) : nil }
        let l = Set(PlanCheck.timesIn(t).map(\.minute))
        return l.count == 1 ? l.first.map(FolderTrip.shown) : nil
    }

    /// The answer `time` to `a` about `c`.
    static func typed(_ a: Ask, _ c: MomentCard.Card, _ time: String) -> BookingCompare.Choice { .init(label: time, entry: BookingCompare.timed(a.entry, c, time)) }
}
