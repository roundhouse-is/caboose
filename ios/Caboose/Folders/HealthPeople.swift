import Foundation

/// What a person entry keeps in its plan: a role, phone, place or referral code. Empty fields are left out.
nonisolated struct PersonInfo: Codable, Equatable, Sendable {
    var role = ""
    var phone = ""
    var place = ""
    var code = ""
    var address = ""
    var site = ""

    func encoded() -> String {
        if self == PersonInfo() { return "" }
        var parts: [String] = []
        func add(_ k: String, _ v: String) { if !v.isEmpty { parts.append("\"\(k)\":\(JSON.string(v).encoded)") } }
        add("role", role); add("phone", phone); add("place", place); add("code", code); add("address", address); add("site", site)
        return "{" + parts.joined(separator: ",") + "}"
    }

    enum CodingKeys: String, CodingKey { case role, phone, place, code, address, site }

    init(role: String = "", phone: String = "", place: String = "", code: String = "", address: String = "", site: String = "") {
        self.role = role; self.phone = phone; self.place = place; self.code = code; self.address = address; self.site = site
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        role = (try? c.decodeIfPresent(String.self, forKey: .role)) ?? ""
        phone = (try? c.decodeIfPresent(String.self, forKey: .phone)) ?? ""
        place = (try? c.decodeIfPresent(String.self, forKey: .place)) ?? ""
        code = (try? c.decodeIfPresent(String.self, forKey: .code)) ?? ""
        address = (try? c.decodeIfPresent(String.self, forKey: .address)) ?? ""
        site = (try? c.decodeIfPresent(String.self, forKey: .site)) ?? ""
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        if !role.isEmpty { try c.encode(role, forKey: .role) }
        if !phone.isEmpty { try c.encode(phone, forKey: .phone) }
        if !place.isEmpty { try c.encode(place, forKey: .place) }
        if !code.isEmpty { try c.encode(code, forKey: .code) }
        if !address.isEmpty { try c.encode(address, forKey: .address) }
        if !site.isEmpty { try c.encode(site, forKey: .site) }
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
        default: HealthWords.kindLabel(role)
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

    /// A person the person set as one of their doctors: any role but pharmacy.
    static func isOwnDoctor(_ e: FolderEntry) -> Bool {
        let role = parse(e).role.trimmingCharacters(in: .whitespacesAndNewlines)
        return isPersonRow(e) && e.label != "referral" && !role.isEmpty && role != "pharmacy"
    }

    /// Your practice, then the own doctors, by identity: for leaving them out of found lists.
    static func ownPlaces(_ entries: [FolderEntry]) -> [NotForMe.Place] {
        entries.compactMap { e in
            if e.kind == .person, e.label == "practice", !e.gone, !e.value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                let p = HealthOrders.parsePractice(e)
                return NotForMe.Place(name: e.value, address: p.address, host: p.site.isEmpty ? p.page : p.site, phone: p.phone)
            }
            guard isOwnDoctor(e) else { return nil }
            let i = parse(e)
            return NotForMe.Place(name: e.value, address: i.address, host: i.site, phone: i.phone)
        }
    }

    /// Your practice and own doctors, one line for the folder card, so the model knows them by identity. Nil when there are none.
    static func cardLine(_ entries: [FolderEntry]) -> String? {
        var seen = Set<Int>()
        let rows: [String] = entries.filter { seen.insert($0.id).inserted }.compactMap { e in
            let parts: [String]
            if e.kind == .person, e.label == "practice", !e.gone, !e.value.isBlank {
                let p = HealthOrders.parsePractice(e)
                parts = [HealthWords.yourPractice + ": " + e.value, e.words, p.address, p.phone, NotForMe.host(p.site.isEmpty ? p.page : p.site)]
            } else if isOwnDoctor(e) {
                let i = parse(e)
                parts = [roleLabel(i.role) + ": " + e.value, e.words, i.address, i.phone, NotForMe.host(i.site)]
            } else { return nil }
            return parts.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }.joined(separator: ", ")
        }
        return rows.isEmpty ? nil : "Your doctors: " + rows.joined(separator: "; ")
    }

    /// The fields Paste their details fills. Empty where the text has none.
    struct Pasted: Equatable, Sendable { var kind = "", name = "", practice = "", address = "", phone = "", site = "" }

    static let pasteSystem = """
    Read the details of one doctor or practice from the text: a page, a letter or a signature. Answer with one JSON object and nothing else: {"kind":"","name":"","practice":"","address":"","phone":"","site":""}. kind is what they are, in English, like Dentist or Family doctor. name is the doctor's name, practice the practice's name, address the street and town, phone one number, site the web address. Copy each value as the text writes it. Leave out what the text does not say.
    """

    /// Reads the server's answer. A value the text does not hold word for word is dropped, so nothing is made up.
    static func pasted(_ text: String, _ answer: String) -> Pasted {
        guard let a = answer.firstIndex(of: "{"), let b = answer.lastIndex(of: "}"), a < b, let o = JSON.parse(String(answer[a...b])), o.fields != nil else { return Pasted() }
        func v(_ k: String) -> String { (o[k]?.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines) }
        let flatText = " " + NotForMe.flat(text) + " "
        func held(_ k: String) -> String { let f = NotForMe.flat(v(k)); return !f.isEmpty && flatText.contains(" \(f) ") ? v(k) : "" }
        return Pasted(kind: v("kind"), name: held("name"), practice: held("practice"), address: held("address"), phone: held("phone"), site: held("site"))
    }

    static func isPersonRow(_ e: FolderEntry) -> Bool {
        e.kind == .person && !e.gone && e.label != "practice" && e.label != "patient"
    }

    static func isReferral(_ e: FolderEntry) -> Bool { e.kind == .person && e.label == "referral" && !e.gone }

    static func referralCode(_ e: FolderEntry) -> String { parse(e).code }
}
