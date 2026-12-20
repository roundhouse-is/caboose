import Foundation

/// What the receipt mail itself gave for its details page: the purchase time, the place and the full text.
nonisolated struct ReceiptInfo: Equatable, Sendable {
    var bought = "", place = "", text = ""
}

/// What the receipt details page shows. `title` is the merchant when known, else the mail subject.
nonisolated struct ReceiptDetails: Equatable, Sendable {
    let merchant: String, whenText: String, amount: String, place: String, subject: String, sender: String, text: String
    var title: String { !merchant.isEmpty ? merchant : !subject.isEmpty ? subject : "Receipt" }
}

/// The words and order of the trip receipts picker: one title, line, spoken label and details per receipt,
/// the checkbox label, the running total of the ticked ones, and oldest-first ordering.
/// Shared cases are in `receipt-picker.json`.
nonisolated enum ReceiptPicker {
    static let instruction = "Tick the receipts that belong to this trip."
    static let openMail = "Open the mail"
    static let choice = "Counts for this trip"
    private static let titleMax = 48
    private static let unknownSender = "Unknown sender"
    private static let email = Finder(#"[A-Za-z0-9._%+'-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}"#)
    private static let relay = Finder(#"(?i)\s*\[via [^\]]+\]\s*$"#)
    private static let spaces = Finder(#"\s+"#)
    private static let words = Finder(#"[\p{L}\p{N}]+"#)
    private static let placeLine = Finder(#"(?im)^\s*(?:place|location|venue|where)\s*:\s*(.+?)\s*$"#)
    private static let isoTime = Finder(#"(?<!\d)(\d{4})-(\d{1,2})-(\d{1,2})[T ](\d{1,2})[:.](\d{2})(?::\d{2})?(?!\d)"#)
    private static let namedTime = Finder(#"(?i)(?<!\d)(\d{1,2})\s+(Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|Sep(?:t(?:ember)?)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?)\s+(\d{4})[\s,]+(?:(?:at|um|uhr)\s+)?(\d{1,2})[:.](\d{2})(?:\s*([ap])\.?m\.?)?"#)
    private static let weekdays = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"]
    private static let shortWeekdays = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]
    private static let months = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"]
    private static let monthNumbers = ["jan": 1, "feb": 2, "mar": 3, "apr": 4, "may": 5, "jun": 6, "jul": 7, "aug": 8, "sep": 9, "oct": 10, "nov": 11, "dec": 12]
    private static let kinds: [(String, String)] = [
        ("ride", "Ride"), ("taxi", "Ride"), ("flight", "Flight"), ("train", "Train"), ("rail", "Train"),
        ("ferry", "Ferry"), ("bus", "Bus"), ("hotel", "Stay"), ("stay", "Stay"), ("parking", "Parking"),
        ("fuel", "Fuel"), ("restaurant", "Meal"), ("dinner", "Meal"), ("lunch", "Meal"),
        ("breakfast", "Meal"), ("meal", "Meal"), ("cafe", "Cafe"), ("coffee", "Coffee"),
        ("bakery", "Bakery"), ("newsletter", "Newsletter"), ("books", "Books"), ("book", "Books"),
        ("subscription", "Subscription"), ("booking", "Booking"), ("kiosk", "Kiosk"),
        ("shop", "Shop"), ("order", "Order"), ("ticket", "Ticket"),
    ]

    private struct Stamp: Comparable {
        let day: Day, minute: Int
        static func < (a: Stamp, b: Stamp) -> Bool { (a.day, a.minute) < (b.day, b.minute) }
        var clock: String { String(format: "%02d:%02d", minute / 60, minute % 60) }
    }

    /// Who was paid, or the mail subject when no merchant name is known. Never a placeholder.
    static func title(_ o: ReceiptOffer) -> String {
        let m = merchant(o)
        let subject = MailText.header(o.subject).trimmingCharacters(in: .whitespaces)
        let fallback = subject.isEmpty ? "Receipt" : subject
        return cut(m.isEmpty ? fallback : m, titleMax)
    }

    /// A merchant name, or empty when only an address or no name is known. Never an address or a relay tag.
    static func merchant(_ o: ReceiptOffer) -> String {
        let name = MailText.header(o.senderName).trimmingCharacters(in: .whitespaces)
        let clean = relay.replacing(name) { _ in "" }.trimmingCharacters(in: .whitespaces)
        if clean.isEmpty || clean.contains("@") || email.hit(clean) { return "" }
        return spaces.replacing(clean) { _ in " " }
    }

    /// Short word for what was paid, skipping any word already in the merchant name.
    static func what(_ o: ReceiptOffer) -> String {
        let subjectStems = stems(MailText.header(Conversations.subject(o.subject)))
        if subjectStems.isEmpty { return "" }
        let merchantStems = stems(merchant(o))
        for (needle, label) in kinds {
            if subjectStems.contains(stem(needle)), !merchantStems.contains(stem(label.lowercased())) { return label }
        }
        return ""
    }

    /// What was paid, the purchase time when the mail gives one (else when the mail came), and the amount.
    static func line(_ o: ReceiptOffer, zone: TimeZone, info: ReceiptInfo = ReceiptInfo()) -> String {
        [what(o), shortWhen(o, zone, info), amount(o)].filter { !$0.isEmpty }.joined(separator: ", ")
    }

    /// What a screen reader reads for the row, separate from its checkbox.
    static func spoken(_ o: ReceiptOffer, zone: TimeZone, info: ReceiptInfo = ReceiptInfo()) -> String {
        [title(o), what(o), amount(o), longWhen(o, zone, info)].filter { !$0.isEmpty }.joined(separator: ", ")
    }

    /// Offers ordered by when each receipt happened (purchase time when known, else mail time), oldest first.
    static func sorted(_ offers: [ReceiptOffer], zone: TimeZone, infos: [String: ReceiptInfo] = [:]) -> [ReceiptOffer] {
        offers.sorted { a, b in
            let ta = happenedAt(a, zone, infos[a.id] ?? ReceiptInfo())
            let tb = happenedAt(b, zone, infos[b.id] ?? ReceiptInfo())
            if ta != tb { return ta < tb }
            if a.at != b.at { return a.at < b.at }
            return a.id < b.id
        }
    }

    /// Ids ticked when the picker first opens: only those the model judged a trip receipt.
    static func defaultIds(_ offers: [ReceiptOffer]) -> Set<String> { Set(offers.filter(\.ticked).map(\.id)) }

    static func checkbox(_ counted: Bool) -> String { "\(choice), \(counted ? "ticked" : "not ticked")" }

    static func details(_ o: ReceiptOffer, zone: TimeZone, info: ReceiptInfo = ReceiptInfo()) -> ReceiptDetails {
        let merchant = merchant(o)
        let subject = MailText.header(o.subject).isEmpty ? "No subject" : MailText.header(o.subject)
        return ReceiptDetails(
            merchant: merchant, whenText: longWhen(o, zone, info), amount: amount(o),
            place: MailText.header(info.place).trimmingCharacters(in: .whitespaces),
            subject: subject, sender: merchant.isEmpty ? unknownSender : merchant,
            text: MailText.clean(info.text)
        )
    }

    /// Reads the purchase time and place from a receipt mail's text.
    static func read(_ text: String, place: String = "") -> ReceiptInfo {
        let clean = MailText.clean(text)
        if clean.isEmpty { return ReceiptInfo(place: MailText.header(place).trimmingCharacters(in: .whitespaces)) }
        let found = boughtAt(clean)
        let parsed = placeLine.groups(clean).first?[1]?.trimmingCharacters(in: .whitespaces) ?? ""
        return ReceiptInfo(
            bought: found.map { "\($0.day.iso)T\($0.clock)" } ?? "",
            place: MailText.header(place.isEmpty ? parsed : place).trimmingCharacters(in: .whitespaces),
            text: clean
        )
    }

    private static func stem(_ word: String) -> String {
        word.count >= 4 && word.hasSuffix("s") ? String(word.dropLast()) : word
    }

    private static func stems(_ text: String) -> Set<String> {
        Set(words.all(in: text.lowercased()).compactMap { $0.groups[0].map(stem) })
    }

    static func total(_ offers: [ReceiptOffer]) -> String {
        let count = offers.count
        let head = count == 1 ? "1 receipt" : "\(count) receipts"
        if count == 0 { return head }
        var sums: [String: Decimal] = [:], order: [String] = []
        for o in offers {
            guard let amount = FolderCheck.amount(o.amount) else { continue }
            let currency = FolderExpenses.currency(o.amount)
            if sums[currency] == nil { order.append(currency); sums[currency] = 0 }
            sums[currency, default: 0] += amount
        }
        if order.isEmpty { return head }
        return ([head] + order.map { FolderExpenses.shownAmount(sums[$0] ?? 0, $0) }).joined(separator: ", ")
    }

    private static func amount(_ o: ReceiptOffer) -> String { MailText.header(o.amount).trimmingCharacters(in: .whitespaces) }

    private static func happenedAt(_ o: ReceiptOffer, _ zone: TimeZone, _ info: ReceiptInfo) -> Date {
        boughtDate(info.bought, zone) ?? o.at
    }

    private static func boughtDate(_ value: String, _ zone: TimeZone) -> Date? {
        let v = value.trimmingCharacters(in: .whitespaces)
        if v.isEmpty { return nil }
        if let m = v.wholeMatch(of: /(\d{4})-(\d{1,2})-(\d{1,2})[T ](\d{1,2}):(\d{2})(?::(\d{2}))?/),
           let y = Int(m.1), let mo = Int(m.2), let d = Int(m.3),
           Day(String(format: "%04d-%02d-%02d", y, mo, d)) != nil,
           let h = Int(m.4), let min = Int(m.5), (0..<24).contains(h), (0..<60).contains(min) {
            let sec = m.6.flatMap { Int($0) } ?? 0
            guard (0..<60).contains(sec) else { return nil }
            var calendar = Calendar(identifier: .gregorian); calendar.timeZone = zone
            return calendar.date(from: DateComponents(year: y, month: mo, day: d, hour: h, minute: min, second: sec))
        }
        return try? Date(v, strategy: .iso8601)
    }

    private static func stamp(_ o: ReceiptOffer, _ zone: TimeZone, _ info: ReceiptInfo) -> Stamp {
        if let bought = stampFromValue(info.bought, zone) { return bought }
        var calendar = Calendar(identifier: .gregorian); calendar.timeZone = zone
        let minute = 60 * calendar.component(.hour, from: o.at) + calendar.component(.minute, from: o.at)
        return Stamp(day: Day(o.at, zone), minute: minute)
    }

    private static func shortWhen(_ o: ReceiptOffer, _ zone: TimeZone, _ info: ReceiptInfo) -> String {
        let s = stamp(o, zone, info)
        return "\(shortWeekdays[s.day.weekday - 1]) \(s.day.day) \(months[s.day.month - 1]), \(s.clock)"
    }

    private static func longWhen(_ o: ReceiptOffer, _ zone: TimeZone, _ info: ReceiptInfo) -> String {
        let s = stamp(o, zone, info)
        return "\(weekdays[s.day.weekday - 1]) \(s.day.short), \(s.clock)"
    }

    private static func stampFromValue(_ value: String, _ zone: TimeZone) -> Stamp? {
        let v = value.trimmingCharacters(in: .whitespaces)
        if v.isEmpty { return nil }
        if let m = v.wholeMatch(of: /(\d{4})-(\d{1,2})-(\d{1,2})[T ](\d{1,2}):(\d{2})(?::\d{2})?/),
           let day = Day(String(format: "%04d-%02d-%02d", Int(m.1) ?? 0, Int(m.2) ?? 0, Int(m.3) ?? 0)),
           let h = Int(m.4), let min = Int(m.5), (0..<24).contains(h), (0..<60).contains(min) {
            return Stamp(day: day, minute: h * 60 + min)
        }
        if let date = try? Date(v, strategy: .iso8601) {
            var calendar = Calendar(identifier: .gregorian); calendar.timeZone = zone
            return Stamp(day: Day(date, zone), minute: 60 * calendar.component(.hour, from: date) + calendar.component(.minute, from: date))
        }
        return nil
    }

    private static func boughtAt(_ text: String) -> Stamp? {
        var hits: [(at: Int, stamp: Stamp)] = []
        func number(_ s: String?) -> Int? { s.flatMap { Int($0) } }
        for m in isoTime.all(in: text) {
            guard let y = number(m.groups[1]), let mo = number(m.groups[2]), let d = number(m.groups[3]),
                  let day = Day(String(format: "%04d-%02d-%02d", y, mo, d)),
                  let h = number(m.groups[4]), let min = number(m.groups[5]), (0..<24).contains(h), (0..<60).contains(min) else { continue }
            hits.append((m.at.location, Stamp(day: day, minute: h * 60 + min)))
        }
        for m in namedTime.all(in: text) {
            guard let d = number(m.groups[1]), let mo = monthNumbers[String((m.groups[2] ?? "").prefix(3)).lowercased()],
                  let y = number(m.groups[3]), let day = Day(String(format: "%04d-%02d-%02d", y, mo, d)),
                  var h = number(m.groups[4]), let min = number(m.groups[5]) else { continue }
            let marker = m.groups.count > 6 ? (m.groups[6] ?? "") : ""
            switch marker.lowercased().prefix(1) {
            case "p": if h < 12 { h += 12 }
            case "a": if h == 12 { h = 0 }
            default: break
            }
            guard (0..<24).contains(h), (0..<60).contains(min) else { continue }
            hits.append((m.at.location, Stamp(day: day, minute: h * 60 + min)))
        }
        return hits.min { $0.at < $1.at }?.stamp
    }

    /// Like chat titles: cut between words when room is short, with an ellipsis.
    private static func cut(_ text: String, _ most: Int) -> String {
        if text.count <= most { return text }
        let head = String(text.prefix(most))
        let cut: String
        if text[text.index(text.startIndex, offsetBy: most)].isWhitespace { cut = head }
        else if let space = head.lastIndex(of: " "), head.distance(from: head.startIndex, to: space) >= most / 2 { cut = String(head[..<space]) }
        else { cut = head }
        return cut.trimmingCharacters(in: CharacterSet(charactersIn: " ,;:.-")) + "\u{2026}"
    }
}
