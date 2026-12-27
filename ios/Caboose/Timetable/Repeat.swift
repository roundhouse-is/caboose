import Foundation

/// How often a run comes, in the words that Android keeps: `daily`, `weekdays`, `once` or `weekly:<n>` with Monday as 1.
nonisolated enum Repeat: Hashable {
    case daily, weekdays, once, weekly(Int)
    static let days = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"]

    init?(_ kind: String) {
        switch kind {
        case "daily": self = .daily
        case "weekdays": self = .weekdays
        case "once": self = .once
        default:
            guard kind.hasPrefix("weekly:"), let n = Int(kind.dropFirst(7)), (1...7).contains(n) else { return nil }
            self = .weekly(n)
        }
    }
    var kind: String { switch self { case .daily: "daily"; case .weekdays: "weekdays"; case .once: "once"; case .weekly(let n): "weekly:\(n)" } }
    var label: String { switch self { case .daily: "Daily"; case .weekdays: "Weekdays"; case .once: "Once"; case .weekly(let n): "Weekly, \(Self.days[n - 1])" } }

    /// The first time after `now`, by the clock on the wall, so a change to summer time keeps 07:30 at 07:30. A time that the change leaves
    /// out moves on by the hour that is missing. `once` is the time of one that comes once.
    func next(_ hour: Int, _ minute: Int, once: Date? = nil, after now: Date, calendar: Calendar = .current) -> Date? {
        if self == .once { return once.flatMap { $0 > now ? $0 : nil } }
        var at = DateComponents(hour: hour, minute: minute, second: 0)
        // A week of iOS begins on Sunday, with 1.
        if case .weekly(let n) = self { at.weekday = n % 7 + 1 }
        // Saturday and Sunday everywhere, as on Android, and not the weekend of the region.
        var from = now
        while let d = calendar.nextDate(after: from, matching: at, matchingPolicy: .nextTimePreservingSmallerComponents) {
            if self != .weekdays || ![1, 7].contains(calendar.component(.weekday, from: d)) { return d }
            from = d
        }
        return nil
    }
}
/// What stands in the timetable and how it went.
nonisolated enum RunState: Equatable {
    case running, needsYou, waiting, failed, paused, done, next, on
    var word: String {
        switch self { case .running: "RUNNING"; case .needsYou: "NEEDS YOU"; case .waiting: "WAITING"; case .failed: "FAILED"; case .paused: "PAUSED"; case .done: "DONE"; case .next: "NEXT"; case .on: "ON" }
    }
    /// `last` is how the newest run ended, without those that were missed. `late`: its time has come and it has not started.
    static func of(on: Bool, done: Bool, last: RunEnd?, late: Bool, isNext: Bool) -> RunState {
        switch last {
        case .running: .running
        case .open, .unsure: .needsYou
        case _ where late: .waiting
        case .fault: .failed
        case _ where !on: done ? .done : .paused
        default: isNext ? .next : .on
        }
    }
}
