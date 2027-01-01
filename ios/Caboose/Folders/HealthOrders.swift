import Foundation

/// A link between a medicine and a diagnosis entry, stored inside `MedicineInfo.links`.
nonisolated struct MedicineLink: Codable, Equatable, Hashable, Sendable {
    var diagnosis: Int
    /// "letter" or "person".
    var by: String
    /// YYYY-MM-DD.
    var day: String
}

/// Extra fields on a health medicine entry, stored as JSON in `FolderEntry.plan`.
nonisolated struct MedicineInfo: Codable, Equatable, Sendable {
    var perDay: Double?
    var asNeeded = false
    var pack: Int?
    var began = ""
    var left: Int?
    var counted = ""
    var needs: Int?
    /// "order" or "collect".
    var stage = "order"
    var ordered = ""
    var links: [MedicineLink] = []
    /// The earliest Order by this round has had, so a stopped closure never moves a reminder later.
    var earliest = ""
    /// Optional override for how this medicine is ordered: phone, form, app, mail, or in_person.
    var way = ""
    /// Who wrote the prescription it was read from, as printed.
    var prescriber = ""
    /// YYYY-MM-DD the paper it was read from was written.
    var written = ""
    /// Numbers whose two readings of a picture did not agree, by field (strength, per_day, pack): what was read. The field stays empty until the person fills it.
    var unsure: [String: String] = [:]
    /// Course lifecycle: ongoing, short_term, as_needed, unknown; empty for legacy pre-course entries.
    var course = ""
    /// Finite duration in whole days, when stated on the paper or entered by the person.
    var durationDays: Int?
    /// YYYY-MM-DD end date for a short course, when stated or entered.
    var endDate = ""
    /// Copied duration or course wording from the paper.
    var durationQuote = ""

    enum CodingKeys: String, CodingKey {
        case perDay = "per_day"
        case asNeeded = "as_needed"
        case pack
        case began
        case left
        case counted
        case needs
        case stage
        case ordered
        case links
        case earliest
        case way
        case prescriber
        case written
        case unsure
        case course
        case durationDays = "duration_days"
        case endDate = "end_date"
        case durationQuote = "duration_quote"
    }

    init() {}

    init(from decoder: any Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        if let d = try? c.decodeIfPresent(Double.self, forKey: .perDay) {
            perDay = d
        } else if let s = try? c.decodeIfPresent(String.self, forKey: .perDay), let d = Double(s.replacing(",", with: ".")) {
            perDay = d
        }
        asNeeded = (try? c.decodeIfPresent(Bool.self, forKey: .asNeeded)) ?? false
        pack = try? c.decodeIfPresent(Int.self, forKey: .pack)
        began = (try? c.decodeIfPresent(String.self, forKey: .began)) ?? ""
        left = try? c.decodeIfPresent(Int.self, forKey: .left)
        counted = (try? c.decodeIfPresent(String.self, forKey: .counted)) ?? ""
        needs = try? c.decodeIfPresent(Int.self, forKey: .needs)
        let st = (try? c.decodeIfPresent(String.self, forKey: .stage)) ?? ""
        stage = st.isEmpty ? "order" : st
        ordered = (try? c.decodeIfPresent(String.self, forKey: .ordered)) ?? ""
        links = (try? c.decodeIfPresent([MedicineLink].self, forKey: .links)) ?? []
        earliest = (try? c.decodeIfPresent(String.self, forKey: .earliest)) ?? ""
        way = (try? c.decodeIfPresent(String.self, forKey: .way)) ?? ""
        prescriber = (try? c.decodeIfPresent(String.self, forKey: .prescriber)) ?? ""
        written = (try? c.decodeIfPresent(String.self, forKey: .written)) ?? ""
        unsure = (try? c.decodeIfPresent([String: String].self, forKey: .unsure)) ?? [:]
        course = (try? c.decodeIfPresent(String.self, forKey: .course)) ?? ""
        if let n = try? c.decodeIfPresent(Int.self, forKey: .durationDays) {
            durationDays = n
        } else if let s = try? c.decodeIfPresent(String.self, forKey: .durationDays), let n = Int(s.trimmingCharacters(in: .whitespacesAndNewlines)) {
            durationDays = n
        }
        endDate = (try? c.decodeIfPresent(String.self, forKey: .endDate)) ?? ""
        durationQuote = (try? c.decodeIfPresent(String.self, forKey: .durationQuote)) ?? ""
    }
}

/// Extra fields on a health `care_step` or `safety_net` entry, stored as JSON in `FolderEntry.plan`.
nonisolated struct CareStepInfo: Codable, Equatable, Sendable {
    var kind = ""
    var due = ""
    var durationQuote = ""
    var date = ""
    var paperKind = ""

    enum CodingKeys: String, CodingKey {
        case kind, due, date
        case durationQuote = "duration_quote"
        case paperKind = "paper_kind"
    }

    init(kind: String = "", due: String = "", durationQuote: String = "", date: String = "", paperKind: String = "") {
        self.kind = kind
        self.due = due
        self.durationQuote = durationQuote
        self.date = date
        self.paperKind = paperKind
    }

    init(from decoder: any Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        kind = (try? c.decodeIfPresent(String.self, forKey: .kind)) ?? ""
        due = (try? c.decodeIfPresent(String.self, forKey: .due)) ?? ""
        durationQuote = (try? c.decodeIfPresent(String.self, forKey: .durationQuote)) ?? ""
        date = (try? c.decodeIfPresent(String.self, forKey: .date)) ?? ""
        paperKind = (try? c.decodeIfPresent(String.self, forKey: .paperKind)) ?? ""
    }
}

/// Extra fields on a health report `finding` entry, stored as JSON in `FolderEntry.plan`.
nonisolated struct FindingInfo: Codable, Equatable, Sendable {
    var side = ""
    var area = ""
    var date = ""
    var paperKind = ""

    enum CodingKeys: String, CodingKey {
        case side, area, date
        case paperKind = "paper_kind"
    }

    init(side: String = "", area: String = "", date: String = "", paperKind: String = "") {
        self.side = side
        self.area = area
        self.date = date
        self.paperKind = paperKind
    }

    init(from decoder: any Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        side = (try? c.decodeIfPresent(String.self, forKey: .side)) ?? ""
        area = (try? c.decodeIfPresent(String.self, forKey: .area)) ?? ""
        date = (try? c.decodeIfPresent(String.self, forKey: .date)) ?? ""
        paperKind = (try? c.decodeIfPresent(String.self, forKey: .paperKind)) ?? ""
    }
}

/// Phone, page and ordering metadata for the "Your practice" `person` entry, stored as JSON in `FolderEntry.plan`.
nonisolated struct PracticeInfo: Codable, Equatable, Sendable {
    var phone = ""
    var phoneFromPage = false
    var page = ""
    var site = ""
    var title = ""
    var ways: [String] = []
    var wayQuote = ""
    var mail = ""
    var checked: Int64 = 0
    var fault = ""
    var faultSince: Int64 = 0
    var minute = 0
    var etag = ""
    var modified = ""
    var app = ""
    var appName = ""
    var form = ""
    var hours = ""
    var insurance = ""
    /// The street address, as the person typed it or a found result gave it.
    var address = ""

    enum CodingKeys: String, CodingKey {
        case phone, page, site, title, ways, mail, checked, fault, minute, etag, modified, app, form, hours, insurance, address
        case phoneFromPage = "phone_from_page"
        case wayQuote = "way_quote"
        case faultSince = "fault_since"
        case appName = "app_name"
    }

    init() {}
    init(phone: String) { self.phone = phone }

    init(from decoder: any Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        phone = (try? c.decodeIfPresent(String.self, forKey: .phone)) ?? ""
        phoneFromPage = (try? c.decodeIfPresent(Bool.self, forKey: .phoneFromPage)) ?? false
        page = (try? c.decodeIfPresent(String.self, forKey: .page)) ?? ""
        site = (try? c.decodeIfPresent(String.self, forKey: .site)) ?? ""
        title = (try? c.decodeIfPresent(String.self, forKey: .title)) ?? ""
        ways = (try? c.decodeIfPresent([String].self, forKey: .ways)) ?? []
        wayQuote = (try? c.decodeIfPresent(String.self, forKey: .wayQuote)) ?? ""
        mail = (try? c.decodeIfPresent(String.self, forKey: .mail)) ?? ""
        if let v = try? c.decodeIfPresent(Int64.self, forKey: .checked) { checked = v } else if let v = try? c.decodeIfPresent(Double.self, forKey: .checked) { checked = Int64(v) }
        fault = (try? c.decodeIfPresent(String.self, forKey: .fault)) ?? ""
        if let v = try? c.decodeIfPresent(Int64.self, forKey: .faultSince) { faultSince = v } else if let v = try? c.decodeIfPresent(Double.self, forKey: .faultSince) { faultSince = Int64(v) }
        minute = (try? c.decodeIfPresent(Int.self, forKey: .minute)) ?? 0
        etag = (try? c.decodeIfPresent(String.self, forKey: .etag)) ?? ""
        modified = (try? c.decodeIfPresent(String.self, forKey: .modified)) ?? ""
        app = (try? c.decodeIfPresent(String.self, forKey: .app)) ?? ""
        appName = (try? c.decodeIfPresent(String.self, forKey: .appName)) ?? ""
        form = (try? c.decodeIfPresent(String.self, forKey: .form)) ?? ""
        hours = (try? c.decodeIfPresent(String.self, forKey: .hours)) ?? ""
        insurance = (try? c.decodeIfPresent(String.self, forKey: .insurance)) ?? ""
        address = (try? c.decodeIfPresent(String.self, forKey: .address)) ?? ""
    }
}

/// One notice read from the practice's page. `kind` is closed, away or offer.
nonisolated struct NoticeInfo: Codable, Equatable, Sendable {
    var kind = ""
    var from = ""
    var to = ""
    var doctor = ""
    var seen = ""
}

/// The region used for health order wording, E-Rezept hints, and call cards.
nonisolated enum HealthRegion {
    static var current: String {
        #if DEBUG
        let env = ProcessInfo.processInfo.environment
        if let r = env["CABOOSE_SEED_REGION"]?.trimmingCharacters(in: .whitespacesAndNewlines), !r.isEmpty {
            return r.uppercased()
        }
        if env["CABOOSE_SEED_HEALTH"] != nil {
            return "DE"
        }
        #endif
        return Locale.current.region?.identifier.uppercased() ?? ""
    }
}

/// Pure repeat-order math, wording, sorting, and accessibility text for health medicines.
nonisolated enum HealthOrders {
    static let courseOngoing = "ongoing"
    static let courseShortTerm = "short_term"
    static let courseAsNeeded = "as_needed"
    static let courseUnknown = "unknown"
    static let defaultNeeds = 5
    private static let shortWeekdays = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]
    private static let longWeekdays = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"]
    private static let shortMonths = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"]
    private static let longMonths = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"]

    /// Resolves a medicine's course lifecycle. Empty (legacy pre-course record) stays empty unless finite duration or as-needed is set.
    static func effectiveCourse(_ info: MedicineInfo) -> String {
        if info.asNeeded { return courseAsNeeded }
        switch info.course.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() {
        case courseAsNeeded: return courseAsNeeded
        case courseShortTerm: return courseShortTerm
        case courseUnknown: return courseUnknown
        case courseOngoing: return courseOngoing
        default:
            if !info.endDate.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || (info.durationDays ?? 0) > 0 {
                return courseShortTerm
            }
            return ""
        }
    }

    /// True only when a medicine may produce repeat-order math, reminders, or pack-size order prompts.
    static func repeats(_ info: MedicineInfo) -> Bool {
        let c = effectiveCourse(info)
        return c == courseOngoing || c.isEmpty
    }

    struct OrderPlan: Equatable, Sendable {
        var runsOut: Day?
        var orderBy: Day?
        var early: Day?
        var ready: Day?
        var turnTitle: String?
        var turnDue: Day?
        var line: String?
    }

    struct OrderWords: Equatable, Sendable {
        var lines: [String]
        var card: String?
    }

    struct OrderMainAction: Equatable, Sendable {
        var way: String
        var button: String?
        var note: String?
    }

    struct OrderMailDraft: Equatable, Sendable {
        var to: String
        var subject: String
        var body: String
    }

    /// Resolves how a medicine is ordered: medicine override, else first practice way, else phone. Mail without an address falls back to phone.
    static func effectiveWay(medicineWay: String, practice: PracticeInfo) -> String {
        let allowed: Set<String> = ["phone", "form", "app", "mail", "in_person"]
        let med = medicineWay.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let chosen: String
        if allowed.contains(med) {
            chosen = med
        } else if let first = practice.ways.map({ $0.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() }).first(where: { allowed.contains($0) }) {
            chosen = first
        } else {
            chosen = "phone"
        }
        return chosen == "mail" && practice.mail.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "phone" : chosen
    }

    private static func displayUrl(_ url: String) -> String {
        var s = url.trimmingCharacters(in: .whitespacesAndNewlines)
        if s.hasPrefix("https://") { s = String(s.dropFirst(8)) }
        else if s.hasPrefix("http://") { s = String(s.dropFirst(7)) }
        while s.hasSuffix("/") { s.removeLast() }
        return s
    }

    /// Computes the main button label and helper note for Order now by way and device capabilities.
    static func orderMainAction(
        way: String,
        practice: PracticeInfo,
        hasMailbox: Bool,
        canDial: Bool,
        appInstalled: Bool,
        isAndroid: Bool
    ) -> OrderMainAction {
        switch way {
        case "form":
            let form = practice.form.trimmingCharacters(in: .whitespacesAndNewlines)
            let url = form.isEmpty ? practice.page.trimmingCharacters(in: .whitespacesAndNewlines) : form
            return url.isEmpty ? OrderMainAction(way: "form", button: nil, note: nil) : OrderMainAction(way: "form", button: HealthWords.openTheForm, note: displayUrl(url))
        case "app":
            if isAndroid, appInstalled, !practice.appName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                return OrderMainAction(way: "app", button: HealthWords.openApp(practice.appName), note: nil)
            }
            return OrderMainAction(way: "app", button: nil, note: HealthWords.openPracticeAppLine)
        case "mail":
            let addr = practice.mail.trimmingCharacters(in: .whitespacesAndNewlines)
            if addr.isEmpty {
                let phone = practice.phone.trimmingCharacters(in: .whitespacesAndNewlines)
                return OrderMainAction(way: "phone", button: (canDial && !phone.isEmpty) ? HealthWords.callThePractice : nil, note: (!canDial && !phone.isEmpty) ? phone : nil)
            }
            return OrderMainAction(way: "mail", button: hasMailbox ? HealthWords.writeToPractice : nil, note: addr)
        case "in_person":
            let hours = practice.hours.trimmingCharacters(in: .whitespacesAndNewlines)
            let quote = practice.wayQuote.trimmingCharacters(in: .whitespacesAndNewlines)
            let note = hours.isEmpty ? (quote.isEmpty ? nil : quote) : hours
            return OrderMainAction(way: "in_person", button: nil, note: note)
        default:
            let phone = practice.phone.trimmingCharacters(in: .whitespacesAndNewlines)
            if !phone.isEmpty && canDial { return OrderMainAction(way: "phone", button: HealthWords.callThePractice, note: nil) }
            return OrderMainAction(way: "phone", button: nil, note: phone.isEmpty ? nil : phone)
        }
    }

    /// Draft payload for ordering by mail: no name or date of birth is held or sent.
    static func mailDraft(to: String, lines: [String]) -> OrderMailDraft {
        OrderMailDraft(
            to: to.trimmingCharacters(in: .whitespacesAndNewlines),
            subject: HealthWords.repeatPrescription,
            body: lines.joined(separator: "\n\n")
        )
    }

    static func parseInfo(_ e: FolderEntry) -> MedicineInfo {
        guard let raw = e.plan, raw.trimmingCharacters(in: .whitespacesAndNewlines).hasPrefix("{"),
              let data = raw.data(using: .utf8),
              let info = try? JSONDecoder().decode(MedicineInfo.self, from: data) else {
            return MedicineInfo()
        }
        return info
    }

    static func encode(_ info: MedicineInfo) -> String {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        guard let data = try? encoder.encode(info) else { return "{}" }
        return String(decoding: data, as: UTF8.self)
    }

    static func parseCareStep(_ e: FolderEntry) -> CareStepInfo {
        guard let raw = e.plan, raw.trimmingCharacters(in: .whitespacesAndNewlines).hasPrefix("{"),
              let data = raw.data(using: .utf8),
              let info = try? JSONDecoder().decode(CareStepInfo.self, from: data) else {
            return CareStepInfo()
        }
        return info
    }

    static func encodeCareStep(_ info: CareStepInfo) -> String {
        if info == CareStepInfo() { return "" }
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        guard let data = try? encoder.encode(info) else { return "{}" }
        return String(decoding: data, as: UTF8.self)
    }

    static func parseFinding(_ e: FolderEntry) -> FindingInfo {
        guard let raw = e.plan, raw.trimmingCharacters(in: .whitespacesAndNewlines).hasPrefix("{"),
              let data = raw.data(using: .utf8),
              let info = try? JSONDecoder().decode(FindingInfo.self, from: data) else {
            return FindingInfo()
        }
        return info
    }

    static func encodeFinding(_ info: FindingInfo) -> String {
        if info == FindingInfo() { return "" }
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        guard let data = try? encoder.encode(info) else { return "{}" }
        return String(decoding: data, as: UTF8.self)
    }

    static func practice(in entries: [FolderEntry]) -> (entry: FolderEntry, phone: String)? {
        guard let e = entries.last(where: { $0.kind == .person && $0.label == "practice" && $0.sure && !$0.gone }) else {
            return nil
        }
        let info = parsePractice(e)
        return (e, info.phone.trimmingCharacters(in: .whitespacesAndNewlines))
    }

    static func parsePractice(_ e: FolderEntry) -> PracticeInfo {
        guard let raw = e.plan, raw.trimmingCharacters(in: .whitespacesAndNewlines).hasPrefix("{"),
              let data = raw.data(using: .utf8),
              let info = try? JSONDecoder().decode(PracticeInfo.self, from: data) else { return PracticeInfo() }
        return info
    }

    static func encodePractice(_ info: PracticeInfo) -> String {
        if info == PracticeInfo() { return "" }
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        guard let data = try? encoder.encode(info) else { return "{}" }
        return String(decoding: data, as: UTF8.self)
    }

    static func parseNotice(_ e: FolderEntry) -> NoticeInfo {
        guard let raw = e.plan, raw.trimmingCharacters(in: .whitespacesAndNewlines).hasPrefix("{"),
              let data = raw.data(using: .utf8),
              let info = try? JSONDecoder().decode(NoticeInfo.self, from: data) else { return NoticeInfo() }
        return info
    }

    static func encodeNotice(_ info: NoticeInfo) -> String {
        if info == NoticeInfo() { return "" }
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        guard let data = try? encoder.encode(info) else { return "{}" }
        return String(decoding: data, as: UTF8.self)
    }

    struct Closed: Equatable, Sendable {
        let from: Day, to: Day, words: String
    }

    /// The kept closed notices of a health folder as date ranges.
    static func closed(_ entries: [FolderEntry]) -> [Closed] {
        entries.filter { $0.kind == .notice && $0.sure && !$0.gone }.compactMap { e in
            let i = parseNotice(e)
            guard i.kind == "closed", let from = Day(i.from), let to = Day(i.to), from <= to else { return nil }
            return Closed(from: from, to: to, words: e.value)
        }
    }

    private static func closedDays(_ closed: [Closed]) -> Set<Day> {
        var out = Set<Day>()
        for c in closed { var d = c.from; while d <= c.to { out.insert(d); d = d.plus(days: 1) } }
        return out
    }

    private static func working(_ d: Day, _ region: String, _ closed: Set<Day>) -> Bool {
        d.weekday <= 5 && !Holidays.isHoliday(region, d) && !closed.contains(d)
    }

    /// Steps back `count` working days. If the resulting day is not a working day, steps back to one.
    static func stepBackWorking(_ from: Day, _ count: Int, region: String = "", closed: [Closed] = []) -> Day {
        let c = closedDays(closed)
        var d = from, remaining = max(0, count)
        while remaining > 0 {
            d = d.plus(days: -1)
            if working(d, region, c) { remaining -= 1 }
        }
        while !working(d, region, c) { d = d.plus(days: -1) }
        return d
    }

    /// Steps forward `count` working days.
    static func stepForwardWorking(_ from: Day, _ count: Int, region: String = "", closed: [Closed] = []) -> Day {
        let c = closedDays(closed)
        var d = from, remaining = max(0, count)
        while remaining > 0 {
            d = d.plus(days: 1)
            if working(d, region, c) { remaining -= 1 }
        }
        return d
    }

    /// The day the current pack or pill count runs out, or nil when not an ongoing repeat.
    static func runsOut(_ info: MedicineInfo) -> Day? {
        guard repeats(info), let perDay = info.perDay, perDay > 0 else { return nil }
        let start: Day
        let units: Int
        if let countDay = Day(info.counted), let left = info.left, left > 0 {
            start = countDay
            units = left
        } else if let beganDay = Day(info.began), let pack = info.pack, pack > 0 {
            start = beganDay
            units = pack
        } else {
            return nil
        }
        let days = Int(floor(Double(units) / perDay + 1e-9))
        guard days > 0 else { return nil }
        return start.plus(days: days - 1)
    }

    /// A trip that is still to come, by its first and last day.
    struct Away: Equatable, Sendable { let first: Day, last: Day }

    /// The order day that the first of `trips` asks for: so early that the new pack is there the day before leaving, when the pack does not last
    /// until two days after the trip or its `usual` order day falls on it. Nil when no trip moves it. Never stored, so it moves back with the trip.
    private static func beforeTrip(_ out: Day, _ usual: Day, _ needs: Int, _ region: String, _ closed: [Closed], _ trips: [Away]) -> (trip: Away, by: Day)? {
        let all = trips.sorted { $0.first < $1.first }.filter { out < $0.last.plus(days: Packing.extra) || usual >= $0.first && usual <= $0.last }
            .map { ($0, stepBackWorking($0.first.plus(days: -1), needs, region: region, closed: closed)) }
        return all.min { $0.1 < $1.1 }.flatMap { $0.1 < usual ? (trip: $0.0, by: $0.1) : nil }
    }

    static func plan(name: String, info: MedicineInfo, region: String, closed: [Closed] = [], patient: String = "", trips: [Away] = []) -> OrderPlan {
        guard repeats(info) else {
            return OrderPlan(runsOut: nil, orderBy: nil, early: nil, ready: nil, turnTitle: nil, turnDue: nil, line: nil)
        }
        let needs = info.needs ?? defaultNeeds
        let runs = runsOut(info)
        if info.stage == "collect" {
            let ready = Day(info.ordered).map { stepForwardWorking($0, needs, region: region) }
            guard let ready else {
                return OrderPlan(runsOut: runs, orderBy: nil, early: nil, ready: nil, turnTitle: nil, turnDue: nil, line: nil)
            }
            if region.uppercased() == "DE" {
                return OrderPlan(runsOut: runs, orderBy: nil, early: nil, ready: ready, turnTitle: HealthWords.redeemAction(name, patient: patient), turnDue: ready, line: HealthWords.redeemLineDE)
            }
            return OrderPlan(runsOut: runs, orderBy: nil, early: nil, ready: ready, turnTitle: HealthWords.collectAction(name, patient: patient), turnDue: ready, line: nil)
        }
        guard let runs else {
            return OrderPlan(runsOut: nil, orderBy: nil, early: nil, ready: nil, turnTitle: nil, turnDue: nil, line: nil)
        }
        let computed = stepBackWorking(runs, needs, region: region, closed: closed)
        let earliest = Day(info.earliest)
        let usual = [computed, earliest].compactMap { $0 }.min()!, trip = beforeTrip(runs, usual, needs, region, closed, trips), by = trip?.by ?? usual
        let line = trip.map { "Your trip starts on \(shortDay($0.trip.first)). Without it the day would be \(shortDay(usual))." }
        let early = stepBackWorking(by, 3, region: region, closed: closed)
        return OrderPlan(runsOut: runs, orderBy: by, early: early, ready: nil, turnTitle: HealthWords.orderAction(name, patient: patient), turnDue: by, line: line)
    }

    /// Marks a medicine as ordered on `day`.
    static func ordered(_ info: MedicineInfo, on day: Day) -> MedicineInfo {
        var next = info
        next.stage = "collect"
        next.ordered = day.iso
        next.earliest = ""
        return next
    }

    /// Marks a medicine as collected on `day`: starts the next pack, clears the pill count, and returns to stage "order".
    static func collected(_ info: MedicineInfo, on day: Day) -> MedicineInfo {
        var next = info
        next.began = day.iso
        next.left = nil
        next.counted = ""
        next.stage = "order"
        next.ordered = ""
        next.earliest = ""
        return next
    }

    /// Lines for the Order now sheet, and the optional quarterly card line in Germany.
    static func words(region: String, name: String, strength: String, pack: Int?, orderedThisQuarter: Bool) -> OrderWords {
        let med = [name.trimmingCharacters(in: .whitespaces), strength.trimmingCharacters(in: .whitespaces)]
            .filter { !$0.isEmpty }
            .joined(separator: " ")
        let en = pack.map { "I would like a repeat prescription for \(med), pack of \($0)." }
            ?? "I would like a repeat prescription for \(med)."
        if region.uppercased() == "DE" {
            let de = pack.map { "Ich hätte gern ein Folgerezept für \(med), Packung mit \($0) Stück." }
                ?? "Ich hätte gern ein Folgerezept für \(med)."
            return OrderWords(lines: [de, en], card: orderedThisQuarter ? nil : HealthWords.cardLineDE)
        }
        return OrderWords(lines: [en], card: nil)
    }

    static func sameQuarter(_ a: Day, _ b: Day) -> Bool {
        a.year == b.year && (a.month - 1) / 3 == (b.month - 1) / 3
    }

    static func orderedThisQuarter(entries: [FolderEntry], told: FolderTold, today: Day) -> Bool {
        if let d = Day(told.healthOrdered), sameQuarter(d, today) { return true }
        return entries.contains { e in
            guard e.kind == .medicine, !e.gone else { return false }
            let info = parseInfo(e)
            return Day(info.ordered).map { sameQuarter($0, today) } ?? false
        }
    }

    static func shortDay(_ d: Day) -> String {
        "\(shortWeekdays[d.weekday - 1]) \(d.day) \(shortMonths[d.month - 1])"
    }

    static func dayMonth(_ d: Day) -> String {
        "\(d.day) \(shortMonths[d.month - 1])"
    }

    static func weekdayName(_ d: Day) -> String {
        longWeekdays[d.weekday - 1]
    }

    static func formatDose(_ perDay: Double) -> String {
        if perDay == floor(perDay) {
            return "\(Int(perDay)) a day"
        }
        let s = String(format: "%.2f", perDay).replacingOccurrences(of: #"\.?0+$"#, with: "", options: .regularExpression)
        return "\(s) a day"
    }

    static func spokenUnit(_ strength: String) -> String {
        var out = strength
        let replacements: [(String, String)] = [
            (#"\bmcg\b"#, "micrograms"),
            (#"\bmg\b"#, "milligrams"),
            (#"\bml\b"#, "millilitres"),
            (#"\bg\b"#, "grams"),
        ]
        for (pattern, word) in replacements {
            out = out.replacingOccurrences(of: pattern, with: word, options: [.regularExpression, .caseInsensitive])
        }
        return out
    }

    static func spokenDose(_ perDay: Double) -> String {
        switch perDay {
        case 0.5: "half a day"
        case 1: "one a day"
        case 2: "two a day"
        case 3: "three a day"
        case 4: "four a day"
        default: formatDose(perDay)
        }
    }

    private static func shortCourseDetail(_ info: MedicineInfo, spoken: Bool) -> String {
        if let end = Day(info.endDate) {
            let dayText = spoken ? "\(end.weekdayNameLong) \(end.day) \(longMonths[end.month - 1])" : shortDay(end)
            return "\(HealthWords.shortCourse), ends \(dayText)"
        }
        if let days = info.durationDays, days > 0 {
            return "\(HealthWords.shortCourse), \(days) \(days == 1 ? "day" : "days")"
        }
        return HealthWords.shortCourse
    }

    static func spokenRow(name: String, strength: String, info: MedicineInfo, plan: OrderPlan, region: String) -> String {
        let head = [name, spokenUnit(strength)].filter { !$0.isEmpty }.joined(separator: " ")
        let course = effectiveCourse(info)
        if course == courseAsNeeded {
            return "\(head). \(HealthWords.asNeeded)."
        }
        if course == courseShortTerm {
            let dosePart = info.perDay.map { ", \(spokenDose($0))" } ?? ""
            return "\(head)\(dosePart). \(shortCourseDetail(info, spoken: true))."
        }
        if course == courseUnknown {
            let dosePart = info.perDay.map { ", \(spokenDose($0))" } ?? ""
            return "\(head)\(dosePart). \(HealthWords.courseNotConfirmed)."
        }
        let dosePart = info.perDay.map { ", \(spokenDose($0))" } ?? ""
        if info.stage == "collect", let ready = plan.ready {
            let verb = region.uppercased() == "DE" ? "Pick up" : "Collect"
            return "\(head)\(dosePart). \(verb) by \(ready.weekdayNameLong) \(ready.day) \(longMonths[ready.month - 1])."
        }
        if let orderBy = plan.orderBy {
            return "\(head)\(dosePart). Order by \(orderBy.weekdayNameLong) \(orderBy.day) \(longMonths[orderBy.month - 1])."
        }
        let missing = info.perDay == nil ? HealthWords.addPerDay : HealthWords.addPackSize
        return "\(head). \(missing)."
    }

    static func closureThatMoved(info: MedicineInfo, plan: OrderPlan, region: String, closed: [Closed]) -> Closed? {
        guard info.stage != "collect", plan.line == nil, !closed.isEmpty, let out = runsOut(info), let by = plan.orderBy else { return nil }
        let needs = info.needs ?? defaultNeeds
        let without = stepBackWorking(out, needs, region: region)
        if by >= without { return nil }
        return closed.first { $0.from <= without && $0.to >= by } ?? closed.first
    }

    static func rowSubtitle(info: MedicineInfo, plan: OrderPlan, region: String, closed: [Closed] = []) -> String {
        let course = effectiveCourse(info)
        if course == courseAsNeeded { return HealthWords.asNeeded }
        if course == courseShortTerm {
            let detail = shortCourseDetail(info, spoken: false)
            if let perDay = info.perDay, perDay > 0 { return "\(formatDose(perDay)). \(detail)" }
            return detail
        }
        if course == courseUnknown {
            if let perDay = info.perDay, perDay > 0 { return "\(formatDose(perDay)). \(HealthWords.courseNotConfirmed)" }
            return HealthWords.courseNotConfirmed
        }
        guard let perDay = info.perDay, perDay > 0 else { return HealthWords.addPerDay }
        let dose = formatDose(perDay)
        if info.stage == "collect", let ready = plan.ready {
            let d = shortDay(ready)
            return region.uppercased() == "DE" ? "\(dose). \(HealthWords.pickUpByLine(d))" : "\(dose). \(HealthWords.collectByLine(d))"
        }
        guard let orderBy = plan.orderBy else { return HealthWords.addPackSize }
        let base = "\(dose). \(HealthWords.orderByLine(shortDay(orderBy)))"
        if let c = closureThatMoved(info: info, plan: plan, region: region, closed: closed) {
            return base + ", " + HealthWords.closureLine(c.from, c.to)
        }
        return base
    }

    /// Sort order: current with order/ready day ascending, then as-needed, then missing pack or dose.
    static func sorted(_ entries: [FolderEntry], region: String, closed: [Closed] = [], trips: [Away] = []) -> [FolderEntry] {
        entries.filter { $0.sure && !$0.gone }.sorted { a, b in
            let ia = parseInfo(a), ib = parseInfo(b)
            let pa = plan(name: a.value, info: ia, region: region, closed: closed, trips: trips)
            let pb = plan(name: b.value, info: ib, region: region, closed: closed, trips: trips)
            func rank(_ i: MedicineInfo, _ p: OrderPlan) -> (Int, String) {
                if let due = p.turnDue { return (0, due.iso) }
                if effectiveCourse(i) == courseAsNeeded { return (1, "") }
                return (2, "")
            }
            let ra = rank(ia, pa), rb = rank(ib, pb)
            if ra != rb { return ra < rb }
            return a.value.localizedCaseInsensitiveCompare(b.value) == .orderedAscending
        }
    }
}

private nonisolated extension Day {
    var weekdayNameLong: String { HealthOrders.weekdayName(self) }
}
