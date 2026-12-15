import Foundation

/// How far back a new folder looks, see "Three steps" in docs/design/folder-many.md. The time is read by the app, in English, as on Android.
nonisolated enum FolderSpan {
    /// The choices of the step, in months. 0 is any time.
    static let choices = [1, 3, 12, 0]
    static let usual = 12

    private static let count = Finder(#"(?i)\b(\d{1,3})\s*(day|week|month|year)s?\b"#)
    private static let since = Finder(#"(?i)\b(?:since|from)\s+([a-z]+)\b"#)
    private static let months = ["january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december"]

    /// The first day that the line `line` asks for, in terms of `today`, or the usual year before `today`.
    static func of(_ line: String, today: Day) -> Day {
        if let m = count.groups(line).first, let n = m[1].flatMap({ Int($0) }) {
            switch m[2]?.lowercased() {
            case "day": return today.plus(days: -n)
            case "week": return today.plus(days: -7 * n)
            case "month": return today.plus(months: -n)
            default: return today.plus(months: -12 * n)
            }
        }
        if let m = since.groups(line).first, let i = m[1].flatMap({ months.firstIndex(of: $0.lowercased()) }), let d = Day(String(format: "%04d-%02d-01", today.year, i + 1)) {
            return d > today ? d.plus(months: -12) : d
        }
        return today.plus(months: -usual)
    }

    /// The choice of `choices` that comes closest to `from`, for the step to show as picked.
    static func closest(_ from: Day, today: Day) -> Int {
        choices.filter { $0 > 0 }.min { abs(today.plus(months: -$0).days(to: from)) < abs(today.plus(months: -$1).days(to: from)) } ?? usual
    }

    static func words(_ months: Int) -> String { months == 0 ? "Any time" : months == 1 ? "Last month" : months == 12 ? "Last year" : "Last \(months) months" }
}
