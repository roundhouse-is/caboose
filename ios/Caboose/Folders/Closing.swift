import Foundation

/// The person's word that a moment of a booking is done: Picked up, Returned, On board. It stands in `FolderEntry.plan` of an entry of its own
/// kind, `closed`, so it is in the backup and no reading takes it away, and `FolderWork.reopen` drops that one entry. `entries` are the entries
/// that the moment was read from. The page, the sentences and the prompt do not see it. The text is the one of the Android app.
nonisolated struct Closing: Equatable, Sendable {
    var role: String, leg: Leg, entries: [Int] = []
    /// The type of an appointment, which has no `Leg` of its own.
    static let appointment = "appointment"

    /// One that the store has, with the start of its moment and the day `on` which the person said it.
    struct Kept: Sendable {
        let closing: Closing, words: String, day: Day, time: String?, on: Day
        /// The entries that its mail tells of beside it, see `BookingTerms.apart`.
        var others: Set<Int> = []
        /// True for the moment that the person closed, however a later mail words it. A mail that names a day after the word of the person
        /// speaks of another visit, which is still to come. Two visits of one day can have the same words, so theirs must have the same time.
        func holds(_ role: String, _ leg: Leg, _ day: Day, _ time: String?, _ words: String, _ ids: [Int]) -> Bool {
            role == closing.role && leg.type == closing.leg.type && (!ids.contains(where: others.contains) || ids.contains(where: closing.entries.contains)) &&
                ((leg.type != Closing.appointment || time == self.time) && BookingTerms.sameMoment(closing.leg, self.day, self.time, self.words, leg, day, time, words) || day <= on && ids.contains(where: closing.entries.contains))
        }
    }

    /// Boarding, the gate and the departure are closed with one word. Nobody closes an arrival.
    static func role(_ moment: String) -> String {
        switch moment {
        case "boarding", "gate": "departure"
        case "arrival": ""
        default: moment
        }
    }
    /// The word on the button for the moment `moment` of a booking of `type`. Blank when there is nothing to close.
    static func word(_ type: String, _ moment: String) -> String {
        if role(moment).isEmpty || type == Leg.table || type == Leg.event { return "" }
        if type == Leg.car { return moment == "end" ? "Returned" : "Picked up" }
        if type == Leg.stay { return moment == "end" ? "Checked out" : "Checked in" }
        return Leg.ways.contains(type) ? "On board" : "Done"
    }

    var text: String {
        // `Leg.text` leaves the type out when it is the default one, as Android does.
        JSON.object([.init("role", .string(role)), .init("leg", JSON.parse(leg.text) ?? .object([]))] + (entries.isEmpty ? [] : [.init("entries", .array(entries.map(JSON.int)))])).encoded
    }
    init(role: String, leg: Leg, entries: [Int] = []) { self.role = role; self.leg = leg; self.entries = entries }
    init?(text: String) {
        guard let j = JSON.parse(text), let role = j["role"]?.text, let leg = j["leg"].flatMap({ Leg(text: $0.encoded) }) else { return nil }
        self.init(role: role, leg: leg, entries: (j["entries"]?.items ?? []).compactMap(\.count))
    }
    static func of(_ e: FolderEntry) -> Closing? { e.kind == .closed && !e.gone ? e.plan.flatMap { Closing(text: $0) } : nil }

    /// `e` of another folder or phone, where the entries have the numbers `to`.
    static func renumbered(_ e: FolderEntry, _ to: [Int: Int]) -> FolderEntry {
        guard var c = of(e) else { return e }
        var e = e
        c.entries = c.entries.compactMap { to[$0] }; e.plan = c.text
        return e
    }
    /// The closings of `all` that go along with the entries `moved`.
    static func along(_ all: [FolderEntry], _ moved: Set<Int>) -> [Int] { all.filter { of($0)?.entries.contains(where: moved.contains) == true }.map(\.id) }
}
