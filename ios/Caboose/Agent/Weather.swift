import Foundation

/// A forecast of MET Norway in words and on a card, by the rules of docs/design/weather.md. Android follows the same rules, and
/// `weather.json` holds both to them.
nonisolated enum Weather {
    /// A place the geocoder of the phone found, with its time zone when it knows one.
    struct Town: Equatable { let spot: Spot, name: String, region: String, zone: TimeZone? }

    /// MET's English legend in lower case, by the code without its `_day`, `_night` or `_polartwilight`. MET spells two codes with a double
    /// s; both spellings are read.
    static let skies: [String: String] = [
        "clearsky": "clear sky", "fair": "fair", "partlycloudy": "partly cloudy", "cloudy": "cloudy", "fog": "fog",
        "lightrainshowers": "light rain showers", "rainshowers": "rain showers", "heavyrainshowers": "heavy rain showers",
        "lightrainshowersandthunder": "light rain showers and thunder", "rainshowersandthunder": "rain showers and thunder", "heavyrainshowersandthunder": "heavy rain showers and thunder",
        "lightsleetshowers": "light sleet showers", "sleetshowers": "sleet showers", "heavysleetshowers": "heavy sleet showers",
        "lightssleetshowersandthunder": "light sleet showers and thunder", "lightsleetshowersandthunder": "light sleet showers and thunder",
        "sleetshowersandthunder": "sleet showers and thunder", "heavysleetshowersandthunder": "heavy sleet showers and thunder",
        "lightsnowshowers": "light snow showers", "snowshowers": "snow showers", "heavysnowshowers": "heavy snow showers",
        "lightssnowshowersandthunder": "light snow showers and thunder", "lightsnowshowersandthunder": "light snow showers and thunder",
        "snowshowersandthunder": "snow showers and thunder", "heavysnowshowersandthunder": "heavy snow showers and thunder",
        "lightrain": "light rain", "rain": "rain", "heavyrain": "heavy rain", "lightrainandthunder": "light rain and thunder", "rainandthunder": "rain and thunder", "heavyrainandthunder": "heavy rain and thunder",
        "lightsleet": "light sleet", "sleet": "sleet", "heavysleet": "heavy sleet", "lightsleetandthunder": "light sleet and thunder", "sleetandthunder": "sleet and thunder", "heavysleetandthunder": "heavy sleet and thunder",
        "lightsnow": "light snow", "snow": "snow", "heavysnow": "heavy snow", "lightsnowandthunder": "light snow and thunder", "snowandthunder": "snow and thunder", "heavysnowandthunder": "heavy snow and thunder",
    ]
    /// Nil for a code that is not in the table: no words rather than a guess.
    static func sky(_ code: String?) -> String? {
        guard let code, let base = code.split(separator: "_").first else { return nil }
        return skies[String(base)]
    }
    /// "Snow" when the sky is snow, else "Rain".
    static func kind(_ code: String?) -> String { (code?.split(separator: "_").first).map { $0.contains("snow") } == true ? "Snow" : "Rain" }

    static func halfUp(_ x: Double) -> Int { Int((x + 0.5).rounded(.down)) }
    private static func two(_ x: Double) -> String {
        let v = (x * 100 + 0.5).rounded(.down) / 100
        return String(format: "%.2f", v == 0 ? 0 : v)
    }
    /// `lat` and `lon` as they go to MET: 2 decimals, about a kilometre.
    static func query(lat: Double, lon: Double) -> String { "lat=\(two(lat))&lon=\(two(lon))" }
    static func degrees(_ c: Double, _ u: WeatherCard.Units) -> Int { halfUp(u == .us ? c * 9 / 5 + 32 : c) }
    static func speed(_ ms: Double, _ u: WeatherCard.Units) -> Int { halfUp(u == .metric ? ms * 3.6 : ms * 3600 / 1609.344) }
    static func amount(_ mm: Double, _ u: WeatherCard.Units, words: Bool = false) -> String {
        if u == .us {
            let v = (mm / 25.4 * 100 + 0.5).rounded(.down) / 100
            return (v == 0 ? "0" : String(format: "%.2f", v)) + (words ? " inches" : " in")
        }
        let v = (mm * 10 + 0.5).rounded(.down) / 10
        return (v == v.rounded(.down) ? "\(Int(v))" : String(format: "%.1f", v)) + (words ? " millimetres" : " mm")
    }
    /// Degrees and wind as the iPhone measures: Fahrenheit and miles in the US, Celsius and miles in the UK, else Celsius and kilometres.
    /// The temperature unit that the person picked in the Settings app wins over the region, as on Android: Fahrenheit gives US units,
    /// Celsius in the US gives Celsius with miles.
    static func units(_ l: Locale = .autoupdatingCurrent) -> WeatherCard.Units {
        units(system: l.measurementSystem == .us ? .us : l.measurementSystem == .uk ? .uk : .metric, fahrenheit: UnitTemperature(forLocale: l) == .fahrenheit)
    }
    static func units(system: WeatherCard.Units, fahrenheit: Bool) -> WeatherCard.Units {
        fahrenheit ? .us : system == .us ? .uk : system
    }
    /// The phone shows the time with AM and PM.
    static func twelve(_ l: Locale = .autoupdatingCurrent) -> Bool { (DateFormatter.dateFormat(fromTemplate: "j", options: 0, locale: l) ?? "").contains("a") }
    /// A clock for a place whose zone the geocoder did not give: an hour for every 15 degrees of longitude.
    static func zone(_ lon: Double, now: Date) -> TimeZone { TimeZone(secondsFromGMT: Int((lon / 15).rounded()) * 3600) ?? .gmt }

    static let weekdays = ["Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"]
    static let months = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"]
    private static let weekdayKeys: [String: Int] = [
        "monday": 1, "mon": 1, "tuesday": 2, "tue": 2, "wednesday": 3, "wed": 3,
        "thursday": 4, "thu": 4, "friday": 5, "fri": 5, "saturday": 6, "sat": 6, "sunday": 7, "sun": 7,
    ]
    /// The local day (`YYYY-MM-DD`) a `day` argument asks for in `zone`, or nil when it means today (empty, today, unknown, past or past 6 days).
    static func focusDay(_ raw: String?, now: Date, zone: TimeZone) -> String? {
        let t = (raw ?? "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !t.isEmpty, t != "today" else { return nil }
        let today = Caboose.Day(now, zone)
        if t == "tomorrow" { return today.plus(days: 1).iso }
        if let w = weekdayKeys[t] {
            let ahead = (w - today.weekday + 7) % 7
            return ahead == 0 ? nil : today.plus(days: ahead).iso
        }
        if let d = Caboose.Day(t) { return (1...6).contains(today.days(to: d)) ? d.iso : nil }
        return nil
    }
}

/// What a forecast comes to, kept with its step so that an old chat shows the card as it was. The numbers are MET's, in its units; they are
/// rounded and named only when shown.
nonisolated struct WeatherCard: Codable, Equatable, Sendable {
    enum Units: String, Codable, Sendable { case metric, us, uk }
    /// A chance in percent where MET gives one, else the amount in mm. `amountMm` keeps the real amount even when `chance` exists.
    struct Rain: Codable, Equatable, Sendable { var chance: Int?; var mm: Double; var amountMm: Double? = nil }
    struct Hour: Codable, Equatable, Sendable { var at: Date; var temp: Double; var sky: String?; var chance: Int?; var mm: Double }
    /// One 1-hour (`span` 1 or nil) or 6-hour (`span` 6) forecast entry.
    struct Step: Codable, Equatable, Sendable {
        var at: Date
        var span: Int? = nil
        var temp: Double
        var high: Double? = nil
        var low: Double? = nil
        var sky: String? = nil
        var chance: Int? = nil
        var mm: Double? = nil
        var wind: Double? = nil
        var gust: Double? = nil
    }
    /// `date` is the local day as yyyy-mm-dd.
    struct Day: Codable, Equatable, Sendable {
        var date: String
        var sky: String?
        var high: Double
        var low: Double
        var rain: Rain
        var wind: Double
        var gust: Double? = nil
        var steps: [Step]? = nil
    }
    enum Metric: String, CaseIterable, Identifiable, Sendable {
        case temperature = "Temperature"
        case rain = "Rain"
        case wind = "Wind"
        var id: String { rawValue }
    }
    /// Normalized bar position in `[0, 1]`.
    struct BarSpan: Equatable, Sendable {
        let start: Double
        let width: Double
        var isEmpty: Bool { width <= 0 }
    }
    /// The slice of a day's steps to show inline, plus cadence metadata.
    struct TimelineSlice: Equatable, Sendable {
        let hourly: [Step]
        let sixHour: [Step]
        let totalHourly: Int
        let hasHourlyToggle: Bool
        let isShowingAllHourly: Bool
        let showCollapseFooter: Bool
        var visibleSteps: [Step] { hourly + sixHour }
        var isMixed: Bool { totalHourly > 0 && !sixHour.isEmpty }
        var firstSixHour: Step? { sixHour.first }
    }
    var place: String, region: String, near: Bool, zone: String, units: Units, at: Date
    var temp: Double, feels: Double?, sky: String?, wind: Double, gust: Double?
    var high: Double, low: Double, rain: Rain
    var hours: [Hour], days: [Day]
    var focus: String? = nil
    var focusHours: [Hour]? = nil
    var todaySteps: [Step]? = nil

    /// The lines of the card, as a person reads them on the day `seen`.
    struct Shown: Equatable {
        struct Hour: Equatable { let time: String, temp: String, rain: String }
        struct Day: Equatable { let day: String, sky: String, temps: String, more: String }
        var dayLabel = "Today", head = "", asOf = "", temp = "", sky = "", feels = "", today = "", rainLabel = "", rain = "", wind = "", hoursLabel = "", more = "", credit = ""
        var rainPrimary = "", rainSecondary: String? = nil
        /// The source and the time in one, for Live.
        var source: String { credit.replacing("Data from ", with: "") + ", " + asOf.replacing("As of ", with: "") }
        var hours: [Hour] = [], days: [Day] = []
    }

    struct Fault: Error {}

    private struct Part { var sky: String?, mm: Double?, chance: Double?, max: Double?, min: Double? }
    private struct Entry { var at: Date, temp: Double?, feels: Double?, wind: Double?, gust: Double?, n1: Part?, n6: Part?, n12: Part? }

    private static func entries(_ data: Data) throws -> [Entry] {
        guard let text = String(data: data, encoding: .utf8), let all = JSON.parse(text)?["properties"]?["timeseries"]?.items else { throw Fault() }
        let iso = ISO8601DateFormatter()
        return all.compactMap { t in
            guard let at = t["time"]?.text.flatMap(iso.date(from:)), let d = t["data"] else { return nil }
            let i = d["instant"]?["details"]
            func part(_ k: String) -> Part? {
                guard let p = d[k] else { return nil }
                let x = p["details"]
                return Part(sky: p["summary"]?["symbol_code"]?.text, mm: x?["precipitation_amount"]?.double, chance: x?["probability_of_precipitation"]?.double,
                            max: x?["air_temperature_max"]?.double, min: x?["air_temperature_min"]?.double)
            }
            return Entry(at: at, temp: i?["air_temperature"]?.double, feels: i?["apparent_air_temperature"]?.double, wind: i?["wind_speed"]?.double,
                         gust: i?["wind_speed_of_gust"]?.double, n1: part("next_1_hours"), n6: part("next_6_hours"), n12: part("next_12_hours"))
        }
    }
    /// The hours of `day` in which it rains, by the forecast for each hour. Beyond those it says nothing.
    static func wet(_ data: Data, _ day: Caboose.Day, _ zone: TimeZone) -> Set<Int> {
        let es = (try? entries(data)) ?? []
        return Set(es.compactMap { e in
            let at = Moment(e.at, zone)
            guard at.day == day, let p = e.n1, p.chance.map({ $0 >= 50 }) ?? ((p.mm ?? 0) >= 0.5), p.mm ?? 1 >= 0.2 else { return nil }
            return at.minute / 60
        })
    }
    private static func chance(_ e: Entry) -> Double? { e.n1 != nil ? e.n1?.chance : e.n6?.chance }
    private static func rain(_ es: [Entry]) -> Rain {
        let sorted = es.sorted { $0.at < $1.at }
        let ps = sorted.compactMap(chance)
        var total = 0.0, hasAmount = false, until: Date?
        for e in sorted {
            if let until, e.at < until { continue }
            if let n1 = e.n1 {
                if let mm = n1.mm { total += mm; hasAmount = true; until = e.at.addingTimeInterval(3_600) }
            } else if let mm = e.n6?.mm {
                total += mm; hasAmount = true; until = e.at.addingTimeInterval(21_600)
            }
        }
        let amount: Double? = hasAmount ? total : nil
        if let most = ps.max() { return Rain(chance: Weather.halfUp(most), mm: 0, amountMm: amount) }
        return Rain(chance: nil, mm: total, amountMm: amount)
    }
    private static func steps(_ es: [Entry]) -> [Step] {
        es.sorted { $0.at < $1.at }.compactMap { e in
            guard let temp = e.temp else { return nil }
            if let n1 = e.n1 {
                return Step(at: e.at, span: 1, temp: temp, high: nil, low: nil, sky: n1.sky,
                            chance: n1.chance.map(Weather.halfUp), mm: n1.mm, wind: e.wind, gust: e.gust)
            }
            if let n6 = e.n6 {
                return Step(at: e.at, span: 6, temp: temp, high: n6.max, low: n6.min, sky: n6.sky,
                            chance: n6.chance.map(Weather.halfUp), mm: n6.mm, wind: e.wind, gust: e.gust)
            }
            return nil
        }
    }
    private static func span(_ es: [Entry]) -> (Double, Double)? {
        let all = es.compactMap(\.temp) + es.flatMap { [$0.n6?.max, $0.n6?.min].compactMap { $0 } }
        guard let hi = all.max(), let lo = all.min() else { return nil }
        return (hi, lo)
    }
    private static func calendar(_ zone: TimeZone) -> Calendar { var c = Calendar(identifier: .gregorian); c.timeZone = zone; return c }
    private static func day(_ d: Date, _ cal: Calendar) -> String {
        let c = cal.dateComponents([.year, .month, .day], from: d)
        return String(format: "%04d-%02d-%02d", c.year ?? 0, c.month ?? 0, c.day ?? 0)
    }

    private static func whole(_ d: String, _ des: [Entry], _ cal: Calendar) -> Day? {
        guard let (h, l) = span(des) else { return nil }
        let order = des.sorted { a, b in
            let x = abs(cal.component(.hour, from: a.at) - 12), y = abs(cal.component(.hour, from: b.at) - 12)
            return x != y ? x < y : a.at < b.at
        }
        let sky = order.lazy.compactMap { $0.n6?.sky }.first ?? order.lazy.compactMap { $0.n1?.sky }.first ?? order.lazy.compactMap { $0.n12?.sky }.first
        return Day(date: d, sky: sky, high: h, low: l, rain: rain(des), wind: des.compactMap(\.wind).max() ?? 0,
                   gust: des.compactMap(\.gust).max(), steps: steps(des))
    }

    static func make(_ data: Data, place: String, region: String, near: Bool, zone: TimeZone, now: Date, units: Units, focus: String? = nil) throws -> WeatherCard {
        let es = try entries(data).filter { $0.at.addingTimeInterval(3_600) > now }
        guard let first = es.first, let temp = first.temp else { throw Fault() }
        let cal = calendar(zone), today = day(now, cal)
        var byDay: [String: [Entry]] = [:]
        for e in es { byDay[day(e.at, cal), default: []].append(e) }
        let todayEntries = byDay[today] ?? []
        guard let (hi, lo) = span(todayEntries) else { throw Fault() }
        let hours = es.dropFirst().filter { $0.n1 != nil }.prefix(6).compactMap { e in
            e.temp.map { Hour(at: e.at, temp: $0, sky: e.n1?.sky, chance: e.n1?.chance.map(Weather.halfUp), mm: e.n1?.mm ?? 0) }
        }
        let days: [Day] = byDay.keys.filter { $0 > today }.sorted().prefix(6).compactMap { d in
            whole(d, byDay[d] ?? [], cal)
        }
        let wanted: String? = focus.flatMap { raw in
            let t = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            guard let d = Caboose.Day(t), d.iso > today, days.contains(where: { $0.date == d.iso }) else { return nil }
            return d.iso
        }
        let focusHours: [Hour]? = wanted.map { f in
            Array((byDay[f] ?? []).sorted { $0.at < $1.at }.filter { $0.n1 != nil }.compactMap { e in
                e.temp.map { Hour(at: e.at, temp: $0, sky: e.n1?.sky, chance: e.n1?.chance.map(Weather.halfUp), mm: e.n1?.mm ?? 0) }
            }.prefix(24))
        }
        return WeatherCard(place: place, region: region, near: near, zone: zone.identifier, units: units, at: now, temp: temp, feels: first.feels,
                           sky: first.n1?.sky ?? first.n6?.sky ?? first.n12?.sky, wind: first.wind ?? 0, gust: first.gust,
                           high: hi, low: lo, rain: rain(todayEntries), hours: Array(hours), days: days, focus: wanted, focusHours: focusHours,
                           todaySteps: steps(todayEntries))
    }

    /// Every whole day of the answer by its date, and what is left of today. The last one that ends before the afternoon is left out: its highest
    /// would be a guess.
    static func whole(_ data: Data, now: Date, zone: TimeZone) throws -> [Caboose.Day: Day] {
        let es = try entries(data).filter { $0.at.addingTimeInterval(3_600) > now }, today = Caboose.Day(now, zone)
        func hour(_ e: Entry) -> Int { Moment(e.at, zone).minute / 60 }
        return Dictionary(grouping: es) { Caboose.Day($0.at, zone) }.reduce(into: [:]) { all, one in
            let (d, l) = one
            guard l.map({ hour($0) + ($0.n1 != nil ? 1 : $0.n6 != nil ? 6 : 0) }).max() ?? 0 >= 15, d == today || l.map(hour).min() ?? 24 <= 9 else { return }
            all[d] = whole(d.iso, l, calendar(zone))
        }
    }

    // MARK: Words

    private var tz: TimeZone { TimeZone(identifier: zone) ?? .gmt }
    private var cal: Calendar { Self.calendar(tz) }
    private func clock(_ d: Date, twelve: Bool = false, hourOnly: Bool = false) -> String {
        let c = cal.dateComponents([.hour, .minute], from: d), h = c.hour ?? 0, m = c.minute ?? 0
        guard twelve else { return String(format: "%02d:%02d", h, m) }
        let hh = h % 12 == 0 ? 12 : h % 12, half = h < 12 ? "AM" : "PM"
        return hourOnly ? "\(hh) \(half)" : String(format: "%d:%02d %@", hh, m, half)
    }
    private var unit: String { units == .us ? "°F" : "°C" }
    private var windUnit: String { units == .metric ? "km/h" : "mph" }
    private func deg(_ c: Double) -> Int { Weather.degrees(c, units) }
    private func speed(_ ms: Double) -> Int { Weather.speed(ms, units) }
    private func rainText(_ r: Rain) -> String { r.chance.map { "rain chance \($0)%" } ?? "rain \(Weather.amount(r.mm, units))" }
    private func hourRain(_ h: Hour) -> String { h.chance.map { "\($0)%" } ?? Weather.amount(h.mm, units) }
    private func parts(_ date: String) -> (weekday: Int, day: Int, month: Int) {
        let n = date.split(separator: "-").compactMap { Int($0) }
        guard n.count == 3, let d = cal.date(from: DateComponents(year: n[0], month: n[1], day: n[2], hour: 12)) else { return (0, 0, 0) }
        return (cal.component(.weekday, from: d) - 1, n[2], n[1] - 1)
    }
    private func long(_ d: Date) -> (weekday: String, day: Int, month: String, year: Int) {
        let c = cal.dateComponents([.weekday, .day, .month, .year], from: d)
        return (Weather.weekdays[(c.weekday ?? 1) - 1], c.day ?? 0, Weather.months[(c.month ?? 1) - 1], c.year ?? 0)
    }
    private var offset: String {
        let m = tz.secondsFromGMT(for: at) / 60
        return String(format: "UTC%@%02d:%02d", m >= 0 ? "+" : "-", abs(m) / 60, abs(m) % 60)
    }

    /// What the model reads.
    var text: String {
        let l = long(at)
        var head = place.isEmpty ? "Weather where the user is, from MET Norway." : "Weather for \(place)" + (region.isEmpty ? "" : ", \(region)") + (near ? ", where the user is" : "") + ", from MET Norway."
        head += " Local time \(l.weekday) \(l.day) \(l.month) \(l.year), \(clock(at)) (\(offset))."
        let now = ["\(deg(temp)) \(unit)", feels.map { "feels like \(deg($0)) \(unit)" }, Weather.sky(sky), "wind \(speed(wind)) \(windUnit)", gust.map { "gusts \(speed($0)) \(windUnit)" }].compactMap { $0 }
        var lines = [head, "Now: " + now.joined(separator: ", ") + ".", "Today: high \(deg(high)) \(unit), low \(deg(low)) \(unit), \(rainText(rain))."]
        if !hours.isEmpty {
            lines.append("Next hours: " + hours.map { h in [clock(h.at), "\(deg(h.temp)) \(unit)", Weather.sky(h.sky) ?? "", hourRain(h)].filter { !$0.isEmpty }.joined(separator: " ") }.joined(separator: "; ") + ".")
        }
        let tomorrow = cal.date(byAdding: .day, value: 1, to: at).map { Self.day($0, cal) }
        for d in days {
            let p = parts(d.date)
            let said = [Weather.sky(d.sky), "\(deg(d.high)) \(unit) / \(deg(d.low)) \(unit)", rainText(d.rain), "wind \(speed(d.wind)) \(windUnit)"].compactMap { $0 }
            lines.append("\(Weather.weekdays[p.weekday]) \(p.day) \(Weather.months[p.month])\(d.date == tomorrow ? " (tomorrow)" : ""): " + said.joined(separator: ", ") + ".")
        }
        lines.append("The person sees these numbers on a card under your answer. Answer in one or two sentences.")
        return lines.joined(separator: "\n")
    }

    private func sameDay(_ seen: Date) -> Bool { Self.day(seen, cal) == Self.day(at, cal) }
    private static func capital(_ s: String?) -> String { guard let s, let f = s.first else { return "" }; return f.uppercased() + s.dropFirst() }
    /// The future day this card focuses on, when `focus` names a day in `days`.
    var focusDay: Day? {
        guard let f = focus, f > Self.day(at, cal) else { return nil }
        return days.first { $0.date == f }
    }
    private func focusLabel(_ d: Day) -> String {
        if d.date == Caboose.Day(at, tz).plus(days: 1).iso { return "Tomorrow" }
        let p = parts(d.date)
        return "\(Weather.weekdays[p.weekday].prefix(3)) \(p.day)"
    }

    // MARK: Honest rain & step helpers

    /// True precipitation amount in mm, guarding legacy v1 cards where `chance != nil` saved `mm = 0`.
    static func effectiveAmount(_ r: Rain, hasSteps: Bool) -> Double? {
        if let a = r.amountMm { return a }
        if r.chance != nil { return nil }
        if hasSteps && r.mm == 0 { return nil }
        return r.mm
    }
    static func stepSpan(_ s: Step) -> Int { (s.span ?? 1) >= 6 ? 6 : 1 }
    static func rainSummary(chance: Int?, mm: Double?, units: Units, labelBoth: Bool = false) -> String {
        switch (chance, mm) {
        case let (c?, a?): return labelBoth ? "Chance \(c)% · Amount \(Weather.amount(a, units))" : "\(c)% chance · \(Weather.amount(a, units))"
        case let (c?, nil): return "\(c)% chance"
        case let (nil, a?): return Weather.amount(a, units)
        case (nil, nil): return "Not given"
        }
    }
    static func rainPair(chance: Int?, mm: Double?, units: Units, compact: Bool = false) -> (primary: String, secondary: String?) {
        switch (chance, mm) {
        case let (c?, a?): return (compact ? "\(c)%" : "\(c)% chance", Weather.amount(a, units))
        case let (c?, nil): return (compact ? "\(c)%" : "\(c)% chance", nil)
        case let (nil, a?): return (Weather.amount(a, units), nil)
        case (nil, nil): return ("Not given", nil)
        }
    }
    static func rainSpoken(chance: Int?, mm: Double?, units: Units, kind: String) -> String {
        let k = kind.lowercased()
        switch (chance, mm) {
        case let (c?, a?): return "\(c) percent chance, \(Weather.amount(a, units, words: true)) of \(k)"
        case let (c?, nil): return "\(c) percent chance of \(k)"
        case let (nil, a?): return "\(Weather.amount(a, units, words: true)) of \(k)"
        case (nil, nil): return "\(k) not given"
        }
    }
    /// Short day name like `"Tue 22"` and full spoken form like `"Tuesday 22 December"`.
    func shortDay(_ date: String) -> String {
        let p = parts(date)
        return "\(Weather.weekdays[p.weekday].prefix(3)) \(p.day)"
    }
    func fullDay(_ date: String) -> String {
        let p = parts(date)
        return "\(Weather.weekdays[p.weekday]) \(p.day) \(Weather.months[p.month])"
    }
    func cadenceLabel(_ steps: [Step]) -> String {
        let has1 = steps.contains { Self.stepSpan($0) == 1 }
        let has6 = steps.contains { Self.stepSpan($0) == 6 }
        if has1 && has6 { return "Hourly, then every 6 hours" }
        return has6 ? "Every 6 hours" : "Hourly"
    }
    func timelineHeader(_ d: Day) -> String { "\(shortDay(d.date)) · \(cadenceLabel(d.steps ?? []))" }
    func timelineSpokenHeader(_ d: Day) -> String { "\(fullDay(d.date)), \(cadenceLabel(d.steps ?? []).lowercased())" }
    func nextHoursHeader(_ steps: [Step]) -> String { "Next hours · \(cadenceLabel(steps))" }
    func dividerLabel(_ firstSix: Step, twelve: Bool) -> String { "Every 6 hours from \(clock(firstSix.at, twelve: twelve, hourOnly: twelve))" }
    func stepClock(_ s: Step, twelve: Bool, spoken: Bool = false) -> String {
        let span = Self.stepSpan(s)
        if span == 1 { return clock(s.at, twelve: twelve, hourOnly: true) }
        let end = s.at.addingTimeInterval(Double(span) * 3_600)
        let a = clock(s.at, twelve: twelve, hourOnly: twelve)
        let b = clock(end, twelve: twelve, hourOnly: twelve)
        return spoken ? "\(a) to \(b)" : "\(a)-\(b)"
    }
    func tempRange(_ s: Step) -> String? {
        guard Self.stepSpan(s) == 6, let lo = s.low, let hi = s.high else { return nil }
        let l = deg(lo), h = deg(hi)
        return l == h ? nil : "\(l)° to \(h)°"
    }
    func degValue(_ c: Double) -> Int { deg(c) }
    func speedValue(_ ms: Double) -> Int { speed(ms) }
    var speedUnit: String { windUnit }
    var speedUnitSpoken: String { units == .metric ? "kilometres per hour" : "miles per hour" }
    /// Up to 6 upcoming steps after the forecast's current instant across today and following days.
    var nextTodaySteps: [Step] {
        let pool = (todaySteps ?? []) + days.flatMap { $0.steps ?? [] }
        return Array(pool.filter { $0.at > at }.sorted { $0.at < $1.at }.prefix(6))
    }
    /// Slices a day's steps to 8 consecutive daytime hours (starting at local 06:00 when possible) when hourly steps exceed 8.
    func sliceSteps(_ raw: [Step], showAllHourly: Bool) -> TimelineSlice {
        let hourlyAll = raw.filter { Self.stepSpan($0) == 1 }
        let six = raw.filter { Self.stepSpan($0) == 6 }
        let hasToggle = hourlyAll.count > 8
        let visibleHourly: [Step]
        if hasToggle && !showAllHourly {
            if let start = hourlyAll.firstIndex(where: { cal.component(.hour, from: $0.at) >= 6 }), start + 8 <= hourlyAll.count {
                visibleHourly = Array(hourlyAll[start..<(start + 8)])
            } else {
                visibleHourly = Array(hourlyAll.prefix(8))
            }
        } else {
            visibleHourly = hourlyAll
        }
        return TimelineSlice(
            hourly: visibleHourly,
            sixHour: six,
            totalHourly: hourlyAll.count,
            hasHourlyToggle: hasToggle,
            isShowingAllHourly: hasToggle && showAllHourly,
            showCollapseFooter: hasToggle || (visibleHourly.count + six.count) > 8
        )
    }
    var hasAnySavedSteps: Bool { days.contains { $0.steps != nil } }
    var hasLegacyChanceOnly: Bool { days.contains { $0.steps == nil && $0.rain.chance != nil && $0.rain.amountMm == nil } }
    var isAmountOnlyRegion: Bool {
        let entries: [(Rain, Bool)] = (focusDay == nil ? [(rain, todaySteps != nil)] : []) + days.map { ($0.rain, $0.steps != nil) }
        guard !entries.contains(where: { $0.0.chance != nil }) else { return false }
        return entries.contains { Self.effectiveAmount($0.0, hasSteps: $0.1) != nil }
    }
    private static func clamp01(_ x: Double) -> Double { min(1, max(0, x)) }
    static func tempBar(low: Double, high: Double, minBound: Double, maxBound: Double) -> BarSpan {
        let span = maxBound - minBound
        guard span > 0 else { return BarSpan(start: 0, width: 1) }
        let s = clamp01((low - minBound) / span)
        let e = clamp01((high - minBound) / span)
        let w = max(e - s, 0.08)
        return BarSpan(start: min(s, 1 - w), width: w)
    }
    static func rainBar(chance: Int?, mm: Double?, anyChance: Bool, maxAmount: Double, floorMm: Double) -> BarSpan {
        if anyChance {
            let w = chance.map { clamp01(Double($0) / 100.0) } ?? 0
            return BarSpan(start: 0, width: w)
        }
        guard let a = mm, a > 0 else { return BarSpan(start: 0, width: 0) }
        let ceiling = max(maxAmount, floorMm)
        return BarSpan(start: 0, width: clamp01(a / ceiling))
    }
    static func windBar(speed: Double, maxSpeed: Double, units: Units) -> BarSpan {
        let displaySpeed = units == .metric ? speed * 3.6 : speed * 3600 / 1609.344
        let displayMax = units == .metric ? maxSpeed * 3.6 : maxSpeed * 3600 / 1609.344
        let floor: Double = units == .metric ? 20.0 : 12.0
        guard displaySpeed > 0 else { return BarSpan(start: 0, width: 0) }
        return BarSpan(start: 0, width: clamp01(displaySpeed / max(displayMax, floor)))
    }
    func dayBounds() -> (minTemp: Double, maxTemp: Double, anyChance: Bool, maxAmount: Double, maxWind: Double) {
        let minT = days.map(\.low).min() ?? 0
        let maxT = days.map(\.high).max() ?? 0
        let anyChance = days.contains { $0.rain.chance != nil }
        let maxMm = days.compactMap { Self.effectiveAmount($0.rain, hasSteps: $0.steps != nil) }.max() ?? 0
        let maxW = days.map(\.wind).max() ?? 0
        return (minT, maxT, anyChance, maxMm, maxW)
    }
    func stepBounds(_ steps: [Step], fallbackLow: Double? = nil, fallbackHigh: Double? = nil) -> (minTemp: Double, maxTemp: Double, anyChance: Bool, maxAmount1h: Double, maxAmount6h: Double, maxWind: Double) {
        var temps = steps.flatMap { [$0.temp, $0.low, $0.high].compactMap { $0 } }
        if let lo = fallbackLow { temps.append(lo) }
        if let hi = fallbackHigh { temps.append(hi) }
        let minT = temps.min() ?? 0
        let maxT = temps.max() ?? 0
        let anyChance = steps.contains { $0.chance != nil }
        let max1 = steps.filter { Self.stepSpan($0) == 1 }.compactMap(\.mm).max() ?? 0
        let max6 = steps.filter { Self.stepSpan($0) == 6 }.compactMap(\.mm).max() ?? 0
        let maxW = steps.compactMap(\.wind).max() ?? 0
        return (minT, maxT, anyChance, max1, max6, maxW)
    }
    func daySpoken(_ d: Day, metric: Metric) -> String {
        let name = fullDay(d.date)
        let steps = d.steps ?? []
        let cadence: String
        if steps.isEmpty {
            cadence = ""
        } else {
            let label = cadenceLabel(steps).lowercased()
            cadence = label == "hourly" ? ", hourly steps" : ", \(label)"
        }
        switch metric {
        case .temperature:
            let skyPart = Weather.sky(d.sky).map { ", \($0)" } ?? ""
            return "\(name)\(skyPart), high \(deg(d.high)), low \(deg(d.low))\(cadence)."
        case .rain:
            let r = Self.rainSpoken(chance: d.rain.chance, mm: Self.effectiveAmount(d.rain, hasSteps: d.steps != nil), units: units, kind: Weather.kind(d.sky))
            return "\(name), \(r)\(cadence)."
        case .wind:
            let gustPart = d.gust.map { ", gusts \(speed($0))" } ?? ""
            return "\(name), wind \(speed(d.wind)) \(speedUnitSpoken)\(gustPart)\(cadence)."
        }
    }
    func stepSpoken(_ s: Step, metric: Metric, twelve: Bool) -> String {
        let time = stepClock(s, twelve: twelve, spoken: true)
        let skyPart = Weather.sky(s.sky).map { ", \($0)" } ?? ""
        switch metric {
        case .temperature:
            let rangePart = (Self.stepSpan(s) == 6 ? s.low.flatMap { lo in s.high.flatMap { hi in deg(lo) != deg(hi) ? ", range \(deg(lo)) to \(deg(hi))" : nil } } : nil) ?? ""
            return "\(time)\(skyPart), \(deg(s.temp)) degrees\(rangePart)."
        case .rain:
            let kind = Weather.kind(s.sky).lowercased()
            let r: String
            switch (s.chance, s.mm) {
            case let (c?, a?): r = "\(c) percent chance, \(Weather.amount(a, units, words: true))"
            case let (c?, nil): r = "\(c) percent chance"
            case let (nil, a?): r = Weather.amount(a, units, words: true)
            case (nil, nil): r = "\(kind) not given"
            }
            return "\(time)\(skyPart), \(r)."
        case .wind:
            guard let w = s.wind else { return "\(time)\(skyPart), wind not given." }
            let gustPart = s.gust.map { ", gusts \(speed($0))" } ?? ""
            return "\(time)\(skyPart), wind \(speed(w)) \(speedUnitSpoken)\(gustPart)."
        }
    }

    /// What the card shows, read on the day `seen`: the time alone on the day of the forecast, the day too later.
    func shown(seen: Date = .now, twelve: Bool = false) -> Shown {
        let l = long(at)
        var s = Shown()
        s.head = "Weather · " + (place.isEmpty ? "where you are" : place)
        s.asOf = "As of " + (sameDay(seen) ? clock(at, twelve: twelve) : "\(l.weekday.prefix(3)) \(l.day) \(l.month.prefix(3)), \(clock(at, twelve: twelve))")
        if let d = focusDay {
            let label = focusLabel(d), fh = focusHours ?? [], amt = Self.effectiveAmount(d.rain, hasSteps: d.steps != nil)
            let pair = Self.rainPair(chance: d.rain.chance, mm: amt, units: units)
            s.dayLabel = label
            s.temp = "\(deg(d.high))°"
            s.sky = Self.capital(Weather.sky(d.sky))
            s.feels = "Low \(deg(d.low))°"
            s.today = "High \(deg(d.high))° · Low \(deg(d.low))°"
            s.rainLabel = Weather.kind(d.sky)
            s.rain = Self.rainSummary(chance: d.rain.chance, mm: amt, units: units)
            s.rainPrimary = pair.primary
            s.rainSecondary = pair.secondary
            s.wind = "\(speed(d.wind)) \(windUnit)"
            s.hoursLabel = "\(label) · " + (!fh.isEmpty && fh.allSatisfy { $0.chance != nil } ? "rain chance" : "rain")
            s.hours = fh.map { .init(time: clock($0.at, twelve: twelve, hourOnly: true), temp: "\(deg($0.temp))°", rain: hourRain($0)) }
            s.more = "Hours and \(days.count) days"
        } else {
            let kind = Weather.kind(sky), amt = Self.effectiveAmount(rain, hasSteps: todaySteps != nil)
            let pair = Self.rainPair(chance: rain.chance, mm: amt, units: units)
            s.temp = "\(deg(temp))°"
            s.sky = Self.capital(Weather.sky(sky))
            s.feels = feels.map { "Feels like \(deg($0))°" } ?? ""
            s.today = "High \(deg(high))° · Low \(deg(low))°"
            s.rainLabel = kind
            s.rain = Self.rainSummary(chance: rain.chance, mm: amt, units: units)
            s.rainPrimary = pair.primary
            s.rainSecondary = pair.secondary
            s.wind = "\(speed(wind)) \(windUnit)" + (gust.map { ", gusts \(speed($0))" } ?? "")
            s.hoursLabel = "Next hours · " + (hours.allSatisfy { $0.chance != nil } ? "rain chance" : "rain")
            s.hours = hours.map { .init(time: clock($0.at, twelve: twelve, hourOnly: true), temp: "\(deg($0.temp))°", rain: hourRain($0)) }
            s.more = "Hours and \(days.count) days"
        }
        s.days = days.map { d in
            let p = parts(d.date), kind = Weather.kind(d.sky), amt = Self.effectiveAmount(d.rain, hasSteps: d.steps != nil)
            let rainText: String
            switch (d.rain.chance, amt) {
            case let (c?, a?): rainText = "\(kind) \(c)% · \(Weather.amount(a, units))"
            case let (c?, nil): rainText = "\(kind) \(c)%"
            case let (nil, a?): rainText = "\(kind) \(Weather.amount(a, units))"
            case (nil, nil): rainText = "\(kind) not given"
            }
            return .init(day: "\(Weather.weekdays[p.weekday].prefix(3)) \(p.day)", sky: Self.capital(Weather.sky(d.sky)), temps: "\(deg(d.high))° / \(deg(d.low))°", more: "\(rainText) · wind \(speed(d.wind)) \(windUnit)")
        }
        s.credit = "Data from MET Norway"
        return s
    }

    /// The card in one sentence, for VoiceOver.
    func spoken(seen: Date = .now, twelve: Bool = false) -> String {
        let l = long(at)
        var s = place.isEmpty ? "Weather where you are" : "Weather for \(place)"
        s += ", as of \(sameDay(seen) ? clock(at, twelve: twelve) : "\(l.weekday) \(l.day) \(l.month), \(clock(at, twelve: twelve))"). "
        if let d = focusDay {
            let label = focusLabel(d), kind = Weather.kind(d.sky).lowercased()
            s += label
            if let w = Weather.sky(d.sky) { s += ", \(w)" }
            s += ", high \(deg(d.high)), low \(deg(d.low)), "
            s += Self.rainSpoken(chance: d.rain.chance, mm: Self.effectiveAmount(d.rain, hasSteps: d.steps != nil), units: units, kind: kind)
            return s + ". Wind \(speed(d.wind)) \(units == .metric ? "kilometres per hour" : "miles per hour")."
        }
        let kind = Weather.kind(sky).lowercased()
        s += "\(deg(temp)) degrees"
        if let w = Weather.sky(sky) { s += ", \(w)" }
        if let f = feels { s += ", feels like \(deg(f))" }
        s += ". Today high \(deg(high)), low \(deg(low)), "
        s += Self.rainSpoken(chance: rain.chance, mm: Self.effectiveAmount(rain, hasSteps: todaySteps != nil), units: units, kind: kind)
        s += ". Wind \(speed(wind)) \(units == .metric ? "kilometres per hour" : "miles per hour")"
        if let g = gust { s += ", gusts \(speed(g))" }
        return s + "."
    }
}

/// MET Norway's Locationforecast, asked as its terms say: the app's name, coordinates with 2 decimals, and never again before `Expires`.
/// Kept in memory by the rounded place, so a new start asks again.
nonisolated final class Met: @unchecked Sendable {
    static let base = "https://api.met.no"
    static let shared = Met()
    struct Fault: Error { let status: Int }
    /// An answer of MET, when it was given and until when it holds.
    struct Answer: Sendable { let body: Data, at: Date, until: Date }
    private struct Kept {
        var body: Data, expires: Date?, modified: String?, at: Date
        /// Without a time of MET it holds for half an hour.
        var answer: Answer { Answer(body: body, at: at, until: expires ?? at.addingTimeInterval(1_800)) }
    }
    private let lock = NSLock()
    private var kept: [String: Kept] = [:], order: [String] = []
    private let now: () -> Date
    private let session: URLSession

    init(now: @escaping () -> Date = { .now }) {
        self.now = now
        let c = URLSessionConfiguration.ephemeral
        c.urlCache = nil; c.requestCachePolicy = .reloadIgnoringLocalCacheData; c.timeoutIntervalForRequest = 10
        session = URLSession(configuration: c)
    }

    private static func date(_ s: String?) -> Date? {
        guard let s else { return nil }
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = .gmt; f.dateFormat = "EEE, dd MMM yyyy HH:mm:ss zzz"
        return f.date(from: s)
    }

    /// The answer of MET for the place, from memory while it has not expired.
    func forecast(lat: Double, lon: Double, base: String = Met.base) async throws -> Data { try await answer(lat: lat, lon: lon, base: base).body }
    func answer(lat: Double, lon: Double, base: String = Met.base) async throws -> Answer {
        let q = Weather.query(lat: lat, lon: lon)
        let had = lock.withLock { kept[q] }
        if let had, let e = had.expires, now() < e { return had.answer }
        guard let url = URL(string: base.trimmingCharacters(in: CharacterSet(charactersIn: "/")) + "/weatherapi/locationforecast/2.0/complete?" + q) else { throw Fault(status: 0) }
        var r = URLRequest(url: url)
        r.setValue(Web.appAgent, forHTTPHeaderField: "User-Agent")
        r.setValue("application/json", forHTTPHeaderField: "Accept")
        if let m = had?.modified { r.setValue(m, forHTTPHeaderField: "If-Modified-Since") }
        let (body, answer) = try await session.data(for: r)
        let h = answer as? HTTPURLResponse, status = h?.statusCode ?? 0
        let expires = Self.date(h?.value(forHTTPHeaderField: "Expires"))
        if status == 304, var had {
            had.expires = expires; had.at = now()
            let keep = had
            lock.withLock { kept[q] = keep }
            return had.answer
        }
        guard status == 200 else { throw Fault(status: status) }
        let keep = Kept(body: body, expires: expires, modified: h?.value(forHTTPHeaderField: "Last-Modified"), at: now())
        lock.withLock {
            if kept[q] == nil { order.append(q) }
            kept[q] = keep
            while order.count > 32 { kept[order.removeFirst()] = nil }
        }
        return keep.answer
    }
}
