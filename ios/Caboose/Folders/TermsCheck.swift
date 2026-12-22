import Foundation

/// Holds every term field a model answered against the paper's own words and checked dates, amounts and links. No model is asked here.
nonisolated enum TermsCheck {
    private static let run = Finder(#"\d+"#)
    private static func runs(_ s: String) -> Set<String> { Set(run.groups(s).compactMap { $0[0].map { String($0.drop { $0 == "0" }) } }) }
    private static let dateKeys: Set = ["start", "end", "until", "window", "departs"]
    private static let amountKeys: Set = ["price", "amount", "excess"]

    /// A link is kept only when it stands in the paper, is a public address, has no long token and carries no agreement number.
    static func link(_ value: String, _ text: String, _ agreementId: String) -> String {
        let raw = value.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !raw.isEmpty, FolderCheck.find(text, raw) != nil, PageReading.isPublic(raw), !PageReading.hasLongToken(raw) else { return "" }
        if !agreementId.isEmpty, raw.range(of: agreementId, options: .caseInsensitive) != nil { return "" }
        return raw
    }

    /// `f` as it may be kept, or nil when its quote is missing, not in `text`, or on a line that talks to an assistant.
    static func of(_ f: TermFact, in text: String, sourceId: Int, at: Date, zone: TimeZone = .current) -> FolderEntry? {
        let topic = f.topic.trimmingCharacters(in: .whitespacesAndNewlines)
        let quote = f.quote.trimmingCharacters(in: .whitespacesAndNewlines)
        let summary = f.summary.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !topic.isEmpty, !quote.isEmpty, !summary.isEmpty, let range = FolderCheck.find(text, quote) else { return nil }
        let whole = text as NSString
        if MailText.suspicious(whole.substring(with: whole.lineRange(for: range))) { return nil }
        var detail = f.detail
        if let l = detail["cancel_link"] { detail["cancel_link"] = link(l, text, f.agreementId) }
        var checked = f
        let kind = f.agreementKind.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        checked.agreementKind = kind.isEmpty ? "other" : kind
        checked.agreementId = f.agreementId.trimmingCharacters(in: .whitespacesAndNewlines)
        checked.topic = topic
        let ef = f.effect.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        checked.effect = TermFact.effects.contains(ef) ? ef : TermFact.base
        let sc = f.scope.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        checked.scope = TermFact.scopes.contains(sc) ? sc : TermFact.agreement
        let lab = f.label.trimmingCharacters(in: .whitespacesAndNewlines)
        checked.label = lab.isEmpty ? TermFact.labelFor(topic) : lab
        checked.summary = summary
        checked.detail = detail.filter { !$0.value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
        checked.quote = quote
        checked.termsLink = link(f.termsLink, text, f.agreementId)
        let sent = Day(at, zone)
        var right = runs(summary).isSubset(of: runs(quote))
        for (k, v) in checked.detail {
            if dateKeys.contains(k), FolderCheck.date(v) != nil, !FolderCheck.named(v, quote, sent, false, paper: text) { right = false }
            if amountKeys.contains(k), let want = FolderCheck.amount(v) {
                if !FolderCheck.amounts(quote).contains(want) { right = false }
            }
        }
        var e = FolderEntry(kind: .term, quote: quote, mail: sourceId, at: at)
        e.label = checked.label; e.words = checked.label; e.value = checked.summary
        e.plan = checked.text
        e.doubt = right ? nil : .compare
        return e
    }
}
