import Foundation

/// What stands before the order reader's model question: who the mail is really from, and who the seller can be.
/// The decision whether a mail is an order stays with the model (`OrderRead.system`, field `booking`); this holds only the facts
/// that need no model. Shared cases are in `shopping.json`, `orderGate`.
nonisolated enum ShopGate {
    /// The mail as the reader judges it: a forward or a relayed mail is read by its original sender, never by who passed it on.
    struct View: Equatable, Sendable {
        var sender: String, name: String, subject: String, forwarded: Bool, seller: String
    }

    private static func re(_ p: String) -> NSRegularExpression { try! NSRegularExpression(pattern: p, options: [.caseInsensitive, .anchorsMatchLines]) }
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
        // The original sender is the one Forwarded judges, so a mail it unwraps is read the same way here. A relayed one comes with its own already.
        let j = Forwarded.judge(sender: sender, name: name, subject: subject, at: .distantFuture, text: text)
        let f = Forwarded.read(subject: subject, text: text)
        guard f.forwarded else { return View(sender: j.sender, name: j.name, subject: subject, forwarded: false, seller: seller(name: j.name, sender: j.sender, text: text)) }
        guard !f.sender.isEmpty else { return View(sender: sender, name: name, subject: subject, forwarded: true, seller: "") }
        return View(sender: f.sender, name: f.name, subject: f.subject, forwarded: true, seller: seller(name: f.name, sender: f.sender, text: text))
    }

    /// A name that the mail itself gives to a person: after a greeting, or as the traveller, guest or customer.
    static func isPerson(_ name: String, in text: String) -> Bool {
        let n = plain(name)
        guard n.count >= 3 else { return false }
        let people = (all(salutation, text, 2) + all(labelled, text, 2)).map(plain).filter { $0.count >= 3 }
        return people.contains { $0 == n || $0.contains(n) || n.contains($0) }
    }

    /// The seller is a shop or company. A person's name, the traveller's or the one in the greeting, is never the seller, and an address
    /// is never shown as a name: then the name of its domain stands for it.
    static func seller(name: String, sender: String, text: String) -> String {
        let n = name.trimmingCharacters(in: CharacterSet(charactersIn: "\" ").union(.whitespaces))
        if !n.isEmpty, !n.contains("@"), !isPerson(n, in: text) { return n }
        let domain = Providers.domain(sender)
        return domain.isEmpty ? "" : ShopName.of(domain)
    }

    /// The seller is the shop the model names, and nothing else: a mail from a payment service names the shop that was paid, or no shop.
    /// The sender's name or domain is never a fallback, because it made the payment service the seller.
    static func seller(answer: String, view: View, text: String) -> String {
        let a = answer.trimmingCharacters(in: .whitespacesAndNewlines)
        return !a.isEmpty && !a.contains("@") && !isPerson(a, in: text) ? a : ""
    }

    private static func key(_ s: String) -> String { String(s.lowercased().filter { $0.isLetter || $0.isNumber }) }

    /// An earlier version kept who sent the mail as the shop when it read none, also when that was a payment service.
    static func stoodIn(_ shop: String, _ view: View) -> Bool {
        let domain = Providers.domain(view.sender), s = key(shop)
        return shop.contains("@") || !s.isEmpty && [key(view.seller), key(ShopName.of(domain)), key(domain)].contains(s)
    }

    /// The sender's domain when the mail comes from `shop` itself, else blank: a payment service's domain is never the shop's.
    static func shopDomain(view: View, shop: String) -> String {
        let domain = Providers.domain(view.sender), s = key(shop)
        guard !domain.isEmpty, !s.isEmpty else { return "" }
        let own = [key(view.seller), key(ShopName.of(domain))].filter { !$0.isEmpty }
        return own.contains { s.contains($0) || $0.contains(s) } ? domain : ""
    }

    /// The shop of an order mail by the model's `answer`, and its domain when the mail comes from that shop itself.
    static func shop(answer: String, mail m: FolderMail) -> (name: String, domain: String) {
        let v = view(subject: m.subject, sender: m.sender, name: m.name, text: m.text)
        let name = seller(answer: answer, view: v, text: m.text)
        return (name, shopDomain(view: v, shop: name))
    }

    /// The mail as the reader judges it, with the original sender when it is a forward or relayed.
    static func judged(_ m: FolderMail) -> FolderMail {
        let v = view(subject: m.subject, sender: m.sender, name: m.name, text: m.text)
        guard !v.sender.isEmpty, v.forwarded || v.sender != m.sender else { return m }
        var j = m; j.sender = v.sender; j.name = v.name; j.subject = v.subject
        return j
    }
}
