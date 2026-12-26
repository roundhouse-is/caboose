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

    /// The holidays of a whole country, for the hours of a place on a trip: "0501" is 1 May, and "e39" is 39 days after Easter Sunday. Those of a
    /// part of it are not in here.
    private static let whole = [
        "AT": "0101 0106 e1 0501 e39 e50 e60 0815 1026 1101 1208 1225 1226", "BE": "0101 e1 0501 e39 e50 0721 0815 1101 1111 1225", "CH": "0101 e39 0801 1225",
        "DE": "0101 e-2 e1 0501 e39 e50 1003 1225 1226", "DK": "0101 e-3 e-2 e1 e39 e50 1225 1226", "ES": "0101 0106 e-2 0501 0815 1012 1101 1206 1208 1225",
        "FR": "0101 e1 0501 0508 e39 e50 0714 0815 1101 1111 1225", "GB": "0101 e-2 1225 1226", "IT": "0101 0106 e0 e1 0425 0501 0602 0815 1004 1101 1208 1225 1226",
        "NL": "0101 e1 0427 e39 e50 1225 1226", "NO": "0101 e-3 e-2 e0 e1 0501 0517 e39 e50 1225 1226", "PT": "0101 e-2 0425 0501 e60 0610 0815 1005 1101 1201 1208 1225",
        "SE": "0101 0106 e-2 e1 0501 e39 0606 1225 1226",
    ]
    private static func whole(_ code: String, _ year: Int) -> Set<Day> {
        let set = (whole[code] ?? "").split(separator: " ").map { x in x.hasPrefix("e") ? easter(year).plus(days: Int(x.dropFirst())!) : day(year, Int(x.prefix(2))!, Int(x.suffix(2))!) }
        // The first and the last Monday of May, and the last one of August.
        return Set(set + (code == "GB" ? [nth(year, 5, 1, 1), nth(year, 5, 1, -1), nth(year, 8, 1, -1)] : []))
    }
    /// Whether `on` is a holiday in the `country`, as the place lookup names it: 2 on one, 1 on the day before or after, 0 else and where nothing
    /// is known of the country.
    static func near(_ country: String, _ on: Day) -> Int {
        let name = country.trimmingCharacters(in: .whitespaces)
        guard !name.isEmpty, let code = whole.keys.first(where: { c in [Locale(identifier: "en"), .current].contains { $0.localizedString(forRegionCode: c)?.caseInsensitiveCompare(name) == .orderedSame } }) else { return 0 }
        func holiday(_ d: Day) -> Bool { whole(code, d.year).contains(d) }
        return holiday(on) ? 2 : holiday(on.plus(days: -1)) || holiday(on.plus(days: 1)) ? 1 : 0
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
