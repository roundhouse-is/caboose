import Foundation

/// Ticket terms that name a departure day and time no booking of the folder has. A term never makes a booking by itself: the paper is read once
/// more with that day and time as the hint, and what is still missing stays in **Not booked yet**.
nonisolated enum TripTickets {
    struct Missing: Sendable { var day: Day, time: (hour: Int, minute: Int), sourceId: Int = 0, kind: String = "train" }
    private static let kinds: Set = ["flight", "train", "bus", "boat"]
    private static func clock(_ t: (hour: Int, minute: Int)) -> String { String(format: "%02d:%02d", t.hour, t.minute) }

    static func missing(_ result: AgreementTerms.Result, _ state: FolderState) -> [Missing] {
        struct Read { let day: Day, time: (hour: Int, minute: Int)?, entry: FolderEntry }
        var booked: [Read] = []
        for e in state.writtenBookings {
            if let d = FolderCheck.date(e.value) { booked.append(Read(day: d, time: FolderCheck.time(e.value), entry: e)) }
        }
        var out: [Missing] = []
        for a in result.agreements where kinds.contains(a.kind) {
            for line in a.effective {
                guard let raw = line.fact.detail["departs"], !raw.isEmpty, let d = FolderCheck.date(raw), let t = FolderCheck.time(raw) else { continue }
                // A doubtful reading of this paper, or one the person took out, may have lost its time: it still counts as read.
                if booked.contains(where: { r in r.day == d && (r.time.map { $0.hour == t.hour && $0.minute == t.minute } == true || r.time == nil && r.entry.mail == line.entry.mail) }) { continue }
                let m = Missing(day: d, time: t, sourceId: line.entry.mail, kind: a.kind.isEmpty ? "train" : a.kind)
                if !out.contains(where: { $0.day == m.day && $0.time.hour == m.time.hour && $0.time.minute == m.time.minute && $0.kind == m.kind }) { out.append(m) }
            }
        }
        return out.sorted { ($0.day, $0.time.hour, $0.time.minute, $0.kind) < ($1.day, $1.time.hour, $1.time.minute, $1.kind) }
    }

    /// The part of a hinted answer that stands at the hinted day and time: its booking, and the open step for an uncovered part of it.
    static func onlyHint(_ entries: [FolderEntry], _ hints: [Missing]) -> [FolderEntry] {
        func hit(_ raw: String) -> Bool {
            guard let d = FolderCheck.date(raw) else { return false }
            let t = FolderCheck.time(raw)
            return hints.contains { $0.day == d && (t == nil || ($0.time.hour == t!.hour && $0.time.minute == t!.minute)) }
        }
        return entries.filter { e in
            if e.kind == .plan { return hit(e.value) }
            if e.kind == .step, e.label == "cover", let part = CoverPart.parse(e.plan) { return hit(part.start) }
            return false
        }
    }

    private static func noun(_ kind: String) -> String { kind == "flight" ? "flight" : kind == "bus" ? "bus" : kind == "boat" ? "boat" : "train" }

    /// "Your ticket names 12:12 on Tue 22 Dec, but the train could not be read"
    static func line(_ m: Missing) -> String { "Your ticket names \(clock(m.time)) on \(TripFrame.short(m.day)), but the \(noun(m.kind)) could not be read" }

    /// The second reading's hint: the day and time only steer where the model looks; the paper gives the booking.
    static func hint(_ missing: [Missing]) -> String {
        "Hint: the terms of the paper name a departure at " + missing.map { "\(clock($0.time)) on \($0.day.iso) (\(weekday($0.day)))" }.joined(separator: " and ") +
            ". Look in the paper again for a booking that leaves then. Copy its fields only from the paper, never from this hint."
    }
    private static func weekday(_ d: Day) -> String {
        let names = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"]
        return names[d.weekday - 1]
    }
}
