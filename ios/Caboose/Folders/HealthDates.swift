import Foundation

/// Concise folder dates in the app language: Mon 21 Dec and 20 Dec. Pure.
nonisolated enum HealthDates {
    private static let weekdays = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]
    private static let months = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"]

    static func brief(_ d: Day) -> String {
        "\(weekdays[d.weekday - 1]) \(d.day) \(months[d.month - 1])"
    }

    static func day(_ d: Day) -> String {
        "\(d.day) \(months[d.month - 1])"
    }
}
