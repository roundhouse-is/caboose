import Foundation

/// A booking that needs a time and has none: what stands in its place, and what the person is asked. A stay and a ticket for a day need none.
/// The Android app has the same rules, and both read missing-time.json.
nonisolated enum MissingTime {
    /// `says` is blank while boarding stands where the time would stand. `whose`: the day, and by the clocks of which town. `spoken`: the
    /// button for VoiceOver.
    struct Ask: Equatable, Sendable { let says: String, question: String, about: String, whose: String, spoken: String }

    static let add = "Add the time", wrote = "You wrote the time"

    static func of(_ s: Stop) -> Ask? { of(s.leg, s.start, s.entry.words) }
    /// What to ask of `l`, which begins at `start`, or nil where no time is missing.
    static func of(_ l: Leg, _ start: String, _ words: String = "") -> Ask? {
        guard let day = FolderCheck.date(start), !l.cancelled, FolderCheck.time(start) == nil, l.moves || l.type == Leg.table || l.type == Leg.car else { return nil }
        let question = l.moves ? "When does it leave?" : l.type == Leg.table ? "When is your table?" : "When do you pick it up?"
        let says = !l.moves ? "No time yet" : FolderTrip.clock(l.boards) != nil ? "" : "No departure time yet"
        return Ask(says: says, question: question, about: l.title(words), whose: "\(FolderTrip.on(day)), \(clocks(l))", spoken: "\(add), \(spoken(l, words))")
    }

    /// The same for the page of `state`. Nothing while the times of the paper stand there to pick from, see `BookingCompare`.
    static func of(_ s: Stop, _ state: FolderState) -> Ask? {
        guard let ask = of(s) else { return nil }
        if !s.entry.sure, let n = BookingCompare.of(s.entry, state), n.choices.contains(where: { $0.entry.flatMap { FolderCheck.time($0.value) } != nil }) { return nil }
        return ask
    }

    /// "Edit flight XQ 418 to Lisbon", for VoiceOver.
    static func edit(_ l: Leg, _ words: String = "") -> String { "Edit \(spoken(l, words))" }

    /// What the page says once `minutes` of the day was written for a booking of the kind `type`.
    static func saved(_ type: String, _ minutes: Int) -> String { (Leg.ways.contains(type) ? "Leaves at " : type == Leg.table ? "Table at " : "Pick-up at ") + FolderTrip.shown(minutes) }

    /// True when the person gave the booking the time that its mail or paper left open.
    static func wrote(_ e: FolderEntry) -> Bool {
        guard e.mine, !e.said, !e.added, let was = e.was, was.count == 10 else { return false }
        return e.value.hasPrefix(was) && FolderCheck.time(e.value) != nil
    }

    /// What the person has to decide when a later mail `e` says otherwise than `mine`. The day stands there only where the two differ in it.
    static func differs(_ e: FolderEntry, _ mine: FolderEntry) -> String {
        guard let l = Leg.of(e) else { return e.words }
        let same = e.value.prefix(10) == mine.value.prefix(10)
        func at(_ x: FolderEntry) -> String {
            guard let day = FolderCheck.date(x.value) else { return x.value }
            let time = FolderCheck.time(x.value).map { FolderTrip.shown($0.hour * 60 + $0.minute) }
            if same, let time { return time }
            return TripFrame.short(day) + (time.map { ", \($0)" } ?? "")
        }
        return "\(l.title(e.words)): " + (l.cancelled && Leg.of(mine)?.cancelled == false ? "theirs says it is cancelled" : "theirs says \(at(e)), you wrote \(at(mine))")
    }

    /// "Munich time", as the clock asked for it, where the person wrote the time; else as the zone is named everywhere.
    static func zone(_ s: Stop) -> String {
        let town = town(s.leg)
        return town.isEmpty || !wrote(s.entry) ? Zones.shown(s.leg.from.zone) : "\(town) time"
    }

    private static let nouns: Set = ["Stay", "Table", "Car", "Rental"]
    /// The title inside a sentence. A name keeps its letters.
    private static func spoken(_ l: Leg, _ words: String) -> String {
        let t = l.title(words)
        let noun = [Leg.stay, Leg.table, Leg.car].contains(l.type) && nouns.contains(String(t.prefix { $0 != " " }))
        return l.moves || noun ? t.prefix(1).lowercased() + t.dropFirst() : t
    }
    private static func clocks(_ l: Leg) -> String {
        let town = town(l)
        return town.isEmpty ? Zones.shown(l.from.zone) : "time in \(town)"
    }
    /// Blank where only a name is known that is no town: it would be a wrong answer to whose time it is.
    private static func town(_ l: Leg) -> String {
        let s = l.from
        return l.moves || s.address.contains(",") || l.type == Leg.car && Leg.plain(s.name) != Leg.plain(l.name) ? TripFrame.town(s) : ""
    }
}
