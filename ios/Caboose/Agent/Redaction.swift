import Foundation
import Synchronization
#if canImport(NaturalLanguage)
import NaturalLanguage
#endif

/// Categories of personal details detected before outgoing text leaves the phone in temporary chat.
nonisolated enum RedactionKind: String, CaseIterable, Codable, Sendable {
    case email
    case iban
    case card
    case taxId = "tax_id"
    case ssn = "ssn"
    case account
    case phone
    case address
    case name

    var prefix: String {
        switch self {
        case .email: "EMAIL"
        case .iban: "IBAN"
        case .card: "CARD"
        case .taxId: "TAX"
        case .ssn: "SSN"
        case .account: "ACCOUNT"
        case .phone: "PHONE"
        case .address: "ADDRESS"
        case .name: "NAME"
        }
    }

    var label: String {
        switch self {
        case .email: "Email"
        case .iban: "IBAN"
        case .card: "Card"
        case .taxId: "Tax ID"
        case .ssn: "Social ID"
        case .account: "Account"
        case .phone: "Phone"
        case .address: "Address"
        case .name: "Name"
        }
    }

    /// Higher priority wins when two candidate spans overlap.
    var priority: Int {
        switch self {
        case .email: 90
        case .iban: 85
        case .card: 80
        case .taxId: 75
        case .ssn: 75
        case .account: 65
        case .phone: 60
        case .address: 50
        case .name: 40
        }
    }
}

/// Raw match candidate emitted by deterministic detectors or an optional local/model detector.
nonisolated struct RedactionCandidate: Equatable, Sendable {
    enum Source: String, Codable, Sendable { case deterministic, model }

    var kind: RedactionKind
    var start: Int
    var end: Int
    var value: String
    var source: Source

    init(kind: RedactionKind, start: Int, end: Int, value: String, source: Source = .deterministic) {
        self.kind = kind
        self.start = start
        self.end = end
        self.value = value
        self.source = source
    }
}

/// One reviewable item shown in the calm pre-send redaction card (#480).
nonisolated struct RedactionItem: Identifiable, Equatable, Sendable {
    enum Decision: Equatable, Sendable {
        /// Replace original value with `placeholder` and restore it locally in replies.
        case redact
        /// Send the real value as written.
        case keep
        /// Drop this span from the outgoing message without sending it or a placeholder.
        case remove
        /// Replace with custom text (if bracketed like `[CLIENT_1]`, restore original locally).
        case edit(String)
    }

    let id: UUID
    let kind: RedactionKind
    let original: String
    var placeholder: String
    /// UTF-16 offsets in `RedactionDraft.sourceText`.
    let start: Int
    let end: Int
    let source: RedactionCandidate.Source
    var decision: Decision

    init(
        id: UUID = UUID(),
        kind: RedactionKind,
        original: String,
        placeholder: String,
        start: Int,
        end: Int,
        source: RedactionCandidate.Source = .deterministic,
        decision: Decision = .redact
    ) {
        self.id = id
        self.kind = kind
        self.original = original
        self.placeholder = placeholder
        self.start = start
        self.end = end
        self.source = source
        self.decision = decision
    }

    var replacement: String {
        switch decision {
        case .redact: placeholder
        case .keep: original
        case .remove: ""
        case .edit(let custom): custom
        }
    }

    var restoresLocally: Bool {
        switch decision {
        case .redact: true
        case .keep, .remove: false
        case .edit(let custom): RedactionDetector.isPlaceholderToken(custom)
        }
    }
}

/// Review state for one outgoing message or attachment text before sending.
nonisolated struct RedactionDraft: Equatable, Sendable {
    var sourceText: String
    var items: [RedactionItem]

    var activeCount: Int { items.count { if case .keep = $0.decision { false } else { true } } }
    var isEmpty: Bool { items.isEmpty }

    var headline: String {
        let n = activeCount
        if n == 0 { return "No details hidden" }
        return n == 1 ? "Hide 1 detail before send?" : "Hide \(n) details before send?"
    }

    mutating func setDecision(_ id: UUID, _ decision: RedactionItem.Decision) {
        guard let i = items.firstIndex(where: { $0.id == id }) else { return }
        items[i].decision = decision
    }

    mutating func keep(_ id: UUID) { setDecision(id, .keep) }
    mutating func redact(_ id: UUID) { setDecision(id, .redact) }
    mutating func remove(_ id: UUID) { setDecision(id, .remove) }

    mutating func edit(_ id: UUID, to replacement: String) {
        let trimmed = replacement.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { remove(id); return }
        setDecision(id, .edit(trimmed))
    }

    /// Applies user decisions right-to-left using UTF-16 offsets and returns outgoing text plus active mappings.
    func rendered() -> (text: String, mappings: [String: String]) {
        guard !items.isEmpty else { return (sourceText, [:]) }
        let ns = NSMutableString(string: sourceText)
        var mappings: [String: String] = [:]
        for item in items.sorted(by: { $0.start > $1.start }) {
            let length = item.end - item.start
            guard item.start >= 0, length > 0, item.end <= ns.length else { continue }
            let replacement = item.replacement
            ns.replaceCharacters(in: NSRange(location: item.start, length: length), with: replacement)
            if item.restoresLocally && !replacement.isEmpty {
                mappings[replacement] = item.original
            }
        }
        return (String(ns), mappings)
    }
}

/// Review payload for a temporary chat message plus any opted-in attachments (#480, Choice 4).
nonisolated struct RedactionReview: Equatable, Sendable {
    var message: RedactionDraft
    var attachments: [AttachmentRedaction] = []

    var totalCount: Int { message.activeCount + attachments.reduce(0) { $0 + $1.activeCount } }
    var hasFindings: Bool { !message.isEmpty || attachments.contains { !$0.parts.allSatisfy(\.isEmpty) } }
}

/// Redaction drafts for one attached file when its per-attachment `redact` toggle is ON.
nonisolated struct AttachmentRedaction: Identifiable, Equatable, Sendable {
    var id: UUID
    var name: String
    var parts: [RedactionDraft]

    var activeCount: Int { parts.reduce(0) { $0 + $1.activeCount } }
}

/// Pure deterministic detector for outgoing temporary chat text, search queries, and opted-in attachment text.
nonisolated enum RedactionDetector {
    static let hiddenFirst: [String] = [
        "Names and emails",
        "Phone numbers",
        "Cards, IBAN, accounts",
        "Tax and social IDs",
        "Street addresses",
    ]

    static let stillLeaves: [String] = [
        "Sentence meaning",
        "Unflagged words",
        "Handwriting in photos",
        "Dates and amounts",
        "IP without proxy",
    ]

    static let explainerCaveat = "Check the preview before sending. Automatic detection can miss unusual formats."

    /// Regex wrapper returning exact capture-group UTF-16 ranges in a single pass.
    private struct Scan: Sendable {
        let regex: NSRegularExpression
        init(_ pattern: String) { regex = try! NSRegularExpression(pattern: pattern) }
        func matches(in text: String) -> [NSTextCheckingResult] {
            regex.matches(in: text, range: NSRange(location: 0, length: (text as NSString).length))
        }
    }

    private static let placeholderPattern = Pattern(#"^\[[^\[\]\r\n]+\]$"#)
    private static let existingPlaceholderScan = Scan(#"\[[A-Z][A-Z0-9_]*_\d+\]"#)
    private static let urlScan = Scan(#"(?i)https?://[^\s<>"'`)]+"#)
    private static let emailScan = Scan(#"(?<![\p{L}\p{N}._%+\-])[\p{L}\p{N}._%+\-]+@[\p{L}\p{N}\-]+\.[\p{L}\p{N}.\-]{2,}(?![\p{L}\p{N}])"#)
    private static let ibanScan = Scan(#"(?<![A-Za-z0-9])[A-Z]{2}\d{2}(?:[ ]?[A-Z0-9]{4}){2,7}(?:[ ]?[A-Z0-9]{1,4})?(?![A-Za-z0-9])"#)
    private static let cardScan = Scan(#"(?<![0-9A-Za-z\-])\d{4}[ \-]?\d{4}[ \-]?\d{4}[ \-]?\d{1,4}(?:[ \-]?\d{1,3})?(?![0-9A-Za-z\-])|(?<![0-9A-Za-z\-])\d{4}[ \-]?\d{6}[ \-]?\d{5}(?![0-9A-Za-z\-])"#)
    private static let cardCue = Pattern(#"(?i)\b(?:card|visa|mastercard|amex|debit|credit|karte|kreditkarte)\b"#)
    private static let accountLabeled = Scan(#"(?i)\b(?:account|acct|konto|kontonummer|kto|routing|sort[ \t]*code|blz|bic|swift)(?:[ \t]*(?:number|no\.?|nr\.?|id|#))?[ \t]*[:#]?[ \t]*(?-i:([A-Z0-9][A-Z0-9 \-]{4,22}[A-Z0-9]))(?![A-Za-z0-9])"#)
    private static let ssnScan = Scan(#"(?<![0-9A-Za-z\-])(\d{3}-\d{2}-\d{4})(?![0-9A-Za-z\-])"#)
    private static let deSsnScan = Scan(#"(?<![A-Za-z0-9])(\d{2}[ \t]?\d{6}[ \t]?[A-Z][ \t]?\d{3})(?![A-Za-z0-9])"#)
    private static let ninoScan = Scan(#"(?<![A-Za-z0-9])([A-CEGHJ-PR-TW-Z]{2}\s?\d{2}\s?\d{2}\s?\d{2}\s?[A-D])(?![A-Za-z0-9])"#)
    private static let taxLabeled = Scan(#"(?i)\b(?:tax[ \t]*(?:id|number|no\.?)|tin|steuer[ \t\-]?id|steuernummer|idnr|ust[ \t\-]?idnr\.?|vat(?:[ \t]*(?:id|no\.?|number))?|nif|cpf)[ \t]*[:#]?[ \t]*(?-i:([A-Z0-9][A-Z0-9/\- ]{5,18}[A-Z0-9]))(?![A-Za-z0-9])"#)
    private static let socialLabeled = Scan(#"(?i)\b(?:ssn|sin|social[ \t]*(?:security|insurance)(?:[ \t]*(?:number|no\.?|id))?|svnr|sozialversicherungsnummer|ahv[ \t\-]?nr\.?|nino)[ \t]*[:#]?[ \t]*(?-i:([A-Z0-9][A-Z0-9.\- ]{5,18}[A-Z0-9]))(?![A-Za-z0-9])"#)
    private static let phoneIntl = Scan(#"(?<![0-9A-Za-z+])(\+\d{1,3}[\d \t().\-]{5,18}\d)(?![0-9A-Za-z])"#)
    private static let phoneLabeled = Scan(#"(?i)\b(?:tel\.?|phone|telefon|mobil|handy|fax|whatsapp|call|sms)[ \t]*[:#]?[ \t]*(\+?\(?\d[\d \t().\-]{6,18}\d)(?![0-9A-Za-z])"#)
    private static let phoneLocalDE = Scan(#"(?<![0-9A-Za-z+/])(0\d{2,4}[ /.\-]\d{3,4}[ \-.]?\d{2,6})(?![0-9A-Za-z])"#)
    private static let addressEU = Scan(#"(?<![\p{L}\d])(\p{Lu}[\p{L}\-.]*(?:stra(?:ß|ss)e|str\.|weg|allee|platz|gasse|ring|damm|ufer|chaussee|pfad|steig|rue|avenue|boulevard|via|calle)[ \t]+\d{1,4}[a-zA-Z]?(?:[ \t]*,[ \t]*\d{4,5}[ \t]+(?:St\.[ \t]+)?\p{Lu}[\p{L}\-]+(?:[ \t]+\p{Lu}[\p{L}\-]+){0,2})?)"#)
    private static let addressUS = Scan(#"(?<![\p{L}\d])(\d{1,5}[ \t]+\p{Lu}[\p{L}\-.]+(?:[ \t]+\p{Lu}[\p{L}\-.]+){0,3}[ \t]+(?:Street|St\.?|Avenue|Ave\.?|Road|Rd\.?|Boulevard|Blvd\.?|Lane|Ln\.?|Drive|Dr\.?|Court|Ct\.?|Way|Place|Pl\.?)(?:[ \t]*,[ \t]*(?:\d{4,6}[ \t]+(?:St\.[ \t]+)?\p{Lu}[\p{L}\-]+(?:[ \t]+\p{Lu}[\p{L}\-]+){0,2}|(?:St\.[ \t]+)?\p{Lu}[\p{L}\-]+(?:[ \t]+\p{Lu}[\p{L}\-]+){0,2}(?:,[ \t]*[A-Z]{2})?(?:[ \t]+\d{5}(?:-\d{4})?)?))?)"#)
    private static let nameIntro = Scan(#"(?i)\b(?:my[ \t]+name[ \t]+is|i[ \t]+am|i'm|mein[ \t]+name[ \t]+ist|ich[ \t]+hei(?:ß|ss)e|name|patient|contact|recipient|sender|from|to|for|dear|hi|hello|hallo|liebe[rn]?|ask)[ \t]*[:,\-]?[ \t]+((?-i:\p{Lu}[\p{L}'’\-]+(?:[ \t]+\p{Lu}[\p{L}'’\-]+){0,2}))"#)
    private static let nameTitle = Scan(#"\b(?:Dr\.|Prof\.|Mr\.|Mrs\.|Ms\.|Herr|Frau)[ \t]+(\p{Lu}[\p{L}'’\-]+(?:[ \t]+\p{Lu}[\p{L}'’\-]+){0,2})"#)
    private static let isoDate = Pattern(#"^\d{4}[-/.]\d{2}[-/.]\d{2}$|^\d{1,2}[-/.]\d{1,2}[-/.]\d{2,4}$"#)

    private static let ibanLengths: [String: Int] = [
        "AT": 20, "BE": 16, "CH": 21, "CZ": 24, "DE": 22, "DK": 18, "ES": 24,
        "FI": 18, "FR": 27, "GB": 22, "GR": 27, "HU": 28, "IE": 22, "IS": 26,
        "IT": 27, "LI": 21, "LT": 20, "LU": 20, "NL": 18, "NO": 15, "PL": 28,
        "PT": 25, "RO": 24, "SE": 24, "SI": 19, "SK": 24,
    ]

    private static let nameStopwords: Set<String> = [
        "a", "an", "the", "this", "that", "these", "those", "my", "your", "our", "their", "its",
        "me", "you", "us", "them", "him", "her", "i", "we", "they", "it",
        "today", "tomorrow", "yesterday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
        "january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december",
        "confirm", "example", "test", "user", "admin", "support", "help", "info", "details", "note",
        "summary", "report", "letter", "email", "mail", "message", "reply", "question", "answer",
        "trip", "flight", "train", "hotel", "order", "invoice", "bill", "bank", "account", "card",
        "password", "code", "all", "everyone", "team", "staff", "sir", "madam", "doctor",
        "dr", "prof", "mr", "mrs", "ms", "mx", "herr", "frau",
        "caboose", "roundhouse", "searxng", "kagi", "brave", "mojeek", "staan", "tavily", "exa",
        "firecrawl", "parallel", "wikipedia", "duckduckgo",
        "here", "there", "now", "soon", "later", "please", "thanks", "thank", "good", "morning", "evening",
        "afternoon", "night", "work", "home", "office", "english", "german", "french", "spanish",
        "berlin", "vienna", "zurich", "london", "paris", "munich", "hamburg", "linz", "aue", "auenfeld",
        "gmbh", "inc", "ltd", "llc", "ag", "kg", "ohg", "sa", "sarl", "bv", "corp",
    ]

    static func isPlaceholderToken(_ s: String) -> Bool {
        placeholderPattern.isWhole(s.trimmingCharacters(in: .whitespacesAndNewlines))
    }

    /// Normalizes text keys so repeated mentions map to the same placeholder within a chat.
    static func normalizedKey(kind: RedactionKind, value: String) -> String {
        let base = value.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        switch kind {
        case .iban, .card, .account, .phone, .taxId, .ssn:
            let compact = base.filter { $0.isLetter || $0.isNumber }
            return "\(kind.rawValue)|\(compact)"
        default:
            let collapsed = base.split(whereSeparator: \.isWhitespace).joined(separator: " ")
            return "\(kind.rawValue)|\(collapsed)"
        }
    }

    /// Runs deterministic local detectors over `text`, optionally merging external/local model candidates.
    static func detectCandidates(
        in text: String,
        modelCandidates: [RedactionCandidate] = [],
        useSystemNameTagger: Bool = false
    ) -> [RedactionCandidate] {
        guard !text.isEmpty else { return [] }
        let ns = text as NSString
        let placeholderRanges = existingPlaceholderScan.matches(in: text).map(\.range)
        let urlRanges = urlScan.matches(in: text).map(\.range)

        func overlaps(_ r: NSRange, in list: [NSRange]) -> Bool {
            list.contains { $0.location < r.location + r.length && r.location < $0.location + $0.length }
        }
        func trimTrailingPunctuation(_ r: NSRange) -> NSRange {
            var end = r.location + r.length
            while end > r.location {
                let ch = ns.character(at: end - 1)
                if let scalar = UnicodeScalar(ch), ".,;:!?)]}".unicodeScalars.contains(scalar) {
                    end -= 1
                } else {
                    break
                }
            }
            return NSRange(location: r.location, length: max(0, end - r.location))
        }

        var raw: [RedactionCandidate] = []
        func push(_ kind: RedactionKind, _ r: NSRange, source: RedactionCandidate.Source = .deterministic, skipURLs: Bool = true) {
            guard r.location != NSNotFound else { return }
            let trimmed = trimTrailingPunctuation(r)
            guard trimmed.length > 0, !overlaps(trimmed, in: placeholderRanges) else { return }
            if skipURLs && overlaps(trimmed, in: urlRanges) { return }
            let val = ns.substring(with: trimmed)
            guard !val.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return }
            raw.append(RedactionCandidate(kind: kind, start: trimmed.location, end: trimmed.location + trimmed.length, value: val, source: source))
        }

        // Emails (allowed inside mailto: but skipped inside http URLs)
        for m in emailScan.matches(in: text) {
            push(.email, m.range)
        }

        // IBANs (ISO 13616 mod-97 OR known country length with 4-char grouping or explicit IBAN label)
        for m in ibanScan.matches(in: text) {
            let candidate = ns.substring(with: m.range)
            let compact = candidate.filter { !$0.isWhitespace }.uppercased()
            guard compact.count >= 15, compact.count <= 34 else { continue }
            let cc = String(compact.prefix(2))
            let expectedLen = ibanLengths[cc]
            let beforeStart = max(0, m.range.location - 12)
            let before = ns.substring(with: NSRange(location: beforeStart, length: m.range.location - beforeStart)).lowercased()
            let labeled = before.contains("iban")
            let grouped = candidate.contains(" ")
            let validChecksum = ibanMod97(compact) == 1
            if validChecksum || (expectedLen == compact.count && (grouped || labeled)) || (labeled && compact.count >= 15) {
                push(.iban, m.range)
            }
        }

        // Payment cards (Luhn validated, or explicitly cued 13..19 digits; skip all-same-digit runs)
        for m in cardScan.matches(in: text) {
            let digits = ns.substring(with: m.range).filter(\.isNumber)
            guard (13...19).contains(digits.count) else { continue }
            if let first = digits.first, digits.allSatisfy({ $0 == first }) { continue }
            let beforeStart = max(0, m.range.location - 24)
            let before = ns.substring(with: NSRange(location: beforeStart, length: m.range.location - beforeStart))
            guard luhnValid(digits) || cardCue.matches(before) else { continue }
            push(.card, m.range)
        }

        // Tax and social IDs
        for m in ssnScan.matches(in: text) {
            let groupRange = m.range(at: 1)
            guard groupRange.location != NSNotFound else { continue }
            let v = ns.substring(with: groupRange)
            let parts = v.split(separator: "-")
            guard parts.count == 3, parts[0] != "000", parts[1] != "00", parts[2] != "0000" else { continue }
            push(.ssn, groupRange)
        }
        for m in deSsnScan.matches(in: text) {
            push(.ssn, m.range(at: 1))
        }
        for m in ninoScan.matches(in: text) {
            push(.ssn, m.range(at: 1))
        }
        for m in taxLabeled.matches(in: text) {
            let groupRange = m.range(at: 1)
            guard groupRange.location != NSNotFound else { continue }
            let val = ns.substring(with: groupRange).trimmingCharacters(in: .whitespacesAndNewlines)
            guard val.contains(where: \.isNumber), !isoDate.isWhole(val) else { continue }
            push(.taxId, groupRange)
        }
        for m in socialLabeled.matches(in: text) {
            let groupRange = m.range(at: 1)
            guard groupRange.location != NSNotFound else { continue }
            let val = ns.substring(with: groupRange).trimmingCharacters(in: .whitespacesAndNewlines)
            guard val.contains(where: \.isNumber), !isoDate.isWhole(val) else { continue }
            push(.ssn, groupRange)
        }

        // Bank account / routing / BIC numbers (explicitly labeled)
        for m in accountLabeled.matches(in: text) {
            let groupRange = m.range(at: 1)
            guard groupRange.location != NSNotFound else { continue }
            let val = ns.substring(with: groupRange).trimmingCharacters(in: .whitespacesAndNewlines)
            let digits = val.count(where: \.isNumber)
            guard digits >= 4 || (val.count == 8 || val.count == 11) else { continue }
            push(.account, groupRange)
        }

        // Phone numbers
        for m in phoneIntl.matches(in: text) {
            let groupRange = m.range(at: 1)
            guard groupRange.location != NSNotFound else { continue }
            let val = ns.substring(with: groupRange).trimmingCharacters(in: .whitespacesAndNewlines)
            let digits = val.count(where: \.isNumber)
            guard (7...15).contains(digits), !isoDate.isWhole(val) else { continue }
            push(.phone, groupRange)
        }
        for m in phoneLabeled.matches(in: text) {
            let groupRange = m.range(at: 1)
            guard groupRange.location != NSNotFound else { continue }
            let val = ns.substring(with: groupRange).trimmingCharacters(in: .whitespacesAndNewlines)
            let digits = val.count(where: \.isNumber)
            guard (7...15).contains(digits), !isoDate.isWhole(val) else { continue }
            push(.phone, groupRange)
        }
        for m in phoneLocalDE.matches(in: text) {
            let groupRange = m.range(at: 1)
            guard groupRange.location != NSNotFound else { continue }
            let val = ns.substring(with: groupRange).trimmingCharacters(in: .whitespacesAndNewlines)
            let digits = val.count(where: \.isNumber)
            guard (8...15).contains(digits), !isoDate.isWhole(val) else { continue }
            push(.phone, groupRange)
        }

        // Street addresses
        for m in addressEU.matches(in: text) {
            push(.address, m.range(at: 1))
        }
        for m in addressUS.matches(in: text) {
            push(.address, m.range(at: 1))
        }

        // Names (deterministic intro/title patterns)
        for m in nameTitle.matches(in: text) {
            let groupRange = m.range(at: 1)
            guard groupRange.location != NSNotFound else { continue }
            let val = ns.substring(with: groupRange).trimmingCharacters(in: .whitespacesAndNewlines)
            guard isLikelyName(val) else { continue }
            push(.name, groupRange)
        }
        for m in nameIntro.matches(in: text) {
            let fullRange = m.range(at: 1)
            guard fullRange.location != NSNotFound else { continue }
            let trimmed = trimNameTrailingWords(ns.substring(with: fullRange))
            guard isLikelyName(trimmed) else { continue }
            let shortened = NSRange(location: fullRange.location, length: (trimmed as NSString).length)
            push(.name, shortened)
        }

        if useSystemNameTagger {
            for c in systemPersonalNames(in: text) {
                let r = NSRange(location: c.start, length: c.end - c.start)
                if isLikelyName(c.value) { push(.name, r, source: .model) }
            }
        }

        // External / local model candidates (gracefully filtered and de-overlapped)
        for c in modelCandidates {
            guard c.start >= 0, c.end > c.start, c.end <= ns.length else { continue }
            let r = NSRange(location: c.start, length: c.end - c.start)
            guard !overlaps(r, in: placeholderRanges) else { continue }
            if c.source == .model && c.kind == .name && !isLikelyName(c.value) { continue }
            let sliced = ns.substring(with: r)
            guard !sliced.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { continue }
            raw.append(RedactionCandidate(kind: c.kind, start: r.location, end: r.location + r.length, value: sliced, source: c.source))
        }

        return resolveOverlaps(raw)
    }

    /// Resolves overlapping candidate spans: higher priority wins, then deterministic over model,
    /// then longer span, then earlier start offset.
    static func resolveOverlaps(_ candidates: [RedactionCandidate]) -> [RedactionCandidate] {
        let ranked = candidates.sorted { a, b in
            if a.kind.priority != b.kind.priority { return a.kind.priority > b.kind.priority }
            if a.source != b.source { return a.source == .deterministic }
            let al = a.end - a.start, bl = b.end - b.start
            if al != bl { return al > bl }
            return a.start < b.start
        }
        var kept: [RedactionCandidate] = []
        for c in ranked {
            let collides = kept.contains { $0.start < c.end && c.start < $0.end }
            if !collides { kept.append(c) }
        }
        return kept.sorted { $0.start < $1.start }
    }

    static func ibanMod97(_ compact: String) -> Int {
        guard compact.count >= 4 else { return -1 }
        let rearranged = compact.dropFirst(4) + compact.prefix(4)
        var remainder = 0
        for ch in rearranged.uppercased() {
            if let d = ch.wholeNumberValue, d >= 0, d <= 9 {
                remainder = (remainder * 10 + d) % 97
            } else if let ascii = ch.asciiValue, ascii >= 65, ascii <= 90 {
                let val = Int(ascii - 55)
                remainder = (remainder * 100 + val) % 97
            } else {
                return -1
            }
        }
        return remainder
    }

    static func luhnValid(_ digits: String) -> Bool {
        guard !digits.isEmpty, digits.allSatisfy(\.isNumber) else { return false }
        var sum = 0
        var doubleNext = false
        for ch in digits.reversed() {
            guard var d = ch.wholeNumberValue else { return false }
            if doubleNext {
                d *= 2
                if d > 9 { d -= 9 }
            }
            sum += d
            doubleNext.toggle()
        }
        return sum % 10 == 0
    }

    private static func isLikelyName(_ raw: String) -> Bool {
        let words = raw.split(whereSeparator: \.isWhitespace).map(String.init)
        guard !words.isEmpty, words.count <= 3 else { return false }
        for w in words {
            let clean = w.trimmingCharacters(in: CharacterSet(charactersIn: ".,;:!?'\"")).lowercased()
            if clean.count < 2 || nameStopwords.contains(clean) { return false }
            if w.contains(where: \.isNumber) { return false }
        }
        guard let first = words[0].first, first.isUppercase else { return false }
        return true
    }

    private static func trimNameTrailingWords(_ raw: String) -> String {
        var words = raw.split(whereSeparator: \.isWhitespace).map(String.init)
        while let last = words.last {
            let clean = last.trimmingCharacters(in: CharacterSet(charactersIn: ".,;:!?'\"")).lowercased()
            if nameStopwords.contains(clean) { words.removeLast() } else { break }
        }
        return words.joined(separator: " ")
    }

    private static func systemPersonalNames(in text: String) -> [RedactionCandidate] {
        #if canImport(NaturalLanguage)
        let tagger = NLTagger(tagSchemes: [.nameType])
        tagger.string = text
        let options: NLTagger.Options = [.omitPunctuation, .omitWhitespace, .joinNames]
        var found: [RedactionCandidate] = []
        tagger.enumerateTags(in: text.startIndex..<text.endIndex, unit: .word, scheme: .nameType, options: options) { tag, range in
            if tag == .personalName {
                let nsRange = NSRange(range, in: text)
                let val = (text as NSString).substring(with: nsRange)
                found.append(RedactionCandidate(kind: .name, start: nsRange.location, end: nsRange.location + nsRange.length, value: val, source: .model))
            }
            return true
        }
        return found
        #else
        return []
        #endif
    }
}

/// Memory-only mapping between placeholders (`[NAME_1]`) and real values for one temporary chat.
/// Never written to disk, SwiftData, UserDefaults, backups, or logs.
nonisolated final class RedactionVault: @unchecked Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    private struct State {
        var toOriginal: [String: String] = [:]
        var toPlaceholder: [String: String] = [:]
        var counters: [RedactionKind: Int] = [:]
    }

    private let state = Mutex(State())

    var description: String { "RedactionVault(\(count) mappings)" }
    var debugDescription: String { description }

    var count: Int { state.withLock { $0.toOriginal.count } }
    var activePlaceholders: [String] { state.withLock { $0.toOriginal.keys.sorted() } }

    /// Produces a reviewable draft for `text`, reusing existing placeholders for previously seen values
    /// and re-detecting already-known originals even without an intro phrase (e.g. search queries or follow-ups).
    func draft(
        for text: String,
        modelCandidates: [RedactionCandidate] = [],
        useSystemNameTagger: Bool = false
    ) -> RedactionDraft {
        let known = knownCandidates(in: text)
        let candidates = RedactionDetector.detectCandidates(
            in: text,
            modelCandidates: modelCandidates + known,
            useSystemNameTagger: useSystemNameTagger
        )
        return draft(for: text, candidates: candidates)
    }

    private func knownCandidates(in text: String) -> [RedactionCandidate] {
        guard !text.isEmpty else { return [] }
        let entries: [(kind: RedactionKind, original: String)] = state.withLock { s in
            s.toPlaceholder.compactMap { key, placeholder in
                guard let original = s.toOriginal[placeholder],
                      let sep = key.firstIndex(of: "|"),
                      let kind = RedactionKind(rawValue: String(key[..<sep])) else { return nil }
                return (kind, original)
            }
        }
        guard !entries.isEmpty else { return [] }
        let ns = text as NSString
        var out: [RedactionCandidate] = []
        for entry in entries where entry.original.count >= 2 {
            let escaped = NSRegularExpression.escapedPattern(for: entry.original)
            let pattern = #"(?i)(?<![\p{L}\d_])"# + escaped + #"(?![\p{L}\d_])"#
            guard let regex = try? NSRegularExpression(pattern: pattern) else { continue }
            for m in regex.matches(in: text, range: NSRange(location: 0, length: ns.length)) {
                let value = ns.substring(with: m.range)
                out.append(RedactionCandidate(kind: entry.kind, start: m.range.location, end: m.range.location + m.range.length, value: value, source: .deterministic))
            }
        }
        return out
    }

    func draft(for text: String, candidates: [RedactionCandidate]) -> RedactionDraft {
        let resolved = RedactionDetector.resolveOverlaps(candidates)
        let items: [RedactionItem] = state.withLock { s in
            var stagedPlaceholder: [String: String] = s.toPlaceholder
            var stagedCounters: [RedactionKind: Int] = s.counters
            return resolved.map { c in
                let key = RedactionDetector.normalizedKey(kind: c.kind, value: c.value)
                let placeholder: String
                if let existing = stagedPlaceholder[key] {
                    placeholder = existing
                } else {
                    let next = (stagedCounters[c.kind] ?? 0) + 1
                    stagedCounters[c.kind] = next
                    placeholder = "[\(c.kind.prefix)_\(next)]"
                    stagedPlaceholder[key] = placeholder
                }
                return RedactionItem(
                    kind: c.kind,
                    original: c.value,
                    placeholder: placeholder,
                    start: c.start,
                    end: c.end,
                    source: c.source,
                    decision: .redact
                )
            }
        }
        return RedactionDraft(sourceText: text, items: items)
    }

    /// Commits user-reviewed decisions into RAM and returns the sanitized outgoing text.
    /// Items marked `.keep` or `.remove` are NOT registered in the mapping.
    @discardableResult
    func commit(_ draft: RedactionDraft) -> String {
        let (text, mappings) = draft.rendered()
        guard !mappings.isEmpty else { return text }
        state.withLock { s in
            for item in draft.items where item.restoresLocally {
                let replacement = item.replacement
                guard !replacement.isEmpty else { continue }
                let key = RedactionDetector.normalizedKey(kind: item.kind, value: item.original)
                s.toOriginal[replacement] = item.original
                s.toPlaceholder[key] = replacement
                let num = placeholderIndex(replacement, prefix: item.kind.prefix)
                if let num, num > (s.counters[item.kind] ?? 0) {
                    s.counters[item.kind] = num
                }
            }
        }
        return text
    }

    /// Redacts outgoing message text immediately with default `.redact` decisions when enabled.
    @discardableResult
    func redact(
        _ text: String,
        enabled: Bool,
        modelCandidates: [RedactionCandidate] = [],
        useSystemNameTagger: Bool = false
    ) -> String {
        guard enabled, !text.isEmpty else { return text }
        let d = draft(for: text, modelCandidates: modelCandidates, useSystemNameTagger: useSystemNameTagger)
        return commit(d)
    }

    /// Redacts outgoing web search queries when enabled, keeping placeholder mappings in RAM.
    @discardableResult
    func redactSearchQuery(_ query: String, enabled: Bool) -> String {
        redact(query, enabled: enabled)
    }

    /// Restores placeholders in an incoming/displayed reply locally in a single pass.
    /// Longest placeholder keys match first to avoid prefix collisions and double expansion.
    func restore(_ text: String) -> String {
        guard !text.isEmpty, text.contains("[") else { return text }
        let map = state.withLock { $0.toOriginal }
        guard !map.isEmpty else { return text }
        let keys = map.keys.sorted { $0.count > $1.count }
        let pattern = keys.map(NSRegularExpression.escapedPattern(for:)).joined(separator: "|")
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return text }
        let ns = text as NSString
        let matches = regex.matches(in: text, range: NSRange(location: 0, length: ns.length))
        guard !matches.isEmpty else { return text }
        let out = NSMutableString(string: text)
        for m in matches.reversed() {
            let key = ns.substring(with: m.range)
            if let original = map[key] {
                out.replaceCharacters(in: m.range, with: original)
            }
        }
        return String(out)
    }

    func hasPlaceholder(_ text: String) -> Bool {
        let keys = state.withLock { Array($0.toOriginal.keys) }
        return keys.contains { text.contains($0) }
    }

    /// Wipes all in-memory placeholder mappings and resets counters.
    func clear() {
        state.withLock { $0 = State() }
    }

    private func placeholderIndex(_ placeholder: String, prefix: String) -> Int? {
        let head = "[\(prefix)_"
        guard placeholder.hasPrefix(head), placeholder.hasSuffix("]") else { return nil }
        let digits = placeholder.dropFirst(head.count).dropLast()
        return Int(digits)
    }
}

/// Coordinates deterministic detection plus an optional model detector with graceful fallback.
nonisolated enum RedactionPipeline {
    /// Optional detector hook (local model or test double). Errors fall back silently to deterministic rules.
    typealias ModelDetector = @Sendable (String) async throws -> [RedactionCandidate]

    static func prepare(
        text: String,
        attachments: [(id: UUID, name: String, text: FileText, redact: Bool)] = [],
        vault: RedactionVault,
        redactText: Bool,
        useSystemNameTagger: Bool = false,
        modelDetect: ModelDetector? = nil
    ) async -> RedactionReview {
        let messageDraft: RedactionDraft
        if redactText {
            let modelHits = await safeModelDetect(text, modelDetect)
            messageDraft = vault.draft(for: text, modelCandidates: modelHits, useSystemNameTagger: useSystemNameTagger)
        } else {
            messageDraft = RedactionDraft(sourceText: text, items: [])
        }
        var fileReviews: [AttachmentRedaction] = []
        for file in attachments where file.redact {
            var partDrafts: [RedactionDraft] = []
            for part in file.text.parts {
                let hits = await safeModelDetect(part, modelDetect)
                partDrafts.append(vault.draft(for: part, modelCandidates: hits, useSystemNameTagger: useSystemNameTagger))
            }
            fileReviews.append(AttachmentRedaction(id: file.id, name: file.name, parts: partDrafts))
        }
        return RedactionReview(message: messageDraft, attachments: fileReviews)
    }

    /// Commits a reviewed `AttachmentRedaction` back into its `FileText` copy without mutating the original draft on disk.
    static func apply(_ review: AttachmentRedaction, to text: FileText, vault: RedactionVault) -> FileText {
        var out = text
        var redactedParts = text.parts
        for (i, draft) in review.parts.enumerated() where redactedParts.indices.contains(i) {
            redactedParts[i] = vault.commit(draft)
        }
        out = FileText(unit: text.unit, parts: redactedParts, total: text.total)
        out.pasted = text.pasted
        out.shown = text.shown
        out.by = text.by
        out.mail = text.mail
        return out
    }

    private static func safeModelDetect(_ text: String, _ modelDetect: ModelDetector?) async -> [RedactionCandidate] {
        guard let modelDetect, !text.isEmpty else { return [] }
        return (try? await modelDetect(text)) ?? []
    }
}
