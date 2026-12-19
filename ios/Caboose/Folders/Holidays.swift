import Foundation

/// Public holidays that the repeat order counts like a Saturday. Pure: the same region and year give the same days.
nonisolated enum Holidays {
    private static let lock = NSLock()
    private nonisolated(unsafe) static var cache: [String: Set<Day>] = [:]

    private static func day(_ y: Int, _ m: Int, _ d: Int) -> Day { Day(String(format: "%04d-%02d-%02d", y, m, d))! }

    static func days(_ region: String, _ year: Int) -> [Day] {
        let r = region.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
        return of(r, year).sorted()
    }

    static func of(_ region: String, _ year: Int) -> Set<Day> {
        let r = region.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
        let key = "\(r):\(year)"
        lock.lock(); defer { lock.unlock() }
        if let had = cache[key] { return had }
        let made = compute(r, year)
        cache[key] = made
        return made
    }

    static func isHoliday(_ region: String, _ day: Day) -> Bool { of(region, day.year).contains(day) }

    private static func compute(_ region: String, _ year: Int) -> Set<Day> {
        switch region {
        case "DE": de(year)
        case "GB": gb(year)
        case "NL": nl(year)
        default: []
        }
    }

    /// Easter Sunday by the Gregorian computus.
    static func easter(_ year: Int) -> Day {
        let a = year % 19, b = year / 100, c = year % 100, d = b / 4, e = b % 4
        let f = (b + 8) / 25, g = (b - f + 1) / 3
        let h = (19 * a + b - d - g + 15) % 30
        let i = c / 4, k = c % 4
        let l = (32 + 2 * e + 2 * i - h - k) % 7
        let m = (a + 11 * h + 22 * l) / 451
        let month = (h + l - 7 * m + 114) / 31
        let d0 = ((h + l - 7 * m + 114) % 31) + 1
        return day(year, month, d0)
    }

    private static func nth(_ year: Int, _ month: Int, _ weekday: Int, _ n: Int) -> Day {
        // weekday: 1 Monday ... 7 Sunday.
        if n > 0 {
            let first = day(year, month, 1)
            let off = (weekday - first.weekday + 7) % 7
            return first.plus(days: off + 7 * (n - 1))
        }
        let lastDay = (1...31).reversed().first { d in
            guard let x = Day(String(format: "%04d-%02d-%02d", year, month, d)) else { return false }
            return x.month == month
        } ?? 28
        let last = day(year, month, lastDay)
        let off = (last.weekday - weekday + 7) % 7
        return last.plus(days: -off)
    }

    private static func de(_ year: Int) -> Set<Day> {
        let e = easter(year)
        var wed = day(year, 11, 23)
        while wed.weekday != 3 { wed = wed.plus(days: -1) }
        if wed == day(year, 11, 23) { wed = wed.plus(days: -7) }
        return Set([
            day(year, 1, 1), day(year, 1, 6), day(year, 3, 8),
            e.plus(days: -2), e.plus(days: 1), day(year, 5, 1),
            e.plus(days: 39), e.plus(days: 50), e.plus(days: 60),
            day(year, 8, 15), day(year, 9, 20), day(year, 10, 3),
            day(year, 10, 31), day(year, 11, 1), wed,
            day(year, 12, 25), day(year, 12, 26),
        ])
    }

    private static func gb(_ year: Int) -> Set<Day> {
        let e = easter(year)
        let base = [
            day(year, 1, 1), day(year, 1, 2), day(year, 3, 17),
            e.plus(days: -2), e.plus(days: 1), nth(year, 5, 1, 1), nth(year, 5, 1, -1),
            day(year, 7, 12), nth(year, 8, 1, 1), nth(year, 8, 1, -1),
            day(year, 11, 30), day(year, 12, 25), day(year, 12, 26),
        ].sorted()
        var used = Set<Day>()
        for d in base {
            if d.weekday >= 6 {
                var x = d.plus(days: 1)
                while x.weekday >= 6 || used.contains(x) { x = x.plus(days: 1) }
                used.insert(x)
            } else {
                used.insert(d)
            }
        }
        return used
    }

    private static func nl(_ year: Int) -> Set<Day> {
        let e = easter(year)
        var king = day(year, 4, 27)
        if king.weekday == 7 { king = king.plus(days: -1) }
        return Set([
            day(year, 1, 1), e.plus(days: -2), e.plus(days: 1), king,
            day(year, 5, 5), e.plus(days: 39), e.plus(days: 50),
            day(year, 12, 25), day(year, 12, 26),
        ])
    }
}
