import Foundation

/// What a person entry keeps in its plan: a role, phone, place or referral code. Empty fields are left out.
nonisolated struct PersonInfo: Codable, Equatable, Sendable {
    var role = ""
    var phone = ""
    var place = ""
    var code = ""

    func encoded() -> String {
        if self == PersonInfo() { return "" }
        var parts: [String] = []
        func add(_ k: String, _ v: String) { if !v.isEmpty { parts.append("\"\(k)\":\(JSON.string(v).encoded)") } }
        add("role", role); add("phone", phone); add("place", place); add("code", code)
        return "{" + parts.joined(separator: ",") + "}"
    }

    enum CodingKeys: String, CodingKey { case role, phone, place, code }

    init(role: String = "", phone: String = "", place: String = "", code: String = "") {
        self.role = role; self.phone = phone; self.place = place; self.code = code
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        role = (try? c.decodeIfPresent(String.self, forKey: .role)) ?? ""
        phone = (try? c.decodeIfPresent(String.self, forKey: .phone)) ?? ""
        place = (try? c.decodeIfPresent(String.self, forKey: .place)) ?? ""
        code = (try? c.decodeIfPresent(String.self, forKey: .code)) ?? ""
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        if !role.isEmpty { try c.encode(role, forKey: .role) }
        if !phone.isEmpty { try c.encode(phone, forKey: .phone) }
        if !place.isEmpty { try c.encode(place, forKey: .place) }
        if !code.isEmpty { try c.encode(code, forKey: .code) }
    }
}

/// Round 2d: People roles and away notices. Pure.
nonisolated enum HealthPeople {
    static func parse(_ e: FolderEntry) -> PersonInfo {
        guard let raw = e.plan, raw.trimmingCharacters(in: .whitespacesAndNewlines).hasPrefix("{"),
              let data = raw.data(using: .utf8),
              let info = try? JSONDecoder().decode(PersonInfo.self, from: data) else { return PersonInfo() }
        return info
    }

    static func encode(_ info: PersonInfo) -> String { info.encoded() }

    static func roleLabel(_ role: String) -> String {
        switch role.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() {
        case "gp": HealthWords.roleGP
        case "preferred": HealthWords.rolePreferred
        case "pharmacy": HealthWords.rolePharmacy
        default: ""
        }
    }

    private static func flat(_ s: String) -> String {
        let letters = s.lowercased().map { $0.isLetter || $0.isNumber ? String($0) : " " }.joined()
        return letters.split(whereSeparator: \.isWhitespace).joined(separator: " ")
    }

    private static func sameName(_ a: String, _ b: String) -> Bool {
        let x = flat(a), y = flat(b)
        if x.isEmpty || y.isEmpty { return false }
        return x == y || x.contains(y) || y.contains(x)
    }

    /// "Away 4 to 15 Jan", for a preferred doctor a kept away notice names in its quote.
    static func awayLine(_ person: FolderEntry, notices: [FolderEntry], zone: TimeZone = .current) -> String? {
        let info = parse(person)
        guard info.role.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == "preferred" else { return nil }
        let name = person.value.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !name.isEmpty else { return nil }
        for n in notices where n.kind == .notice && !n.gone && n.sure {
            let ni = HealthOrders.parseNotice(n)
            guard ni.kind == "away", !ni.doctor.isEmpty else { continue }
            guard sameName(name, ni.doctor), sameName(n.quote, ni.doctor) else { continue }
            guard let from = Day(ni.from), let to = Day(ni.to) else { continue }
            let dayFmt = DateFormatter()
            dayFmt.locale = Locale(identifier: "en_US_POSIX")
            dayFmt.dateFormat = "d MMM"
            let fromDate = Moment(from, 720).date(zone), toDate = Moment(to, 720).date(zone)
            let range: String
            if from.year == to.year && from.month == to.month {
                range = "\(from.day) to \(dayFmt.string(from: toDate))"
            } else if from.year == to.year {
                range = "\(dayFmt.string(from: fromDate)) to \(dayFmt.string(from: toDate))"
            } else {
                dayFmt.dateFormat = "d MMM yyyy"
                range = "\(dayFmt.string(from: fromDate)) to \(dayFmt.string(from: toDate))"
            }
            return "Away \(range), the practice's page says"
        }
        return nil
    }

    static func placeLine(words: String, place: String) -> String {
        let p = place.trimmingCharacters(in: .whitespacesAndNewlines)
        return p.isEmpty || words.lowercased().contains(p.lowercased()) ? "" : p
    }

    static func isPersonRow(_ e: FolderEntry) -> Bool {
        e.kind == .person && !e.gone && e.label != "practice" && e.label != "patient"
    }

    static func isReferral(_ e: FolderEntry) -> Bool { e.kind == .person && e.label == "referral" && !e.gone }

    static func referralCode(_ e: FolderEntry) -> String { parse(e).code }
}
