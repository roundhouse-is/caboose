import Foundation

/// The suggestions in an empty chat: at most three, each only when its tool can work.
nonisolated enum Starters {
    static let news = "What is in the news today?"
    static let reminder = "Remind me to call the dentist at 9"
    static let plan = "Plan a dinner for four on Saturday"
    static let calendar = "What is on my calendar today?"
    static let draw = "Draw a small red train at dusk"

    struct State: Equatable {
        var listLoaded: Bool
        var fromBackup = false
        var temporary = false
        var webSearch = false
        var reminders = false
        var calendar = false
        var images = false
    }

    static func list(_ s: State) -> [String] {
        guard s.listLoaded, !s.fromBackup else { return [] }
        let planLine = s.calendar ? calendar : plan
        var all: [String] = []
        if s.webSearch { all.append(news) }
        if s.reminders, !s.temporary { all.append(reminder) }
        all.append(planLine)
        if s.images { all.append(draw) }
        return Array(all.prefix(3))
    }
}
