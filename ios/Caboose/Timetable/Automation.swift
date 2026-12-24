import Foundation
import SwiftData

/// A saved instruction and when it runs.
@Model final class Automation {
    /// Its name in a notice and in a backup.
    var number = 0
    var name = ""
    var prompt = ""
    var kind = Repeat.daily.kind
    var hour = 7
    var minute = 30
    var once: Date?
    var on = true
    /// The tools that it may use, which its draft showed. Nil for one of an old backup that has no list: it may use any.
    var tools: [String]?
    /// The time it has not run for yet. It stays when that time has passed, until the run starts or the next time comes.
    var due: Date?
    /// Shortcuts started it the last time, so its notice waits a minute.
    var exact = false
    @Relationship(deleteRule: .cascade, inverse: \AutomationRun.automation) var runs: [AutomationRun] = []

    init(number: Int) { self.number = number }
    var times: Repeat { Repeat(kind) ?? .daily }
    /// A time that a run has started for already does not come again, also when the run began a little before it.
    func next(after d: Date) -> Date? { on ? times.next(hour, minute, once: once, after: max(d, runs.compactMap(\.slot).max() ?? d)) : nil }
    /// One that comes once and has had its time, so there is nothing left to switch on.
    func finished(_ now: Date) -> Bool { times == .once && due == nil && (once ?? .distantPast) <= now }
    func state(_ now: Date, next: Automation?) -> RunState { .of(on: on, done: finished(now), last: last?.end, late: due.map { $0 <= now } == true, isNext: next === self) }
    /// "Weekdays at 07:30".
    var rhythm: String { times == .once ? once.map { "Once, \(When.stamp($0))" } ?? "Once" : "\(times.label) at \(When.clock(hour, minute))" }
    /// Newest first.
    var history: [AutomationRun] { runs.sorted { $0.at > $1.at } }
    var last: AutomationRun? { history.first { $0.end != .missed } }
}

/// How a run ended. `open` was cut off by iOS or needs an answer, and goes on when somebody opens it. `missed` never began.
nonisolated enum RunEnd: String { case running, ok, fault, missed, open }

@Model final class AutomationRun {
    static let kept = 20, most = 600
    var id = UUID()
    var at = Date.now
    var status = RunEnd.running.rawValue
    var text = ""
    var chat: UUID?
    /// The time of the timetable that it ran for. Nil for one that was started in between.
    var slot: Date?
    /// How many were missed in a row. They are one line, so a week without Caboose does not fill the list.
    var times = 1
    /// It is open because its answer only asks. Opening the chat goes on with nothing then; the next message of the person settles it.
    var asks = false
    var automation: Automation?

    /// What stands for it in the names of notices: the time that it ran for, so a result takes the place of "It is time".
    var key: Date { slot ?? at }

    init(at: Date, _ end: RunEnd, _ text: String = "", slot: Date? = nil) { self.at = at; status = end.rawValue; self.text = String(text.prefix(Self.most)); self.slot = slot }
    var end: RunEnd { get { RunEnd(rawValue: status) ?? .fault } set { status = newValue.rawValue } }
    /// The person went on in `chat`, so a run there that asked them something waits no longer.
    static func answered(_ chat: UUID, _ context: ModelContext) {
        let open = RunEnd.open.rawValue
        for r in (try? context.fetch(FetchDescriptor<AutomationRun>(predicate: #Predicate { $0.chat == chat && $0.asks && $0.status == open }))) ?? [] { r.end = .ok; r.asks = false }
    }
    /// When it was and how it ended.
    func line(_ zone: TimeZone = .current) -> String {
        let when = When.stamp(at, zone)
        return switch end {
        case .running: "\(when) · running"
        case .ok: "\(when) · done"
        case .fault: "\(when) · failed"
        case .open: "\(when) · needs you"
        case .missed: times > 1 ? "\(times) times until \(when) · did not run" : "\(when) · did not run"
        }
    }
}

nonisolated extension When {
    /// The same in every language, like the rest of the app.
    static func stamp(_ d: Date, _ zone: TimeZone = .current, time: Bool = true) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = zone; f.dateFormat = time ? "EEE d MMM HH:mm" : "EEE d MMM"
        return f.string(from: d)
    }
}
