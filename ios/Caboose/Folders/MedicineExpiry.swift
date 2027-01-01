import CoreGraphics
import Foundation
import Vision

/// Finds printed expiry dates that have passed in text read from a photo, and builds a short note
/// to attach beside the image. The Android app has the same rules in MedicineExpiry.kt, and both
/// read medicine-expiry.json.
nonisolated enum MedicineExpiry {
    private static let maxOcrEdge: CGFloat = 1600
    private static let maxPrinted = 48
    private static let ocrTimeout = Duration.seconds(5)

    struct Found: Equatable, Sendable {
        let printed: String
        let lastValid: Day
        let monthYear: Bool
        let ambiguous: Bool
        let labelled: Bool
    }

    private enum Label: Equatable {
        case expiry(String, punct: Bool = false)
        case excluded
        case none
    }

    private struct Candidate {
        let start: Int
        let end: Int
        let raw: String
        let dates: [Day]
        let monthYear: Bool
        var spaceMonthYear = false
        var shortUnlabelledYear = false
        var dotMonthTwo = false
    }

    private static let weekdays = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]
    private static let months = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"]
    private static let extraMonths: [String: Int] = [
        "sept": 9, "mrz": 3, "mär": 3, "märz": 3, "marz": 3,
        "fév": 2, "févr": 2, "fev": 2, "fevr": 2,
        "août": 8, "aout": 8, "okt": 10, "dez": 12, "avr": 4,
    ]
    private static let proseWords: Set<String> = ["ago", "set", "out"]

    private static let expiryNames =
        "do not use after"
            + "|mindestens haltbar bis|mind\\.?\\s*haltbar bis"
            + "|da consumarsi preferibilmente entro|da consumarsi entro"
            + "|consumir preferentemente antes de|usar antes de"
            + "|najlepiej spo[zż]y[cć] przed|termin wa[zż]no[sś]ci|wa[zż]ne do"
            + "|[aà] consommer avant(?: fin)?|[aà] utiliser avant(?: fin)?|utiliser jusqu['’]au"
            + "|ten minste houdbaar tot|te gebruiken tot|houdbaar tot"
            + "|fecha de vencimiento|fecha de caducidad"
            + "|data di scadenza|data de validade"
            + "|expiration date|expiry date|exp\\.?\\s*date|ex\\.?\\s*date"
            + "|best before end|best before|use before|use by"
            + "|verfallsdatum|verfalldatum|verwendbar bis|verw\\.?\\s*bis|verf\\.?\\s*bis|haltbar bis|haltbar"
            + "|utg[aå]ngsdatum|udl[oø]bsdato|utl[oø]psdato|b[aä]st f[oö]re|bedst f[oø]r|best f[oø]r"
            + "|expiration|expiry|expires|expire|verfall|verf|caducidad|vencimiento|vence|venc|scadenza|scad|validade|p[eé]remption"
            + "|p[eé]r(?=\\.|:)|pér|mhd|tht|ddm|dlc|bbe|b\\.b\\.|cad|val|exp|bb"

    private static let excludedNames =
        "manufactured|manufacture|manuf|mfg|mfd|produced|prod|prd|dom|packed|pkg|pkd|bottled"
            + "|fabriqu[eé]|fabricado|fabr|fab|geproduceerd"
            + "|herstelldatum|hergestellt|herst"
            + "|batch|lot|ch\\.-?b|ch\\.b|b\\.no|bno|bn|l(?=\\s*[:.])"
            + "|ref|rev|stand|version|ver|edition|ed"
            + "|issued|issue|printed|print|dated|datum|date|prescribed|prescription|rezept"
            + "|zulassung|zul|art|pzn|gtin|ean|ndc|sku|reg"
            + "|copyright|invoice|receipt|order|born|dob|geb"
            + "|valid from|g[uü]ltig ab|valid through|valid thru|since|from|ab|von|effective|updated"
            + "|eur|usd|gbp|chf"

    private static let expirySuffix = Finder("(?i)(?<!\\p{L})(\(expiryNames))(?:\\.?\\s*(?:date|datum)?\\s*[:=/-]?\\s*|\\s+)$")
    private static let excludedSuffix = Finder("(?i)(?:(?<!\\p{L})(\(excludedNames))(?:\\.?\\s*(?:date|datum)?\\s*[:=/-]?\\s*|\\s+)|[©€£\\$]\\s*)$")
    private static let expiryWhole = Finder("(?i)^\\s*(\(expiryNames))\\.?\\s*(?:date|datum)?\\s*[:=-]?\\s*$")
    private static let excludedWhole = Finder("(?i)^\\s*(?:(\(excludedNames))\\.?\\s*(?:date|datum)?\\s*[:=-]?|©)\\s*$")

    private static let isoFull = Finder("(?<!\\d)(\\d{4})[-/.](\\d{1,2})[-/.](\\d{1,2})(?!\\d)")
    private static let numericFull = Finder("(?<!\\d[./-])(?<!\\d)(\\d{1,2})\\s*([./-])\\s*(\\d{1,2})\\s*\\2\\s*(\\d{4}|\\d{2})(?!\\d)(?![./-]\\d)")
    private static let dayMonthYear = Finder("(?i)(?<![\\p{L}\\d])(\\d{1,2})(?:st|nd|rd|th|er|\\.)?\\s+(?:of |de |d')?(\\p{L}{3,12})\\.?,?\\s+(\\d{4}|\\d{2})(?![\\p{L}\\d])")
    private static let monthDayYear = Finder("(?i)(?<!\\p{L})(\\p{L}{3,12})\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?,?\\s+(\\d{4})(?!\\d)")
    private static let isoMonth = Finder("(?<!\\d[./-])(?<!\\d)(\\d{4})\\s*([./-])\\s*(\\d{2})(?!\\d)(?![./-]\\d)")
    private static let monthYearFour = Finder("(?i)(?<!\\p{L})(\\p{L}{3,12})\\.?[\\s/-]+(\\d{4})(?![\\p{L}\\d])")
    private static let monthYearTwo = Finder("(?i)(?<!\\p{L})(\\p{L}{3,12})\\.?([\\s/-]+)(\\d{2})(?![\\p{L}\\d])")
    private static let numericMonthFour = Finder("(?<!\\d[./-])(?<!\\d)(\\d{1,2})\\s*([./-])\\s*(\\d{4})(?!\\d)(?![./-]\\d)")
    private static let numericMonthSpace = Finder("(?<!\\d)(0[1-9]|1[0-2])\\s+(\\d{4})(?!\\d)")
    private static let numericMonthTwo = Finder("(?<!\\d[./-])(?<!\\d)(0[1-9]|1[0-2])\\s*([./-])\\s*(\\d{2})(?!\\d)(?![./-]\\d)")

    private static let unitAfter = Finder("(?i)^\\s*(?:mg|mcg|ug|µg|iu|ml|g|kg|mm|cm|hz|tablets?|tabletten?|capsules?|kapseln?|comprim[eé]s?|pastillas?|tabs?|caps?|pills?|hrs?|hours?|days?|wk|weeks?|pcs?|st|stk|x|%|eur|usd|gbp|chf|€|£|\\$)(?!\\p{L})")
    private static let medicineStrength = Finder("(?i)(?<!\\p{L})\\d+(?:[.,]\\d+)?\\s*(?:mg|mcg|µg|ug|iu)(?!\\p{L})")
    private static let medicineWords = Finder(
        "(?i)(?<!\\p{L})(?:tablets?|tabletten?|filmtabletten?|capsules?|kapseln?|g[eé]lules?|comprim[eé]s?|comprimidos?|compresse|pastillas?"
            + "|pills?|pillen?|blister|dosage|dose|dosis"
            + "|medicine|medication|medikamente?|arzneimittel|pharmaceutical|pharmacy|apotheke|pharma"
            + "|prescription|prescribed|rezept|rezeptfrei|rx|otc|wirkstoff|beipackzettel|retard"
            + "|syrup|drops|tropfen|ointment|salbe|inhaler|suppository|z[aä]pfchen|antibiotic|painkiller|schmerztablette"
            + "|ibuprofen|paracetamol|acetaminophen|aspirin|amoxicillin|omeprazole|metformin|lisinopril|atorvastatin|cetirizine|loratadine|pantoprazole|diclofenac|naproxen)(?!\\p{L})"
    )

    /// Expired printed dates found in `text` for `today`. `userText` only informs medicine-context fallback.
    static func expired(_ text: String, userText: String = "", today: Day, medicine: Bool? = nil) -> [Found] {
        guard !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return [] }
        var labelledFound: [Found] = []
        var unlabelledFound: [Found] = []
        var sawExpiryLabel = false
        var pending: Label = .none

        for rawLine in text.split(whereSeparator: \.isNewline) {
            let line = rawLine.trimmingCharacters(in: .whitespacesAndNewlines)
            if line.isEmpty { continue }
            let candidates = scanLine(line)
            if candidates.isEmpty {
                pending = lineLabel(line)
                continue
            }
            let ns = line as NSString
            var prevEnd = 0
            for c in candidates {
                let seg = ns.substring(with: NSRange(location: prevEnd, length: c.start - prevEnd))
                let label = resolveLabel(seg, atStart: prevEnd == 0, pending: pending, dotMonthTwo: c.dotMonthTwo)
                prevEnd = c.end
                if c.spaceMonthYear {
                    guard case .expiry = label else { continue }
                }
                switch label {
                case .expiry(let name, _):
                    sawExpiryLabel = true
                    guard let last = c.dates.max(), c.dates.allSatisfy({ today > $0 }) else { continue }
                    labelledFound.append(Found(printed: cleanPrinted("\(name) \(c.raw)"), lastValid: last, monthYear: c.monthYear, ambiguous: c.dates.count > 1, labelled: true))
                case .excluded:
                    continue
                case .none:
                    guard c.monthYear, !c.shortUnlabelledYear else { continue }
                    let after = ns.substring(from: c.end)
                    if unitAfter.hit(after) { continue }
                    guard let last = c.dates.max() else { continue }
                    unlabelledFound.append(Found(printed: cleanPrinted(c.raw), lastValid: last, monthYear: true, ambiguous: false, labelled: false))
                }
            }
            pending = .none
        }

        if sawExpiryLabel { return dedupe(labelledFound) }
        guard (medicine ?? isMedicine(text, userText)), let latest = unlabelledFound.max(by: { $0.lastValid < $1.lastValid }) else { return [] }
        return today > latest.lastValid ? [latest] : []
    }

    /// Formats a tail note for one or more photos, or empty when no expired date was detected.
    static func note(_ texts: [String], userText: String = "", today: Day) -> String {
        let medicine = texts.contains { isMedicine($0, userText) }
        let perPhoto = texts.enumerated().compactMap { i, t -> (Int, [Found])? in
            let hits = expired(t, userText: userText, today: today, medicine: medicine)
            return hits.isEmpty ? nil : (i + 1, hits)
        }
        guard !perPhoto.isEmpty else { return "" }
        let many = texts.count > 1
        let anyLabelled = perPhoto.contains { _, hits in hits.contains { $0.labelled } }
        let todayStr = brief(today)
        let parts = perPhoto.map { num, hits in
            let desc = hits.map { f in
                let kind = f.labelled ? "Printed expiry date" : "Printed date"
                let whenStr = f.ambiguous ? "" : f.monthYear ? " (ended \(short(f.lastValid)))" : " (\(short(f.lastValid)))"
                return "\(kind) \"\(f.printed)\"\(whenStr) has passed (today is \(todayStr))."
            }.joined(separator: " ")
            return many ? "Photo \(num): \(desc)" : desc
        }
        let head = many ? "Note from the photos: " : "Note from the photo: "
        let tail = anyLabelled
            ? "State clearly that this date has passed. If this is medicine, do not say it may be taken; advise asking a pharmacist or doctor."
            : "If it is the expiry or use-by date, state clearly that it has passed; for medicine, do not say it may be taken and advise asking a pharmacist or doctor."
        return "\n\n[\(head)\(parts.joined(separator: " ")) \(tail)]"
    }

    /// Reads text on this iPhone from each photo and returns the expiry tail note, or empty.
    static func tail(for photos: [Data], userText: String, today: Day) async -> String {
        guard !photos.isEmpty else { return "" }
        var texts: [String] = []
        texts.reserveCapacity(photos.count)
        for data in photos {
            if Task.isCancelled { return "" }
            texts.append(await readText(data))
        }
        return note(texts, userText: userText, today: today)
    }

    /// Reads printed text from image bytes on this iPhone using Vision, or empty if unreadable.
    @concurrent static func readText(_ data: Data) async -> String {
        guard !data.isEmpty, let picture = Pictures.small(data, maxOcrEdge)?.cgImage else { return "" }
        var ask = RecognizeTextRequest()
        ask.automaticallyDetectsLanguage = true
        // Language correction can turn printed numbers into words.
        ask.usesLanguageCorrection = false
        let request = ask
        let seen = await first(within: ocrTimeout) { try? await request.perform(on: picture) }
        guard let lines = seen ?? nil, !lines.isEmpty else { return "" }
        let size = CGSize(width: picture.width, height: picture.height)
        let pieces = lines.compactMap { obs -> (y: CGFloat, x: CGFloat, text: String)? in
            guard let t = obs.topCandidates(1).first?.string, !t.isEmpty else { return nil }
            let box = obs.boundingBox.toImageCoordinates(size, origin: .upperLeft)
            return (box.midY, box.minX, t)
        }
        return joinLines(pieces)
    }

    static func joinLines(_ items: [(y: CGFloat, x: CGFloat, text: String)]) -> String {
        let sorted = items.sorted { $0.y != $1.y ? $0.y < $1.y : $0.x < $1.x }
        var rows: [[(y: CGFloat, x: CGFloat, text: String)]] = []
        for item in sorted {
            if let last = rows.last?.last, abs(last.y - item.y) <= 4 {
                rows[rows.count - 1].append(item)
            } else {
                rows.append([item])
            }
        }
        return rows.map { $0.sorted { $0.x < $1.x }.map(\.text).joined(separator: " ") }.joined(separator: "\n")
    }

    private static func scanLine(_ line: String) -> [Candidate] {
        var out: [Candidate] = []
        func overlaps(_ start: Int, _ end: Int) -> Bool { out.contains { $0.start < end && start < $0.end } }
        func add(_ at: NSRange, _ raw: String, _ dates: [Day], monthYear: Bool, spaceMonthYear: Bool = false, shortUnlabelledYear: Bool = false, dotMonthTwo: Bool = false) {
            let start = at.location, end = NSMaxRange(at)
            guard !dates.isEmpty, !overlaps(start, end) else { return }
            out.append(Candidate(start: start, end: end, raw: raw, dates: dates, monthYear: monthYear, spaceMonthYear: spaceMonthYear, shortUnlabelledYear: shortUnlabelledYear, dotMonthTwo: dotMonthTwo))
        }
        for m in isoFull.all(in: line) {
            guard let y = Int(m.groups[1] ?? ""), let mo = Int(m.groups[2] ?? ""), let d = Int(m.groups[3] ?? ""),
                  let day = validDay(y, mo, d) else { continue }
            add(m.at, m.groups[0] ?? "", [day], monthYear: false)
        }
        for m in numericFull.all(in: line) {
            guard let a = Int(m.groups[1] ?? ""), let sep = m.groups[2], let b = Int(m.groups[3] ?? ""),
                  let y = fullYear(m.groups[4] ?? "") else { continue }
            let dates: [Day]
            if sep == "." || (a > 12 && b <= 12) {
                dates = [validDay(y, b, a)].compactMap(\.self)
            } else if b > 12 && a <= 12 {
                dates = [validDay(y, a, b)].compactMap(\.self)
            } else if a == b {
                dates = [validDay(y, b, a)].compactMap(\.self)
            } else {
                var both: [Day] = []
                if let d1 = validDay(y, b, a) { both.append(d1) }
                if let d2 = validDay(y, a, b), !both.contains(d2) { both.append(d2) }
                dates = both
            }
            add(m.at, m.groups[0] ?? "", dates, monthYear: false)
        }
        for m in dayMonthYear.all(in: line) {
            guard let d = Int(m.groups[1] ?? ""), let mo = monthNumber(m.groups[2] ?? "", allowProse: true),
                  let y = fullYear(m.groups[3] ?? ""), let day = validDay(y, mo, d) else { continue }
            add(m.at, m.groups[0] ?? "", [day], monthYear: false)
        }
        for m in monthDayYear.all(in: line) {
            guard let mo = monthNumber(m.groups[1] ?? "", allowProse: true), let d = Int(m.groups[2] ?? ""),
                  let y = fullYear(m.groups[3] ?? ""), let day = validDay(y, mo, d) else { continue }
            add(m.at, m.groups[0] ?? "", [day], monthYear: false)
        }
        for m in isoMonth.all(in: line) {
            guard let y = fullYear(m.groups[1] ?? ""), let mo = Int(m.groups[3] ?? ""),
                  let end = endOfMonth(y, mo) else { continue }
            add(m.at, m.groups[0] ?? "", [end], monthYear: true)
        }
        for m in monthYearFour.all(in: line) {
            guard let mo = monthNumber(m.groups[1] ?? "", allowProse: false),
                  let y = fullYear(m.groups[2] ?? ""), let end = endOfMonth(y, mo) else { continue }
            add(m.at, m.groups[0] ?? "", [end], monthYear: true)
        }
        for m in monthYearTwo.all(in: line) {
            let sep = m.groups[2] ?? ""
            guard let yy = Int(m.groups[3] ?? "") else { continue }
            let hasSep = sep.contains("/") || sep.contains("-")
            if !hasSep && yy < 20 { continue }
            guard let mo = monthNumber(m.groups[1] ?? "", allowProse: false),
                  let end = endOfMonth(2000 + yy, mo) else { continue }
            add(m.at, m.groups[0] ?? "", [end], monthYear: true, shortUnlabelledYear: !hasSep)
        }
        for m in numericMonthFour.all(in: line) {
            guard let mo = Int(m.groups[1] ?? ""), let y = fullYear(m.groups[3] ?? ""),
                  let end = endOfMonth(y, mo) else { continue }
            add(m.at, m.groups[0] ?? "", [end], monthYear: true)
        }
        for m in numericMonthSpace.all(in: line) {
            guard let mo = Int(m.groups[1] ?? ""), let y = fullYear(m.groups[2] ?? ""),
                  let end = endOfMonth(y, mo) else { continue }
            add(m.at, m.groups[0] ?? "", [end], monthYear: true, spaceMonthYear: true)
        }
        for m in numericMonthTwo.all(in: line) {
            guard let mo = Int(m.groups[1] ?? ""), let sep = m.groups[2], let yy = Int(m.groups[3] ?? ""),
                  let end = endOfMonth(2000 + yy, mo) else { continue }
            let isDot = sep == "."
            add(m.at, m.groups[0] ?? "", [end], monthYear: true, shortUnlabelledYear: yy < 20 || isDot, dotMonthTwo: isDot)
        }
        return out.sorted { $0.start < $1.start }
    }

    private static func resolveLabel(_ segment: String, atStart: Bool, pending: Label, dotMonthTwo: Bool) -> Label {
        if let g = expirySuffix.groups(segment).first, let hit = g[1] {
            let name = cleanPrinted(hit)
            let whole = g[0] ?? ""
            if name.lowercased() == "cad", dotMonthTwo, !whole.contains(":"), !whole.contains(".") {
                return .none
            }
            return .expiry(name)
        }
        if excludedSuffix.hit(segment) { return .excluded }
        if atStart && segment.allSatisfy({ $0.isWhitespace || ":=-.".contains($0) }) {
            if case .expiry(let name, let punct) = pending,
               name.lowercased() == "cad", dotMonthTwo, !punct, !segment.contains(":"), !segment.contains(".") {
                return .none
            }
            return pending
        }
        return .none
    }

    private static func lineLabel(_ line: String) -> Label {
        if let g = expiryWhole.groups(line).first, let hit = g[1] {
            return .expiry(cleanPrinted(hit), punct: line.contains(":") || line.contains("."))
        }
        if excludedWhole.hit(line) { return .excluded }
        return .none
    }

    static func isMedicine(_ text: String, _ userText: String) -> Bool {
        let combined = "\(text)\n\(userText)"
        return medicineStrength.hit(combined) || medicineWords.hit(combined)
    }

    private static func monthNumber(_ raw: String, allowProse: Bool) -> Int? {
        var k = raw.lowercased()
        while k.hasSuffix(".") { k.removeLast() }
        if !allowProse && proseWords.contains(k) { return nil }
        return FolderDates.month(k) ?? extraMonths[k]
    }

    private static func fullYear(_ s: String) -> Int? {
        guard let n = Int(s) else { return nil }
        let y = s.count == 2 ? 2000 + n : n
        return (2000...2099).contains(y) ? y : nil
    }

    private static func validDay(_ y: Int, _ m: Int, _ d: Int) -> Day? {
        guard (2000...2099).contains(y), (1...12).contains(m), (1...31).contains(d) else { return nil }
        return Day(String(format: "%04d-%02d-%02d", y, m, d))
    }

    private static func endOfMonth(_ y: Int, _ m: Int) -> Day? {
        guard (2000...2099).contains(y), (1...12).contains(m) else { return nil }
        let next = m == 12 ? Day(String(format: "%04d-01-01", y + 1)) : Day(String(format: "%04d-%02d-01", y, m + 1))
        return next?.plus(days: -1)
    }

    private static func brief(_ d: Day) -> String {
        "\(weekdays[d.weekday - 1]) \(d.day) \(months[d.month - 1]) \(d.year)"
    }

    private static func short(_ d: Day) -> String {
        "\(d.day) \(months[d.month - 1]) \(d.year)"
    }

    private static func cleanPrinted(_ s: String) -> String {
        let stripped = s.replacingOccurrences(of: "[", with: " ")
            .replacingOccurrences(of: "]", with: " ")
            .filter { ch in ch.unicodeScalars.allSatisfy { $0.value >= 0x20 } }
        let collapsed = stripped.split(whereSeparator: \.isWhitespace).joined(separator: " ")
        return String(collapsed.prefix(maxPrinted))
    }

    private static func dedupe(_ items: [Found]) -> [Found] {
        var seen = Set<String>()
        return items.filter { item in
            let key = "\(item.printed.lowercased())|\(item.lastValid.iso)|\(item.labelled)"
            return seen.insert(key).inserted
        }
    }
}
