import Foundation

/// Plain display categories, honest payment-method/auto-pay proof wording, and delicate/medical gate (#466).
/// Persisted `BillSections.all` keys stay intact for compatibility; this layer maps `BillSubs.kind_of`
/// and owner/local/web category entries into the approved plain shelves. Pure.
nonisolated enum BillCategories {
    enum ShelfKey: String, Codable, Equatable, Sendable, CaseIterable, Identifiable {
        case phoneInternet = "phone_internet"
        case powerRent = "power_rent"
        case softwareCloud = "software_cloud"
        case media = "media"
        case insurance = "insurance"
        case gymClubs = "gym_clubs"
        case medical = "medical"
        case oneOff = "one_off"
        case uncategorised = "uncategorised"
        case taxesFines = "taxes_fines"

        var id: String { rawValue }

        var heading: String {
            switch self {
            case .phoneInternet: "Phone & internet"
            case .powerRent: "Power & rent"
            case .softwareCloud: "Software & cloud"
            case .media: "Media"
            case .insurance: "Insurance"
            case .gymClubs: "Gym & clubs"
            case .medical: "Medical"
            case .oneOff: "One-off bills"
            case .uncategorised: "Uncategorised"
            case .taxesFines: "Taxes & fines"
            }
        }

        var folded: Bool { self == .taxesFines }
        var locked: Bool { self == .medical }

        /// Categories selectable by the owner or returned by local/web lookup (never overwrites medical).
        static let selectable: [ShelfKey] = [
            .phoneInternet, .powerRent, .softwareCloud, .media, .insurance, .gymClubs, .oneOff, .taxesFines, .uncategorised,
        ]
    }

    struct CategoryEntry: Codable, Equatable, Sendable {
        var category: String
        var source: String
        var confidence: Double
        var updatedAt: TimeInterval

        var shelf: ShelfKey { ShelfKey(rawValue: category) ?? .uncategorised }

        init(category: String, source: String, confidence: Double, updatedAt: TimeInterval = 0) {
            self.category = category
            self.source = source
            self.confidence = confidence
            self.updatedAt = updatedAt
        }
    }

    struct Shelf: Equatable, Identifiable, Sendable {
        let key: ShelfKey
        let heading: String
        let subtitle: String
        let cases: [BillCase]
        let folded: Bool
        let locked: Bool
        var id: String { key.rawValue }
    }

    static let sourceYou = "You set it"
    static let sourceBill = "From bill"
    static let sourceEarlier = "From earlier bill"
    static let sourceMail = "From mail"
    static let sourceAboutMe = "From About me"
    static let sourceMemory = "From memories"
    static let sourceContacts = "From your contacts"
    static let sourceWeb = "From the web"
    static let sourceUnsure = "Category not sure"

    /// Short bill-line evidence (up to 2 distinct labels or `sub.what`) for categories read from bill text.
    /// Returns nil for hidden, medical, or delicate bills, or when no descriptive extracted line exists.
    static func lineEvidence(for c: BillCase, hidden: Bool = false) -> String? {
        guard !hidden, !c.medical, !isDelicate(c) else { return nil }
        let maxLength = 36
        func trimSnippet(_ raw: String) -> String {
            let clean = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            guard clean.count > maxLength else { return clean }
            let prefix = String(clean.prefix(maxLength - 1))
            if let space = prefix.lastIndex(of: " "), space > prefix.startIndex {
                return String(prefix[..<space]).trimmingCharacters(in: CharacterSet(charactersIn: " ,.;:-")) + "…"
            }
            return prefix + "…"
        }
        var seen = Set<String>()
        var parts: [String] = []
        for line in c.info.lines {
            let clean = line.label.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !clean.isEmpty, clean.contains(where: \.isLetter) else { continue }
            guard seen.insert(clean.lowercased()).inserted else { continue }
            parts.append(clean)
            if parts.count == 2 { break }
        }
        if !parts.isEmpty {
            let joined = parts.joined(separator: ", ")
            return joined.count <= maxLength ? joined : trimSnippet(parts[0])
        }
        let what = c.info.sub.what.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !what.isEmpty, what.contains(where: \.isLetter) else { return nil }
        return trimSnippet(what)
    }

    /// Source wording with optional bill-line evidence when the category came from bill text.
    static func sourceLabel(for c: BillCase, source: String, hidden: Bool = false) -> String {
        guard source == sourceBill, let evidence = lineEvidence(for: c, hidden: hidden) else { return source }
        return "\(sourceBill) lines (\"\(evidence)\")"
    }

    /// Maps `BillSubs.kind_of` into a plain display shelf, or nil when `other`/unknown.
    static func fromKindOf(_ raw: String?) -> ShelfKey? {
        guard let raw else { return nil }
        switch raw.trimmingCharacters(in: .whitespacesAndNewlines).lowercased().replacingOccurrences(of: "_", with: " ") {
        case "phone", "internet", "mobile", "broadband", "fiber", "fibre", "landline", "dsl":
            return .phoneInternet
        case "power", "rent", "electricity", "gas", "heating", "water", "utilities":
            return .powerRent
        case "software", "cloud", "domain", "hosting", "ai":
            return .softwareCloud
        case "music", "video", "media", "news", "streaming":
            return .media
        case "car insurance", "home insurance", "insurance":
            return .insurance
        case "gym", "club", "sports":
            return .gymClubs
        default:
            return nil
        }
    }

    /// Plain category label for a `BillSubs.kind_of` value (empty when unknown/`other`).
    static func label(for kind: String?) -> String {
        fromKindOf(kind)?.heading ?? ""
    }

    /// Resolves the display shelf and provenance source for one bill case.
    static func resolve(
        _ c: BillCase,
        overrides: [String: CategoryEntry] = [:]
    ) -> (shelf: ShelfKey, source: String) {
        if c.medical { return (.medical, sourceBill) }
        if c.section == "taxes" || c.section == "fines" { return (.taxesFines, sourceBill) }
        let mKey = BillSections.merchantKey(c.read)
        if !mKey.isEmpty, let ov = overrides[mKey],
           ov.source == sourceYou || (ov.shelf != .uncategorised && ov.confidence >= (ov.source == sourceWeb ? MerchantCategory.webThreshold : BillSections.enough)) {
            return (ov.shelf, ov.source)
        }
        if let mapped = fromKindOf(c.info.sub.kind) {
            return (mapped, sourceBill)
        }
        if c.section == BillSections.oneOff {
            if c.how == BillSections.unsure { return (.uncategorised, sourceUnsure) }
            return (.oneOff, c.how == BillSections.person ? sourceYou : sourceBill)
        }
        return (.uncategorised, sourceUnsure)
    }

    /// Builds ordered plain category shelves for `All bills` (replacing `"Power, phone, rent"`).
    static func shelves(
        _ cases: [BillCase],
        overrides: [String: CategoryEntry] = [:]
    ) -> [Shelf] {
        let grouped = Dictionary(grouping: cases) { resolve($0, overrides: overrides).shelf }
        return ShelfKey.allCases.compactMap { key in
            guard let list = grouped[key], !list.isEmpty else { return nil }
            let ordered = BillCases.order(list)
            let subtitle: String
            if key == .medical {
                subtitle = "Papers locked"
            } else if key == .taxesFines {
                subtitle = "\(BillsPage.bills(ordered.count)) · folded"
            } else {
                subtitle = "\(ordered.count)"
            }
            return Shelf(
                key: key,
                heading: key.heading,
                subtitle: subtitle,
                cases: ordered,
                folded: key.folded,
                locked: key.locked
            )
        }
    }

    /// Hard delicate/medical block: bills touching health, faith, politics, care, love, sex, or debts
    /// NEVER leave the phone for web lookup, even when automatic merchant lookup is enabled.
    static func isDelicate(_ c: BillCase, extraText: String = "") -> Bool {
        if c.medical { return true }
        if let d = c.info.sub.delicate?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(),
           !d.isEmpty, d != "no", d != "none", d != "false" {
            return true
        }
        let hay = [c.name, c.read, c.info.sub.what, c.info.paperWord, extraText]
            .joined(separator: " ")
            .lowercased()
        return delicateWords.hit(hay)
    }

    /// Detects explicit failed/declined/bounced debit notices so auto-pay bounces straight to `To pay next`.
    static func isFailedDebit(_ text: String) -> Bool {
        failedDebitWords.hit(text)
    }

    /// Honest proof line with masked payment method (`Google Pay`, `Card ··4417`, `SEPA debit`)
    /// and auto-pay state. Unchecked past auto-pay is NEVER red Late.
    static func proofLine(
        for c: BillCase,
        autoPay: Bool,
        failedDebit: Bool,
        today: Day
    ) -> (text: String, lamp: BillCase.Lamp, bounceToNext: Bool) {
        let method = BillMail.maskPaymentMethod(c.info.paymentMethod)
        if failedDebit {
            let line = method.isEmpty ? "Auto-pay failed" : "Auto-pay failed · \(method)"
            return (line, .red, true)
        }
        if autoPay && c.open {
            let dayPart = c.due.map { " on \(BillCases.short($0, today))" } ?? ""
            let suffix = method.isEmpty ? "" : " · \(method)"
            if let due = c.due, due < today {
                return ("Collected \(BillCases.short(due, today)), not checked\(suffix)", .off, false)
            }
            return ("Auto-pay\(dayPart)\(suffix)", .off, false)
        }
        if autoPay && !c.open && c.info.paper == BillPaper.debit {
            let base = c.state
            return (method.isEmpty ? base : "\(base) · \(method)", .off, false)
        }
        if !c.open && !method.isEmpty {
            return ("\(c.state) · \(method)", c.lamp, false)
        }
        return (BillsPage.line(c), BillsPage.lamp(c), c.open && !c.unknown && BillsPage.need(c) == nil)
    }

    private static let delicateWords = Finder(#"(?i)\b(praxis|dr\.?|arzt|ärzt|klinik|krankenhaus|hospital|clinic|therapy|therapie|apotheke|pharmacy|lab|labor|zahnarzt|dentist|health|gesundheit|pflege|care|kirche|church|diakonie|caritas|gemeinde|religion|faith|partei|party|gewerkschaft|union|politics|politik|inkasso|debt|schuld|kredit|loan|dating|adult|sex|escort)\b"#)
    private static let failedDebitWords = Finder(#"(?i)\b(rücklastschrift|lastschrift\s+(?:fehlgeschlagen|abgelehnt|nicht\s+eingelöst)|zahlung\s+fehlgeschlagen|auto-?pay\s+failed|payment\s+(?:failed|declined|bounced|unsuccessful)|debit\s+(?:failed|declined|returned)|could\s+not\s+(?:collect|charge)|returned\s+unpaid)\b"#)
}
