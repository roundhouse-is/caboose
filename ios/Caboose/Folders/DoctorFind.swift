import Foundation

/// Round 2d: finding a doctor, pure rules for queries, quoted facts, flags, cards, sorting and expiry.
nonisolated enum DoctorFind {
    struct ReviewInfo: Codable, Equatable, Sendable {
        var site = "", stars = "", of = ""
        var count = 0, recent = 0
    }

    struct ThemeInfo: Codable, Equatable, Sendable {
        var theme = ""
        var count = 0
        var quote = ""
    }

    struct DoctorPageInfo: Codable, Equatable, Sendable {
        var url = "", host = "", kind = "official", read = ""
        var ok = true
        var facts: [String: String] = [:]
        var lists: [String: [String]] = [:]
        var quotes: [String: String] = [:]
        var reviews: ReviewInfo? = nil
        var themes: [ThemeInfo] = []

        enum CodingKeys: String, CodingKey { case url, host, kind, read, ok, facts, lists, quotes, reviews, themes }

        init(url: String = "", host: String = "", kind: String = "official", read: String = "", ok: Bool = true,
             facts: [String: String] = [:], lists: [String: [String]] = [:], quotes: [String: String] = [:],
             reviews: ReviewInfo? = nil, themes: [ThemeInfo] = []) {
            self.url = url; self.host = host; self.kind = kind; self.read = read; self.ok = ok
            self.facts = facts; self.lists = lists; self.quotes = quotes; self.reviews = reviews; self.themes = themes
        }

        init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            url = (try? c.decodeIfPresent(String.self, forKey: .url)) ?? ""
            host = (try? c.decodeIfPresent(String.self, forKey: .host)) ?? ""
            kind = (try? c.decodeIfPresent(String.self, forKey: .kind)) ?? "official"
            read = (try? c.decodeIfPresent(String.self, forKey: .read)) ?? ""
            ok = (try? c.decodeIfPresent(Bool.self, forKey: .ok)) ?? true
            facts = (try? c.decodeIfPresent([String: String].self, forKey: .facts)) ?? [:]
            lists = (try? c.decodeIfPresent([String: [String]].self, forKey: .lists)) ?? [:]
            quotes = (try? c.decodeIfPresent([String: String].self, forKey: .quotes)) ?? [:]
            reviews = try? c.decodeIfPresent(ReviewInfo.self, forKey: .reviews)
            themes = (try? c.decodeIfPresent([ThemeInfo].self, forKey: .themes)) ?? []
        }
    }

    struct CandidateInfo: Codable, Equatable, Sendable {
        var name = "", kind = "", practice = "", address = ""
        var lat: Double? = nil, lon: Double? = nil
        var originLat: Double? = nil, originLon: Double? = nil
        var insurance = ""
        var soonestDays: Int? = nil
        var read = ""
        var registerUrl = ""
        var pages: [DoctorPageInfo] = []
        /// The kind key of the search that found it: gp, dentist and the others of Find a doctor.
        var searched = ""

        enum CodingKeys: String, CodingKey {
            case name, kind, practice, address, lat, lon, insurance, read, pages, searched
            case originLat = "origin_lat"
            case originLon = "origin_lon"
            case soonestDays = "soonest_days"
            case registerUrl = "register_url"
        }

        init() {}
        init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            name = (try? c.decodeIfPresent(String.self, forKey: .name)) ?? ""
            kind = (try? c.decodeIfPresent(String.self, forKey: .kind)) ?? ""
            practice = (try? c.decodeIfPresent(String.self, forKey: .practice)) ?? ""
            address = (try? c.decodeIfPresent(String.self, forKey: .address)) ?? ""
            lat = try? c.decodeIfPresent(Double.self, forKey: .lat)
            lon = try? c.decodeIfPresent(Double.self, forKey: .lon)
            originLat = try? c.decodeIfPresent(Double.self, forKey: .originLat)
            originLon = try? c.decodeIfPresent(Double.self, forKey: .originLon)
            insurance = (try? c.decodeIfPresent(String.self, forKey: .insurance)) ?? ""
            soonestDays = try? c.decodeIfPresent(Int.self, forKey: .soonestDays)
            read = (try? c.decodeIfPresent(String.self, forKey: .read)) ?? ""
            registerUrl = (try? c.decodeIfPresent(String.self, forKey: .registerUrl)) ?? ""
            pages = (try? c.decodeIfPresent([DoctorPageInfo].self, forKey: .pages)) ?? []
            searched = (try? c.decodeIfPresent(String.self, forKey: .searched)) ?? ""
        }
    }

    struct Flag: Equatable, Sendable { let title: String, detail: String }

    struct CardRows: Equatable, Sendable {
        var who = "", register = "", distance = "", newPatients = "", insurance = "", languages = ""
        var booking = "", hours = ""
        var reviews: [String] = [], themes: [String] = [], flags: [Flag] = []
        var flagsLine: String? = nil
        var notKnown = ""
        var rowFlags: [String: Flag] = [:]
    }

    private static let deKinds: [String: String] = [
        "gp": "Hausarzt", "dermatologist": "Dermatologe", "eye_doctor": "Augenarzt", "dentist": "Zahnarzt",
        "gynaecologist": "Frauenarzt", "psychotherapist": "Psychotherapeut", "cardiologist": "Kardiologe",
        "orthopaedist": "Orthopaedist", "ent_doctor": "HNO-Arzt", "paediatrician": "Kinderarzt",
    ]
    private static let enKinds: [String: String] = [
        "gp": "GP", "dermatologist": "dermatologist", "eye_doctor": "eye doctor", "dentist": "dentist",
        "gynaecologist": "gynaecologist", "psychotherapist": "psychotherapist", "cardiologist": "cardiologist",
        "orthopaedist": "orthopaedist", "ent_doctor": "ENT doctor", "paediatrician": "paediatrician",
    ]

    static func kindWord(_ region: String, _ kind: String, _ custom: String) -> String {
        let k = kind.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let own = custom.trimmingCharacters(in: .whitespacesAndNewlines)
        if k == "other" { return own }
        let map = region.trimmingCharacters(in: .whitespacesAndNewlines).uppercased() == "DE" ? deKinds : enKinds
        return map[k] ?? (own.isEmpty ? kind.trimmingCharacters(in: .whitespacesAndNewlines) : own)
    }

    static func queries(_ region: String, _ kind: String, _ town: String, _ language: String, _ custom: String) -> [String] {
        let t = town.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !t.isEmpty else { return [] }
        let k = kindWord(region, kind, custom)
        guard !k.isEmpty else { return [] }
        let lang = language.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "English" : language.trimmingCharacters(in: .whitespacesAndNewlines)
        if region.trimmingCharacters(in: .whitespacesAndNewlines).uppercased() == "DE" {
            return ["\(k) \(t) neue Patienten", "\(k) \(t) \(lang)", "116117 Arztsuche \(k) \(t)"]
        }
        return ["\(k) \(t) new patients", "\(k) \(t) \(lang)"]
    }

    private static func object(_ raw: String) -> JSON? {
        guard let a = raw.firstIndex(of: "{"), let b = raw.lastIndex(of: "}"), a < b else { return nil }
        return JSON.parse(String(raw[a...b]))
    }

    private static func s(_ j: JSON, _ k: String) -> String {
        (j[k]?.word ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func quoted(_ page: String, _ quotes: [String: String], _ field: String) -> String? {
        let q = (quotes[field] ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty, ResearchGround.quoteFound(page, q) else { return nil }
        return q
    }

    static func read(_ page: String, _ answer: String, _ url: String, _ readDay: String, kind: String = "official") -> DoctorPageInfo {
        let host = URL(string: url)?.host?.lowercased().replacingOccurrences(of: "www.", with: "", options: .anchored) ?? ""
        guard let o = object(answer) else { return DoctorPageInfo(url: url, host: host, kind: kind, read: readDay) }
        var quotes: [String: String] = [:]
        for f in o["quotes"]?.fields ?? [] { quotes[f.key] = (f.value.word ?? "").trimmingCharacters(in: .whitespacesAndNewlines) }
        var facts: [String: String] = [:]
        for field in ["name", "kind", "practice", "address", "new_patients", "phone", "mail", "hours", "open_now", "closed", "wait"] {
            let v = s(o, field)
            if !v.isEmpty, quoted(page, quotes, field) != nil { facts[field] = v }
        }
        var lists: [String: [String]] = [:]
        if quoted(page, quotes, "insurance") != nil {
            let allowed: Set<String> = ["public", "private", "self_pay"]
            var out: [String] = []
            for el in o["insurance"]?.items ?? [] {
                let v = (el.word ?? "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
                if allowed.contains(v), !out.contains(v) { out.append(v) }
            }
            if !out.isEmpty { lists["insurance"] = out }
        }
        if quoted(page, quotes, "languages") != nil {
            var out: [String] = []
            for el in o["languages"]?.items ?? [] {
                let v = (el.word ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                if !v.isEmpty, !out.contains(v) { out.append(v) }
            }
            if !out.isEmpty { lists["languages"] = out }
        }
        if quoted(page, quotes, "booking") != nil {
            let allowed: Set<String> = ["online", "phone", "form", "mail"]
            var out: [String] = []
            for el in o["booking"]?.items ?? [] {
                let v = (el.word ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                let first = v.split(whereSeparator: \.isWhitespace).first.map(String.init)?.lowercased() ?? ""
                if allowed.contains(first), !out.contains(v) { out.append(v) }
            }
            if !out.isEmpty { lists["booking"] = out }
        }
        var reviews: ReviewInfo? = nil
        if quoted(page, quotes, "reviews") != nil, let r = o["reviews"], r.fields != nil {
            let site = s(r, "site"), stars = s(r, "stars"), of = s(r, "of")
            let count = r["count"]?.count ?? 0, recent = r["recent"]?.count ?? 0
            if !site.isEmpty && count > 0 { reviews = ReviewInfo(site: site, stars: stars, of: of, count: count, recent: recent) }
        }
        let allowedThemes: Set<String> = ["waiting", "phone", "time", "friendliness", "language", "booking", "treatment"]
        var themes: [ThemeInfo] = []
        for el in o["themes"]?.items ?? [] {
            let theme = s(el, "theme").lowercased()
            guard let count = el["count"]?.count, allowedThemes.contains(theme), count >= 0 else { continue }
            let quote = s(el, "quote")
            guard !quote.isEmpty, ResearchGround.quoteFound(page, quote) else { continue }
            themes.append(ThemeInfo(theme: theme, count: count, quote: quote))
        }
        var keptQuotes: [String: String] = [:]
        for k in quotes.keys where facts[k] != nil || lists[k] != nil || k == "reviews" { keptQuotes[k] = quotes[k] }
        return DoctorPageInfo(url: url, host: host, kind: kind, read: readDay, ok: true, facts: facts, lists: lists, quotes: keptQuotes, reviews: reviews, themes: themes)
    }

    static func merge(_ info: CandidateInfo, _ page: DoctorPageInfo) -> CandidateInfo {
        var out = info
        if page.ok {
            if out.name.isEmpty { out.name = page.facts["name"] ?? "" }
            if out.kind.isEmpty { out.kind = page.facts["kind"] ?? "" }
            if out.practice.isEmpty { out.practice = page.facts["practice"] ?? "" }
            if out.address.isEmpty { out.address = page.facts["address"] ?? "" }
            if out.registerUrl.isEmpty, page.kind == "register" { out.registerUrl = page.url }
            if out.read.isEmpty { out.read = page.read }
            if page.kind == "register", !page.url.isEmpty { out.registerUrl = page.url }
        }
        out.pages.append(page)
        return out
    }

    static func decodeCandidate(_ text: String) -> CandidateInfo {
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard t.hasPrefix("{"), let d = t.data(using: .utf8) else { return CandidateInfo() }
        return (try? JSONDecoder().decode(CandidateInfo.self, from: d)) ?? CandidateInfo()
    }

    static func encodeCandidate(_ info: CandidateInfo) -> String {
        let e = JSONEncoder()
        e.outputFormatting = [.sortedKeys]
        return (try? e.encode(info)).map { String(decoding: $0, as: UTF8.self) } ?? ""
    }

    private static func priority(_ kind: String) -> Int {
        switch kind { case "official", "register": 0; case "booking", "press": 1; default: 2 }
    }

    private static func pagesFor(_ info: CandidateInfo, _ kinds: [String]) -> [DoctorPageInfo] {
        info.pages.filter { $0.ok && kinds.contains($0.kind) }.sorted { priority($0.kind) < priority($1.kind) }
    }

    private static func fact(_ info: CandidateInfo, _ field: String, _ kinds: [String] = []) -> (String, DoctorPageInfo)? {
        let ks = kinds.isEmpty ? ["official", "register", "booking", "press", "reviews", "people"] : kinds
        for p in pagesFor(info, ks) {
            let v = (p.facts[field] ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            if !v.isEmpty { return (v, p) }
        }
        return nil
    }

    private static func list(_ info: CandidateInfo, _ field: String, _ kinds: [String] = []) -> [String] {
        let ks = kinds.isEmpty ? ["official", "register", "booking", "press", "reviews", "people"] : kinds
        var out: [String] = []
        for p in pagesFor(info, ks) {
            for v in p.lists[field] ?? [] {
                let t = v.trimmingCharacters(in: .whitespacesAndNewlines)
                if !t.isEmpty, !out.contains(t) { out.append(t) }
            }
        }
        return out
    }

    private static func insuredValues(_ info: CandidateInfo) -> [String] {
        let primary = list(info, "insurance", ["official", "register"])
        return primary.isEmpty ? list(info, "insurance", ["booking"]) : primary
    }

    private static func cap(_ s: String) -> String {
        guard let f = s.first else { return s }
        return String(f).uppercased() + s.dropFirst()
    }

    private static func hostOf(_ p: DoctorPageInfo) -> String {
        if p.host.contains(".") { return p.host }
        let parsed = URL(string: p.url)?.host?.lowercased().replacingOccurrences(of: "www.", with: "", options: .anchored) ?? ""
        return parsed.isEmpty ? p.host : parsed
    }

    private static let excludedFlags: Set<String> = ["Closed or moving", "Not for your insurance", "No new patients"]

    /// True when the doctor cannot currently take this person for this search.
    static func isExcluded(_ info: CandidateInfo) -> Bool {
        flags(info).contains { excludedFlags.contains($0.title) }
    }

    static func flags(_ info: CandidateInfo) -> [Flag] {
        var out: [Flag] = []
        let npYes = pagesFor(info, ["official", "booking", "register"]).contains { ($0.facts["new_patients"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == "yes" }
        let npNoPage = pagesFor(info, ["official", "booking", "register"]).first { ($0.facts["new_patients"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == "no" }
        if let p = npNoPage { out.append(Flag(title: "No new patients", detail: "From \(hostOf(p))")) }
        let insured = insuredValues(info)
        let mine = info.insurance.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if !insured.isEmpty, !mine.isEmpty {
            let ok: Bool
            switch mine {
            case "public", "nhs": ok = insured.contains("public")
            case "private": ok = insured.contains("private")
            case "self_pay": ok = insured.contains("self_pay")
            default: ok = true
            }
            if !ok {
                let p = pagesFor(info, ["official", "register", "booking"]).first { !($0.lists["insurance"] ?? []).isEmpty }
                out.append(Flag(title: "Not for your insurance", detail: p.map { "From \(hostOf($0))" } ?? ""))
            }
        }
        if let (_, p) = fact(info, "closed", ["official", "press"]) { out.append(Flag(title: "Closed or moving", detail: "From \(hostOf(p))")) }
        for p in info.pages where p.ok {
            guard let r = p.reviews, r.recent >= 5 else { continue }
            let practical: Set<String> = ["waiting", "phone", "time", "friendliness", "language", "booking"]
            for t in p.themes where practical.contains(t.theme) && t.count > 0 && t.count * 3 >= r.recent {
                out.append(Flag(title: "Many recent complaints about \(t.theme)", detail: "\(t.count) of the \(r.recent) recent reviews on \(r.site)"))
            }
        }
        for field in ["name", "address", "kind"] {
            var vals = Set<String>()
            for p in pagesFor(info, ["official", "register", "booking", "press", "reviews", "people"]) {
                let v = (p.facts[field] ?? "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased().split(whereSeparator: \.isWhitespace).joined(separator: " ")
                if !v.isEmpty { vals.insert(v) }
            }
            if vals.count > 1 { out.append(Flag(title: "Identity unclear", detail: field)); break }
        }
        if !out.contains(where: { $0.title == "Identity unclear" }) {
            let publicClaim = pagesFor(info, ["official"]).contains { ($0.lists["insurance"] ?? []).contains { $0.lowercased() == "public" } }
            if publicClaim, info.registerUrl.isEmpty, !info.pages.contains(where: { $0.kind == "register" && $0.ok }) {
                out.append(Flag(title: "Identity unclear", detail: "No register entry"))
            }
        }
        if npYes, npNoPage != nil { out.append(Flag(title: "Sources disagree", detail: "New patients")) }
        var seen = Set<String>()
        return out.filter { seen.insert($0.title).inserted }
    }

    private static func formatDistance(_ m: Double) -> String {
        if m >= 1000 { return String(format: "%.1f km in a straight line", m / 1000) }
        let ten = (m / 10).rounded() * 10
        return "\(Int(ten)) m in a straight line"
    }

    private static func insuranceWords(_ vals: [String]) -> String {
        let order = ["public", "private", "self_pay"]
        let words = Array(Set(vals.map { $0.lowercased() })).sorted { (order.firstIndex(of: $0) ?? 99) < (order.firstIndex(of: $1) ?? 99) }.map {
            switch $0 { case "public": "public"; case "private": "private"; case "self_pay": "self-pay"; default: $0 }
        }
        switch words.count {
        case 0: return ""
        case 1: return cap(words[0])
        case 2: return cap("\(words[0]) and \(words[1])")
        default: return cap(words.dropLast().joined(separator: ", ") + " and " + words.last!)
        }
    }

    static func card(_ info: CandidateInfo, origin: Spot? = nil) -> CardRows {
        let who = [info.name, info.kind, info.practice, info.address].map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }.joined(separator: ", ")
        let register = !info.registerUrl.isEmpty || info.pages.contains { $0.kind == "register" && $0.ok } ? HealthWords.inRegister : ""
        let base: Spot? = origin ?? (info.originLat != nil && info.originLon != nil ? Spot(lat: info.originLat!, lon: info.originLon!) : nil)
        let distance: String
        if let b = base, let lat = info.lat, let lon = info.lon {
            distance = formatDistance(PlaceText.distance(b, Spot(lat: lat, lon: lon)))
        } else { distance = HealthWords.distanceUnknown }
        let newPatients: String
        if let got = fact(info, "new_patients", ["official", "register", "booking"]) {
            let v = got.0
            switch v.lowercased() {
            case "yes": newPatients = HealthWords.takesNew
            case "no": newPatients = HealthWords.noNew
            default: newPatients = v
            }
        } else { newPatients = HealthWords.newPatientsUnknown }
        let ins = insuranceWords(insuredValues(info))
        let insurance = ins.isEmpty ? HealthWords.notStated : ins
        let langs = list(info, "languages", ["official", "register", "booking"])
        let languages = langs.isEmpty ? HealthWords.notStated : langs.joined(separator: ", ")
        let hoursFact = fact(info, "hours", ["official", "register", "booking"])?.0.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let closedFact = fact(info, "closed", ["official", "press"])?.0.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let hours: String
        if !closedFact.isEmpty { hours = "Closed \(closedFact)" }
        else if !hoursFact.isEmpty { hours = HealthHours.display(hoursFact) }
        else { hours = HealthWords.hoursNotFound }
        let ways = list(info, "booking", ["official", "register", "booking"])
        let phoneFact = fact(info, "phone", ["official", "register", "booking"])?.0.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let booking: String
        if !ways.isEmpty {
            let mapped = ways.map { raw -> String in
                let l = raw.trimmingCharacters(in: .whitespacesAndNewlines)
                let w = l.split(whereSeparator: \.isWhitespace).first.map(String.init)?.lowercased() ?? ""
                switch w {
                case "online": return HealthWords.bookOnline.lowercased()
                case "form": return HealthWords.bookForm.lowercased()
                case "mail": return HealthWords.bookMail.lowercased()
                case "phone": return "phone"
                default: return l
                }
            }.joined(separator: ", ")
            booking = cap(mapped)
        } else if !phoneFact.isEmpty { booking = "Phone: \(phoneFact)" }
        else { booking = HealthWords.notStated }
        var reviewLines: [String] = [], themeLines: [String] = []
        for p in info.pages where p.ok {
            if let r = p.reviews {
                reviewLines.append("\(r.stars) of \(r.of) from \(r.count) reviews on \(r.site), \(r.recent) in the last 12 months")
                for t in p.themes where t.count > 0 { themeLines.append("\(cap(t.theme)): \(t.count) of the \(r.recent) recent reviews") }
            }
        }
        let reviews = reviewLines.isEmpty ? [HealthWords.noReviews] : reviewLines
        let allFlags = flags(info)
        let rowValues: [(String, String)] = [
            ("new_patients", newPatients),
            ("insurance", insurance),
            ("languages", languages),
            ("booking", booking),
            ("hours", hours),
        ]
        var rowFlags: [String: Flag] = [:]
        var remainingFlags: [Flag] = []
        for f in allFlags {
            if let hit = rowValues.first(where: { rowFlags[$0.0] == nil && $0.1.caseInsensitiveCompare(f.title) == .orderedSame }) {
                rowFlags[hit.0] = f
            } else {
                remainingFlags.append(f)
            }
        }
        let pagesRead = info.pages.filter(\.ok).count
        let flagsLine: String? = allFlags.isEmpty ? "Nothing found against it in \(pagesRead) \(pagesRead == 1 ? "page" : "pages") read" : nil
        return CardRows(who: who, register: register, distance: distance, newPatients: newPatients, insurance: insurance, languages: languages, booking: booking, hours: hours, reviews: reviews, themes: themeLines, flags: remainingFlags, flagsLine: flagsLine, notKnown: "", rowFlags: rowFlags)
    }

    private static func distanceTo(_ info: CandidateInfo, _ origin: Spot?) -> Double? {
        let base = origin ?? (info.originLat != nil && info.originLon != nil ? Spot(lat: info.originLat!, lon: info.originLon!) : nil)
        guard let b = base, let lat = info.lat, let lon = info.lon else { return nil }
        return PlaceText.distance(b, Spot(lat: lat, lon: lon))
    }

    static func sortNearest(_ list: [CandidateInfo], _ origin: Spot?) -> [CandidateInfo] {
        list.enumerated().sorted { a, b in
            let ea = isExcluded(a.element), eb = isExcluded(b.element)
            if ea != eb { return !ea }
            let da = distanceTo(a.element, origin) ?? Double.greatestFiniteMagnitude
            let db = distanceTo(b.element, origin) ?? Double.greatestFiniteMagnitude
            return da == db ? a.offset < b.offset : da < db
        }.map(\.element)
    }

    static func sortSoonest(_ list: [CandidateInfo]) -> [CandidateInfo] {
        list.enumerated().sorted { a, b in
            let ea = isExcluded(a.element), eb = isExcluded(b.element)
            if ea != eb { return !ea }
            let da = a.element.soonestDays ?? Int.max, db = b.element.soonestDays ?? Int.max
            return da == db ? a.offset < b.offset : da < db
        }.map(\.element)
    }

    static func expired(at: Date, now: Date, kept: Bool) -> Bool {
        !kept && now.timeIntervalSince(at) > 30 * 86_400
    }

    /// The found doctors as a list shows them: those not for the person and Your doctors left out, the rest in order and folded.
    struct Shown<T> { let rows: [T]; let fold: NotForMe.Fold; let hidden: [NotForMe.Place] }

    static func arrange<T>(_ items: [T], info: (T) -> CandidateInfo, notForMe: [NotForMe.Place], own: [NotForMe.Place], origin: Spot?, soonest: Bool, radiusKm: Double = NotForMe.radiusKm) -> Shown<T> {
        var hidden: [NotForMe.Place] = []
        let left = items.filter { t in
            let p = place(info(t))
            if NotForMe.find(p, own) != nil { return false }
            guard let n = NotForMe.find(p, notForMe) else { return true }
            if !hidden.contains(n) { hidden.append(n) }
            return false
        }
        let infos = left.map(info)
        let order = soonest ? sortSoonest(infos) : sortNearest(infos, origin)
        var used = Array(repeating: false, count: left.count)
        let rows: [T] = order.compactMap { o in
            guard let i = infos.indices.first(where: { !used[$0] && infos[$0] == o }) else { return nil }
            used[i] = true
            return left[i]
        }
        return Shown(rows: rows, fold: NotForMe.fold(rows.map { km(info($0), origin) }, radiusKm: radiusKm), hidden: hidden)
    }

    /// The doctor by identity, for Not for me and for matching Your doctors.
    static func place(_ info: CandidateInfo) -> NotForMe.Place {
        let site = pagesFor(info, ["official"]).first.map(hostOf) ?? ""
        let name = info.name.trimmingCharacters(in: .whitespacesAndNewlines)
        return NotForMe.Place(name: name.isEmpty ? info.practice.trimmingCharacters(in: .whitespacesAndNewlines) : name, address: info.address.trimmingCharacters(in: .whitespacesAndNewlines), host: site, phone: phone(info))
    }

    /// The official page of the doctor, for Your doctors.
    static func site(_ info: CandidateInfo) -> String { pagesFor(info, ["official"]).first?.url ?? "" }

    /// Kilometres from where the search was made, nil when not known.
    static func km(_ info: CandidateInfo, _ origin: Spot? = nil) -> Double? { distanceTo(info, origin).map { $0 / 1000 } }

    /// A folded row: the name, one line of distance and known facts, and the first red flag.
    struct Folded: Equatable, Sendable { let name: String, line: String, flag: String }

    static func folded(_ info: CandidateInfo, _ origin: Spot? = nil) -> Folded {
        let m = distanceTo(info, origin)
        var facts: [String] = []
        switch fact(info, "new_patients", ["official", "register", "booking"])?.0.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() {
        case "yes": facts.append(HealthWords.takesNew)
        case "no": facts.append(HealthWords.noNew)
        default: break
        }
        let open = openNow(info)
        if !open.isEmpty { facts.append(cap(open)) }
        if let d = info.soonestDays { facts.append(HealthWords.soonestIn(d)) }
        let flag = flags(info).first?.title ?? ""
        let name = info.name.trimmingCharacters(in: .whitespacesAndNewlines)
        return Folded(name: name.isEmpty ? info.practice.trimmingCharacters(in: .whitespacesAndNewlines) : name,
                      line: NotForMe.foldedLine(distance: m.map(NotForMe.km) ?? "", facts: facts, flag: flag), flag: flag)
    }

    /// The words of the fields an opened doctor has no fact for, in the card's order.
    static func missing(_ rows: CardRows) -> [String] {
        var out: [String] = []
        if rows.newPatients == HealthWords.newPatientsUnknown { out.append("new patients") }
        if rows.insurance == HealthWords.notStated { out.append("insurance") }
        if rows.languages == HealthWords.notStated { out.append("languages") }
        if rows.booking == HealthWords.notStated { out.append("how to book") }
        if rows.hours == HealthWords.hoursNotFound { out.append("hours") }
        return out
    }

    /// The quiet line under an opened doctor's facts.
    static func notFound(_ info: CandidateInfo, _ rows: CardRows) -> String {
        NotForMe.notFoundLine(missing: missing(rows), pages: info.pages.filter(\.ok).count, flagged: !rows.flags.isEmpty || !rows.rowFlags.isEmpty,
                              read: Day(info.read).map { Moment($0, 720).date(.current) })
    }

    /// The opened doctor's kind line: "Family doctor, in the 116117 register".
    static func kindLine(_ info: CandidateInfo, _ rows: CardRows) -> String {
        let k = info.kind.trimmingCharacters(in: .whitespacesAndNewlines)
        let kind = k.isEmpty ? HealthWords.kindLabel(info.searched) : k
        let reg = rows.register.isEmpty ? "" : "in the 116117 register"
        return [cap(kind), reg].filter { !$0.isEmpty }.joined(separator: ", ")
    }

    static func phone(_ info: CandidateInfo) -> String {
        fact(info, "phone", ["official", "register", "booking"])?.0.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
    }

    static func mail(_ info: CandidateInfo) -> String {
        fact(info, "mail", ["official", "register", "booking"])?.0.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
    }

    static func hours(_ info: CandidateInfo) -> String {
        HealthHours.display(fact(info, "hours", ["official", "register", "booking"])?.0.trimmingCharacters(in: .whitespacesAndNewlines) ?? "")
    }

    static func openNow(_ info: CandidateInfo) -> String {
        fact(info, "open_now", ["official", "register", "booking"])?.0.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
    }

    static func bookingEntries(_ info: CandidateInfo) -> [String] {
        list(info, "booking", ["official", "register", "booking"])
    }

    static func bookingUrl(_ info: CandidateInfo, _ way: String) -> String? {
        let prefix = way.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard let raw = bookingEntries(info).first(where: {
            $0.trimmingCharacters(in: .whitespacesAndNewlines).split(whereSeparator: \.isWhitespace).first.map(String.init)?.lowercased() == prefix
        }) else { return nil }
        let url = raw.trimmingCharacters(in: .whitespacesAndNewlines).split(whereSeparator: \.isWhitespace).dropFirst().first.map(String.init) ?? ""
        return url.hasPrefix("http://") || url.hasPrefix("https://") ? url : nil
    }

    static func bookingWays(_ info: CandidateInfo) -> [String] {
        let found = Set(bookingEntries(info).compactMap {
            $0.trimmingCharacters(in: .whitespacesAndNewlines).split(whereSeparator: \.isWhitespace).first.map(String.init)?.lowercased()
        })
        return ["online", "phone", "form", "mail"].filter { found.contains($0) }
    }
}
