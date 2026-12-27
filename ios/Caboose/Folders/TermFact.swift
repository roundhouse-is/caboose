import Foundation

/// One condition or term of an agreement, kept as JSON in `FolderEntry.plan` on a `FolderEntry` of kind `.term`. Every field comes from the
/// model for one paper and is checked against a verbatim quote by `TermsCheck`. Code merges facts with `AgreementTerms`.
nonisolated struct TermFact: Equatable, Sendable {
    static let kind = "term"
    static let base = "base", adds = "adds", replaces = "replaces", cancels = "cancels", web = "web"
    static let agreement = "agreement", leg = "leg", item = "item", person = "person"
    static let effects: Set = [base, adds, replaces, cancels, web]
    static let scopes: Set = [agreement, leg, item, person]
    static let kinds: Set = ["flight", "train", "bus", "boat", "stay", "car", "event", "subscription", "telecom", "utility", "insurance", "lease", "gym", "purchase", "other"]

    var agreementKind = "", agreementId = "", parties = "", topic = ""
    var effect = TermFact.base, scope = TermFact.agreement
    var leg = "", item = "", label = "", summary = ""
    var detail: [String: String] = [:]
    var quote = "", termsLink = ""
    /// The question whether it is something to bring has its answer, see `BringSame.brings`.
    var asked = false

    init(agreementKind: String = "", agreementId: String = "", parties: String = "", topic: String = "", effect: String = TermFact.base, scope: String = TermFact.agreement,
         leg: String = "", item: String = "", label: String = "", summary: String = "", detail: [String: String] = [:], quote: String = "", termsLink: String = "") {
        self.agreementKind = agreementKind; self.agreementId = agreementId; self.parties = parties; self.topic = topic
        self.effect = effect; self.scope = scope; self.leg = leg; self.item = item; self.label = label; self.summary = summary
        self.detail = detail; self.quote = quote; self.termsLink = termsLink
    }

    var plainLabel: String { label.isEmpty ? Self.labelFor(topic) : label }

    var text: String {
        var f: [JSON.Field] = []
        func put(_ k: String, _ v: String) { if !v.isEmpty { f.append(.init(k, .string(v))) } }
        put("agreement_kind", agreementKind); put("agreement_id", agreementId); put("parties", parties); put("topic", topic)
        put("effect", effect == Self.base ? "" : effect); put("scope", scope == Self.agreement ? "" : scope)
        put("leg", leg); put("item", item); put("label", label); put("summary", summary)
        if !detail.isEmpty {
            f.append(.init("detail", .object(detail.keys.sorted().map { .init($0, .string(detail[$0] ?? "")) })))
        }
        put("quote", quote); put("terms_link", termsLink)
        if asked { f.append(.init("asked", .bool(true))) }
        return JSON.object(f).encoded
    }

    init?(text: String) {
        guard let j = JSON.parse(text), j.fields != nil else { return nil }
        func s(_ k: String) -> String { j[k]?.text ?? "" }
        var d: [String: String] = [:]
        for x in j["detail"]?.fields ?? [] { if let v = x.value.word { d[x.key] = v } }
        self.init(agreementKind: s("agreement_kind"), agreementId: s("agreement_id"), parties: s("parties"), topic: s("topic"),
                  effect: s("effect").isEmpty ? Self.base : s("effect"), scope: s("scope").isEmpty ? Self.agreement : s("scope"),
                  leg: s("leg"), item: s("item"), label: s("label"), summary: s("summary"), detail: d, quote: s("quote"), termsLink: s("terms_link"))
        asked = j["asked"]?.flag ?? false
    }

    static func of(_ e: FolderEntry) -> TermFact? {
        guard e.kind == .term else { return nil }
        guard let f = TermFact(text: e.plan ?? "") else { return nil }
        guard f.topic == "bring", e.mail > 0, !e.said, !e.added, !e.confirmed, e.fix == nil else { return f }
        // What is nothing to bring or to do goes to the rules. What the person reads there is unchanged.
        let t = BringSame.task(f.summary)
        if t.isEmpty, !f.summary.isBlank { return f.ruled }
        var out = f; out.summary = t; return out
    }
    /// The same as a rule, since it is nothing to bring.
    var ruled: TermFact { var f = self; f.topic = "item_rules"; f.label = ""; return f }

    /// The plain label of a topic when the model gave none. Never derived from the paper's words.
    static func labelFor(_ topic: String) -> String {
        let head = topic.split(separator: ".", maxSplits: 1).first.map(String.init) ?? topic
        let sub = topic.contains(".") ? String(topic.split(separator: ".", maxSplits: 1).last ?? "") : ""
        switch head {
        case "parties": return "Parties"
        case "plan_tier": return "Fare"
        case "dates_term": return "Term"
        case "notice_cancel": return "Notice and cancel"
        case "price": return "Price"
        case "included": return "Included"
        case "excluded": return "Excluded"
        case "allowance":
            switch sub { case "bag_checked": return "Checked bag"; case "bag_cabin": return "Cabin bag"; case "bag_underseat": return "Under-seat bag"; case "mileage": return "Mileage"; case "fuel": return "Fuel"; default: return "Allowance" }
        case "deadlines":
            switch sub { case "checkin": return "Check-in"; case "gate": return "Gate closes"; case "doors": return "Doors open"; default: return "Deadline" }
        case "bring": return "What to bring"
        case "rights":
            switch sub { case "cancel_free": return "Free cancellation until"; case "withdrawal": return "Withdrawal"; case "return": return "Return window"; case "warranty": return "Warranty"; case "changes": return "Changes"; case "refunds": return "Refunds"; default: return "Rights" }
        case "addon": return "Added later"
        case "item_rules": return "Item and use rules"
        case "agreement": return "Agreement"
        default:
            let s = topic.replacingOccurrences(of: "_", with: " ")
            return s.isEmpty ? "Term" : s.prefix(1).uppercased() + s.dropFirst()
        }
    }
}
