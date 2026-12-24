import Foundation

/// Which rides and which person a code is for. This is the one place that decides it, and it asks only what the paper of the code says itself:
/// its rides and people, in the order and with the times that it prints. What was moved, cancelled, replaced, taken out or read with doubt
/// comes after that, see `BoardingPasses`. A code that is not clear here names no train and nobody.
nonisolated enum TicketMatch {
    /// A ride as the paper has it. `own` is false for one that only its mail, or another file of that mail, gave: a file does not repeat it.
    /// `split` is true when the paper was read as one entry for each person: then the leg has them all, and nothing says how the codes go.
    struct Ride { let entry: FolderEntry; var leg: Leg, covered: Bool; let own: Bool; var split = false }

    /// `rides` are those that the paper prints, or may print when it is not `whole`. `mixed` is true when it has a booking of its own that is
    /// no ride, and that may have a code too.
    struct Printed {
        let rides: [Ride], whole: Bool, mixed: Bool
        var paid: [Ride] { rides.filter(\.covered) }
        /// Every ride and what it says of its people was read from the paper itself, and it has nothing else.
        var read: Bool { whole && !mixed && rides.allSatisfy { $0.own && !$0.split && FolderCheck.date($0.entry.value) != nil } }
    }

    /// All of `rides`, or the one person at the place `rider` in each. Nil for `rider` is everyone.
    struct Share { let rides: [Ride]; var rider: Int? = nil }

    static func printed(_ paper: FolderMail, _ state: FolderState) -> Printed {
        let rows = Set(state.mails.filter { $0.id == paper.id || paper.file != nil && $0.file == paper.file && $0.isPaper }.map(\.id))
        let own = rides(state, rows, own: true), mixed = !others(state, rows).isEmpty
        guard let part = paper.part else { return Printed(rides: own, whole: !own.isEmpty, mixed: mixed) }
        // `FolderPapers.fit` leaves out of a file what its mail or another file of it gave before.
        let beside = Set(state.mails.filter { $0.part == part }.map(\.id) + [part]).subtracting(rows)
        let left = rides(state, beside, own: false).filter { b in !own.contains { same($0.entry, b.entry) } }
        // Beside such a booking the paper may be for that one, so only its own words tell.
        let others = others(state, beside)
        if own.isEmpty, left.count == 1, others.isEmpty, !mixed { return Printed(rides: left, whole: true, mixed: false) }
        let text = FolderPapers.speaker(paper, state.mails).text
        // A voucher for a room, a car, a table or an event is no ticket for the train of its mail, unless it prints when that train leaves.
        if own.isEmpty, mixed, !left.contains(where: { stands($0, text) == true }) { return Printed(rides: [], whole: false, mixed: true) }
        // That a day is missing in the words says something only when the days that must be there are found in them.
        func day(_ e: FolderEntry) -> Bool { PlanCheck.dayIn(e.value, text) }
        let legible = own.isEmpty ? (left.map(\.entry) + others).contains(where: day) : own.map(\.entry).allSatisfy(day)
        let there = left.map { (ride: $0, stands: legible ? stands($0, text) : nil) }
        return Printed(rides: (own + there.filter { $0.stands != false }.map(\.ride)).sorted { $0.entry.id < $1.entry.id }, whole: !there.contains { $0.stands == nil }, mixed: mixed)
    }

    /// The code at the place `i` of `codes`, or nil when it is not clear what it is for.
    static func share(_ i: Int, of codes: Int, _ paper: Printed) -> Share? {
        let rides = paper.paid
        if rides.isEmpty { return nil }
        if codes == 1 { return paper.whole ? Share(rides: rides) : nil }
        let people = rides.map(\.leg.people)
        guard paper.read, !people.contains(where: \.isEmpty) else { return nil }
        let most = people.map(\.count).max() ?? 0
        if codes == rides.count {
            let inTime = zip(rides, rides.dropFirst()).allSatisfy { $0.entry.value <= $1.entry.value }
            return most != codes && inTime ? Share(rides: [rides[i]]) : nil
        }
        let alike = Set(people.map { $0.map { Leg.plain($0.name) } }).count == 1
        return codes == most && alike && !people[0].contains { $0.name.isBlank } ? Share(rides: rides, rider: i) : nil
    }

    /// The rides that the mails `from` gave, in the order they were read, also those that the person took out.
    private static func rides(_ state: FolderState, _ from: Set<Int>, own: Bool) -> [Ride] {
        var out: [Ride] = []
        for e in Leg.once(written(state, from)).sorted(by: { $0.id < $1.id }) {
            guard let leg = Leg.of(e), leg.moves else { continue }
            if let twin = out.firstIndex(where: { same($0.entry, e) }) {
                if leg.notCovered { out[twin].covered = false }
                let there = out[twin].leg.people
                if Set(there.map(person)) != Set(leg.people.map(person)) {
                    var seen = Set<String>()
                    out[twin].leg.people = (there + leg.people).filter { seen.insert(person($0)).inserted }
                    out[twin].split = true
                }
            } else {
                out.append(Ride(entry: e, leg: leg, covered: !leg.notCovered, own: own))
            }
        }
        return out
    }

    /// One without a name is known by the seat.
    private static func person(_ r: Rider) -> String {
        let name = Leg.plain(r.name)
        return name.isEmpty ? "seat \(r.seat)" : name
    }

    /// The bookings of the mails `from` that are no ride.
    private static func others(_ state: FolderState, _ from: Set<Int>) -> [FolderEntry] { written(state, from).filter { Leg.of($0)?.moves == false } }

    /// The bookings that the mails `from` gave, with the times that they gave.
    private static func written(_ state: FolderState, _ from: Set<Int>) -> [FolderEntry] {
        state.writtenBookings.filter { !$0.said && !$0.posted && !$0.added && from.contains($0.mail) }.map { e in
            var e = e
            if let was = e.was, !was.isEmpty, !e.value.isEmpty { e.value = was }
            return e
        }
    }

    private static func same(_ a: FolderEntry, _ b: FolderEntry) -> Bool { Leg.rank(a, b) > 0 && Bookings.sameStart(a.value, b.value) }

    /// Whether the day and the time of `ride` stand in the words of the paper. Nil when only the day does.
    private static func stands(_ ride: Ride, _ text: String) -> Bool? {
        guard PlanCheck.dayIn(ride.entry.value, text) else { return false }
        return FolderCheck.time(ride.entry.value).map { FolderCheck.clock(text, $0) } == true ? true : nil
    }
}
