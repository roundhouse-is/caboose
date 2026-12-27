import Foundation

/// Whether what a mail or a model gave as a parcel number can be one, and whether an order number is one to show. Both go by the shape of
/// the number and by where it stands in the mail. Shared cases are in `parcel-numbers.json`.
nonisolated enum ParcelNumber {
    private nonisolated(unsafe) static let link = Finder(#"https?://[^\s<>"']+"#)
    private nonisolated(unsafe) static let allowed = Finder(#"^[A-Za-z0-9 \x{00A0}.\-]+$"#)
    /// What is written like a number but is a day, a phone number with its country, or a tax number.
    private nonisolated(unsafe) static let none = Finder(#"^(?:\d{1,4}[.\- ]\d{1,2}[.\- ]\d{2,4}|20[2-4]\d(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\d|3[01])|00[1-9][\d ]{8,16}|DE\d{9}|ATU\d{8})$"#)
    private nonisolated(unsafe) static let iban = Finder(#"^[A-Z]{2}\d{2}[A-Z0-9]{11,30}$"#)
    /// Formats that only a carrier gives out: they count wherever they stand.
    private nonisolated(unsafe) static let known = Finder(#"^(?:[A-Z]{2}\d{9}[A-Z]{2}|1Z[0-9A-Z]{16}|J[JV]D\d{10,20}|00340\d{15}|TBA\d{10,14}|3S[A-Z0-9]{2,6}\d{6,10}|LP\d{14}|4PX\d{10,16}(?:CN)?|99\d{16})$"#)
    /// A short code of letters and digits, such as the Track ID of GLS. It counts only where the mail says what it is.
    private nonisolated(unsafe) static let code = Finder(#"^(?=.*\d)(?=.*[A-Z])[A-Z0-9]{8}$"#)
    private nonisolated(unsafe) static let letters = Finder("[A-Z]{7}")
    private nonisolated(unsafe) static let beside = Finder(#"\p{L}{3,}"#)
    /// A number with a name of its own right before it: "Kundennummer", "Kd.-Nr.:". The first group is the name without the word for number.
    private nonisolated(unsafe) static let named = Finder(#"(\p{L}{2,}?)(?:s?(?:nummer|number|nr)|(?:\.\s?-?|-)(?:nummer|number|nr|no))[.:#\s]*$"#)
    private nonisolated(unsafe) static let toOrder = Finder(#"(\p{L}+)[#\s]*$"#)
    private nonisolated(unsafe) static let sentence = Finder(#"(?<=[?!])\s+|(?<=\p{L}{4}\.)\s+(?=\p{Lu})"#)
    private nonisolated(unsafe) static let word = Finder(#"\p{L}+|\p{N}[\p{N}.\-]*"#)

    // The words beside a number only decide where its shape leaves a doubt.
    private static let parcelWords = ["track", "sendung", "parcel", "paket", "pakket", "package", "shipment", "consignment", "waybill", "einschreiben", "zustell", "identcode", "identnum", "colis", "suivi", "zending", "paquete", "seguimiento", "pacco", "spedizione", "paczk", "przesy"]
    private static let orderWords = ["order", "bestell", "auftrag", "commande", "pedido", "ordine"]
    private static let otherWords = ["telefon", "phone", "mobil", "hotline", "invoice", "rechnung", "kunden", "customer", "artikel", "article", "item", "konto", "account", "steuer", "gutschein", "voucher"]
    private static let otherShort: Set = ["tel", "fax", "sku", "ean", "gtin", "isbn", "iban", "vat", "ust", "ustid"]

    private enum Label { case parcel, order, other }

    private static func isDigit(_ c: Character) -> Bool { ("0"..."9").contains(c) }
    static func flat(_ s: String) -> String { String(s.uppercased().filter { isDigit($0) || ("A"..."Z").contains($0) }) }

    /// Whether `number` is a parcel number of the mail `text`. `text` is blank when the mail is not there any more; `order` is the order number.
    static func good(_ number: String, text: String, order: String = "") -> Bool {
        let raw = number.trimmingCharacters(in: .whitespacesAndNewlines), flat = flat(raw)
        guard allowed.hit(raw), (8...35).contains(flat.count), !none.hit(raw) else { return false }
        if known.hit(flat) { return true }
        if isIban(flat) { return false }
        let short = code.hit(raw)
        guard short || shape(raw, flat) else { return false }
        let links = link.groups(text).compactMap { $0[0] }.filter { self.flat($0).contains(flat) }
        if links.contains(where: { Tracking.carrier(host: URLComponents(string: $0.trimmingCharacters(in: CharacterSet(charactersIn: ".,;)]")))?.host ?? "") != nil }) { return true }
        if flat == self.flat(order) { return false }
        let strong = !short && flat.count(where: isDigit) >= 12 && !raw.contains("-") && !raw.contains(".")
        if text.isBlank { return !short }
        let spots = spots(text, flat)
        if spots.isEmpty { return links.isEmpty ? strong : links.contains { l in parcelWords.contains { l.lowercased().contains($0) } } }
        let labels = spots.map(label)
        return labels.contains(.parcel) || strong && labels.contains(nil)
    }

    /// One run of letters and digits, mostly digits: every group of it holds a digit, but for a few capitals at its start or end.
    private static func shape(_ raw: String, _ flat: String) -> Bool {
        if raw.contains(where: { ("a"..."z").contains($0) }) { return false }
        let groups = raw.split { !($0.isLetter || $0.isNumber) }
        let whole = groups.enumerated().allSatisfy { i, g in
            g.contains(where: isDigit) || (i == 0 || i == groups.count - 1) && g.count <= 4 && g.allSatisfy { ("A"..."Z").contains($0) }
        }
        let turns = zip(flat, flat.dropFirst()).count { isDigit($0) != isDigit($1) }
        // A token out of a link is mostly digits too, but changes between letters and digits all the time.
        return whole && flat.count(where: isDigit) * 2 >= flat.count && turns <= 5 && !letters.hit(flat)
    }

    private static func isIban(_ flat: String) -> Bool {
        guard iban.hit(flat) else { return false }
        return (flat.dropFirst(4) + flat.prefix(4)).reduce(0) { rest, c in
            let v = Int(String(c), radix: 36) ?? 0
            return (rest * (v > 9 ? 100 : 10) + v) % 97
        } == 1
    }

    /// What stands before the number at each of its places outside of links: its line up to there, or the line above when it begins its line.
    private static func spots(_ text: String, _ flat: String) -> [String] {
        let find = Finder(#"(?i)(?<![\p{L}\p{N}])"# + flat.map(String.init).joined(separator: #"[ \t\x{00A0}.\-]{0,3}"#) + #"(?![\p{L}\p{N}])"#)
        let lines = link.replacing(text) { _ in " " }.components(separatedBy: .newlines).filter { !$0.isBlank }
        return lines.enumerated().flatMap { i, l in
            find.places(l).map { p in
                let before = (l as NSString).substring(to: p.location)
                return before.contains(where: \.isLetter) ? before : (i > 0 ? lines[i - 1] : "") + " " + before
            }
        }
    }

    /// What the words before a number call it. A number in between takes the word before it: "for order 4711".
    private static func label(_ text: String) -> Label? {
        let parts = sentence.replacing(text) { _ in "\n" }.components(separatedBy: "\n")
        let before = (parts.last { $0.contains(where: \.isLetter) } ?? text).lowercased()
        if let n = named.groups(before).first { return kind(n[1] ?? "") ?? .other }
        var open: [Label] = []
        for w in word.groups(before).compactMap({ $0[0] }) {
            if w.first?.isNumber == true { if w.count(where: \.isNumber) >= 3 { _ = open.popLast() } } else if let k = kind(w) { open.append(k) }
        }
        // "Tracking number of your order: ..." names the parcel, "your parcel for order ..." the order.
        let order = toOrder.groups(before).first.map { kind($0[1] ?? "") == .order } ?? false
        return open.last == .order && open.contains(.parcel) && !order ? .parcel : open.last
    }
    private static func kind(_ w: String) -> Label? {
        if parcelWords.contains(where: { w.contains($0) }) || Tracking.carriers.contains(where: { $0.aliases.contains(w) }) { return .parcel }
        if orderWords.contains(where: { w.hasPrefix($0) }) { return .order }
        return otherShort.contains(w) || otherWords.contains(where: { w.hasPrefix($0) }) ? .other : nil
    }

    /// Whether the order number `number` is one to show. A token that stands only in a link of the mails `texts` is none, and a long run of
    /// mixed letters and digits needs words beside it. Such a number still joins the mails of an order.
    static func showsOrder(_ number: String, _ texts: [String]) -> Bool {
        let flat = flat(number)
        if flat.isEmpty { return false }
        let spots = texts.flatMap { self.spots($0, flat) }
        if flat.count >= 20, flat.contains(where: isDigit), !flat.allSatisfy(isDigit) {
            return spots.contains { beside.hit($0) && $0.trimmingCharacters(in: .whitespaces).count <= 80 }
        }
        return !spots.isEmpty || !texts.contains { t in link.groups(t).contains { self.flat($0[0] ?? "").contains(flat) } }
    }
}
