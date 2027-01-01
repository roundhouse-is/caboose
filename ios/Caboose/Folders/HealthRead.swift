import Foundation

/// Extra fields on a health diagnosis entry, stored as JSON in `FolderEntry.plan`.
nonisolated struct DiagnosisInfo: Codable, Equatable, Sendable {
    var code = ""
    /// "G", "V", "A", "Z", or "".
    var certainty = ""
    var side = ""
    /// "letter", "person", or "".
    var chronic = ""
    var chronicQuote = ""
    /// YYYY-MM-DD.
    var date = ""

    enum CodingKeys: String, CodingKey {
        case code
        case certainty
        case side
        case chronic
        case chronicQuote = "chronic_quote"
        case date
    }

    init() {}

    init(from decoder: any Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        code = (try? c.decodeIfPresent(String.self, forKey: .code)) ?? ""
        certainty = (try? c.decodeIfPresent(String.self, forKey: .certainty)) ?? ""
        side = (try? c.decodeIfPresent(String.self, forKey: .side)) ?? ""
        chronic = (try? c.decodeIfPresent(String.self, forKey: .chronic)) ?? ""
        chronicQuote = (try? c.decodeIfPresent(String.self, forKey: .chronicQuote)) ?? ""
        date = (try? c.decodeIfPresent(String.self, forKey: .date)) ?? ""
    }
}

/// Instructions and pure verification rules for reading health papers.
nonisolated enum HealthRead {
    private static let shortMonths = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"]

    /// Fixed reading instructions matching `HealthWords.readInstructions` and `health.json` byte for byte.
    static func instructions(_ language: String) -> String {
        HealthWords.readInstructions.replacingOccurrences(of: "{language}", with: language) + "\n" + PersonLanguage.line(language)
    }

    static func doctorFacts(_ kind: String, _ language: String) -> String {
        HealthWords.doctorFacts.replacingOccurrences(of: "{kind}", with: kind) + "\n" + PersonLanguage.line(language)
    }

    static func parseInfo(_ e: FolderEntry) -> DiagnosisInfo {
        guard let raw = e.plan, raw.trimmingCharacters(in: .whitespacesAndNewlines).hasPrefix("{"),
              let data = raw.data(using: .utf8),
              let info = try? JSONDecoder().decode(DiagnosisInfo.self, from: data) else {
            return DiagnosisInfo()
        }
        return info
    }

    static func encode(_ info: DiagnosisInfo) -> String {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        guard let data = try? encoder.encode(info) else { return "{}" }
        return String(decoding: data, as: UTF8.self)
    }

    static func shortDate(_ d: Day) -> String {
        "\(d.day) \(shortMonths[d.month - 1]) \(d.year)"
    }

    static func shortDate(_ iso: String) -> String {
        Day(iso).map(shortDate) ?? iso
    }

    static func certaintyText(_ code: String) -> String {
        switch code.uppercased() {
        case "G": "Confirmed"
        case "V": "Suspected"
        case "A": "Ruled out"
        case "Z": "Past condition"
        default: ""
        }
    }

    static func linkLine(by: String, date: String) -> String {
        switch by {
        case "letter": HealthWords.linkedInLetter(shortDate(date))
        case "person": HealthWords.linkedByYou
        default: HealthWords.noConditionLinked
        }
    }

    struct DiagnosisRow: Identifiable, Equatable, Sendable {
        var id: String
        var words: String
        var translation: String
        var code: String
        var certainty: String
        var side: String
        var status: String
        var timeline: String?
        var chronic: String
        var latestDate: String
        var entries: [FolderEntry]
        var newest: FolderEntry
    }

    /// Groups kept diagnosis entries by non-empty code (case-insensitive) and sorts chronic first, then newest letter date first.
    static func diagnosisRows(_ kept: [FolderEntry]) -> [DiagnosisRow] {
        var buckets: [(key: String, items: [FolderEntry])] = []
        var byCode: [String: Int] = [:]
        for e in kept {
            let info = parseInfo(e)
            let code = info.code.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
            if code.isEmpty {
                buckets.append((key: "entry:\(e.id)", items: [e]))
            } else if let idx = byCode[code] {
                buckets[idx].items.append(e)
            } else {
                byCode[code] = buckets.count
                buckets.append((key: "code:\(code)", items: [e]))
            }
        }

        let rows: [DiagnosisRow] = buckets.map { bucket in
            let ordered = bucket.items.sorted { a, b in
                let da = parseInfo(a).date
                let db = parseInfo(b).date
                if da != db { return da < db }
                return a.id < b.id
            }
            let newest = ordered.last!
            let newestInfo = parseInfo(newest)
            let cert = certaintyText(newestInfo.certainty)

            let letterChronic = ordered.last { parseInfo($0).chronic == "letter" }
            let personChronic = ordered.last { parseInfo($0).chronic == "person" }
            let chronicKind: String
            let chronicText: String
            if let lc = letterChronic {
                chronicKind = "letter"
                chronicText = HealthWords.chronicByLetter(shortDate(parseInfo(lc).date))
            } else if personChronic != nil {
                chronicKind = "person"
                chronicText = HealthWords.chronicByYou
            } else {
                chronicKind = ""
                chronicText = ""
            }

            let status = [cert, chronicText].filter { !$0.isEmpty }.joined(separator: ". ")
            let timeline: String?
            if ordered.count >= 2 {
                let parts = ordered.compactMap { e -> String? in
                    let info = parseInfo(e)
                    let label = certaintyText(info.certainty)
                    let day = shortDate(info.date)
                    if label.isEmpty && day.isEmpty { return nil }
                    if label.isEmpty { return "\(day)." }
                    if day.isEmpty { return "\(label)." }
                    return "\(label), \(day)."
                }
                timeline = parts.isEmpty ? nil : parts.joined(separator: " ")
            } else {
                timeline = nil
            }

            let translation = ordered.reversed().first { !$0.words.isBlank }?.words ?? ""
            return DiagnosisRow(
                id: bucket.key,
                words: newest.value,
                translation: translation,
                code: newestInfo.code,
                certainty: newestInfo.certainty,
                side: newestInfo.side,
                status: status,
                timeline: timeline,
                chronic: chronicKind,
                latestDate: newestInfo.date,
                entries: ordered,
                newest: newest
            )
        }

        return rows.sorted { a, b in
            let ac = !a.chronic.isEmpty
            let bc = !b.chronic.isEmpty
            if ac != bc { return ac }
            if a.latestDate != b.latestDate { return a.latestDate > b.latestDate }
            return a.newest.id > b.newest.id
        }
    }
}

/// Pure checks holding what a model returned for a health paper against the paper's text.
nonisolated enum HealthCheck {
    struct CheckedMedicine: Equatable, Sendable {
        var name: String
        var strength: String
        var perDay: Double?
        var asNeeded: Bool
        var pack: Int?
        var links: [Int]
        var quote: String
        /// The dose as printed, like 1-0-1, when it stands in the quote.
        var doseWords = ""
        /// Resolved course: ongoing, short_term, as_needed, or unknown. Never inferred ongoing silently.
        var course = HealthOrders.courseShortTerm
        var durationDays: Int?
        var endDate: Day?
        var durationQuote = ""
    }

    struct CheckedFinding: Equatable, Sendable {
        var words: String
        var translation: String
        var side: String
        var area: String
        var quote: String
    }

    struct CheckedCareStep: Equatable, Sendable {
        var kind: String
        var words: String
        var translation: String
        var due: Day?
        var durationQuote: String
        var quote: String
    }

    struct CheckedDiagnosis: Equatable, Sendable {
        var words: String
        var translation: String
        var code: String
        var certainty: String
        var side: String
        var chronic: Bool
        var chronicQuote: String
        var quote: String
    }

    struct CheckedReferral: Equatable, Sendable {
        var kind: String, reason: String, code: String, quote: String
    }

    struct Result: Equatable, Sendable {
        var date: Day?
        var medicines: [CheckedMedicine]
        var diagnoses: [CheckedDiagnosis]
        var referrals: [CheckedReferral] = []
        /// Who wrote a prescription, when it stands on the paper.
        var prescriber = ""
        var findings: [CheckedFinding] = []
        var careSteps: [CheckedCareStep] = []
        var paperKind = ""
    }

    private static let paperKinds: Set<String> = ["er_report", "discharge", "imaging", "prescription", "letter", "lab"]
    private static let careKinds: Set<String> = ["self_care", "device", "follow_up", "appointment", "safety_net"]
    private static let longTermHint = Finder(#"(?i)\b(dauermedik\p{L}*|dauerhaft|langzeit\p{L}*|ongoing|long[- ]?term|repeat(?:\s+prescription)?|folgerezept|chronic|chronisch)\b"#)
    private static let safetyNetPattern = Finder(
        #"(?i)(\bseek immediate\b|\bimmediate(?:ly)?\s+(?:medical\s+)?(?:help|attention|care|evaluation|review)\b|\bgo to\s+(?:the\s+)?(?:er|emergency|a&e)\b|\bcall\s+(?:an ambulance|emergency|911|999|112)\b|\bemergency\s+(?:department|room|care|help)\b|\bred[- ]flag\b|\bif\b[^.]{0,80}\b(?:worsens?|worse|severe|fever|numbness|weakness|trouble breathing|shortness of breath|chest pain|neuro(?:logical)?\s+symptoms?)\b|\b(?:worsening|new)\s+(?:neuro(?:logical)?\s+)?symptoms?\b|\bbei\s+(?:einer\s+)?verschlechterung\b|\bbei\s+verschlimmerung\b|\bwenn\b[^.]{0,80}\b(?:schlimmer|st[äa]rker|verschlechter\p{L}*|fieber|taubheit|l[äa]hmung|atemnot|brustschmerz|neurologisch\p{L}*)\b|\bsofort(?:ige)?\b[^.]{0,40}\b(?:hilfe|[äa]rztlich\p{L}*|arzt|notaufnahme|klinik|krankenhaus|vorstellung|abkl[äa]rung)\b|\bnotaufnahme\b|\bnotfall\b|\bnotarzt\b|\balarmzeichen\b|\bwarnzeichen\b|\bunverz[üu]glich\b[^.]{0,40}\b(?:arzt|klinik|notaufnahme|vorstellen)\b)"#
    )

    /// True when wording states conditional urgent or red-flag precautions that must never become a task.
    static func isSafetyNet(_ text: String) -> Bool {
        !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && safetyNetPattern.hit(text)
    }

    /// Resolves a medicine's course from extracted fields. Finite duration, ER/discharge without explicit long-term text, and unclear values default to short_term.
    static func resolveCourse(
        rawCourse: String,
        asNeeded: Bool,
        durationDays: Int?,
        endDate: Day?,
        durationQuote: String,
        paperKind: String,
        quote: String
    ) -> String {
        let norm = rawCourse.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if asNeeded || norm == HealthOrders.courseAsNeeded { return HealthOrders.courseAsNeeded }
        if durationDays != nil || endDate != nil || norm == HealthOrders.courseShortTerm { return HealthOrders.courseShortTerm }
        if norm == HealthOrders.courseOngoing {
            let isVisit = paperKind == "er_report" || paperKind == "discharge"
            let explicitLong = longTermHint.hit(durationQuote) || longTermHint.hit(quote)
            return isVisit && !explicitLong ? HealthOrders.courseShortTerm : HealthOrders.courseOngoing
        }
        if norm == HealthOrders.courseUnknown { return HealthOrders.courseUnknown }
        return HealthOrders.courseShortTerm
    }

    private static let icdPattern = Finder(#"^[A-Za-z]\d{2}(?:\.\d{1,2})?$"#)
    private static let slashDate = Finder(#"\b(\d{1,2})/(\d{1,2})/(\d{4})\b"#)
    private static let dotDate = Finder(#"\b(\d{1,2})\.(\d{1,2})\.(\d{4})\b"#)
    private static let isoDate = Finder(#"\b(\d{4})-(\d{2})-(\d{2})\b"#)
    private static let certaintySet: Set<String> = ["G", "V", "A", "Z"]

    static func check(_ raw: String, page: String) -> Result {
        checkOrNil(raw, page: page) ?? Result(date: nil, medicines: [], diagnoses: [])
    }

    static func checkOrNil(_ raw: String, page: String) -> Result? {
        guard let obj = extractObject(raw) else { return nil }

        let letterDate = verifyDate(obj, page: page)
        let rawPaperKind = text(obj, "paper_kind").lowercased()
        let paperKind = paperKinds.contains(rawPaperKind) ? rawPaperKind : ""

        // Check diagnoses first so medicine links can map 1-based original indices to kept 0-based indices.
        let rawDiags = obj["diagnoses"]?.items ?? []
        var keptDiags: [CheckedDiagnosis] = []
        var indexMap: [Int: Int] = [:]

        for (idx, item) in rawDiags.enumerated() {
            let quote = text(item, "quote")
            guard !quote.isEmpty, FolderCheck.find(page, quote) != nil, !MailText.suspicious(quote) else { continue }
            let wordsRaw = text(item, "words")
            let words = containsNormalized(wordsRaw, in: quote) ? wordsRaw : ""
            guard !words.isEmpty else { continue }

            let translation = text(item, "translation")
            let codeRaw = text(item, "code")
            let code = (icdPattern.hit(codeRaw) && FolderCheck.has(quote, codeRaw)) ? codeRaw : ""

            let certRaw = text(item, "certainty").uppercased()
            let certainty: String
            if !code.isEmpty, certaintySet.contains(certRaw), certaintyFollows(code: code, certainty: certRaw, in: quote) {
                certainty = certRaw
            } else {
                certainty = ""
            }

            let sideRaw = text(item, "side")
            let side = (!sideRaw.isEmpty && containsNormalized(sideRaw, in: quote)) ? sideRaw : ""

            let chronicQuote = text(item, "chronic_quote")
            let chronic = !chronicQuote.isEmpty && FolderCheck.find(page, chronicQuote) != nil && !MailText.suspicious(chronicQuote)

            indexMap[idx + 1] = keptDiags.count
            keptDiags.append(CheckedDiagnosis(
                words: words,
                translation: translation,
                code: code,
                certainty: certainty,
                side: side,
                chronic: chronic,
                chronicQuote: chronic ? chronicQuote : "",
                quote: quote
            ))
        }

        let rawMeds = obj["medicines"]?.items ?? []
        var keptMeds: [CheckedMedicine] = []
        for item in rawMeds {
            let quote = text(item, "quote")
            guard !quote.isEmpty, FolderCheck.find(page, quote) != nil, !MailText.suspicious(quote) else { continue }

            let nameRaw = text(item, "name")
            let name = (!nameRaw.isEmpty && containsNormalized(nameRaw, in: quote)) ? nameRaw : ""
            guard !name.isEmpty else { continue }

            let strengthRaw = text(item, "strength")
            let strength = (!strengthRaw.isEmpty && containsNormalized(strengthRaw, in: quote)) ? strengthRaw : ""

            let asNeeded = bool(item, "as_needed") || text(item, "course").lowercased() == HealthOrders.courseAsNeeded
            let perDay = verifyPerDay(item, asNeeded: asNeeded, quote: quote)
            let pack = verifyPack(item, quote: quote)
            let durationQuoteRaw = text(item, "duration_quote")
            let durationQuote = (!durationQuoteRaw.isEmpty && FolderCheck.find(page, durationQuoteRaw) != nil) ? durationQuoteRaw : ""
            let durationHay = durationQuote.isEmpty ? quote : durationQuote
            let durationDays = intValue(item, "duration_days").flatMap { n in n > 0 && FolderCheck.has(durationHay, "\(n)") ? n : nil }
            let endDate = verifyDateString(text(item, "end_date"), quote: durationHay, page: page) ?? verifyDateString(text(item, "end_date"), quote: quote, page: page)
            let course = resolveCourse(rawCourse: text(item, "course"), asNeeded: asNeeded, durationDays: durationDays, endDate: endDate, durationQuote: durationQuote, paperKind: paperKind, quote: quote)

            var links: [Int] = []
            if let forIdx = intValue(item, "for"), let mapped = indexMap[forIdx] {
                let forQuote = text(item, "for_quote")
                if !forQuote.isEmpty, containsNormalized(forQuote, in: quote) {
                    links.append(mapped)
                }
            }

            let doseRaw = text(item, "dose_words")
            keptMeds.append(CheckedMedicine(
                name: name,
                strength: strength,
                perDay: perDay,
                asNeeded: asNeeded,
                pack: pack,
                links: links,
                quote: quote,
                doseWords: !doseRaw.isEmpty && containsNormalized(doseRaw, in: quote) ? doseRaw : "",
                course: course,
                durationDays: durationDays,
                endDate: endDate,
                durationQuote: durationQuote
            ))
        }

        var keptFindings: [CheckedFinding] = []
        for item in obj["findings"]?.items ?? [] {
            let quote = text(item, "quote")
            guard !quote.isEmpty, FolderCheck.find(page, quote) != nil, !MailText.suspicious(quote) else { continue }
            let wordsRaw = text(item, "words")
            guard !wordsRaw.isEmpty, containsNormalized(wordsRaw, in: quote) else { continue }
            let sideRaw = text(item, "side")
            let side = (!sideRaw.isEmpty && containsNormalized(sideRaw, in: quote)) ? sideRaw : ""
            let areaRaw = text(item, "area")
            let area = (!areaRaw.isEmpty && containsNormalized(areaRaw, in: quote)) ? areaRaw : ""
            keptFindings.append(CheckedFinding(words: wordsRaw, translation: text(item, "translation"), side: side, area: area, quote: quote))
        }

        var keptCare: [CheckedCareStep] = []
        for item in obj["care_steps"]?.items ?? [] {
            let quote = text(item, "quote")
            guard !quote.isEmpty, FolderCheck.find(page, quote) != nil, !MailText.suspicious(quote) else { continue }
            let wordsRaw = text(item, "words")
            guard !wordsRaw.isEmpty, containsNormalized(wordsRaw, in: quote) else { continue }
            let translation = text(item, "translation")
            let rawKind = text(item, "kind").lowercased()
            guard careKinds.contains(rawKind) else { continue }
            let kind = (rawKind == "safety_net" || isSafetyNet(quote) || isSafetyNet(wordsRaw) || isSafetyNet(translation)) ? "safety_net" : rawKind
            let durationQuoteRaw = text(item, "duration_quote")
            let durationQuote = (!durationQuoteRaw.isEmpty && FolderCheck.find(page, durationQuoteRaw) != nil) ? durationQuoteRaw : ""
            let due = kind == "safety_net" ? nil : verifyDateString(text(item, "due"), quote: quote, page: page)
            keptCare.append(CheckedCareStep(kind: kind, words: wordsRaw, translation: translation, due: due, durationQuote: durationQuote, quote: quote))
        }

        var keptRefs: [CheckedReferral] = []
        for item in obj["referrals"]?.items ?? [] {
            let quote = text(item, "quote")
            guard !quote.isEmpty, FolderCheck.find(page, quote) != nil else { continue }
            let kind = text(item, "kind")
            guard !kind.isEmpty, containsNormalized(kind, in: quote) else { continue }
            let codeRaw = text(item, "code")
            let code: String
            if codeRaw.isEmpty { code = "" }
            else if codeRaw.count == 12, codeRaw.allSatisfy(\.isNumber), FolderCheck.has(quote, codeRaw) { code = codeRaw }
            else { continue }
            let reasonRaw = text(item, "reason")
            let reason = !reasonRaw.isEmpty && FolderCheck.find(page, reasonRaw) != nil ? reasonRaw : ""
            keptRefs.append(CheckedReferral(kind: kind, reason: reason, code: code, quote: quote))
        }
        let prescriberRaw = text(obj, "prescriber")
        let prescriber = !prescriberRaw.isEmpty && FolderCheck.find(page, prescriberRaw) != nil ? prescriberRaw : ""
        return Result(date: letterDate, medicines: keptMeds, diagnoses: keptDiags, referrals: keptRefs, prescriber: prescriber, findings: keptFindings, careSteps: keptCare, paperKind: paperKind)
    }

    private static func extractObject(_ raw: String) -> JSON? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if let parsed = JSON.parse(trimmed), parsed.fields != nil { return parsed }
        guard let start = trimmed.firstIndex(of: "{"), let end = trimmed.lastIndex(of: "}"), start < end else { return nil }
        let slice = String(trimmed[start...end])
        guard let parsed = JSON.parse(slice), parsed.fields != nil else { return nil }
        return parsed
    }

    private static func text(_ j: JSON, _ key: String) -> String {
        switch j[key] {
        case .string(let s): s.trimmingCharacters(in: .whitespacesAndNewlines)
        case .number(let n): n
        default: ""
        }
    }

    private static func bool(_ j: JSON, _ key: String) -> Bool {
        if let b = j[key]?.flag { return b }
        let s = text(j, key).lowercased()
        return s == "true"
    }

    private static func intValue(_ j: JSON, _ key: String) -> Int? {
        if let n = j[key]?.count { return n }
        let s = text(j, key)
        return s.isEmpty ? nil : Int(s)
    }

    private static func doubleValue(_ j: JSON, _ key: String) -> Double? {
        if let d = j[key]?.double { return d }
        let s = text(j, key).replacingOccurrences(of: ",", with: ".")
        return s.isEmpty ? nil : Double(s)
    }

    private static func normalize(_ s: String) -> String {
        s.split(whereSeparator: \.isWhitespace).joined(separator: " ").lowercased()
    }

    private static func containsNormalized(_ needle: String, in haystack: String) -> Bool {
        let n = normalize(needle)
        guard !n.isEmpty else { return false }
        return normalize(haystack).contains(n)
    }

    private static func certaintyFollows(code: String, certainty: String, in quote: String) -> Bool {
        let escaped = NSRegularExpression.escapedPattern(for: code)
        let pattern = #"(?i)(?<![\p{L}\p{N}])"# + escaped + #"\s*"# + certainty + #"(?![\p{L}\p{N}])"#
        return Finder(pattern).hit(quote)
    }

    private static func verifyPerDay(_ item: JSON, asNeeded: Bool, quote: String) -> Double? {
        if asNeeded { return nil }
        let doseWords = text(item, "dose_words")
        if !doseWords.isEmpty, containsNormalized(doseWords, in: quote) {
            let parts = doseWords.split(separator: "-", omittingEmptySubsequences: false).map {
                $0.trimmingCharacters(in: .whitespacesAndNewlines)
            }
            if parts.count >= 2 {
                let nums = parts.compactMap(parseDoseToken)
                if nums.count == parts.count {
                    let total = nums.reduce(0, +)
                    if total > 0 { return total }
                }
            }
        }
        if let rawVal = doubleValue(item, "per_day"), rawVal > 0 {
            let rawStr = text(item, "per_day")
            let candidates = [rawStr, rawVal == floor(rawVal) ? "\(Int(rawVal))" : "\(rawVal)"].filter { !$0.isEmpty }
            if candidates.contains(where: { FolderCheck.has(quote, $0) }) {
                return rawVal
            }
        }
        return nil
    }

    private static func parseDoseToken(_ raw: String) -> Double? {
        switch raw {
        case "½", "1/2": 0.5
        case "¼", "1/4": 0.25
        case "¾", "3/4": 0.75
        default:
            Double(raw.replacingOccurrences(of: ",", with: "."))
        }
    }

    private static func verifyPack(_ item: JSON, quote: String) -> Int? {
        guard let n = intValue(item, "pack"), n > 0 else { return nil }
        return FolderCheck.has(quote, "\(n)") ? n : nil
    }

    private static func verifyDate(_ obj: JSON, page: String) -> Day? {
        verifyDateString(text(obj, "letter_date"), quote: text(obj, "date_quote"), page: page)
    }

    private static func verifyDateString(_ iso: String, quote: String, page: String) -> Day? {
        guard let want = Day(iso), !quote.isEmpty, FolderCheck.find(page, quote) != nil else { return nil }

        // ISO: YYYY-MM-DD
        for g in isoDate.groups(quote) {
            if let y = g[1].flatMap(Int.init), let m = g[2].flatMap(Int.init), let d = g[3].flatMap(Int.init),
               want.year == y && want.month == m && want.day == d {
                return want
            }
        }

        // Dotted, day first: DD.MM.YYYY
        for g in dotDate.groups(quote) {
            if let d = g[1].flatMap(Int.init), let m = g[2].flatMap(Int.init), let y = g[3].flatMap(Int.init),
               want.year == y && want.month == m && want.day == d {
                return want
            }
        }

        // Slashes only when the page explicitly names a country matching that day/month order.
        if let dayFirst = slashOrder(on: page) {
            for g in slashDate.groups(quote) {
                if let a = g[1].flatMap(Int.init), let b = g[2].flatMap(Int.init), let y = g[3].flatMap(Int.init) {
                    let (d, m) = dayFirst ? (a, b) : (b, a)
                    if want.year == y && want.month == m && want.day == d { return want }
                }
            }
        }

        // Written month names via FolderDates.
        let found = FolderDates.find(quote)
        if found.contains(where: { !$0.unsure && $0.year == want.year && $0.month == want.month && $0.day == want.day }) {
            return want
        }

        return nil
    }

    private static func slashOrder(on page: String) -> Bool? {
        let low = page.lowercased()
        let dayFirstNames = ["germany", "deutschland", "united kingdom", "great britain", "england", "scotland", "wales", "france", "austria", "österreich", "switzerland", "schweiz", "ireland", "spain", "españa", "italy", "italia", "netherlands", "nederland"]
        let monthFirstNames = ["united states", "u.s.a.", "u.s."]
        if dayFirstNames.contains(where: { Finder(#"\b"# + NSRegularExpression.escapedPattern(for: $0) + #"\b"#).hit(low) }) {
            return true
        }
        if monthFirstNames.contains(where: { low.contains($0) }) {
            return false
        }
        return nil
    }
}

/// Pure visit/source-paper grouping helper for health episodes. UI lanes read these groups directly.
nonisolated enum HealthEpisodes {
    struct Episode: Identifiable, Equatable, Sendable {
        var id: Int { sourceId }
        let sourceId: Int
        let title: String
        let paperKind: String
        let date: Day?
        let paper: FolderMail?
        let medicines: [FolderEntry]
        let careSteps: [FolderEntry]
        let safetyNets: [FolderEntry]
        let findings: [FolderEntry]
        let diagnoses: [FolderEntry]
        let referrals: [FolderEntry]
        let entries: [FolderEntry]
    }

    static func paperKindTitle(_ kind: String) -> String {
        switch kind.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() {
        case "er_report": HealthWords.episodeERReport
        case "discharge": HealthWords.episodeDischarge
        case "imaging": HealthWords.episodeImaging
        case "prescription": HealthWords.episodePrescription
        case "letter": HealthWords.episodeLetter
        case "lab": HealthWords.episodeLab
        default: ""
        }
    }

    private static func entryPaperKind(_ e: FolderEntry) -> String {
        switch e.kind {
        case .careStep, .safetyNet: HealthOrders.parseCareStep(e).paperKind
        case .finding: HealthOrders.parseFinding(e).paperKind
        default: ""
        }
    }

    private static func entryDate(_ e: FolderEntry) -> Day? {
        switch e.kind {
        case .diagnosis: FolderCheck.date(HealthRead.parseInfo(e).date)
        case .finding: FolderCheck.date(HealthOrders.parseFinding(e).date)
        case .careStep, .safetyNet: FolderCheck.date(HealthOrders.parseCareStep(e).date)
        case .medicine: FolderCheck.date(HealthOrders.parseInfo(e).written)
        default: nil
        }
    }

    /// Groups non-gone visit entries by source paper/mail ID. Longitudinal ongoing and as-needed medicines stay outside episodes.
    static func group(mails: [FolderMail], entries: [FolderEntry], zone: TimeZone = .current) -> [Episode] {
        let mailById = Dictionary(mails.map { ($0.id, $0) }) { a, _ in a }
        var order: [Int] = []
        var grouped: [Int: [FolderEntry]] = [:]
        for e in entries {
            guard !e.gone, !e.said, !e.added, e.mail > 0 else { continue }
            let eligible: Bool
            switch e.kind {
            case .medicine:
                let c = HealthOrders.effectiveCourse(HealthOrders.parseInfo(e))
                eligible = c == HealthOrders.courseShortTerm || c == HealthOrders.courseUnknown
            case .careStep, .safetyNet, .finding, .diagnosis:
                eligible = true
            case .person:
                eligible = e.label == "referral"
            default:
                eligible = false
            }
            guard eligible else { continue }
            if grouped[e.mail] == nil { order.append(e.mail) }
            grouped[e.mail, default: []].append(e)
        }
        return order.compactMap { sourceId in
            guard let list = grouped[sourceId] else { return nil }
            let paper = mailById[sourceId]
            let paperKind = list.lazy.map(entryPaperKind).first { !$0.isEmpty } ?? ""
            let date = list.lazy.compactMap(entryDate).first ?? paper.map { Day($0.at, zone) }
            let paperTitle = (paper?.title ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let kindTitle = paperKindTitle(paperKind)
            let subjectTitle = (paper?.subject ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let title = !paperTitle.isEmpty ? paperTitle : (!kindTitle.isEmpty ? kindTitle : subjectTitle)
            return Episode(
                sourceId: sourceId,
                title: title,
                paperKind: paperKind,
                date: date,
                paper: paper,
                medicines: list.filter { $0.kind == .medicine },
                careSteps: list.filter { $0.kind == .careStep },
                safetyNets: list.filter { $0.kind == .safetyNet },
                findings: list.filter { $0.kind == .finding },
                diagnoses: list.filter { $0.kind == .diagnosis },
                referrals: list.filter { $0.kind == .person && $0.label == "referral" },
                entries: list
            )
        }.sorted { a, b in
            let da = a.date?.iso ?? ""
            let db = b.date?.iso ?? ""
            if da != db { return da > db }
            return a.sourceId > b.sourceId
        }
    }
}
