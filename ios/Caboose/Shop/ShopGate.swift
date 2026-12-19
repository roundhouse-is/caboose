import Foundation

/// What stands before the order reader's model question: who the mail is really from, and who the seller can be.
/// The decision whether a mail is an order stays with the model (`OrderRead.system`, field `booking`); this holds only the facts
/// that need no model. Shared cases are in `shopping.json`, `orderGate`.
nonisolated enum ShopGate {
    /// The mail as the reader judges it: a forward is read by its original sender, never by the person who forwarded it.
    struct View: Equatable, Sendable {
        var sender: String, name: String, subject: String, forwarded: Bool, seller: String
    }

    private static func re(_ p: String) -> NSRegularExpression { try! NSRegularExpression(pattern: p, options: [.caseInsensitive, .anchorsMatchLines]) }
    private static let marker = re(#"^\s*(-{2,}\s*(forwarded message|weitergeleitete nachricht|original message|urspr\S* nachricht)\s*-{2,}|begin forwarded message:?|anfang der weitergeleiteten nachricht:?|content-type:\s*message/rfc822.*)\s*$"#)
    private static let prefix = re(#"^\s*(fwd?|wg|tr)\s*:"#)
    private static let fromLine = re(#"^\s*(from|von|de)\s*:\s*(.+)$"#)
    private static let subjectLine = re(#"^\s*(subject|betreff)\s*:\s*(.+)$"#)
    private static let address = re(#"([^<>"]*?)\s*<([^<>\s]+@[^<>\s]+)>|([^\s<>]+@[^\s<>]+)"#)
    private static let salutation = re(#"^\s*(dear|hello|hi|hallo|sehr geehrte[r]?|guten tag|liebe[r]?)\s+(?:(?:mr|mrs|ms|miss|herr|frau)\.?\s+)?([^,!:\n]+)[,!:]?\s*$"#)
    private static let labelled = re(#"^\s*(passenger|traveller|traveler|reisende[r]?|fahrgast|guest|gast|customer|kunde|name)\s*:\s*([^\n,]+)"#)

    private static func group(_ r: NSRegularExpression, _ s: String, _ i: Int) -> String? {
        guard let m = r.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)), let g = Range(m.range(at: i), in: s) else { return nil }
        return String(s[g]).trimmingCharacters(in: .whitespaces)
    }
    private static func all(_ r: NSRegularExpression, _ s: String, _ i: Int) -> [String] {
        r.matches(in: s, range: NSRange(s.startIndex..., in: s)).compactMap { m in Range(m.range(at: i), in: s).map { String(s[$0]) } }
    }
    private static func plain(_ s: String) -> String {
        s.lowercased().unicodeScalars.map { CharacterSet.letters.contains($0) ? Character($0) : " " }.reduce(into: "") { $0.append($1) }
            .split(separator: " ").joined(separator: " ")
    }

    static func view(subject: String, sender: String, name: String, text: String) -> View {
        let whole = NSRange(text.startIndex..., in: text)
        let at = marker.firstMatch(in: text, range: whole)
        let forwarded = at != nil || prefix.firstMatch(in: subject, range: NSRange(subject.startIndex..., in: subject)) != nil
        guard forwarded else { return View(sender: sender, name: name, subject: subject, forwarded: false, seller: seller(name: name, sender: sender, text: text)) }
        var head = ""
        if let at, let r = Range(at.range, in: text) { head = text[r.upperBound...].split(separator: "\n", omittingEmptySubsequences: false).prefix(14).joined(separator: "\n") }
        let from = group(fromLine, head, 2) ?? ""
        guard let a = address.firstMatch(in: from, range: NSRange(from.startIndex..., in: from)) else {
            return View(sender: sender, name: name, subject: subject, forwarded: true, seller: "")
        }
        let origSender = (Range(a.range(at: 2), in: from).map { String(from[$0]) } ?? Range(a.range(at: 3), in: from).map { String(from[$0]) } ?? "")
        let origName = (Range(a.range(at: 1), in: from).map { String(from[$0]) } ?? "").trimmingCharacters(in: CharacterSet(charactersIn: "\" ").union(.whitespaces))
        let origSubject = group(subjectLine, head, 2) ?? ""
        return View(sender: origSender, name: origName, subject: origSubject.isEmpty ? subject : origSubject, forwarded: true, seller: seller(name: origName, sender: origSender, text: text))
    }

    /// A name that the mail itself gives to a person: after a greeting, or as the traveller, guest or customer.
    static func isPerson(_ name: String, in text: String) -> Bool {
        let n = plain(name)
        guard n.count >= 3 else { return false }
        let people = (all(salutation, text, 2) + all(labelled, text, 2)).map(plain).filter { $0.count >= 3 }
        return people.contains { $0 == n || $0.contains(n) || n.contains($0) }
    }

    /// The seller is a shop or company. A person's name, the traveller's or the one in the greeting, is never the seller.
    static func seller(name: String, sender: String, text: String) -> String {
        let n = name.trimmingCharacters(in: CharacterSet(charactersIn: "\" ").union(.whitespaces))
        if !n.isEmpty, !isPerson(n, in: text) { return n }
        guard let first = Providers.domain(sender).split(separator: ".").first, let c = first.first else { return "" }
        return c.uppercased() + first.dropFirst()
    }

    /// The seller by the model's word when it is a company, else by the mail.
    static func seller(answer: String, view: View, text: String) -> String {
        let a = answer.trimmingCharacters(in: .whitespacesAndNewlines)
        return !a.isEmpty && !isPerson(a, in: text) ? a : view.seller
    }

    /// The mail as the reader judges it, with the original sender when it is a forward.
    static func judged(_ m: FolderMail) -> FolderMail {
        let v = view(subject: m.subject, sender: m.sender, name: m.name, text: m.text)
        guard v.forwarded, !v.sender.isEmpty else { return m }
        var j = m; j.sender = v.sender; j.name = v.name; j.subject = v.subject
        return j
    }
}
