import Foundation

/// Count-only state shared between Caboose and the widget via the App Group. Never stores item text.
nonisolated enum TurnBadge {
    struct State: Equatable, Sendable {
        let count: Int
        let overdue: Int
        static let zero = State(count: 0, overdue: 0)
    }

    static let suite = "group.is.roundhouse.caboose"
    private static let countKey = "your_turn_count"
    private static let overdueKey = "your_turn_overdue"

    private static var defaults: UserDefaults {
        UserDefaults(suiteName: suite) ?? .standard
    }

    static func load(from store: UserDefaults? = nil) -> State {
        let r = read(from: store)
        return State(count: r.count, overdue: r.overdue)
    }

    static func save(_ state: State, to store: UserDefaults? = nil) {
        write(count: state.count, overdue: state.overdue, to: store)
    }

    static func read(from store: UserDefaults? = nil) -> (count: Int, overdue: Int) {
        let d = store ?? defaults
        return (max(0, d.integer(forKey: countKey)), max(0, d.integer(forKey: overdueKey)))
    }

    static func write(count: Int, overdue: Int, to store: UserDefaults? = nil) {
        let d = store ?? defaults
        d.set(max(0, count), forKey: countKey)
        d.set(max(0, overdue), forKey: overdueKey)
    }

    static func line(count: Int, overdue: Int) -> String {
        guard count > 0 else { return "" }
        return overdue > 0 ? "Your turn: \(count) for today, \(overdue) overdue" : "Your turn: \(count) for today"
    }
}
