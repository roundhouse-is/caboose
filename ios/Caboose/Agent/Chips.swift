import Foundation

/// The exact strings of an answer that a tap copies, and what a held one offers. The model marks them as inline code, see
/// docs/design/tap-to-copy.md. The rules and their tests are those of the Android app.
nonisolated enum Chips {
    enum Row: CaseIterable {
        case copy, call, map, mail, calendar, search, ask, select
        var label: String {
            switch self {
            case .copy: "Copy"; case .call: "Call"; case .map: "Open in Maps"; case .mail: "Write an email"; case .calendar: "Add to calendar"
            case .search: "Search the web"; case .ask: "Ask about this"; case .select: "Select text"
            }
        }
    }
    /// What the phone's own detector found the words of a chip to be. Only these get a row; the rest are named and searched.
    enum Kind: String, CaseIterable {
        case phone, address, email, date, flight
        var label: String { switch self { case .phone: "Phone number"; case .address: "Address"; case .email: "Email address"; case .date: "Date"; case .flight: "Flight number" } }
        var row: Row? { switch self { case .phone: .call; case .address: .map; case .email: .mail; case .date: .calendar; case .flight: nil } }
    }
    /// A kind, with what its row needs: the date of an event, or where a call or a mail goes.
    struct Found: Equatable { let kind: Kind; var date: Date? = nil, duration: TimeInterval = 0, url: URL? = nil }

    /// The words a tap copies. A link is never a chip, and blank marks are none.
    static func of(_ line: String) -> [String] {
        Markdown.spans(line).compactMap { s in
            let t = s.text.trimmingCharacters(in: .whitespaces)
            return s.code && s.url == nil && !t.isEmpty ? t : nil
        }
    }
    /// The chips of a whole part. A block of code is copied whole, never as chips.
    static func of(_ block: Block) -> [String] {
        switch block {
        case .paragraph(let t), .heading(_, let t), .quote(let t): of(t)
        case .item(_, let t, _): of(Markdown.box(t)?.words ?? t)
        case .table(let cols, let rows, _): (cols + rows.flatMap(\.self)).flatMap(of)
        case .picture(let alt, _): of(alt)
        case .code, .rule: []
        }
    }

    /// `app`: an app on the phone can do the row of `kind`. `search`: the chat has a working web search. `ask`: a question can be asked here.
    static func rows(_ kind: Kind?, app: Bool, search: Bool, ask: Bool) -> [Row] {
        [.copy] + [kind?.row].compactMap { app ? $0 : nil } + (search ? [.search] : []) + (ask ? [.ask] : []) + [.select]
    }

    static func copied(_ chip: String) -> String { "Copied \(chip)" }
    static func copy(_ chip: String) -> String { "Copy \(chip)" }
    static func more(_ chip: String) -> String { "More for \(chip)" }

    /// A tap on a chip opens this link of the app's own, which the answer handles itself.
    static let scheme = "caboose-chip"
    static func link(_ words: String) -> URL? {
        var c = URLComponents(); c.scheme = scheme; c.host = "copy"; c.queryItems = [URLQueryItem(name: "w", value: words)]
        return c.url
    }
    static func words(_ url: URL) -> String? {
        guard url.scheme == scheme else { return nil }
        return URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems?.first { $0.name == "w" }?.value
    }

    private static let detector = try? NSDataDetector(types: NSTextCheckingResult.CheckingType([.phoneNumber, .address, .link, .date, .transitInformation]).rawValue)
    /// What the phone's own detector names the whole chip. A match on a part of it names nothing.
    static func detect(_ words: String) -> Found? {
        let all = NSRange(words.startIndex..., in: words)
        guard let m = detector?.firstMatch(in: words, range: all), m.range == all else { return nil }
        switch m.resultType {
        case .phoneNumber: return m.phoneNumber.flatMap { URL(string: "tel:" + $0.filter { $0.isNumber || $0 == "+" }) }.map { Found(kind: .phone, url: $0) }
        case .address: return Found(kind: .address, url: URL(string: "maps://?q=" + (words.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? "")))
        case .link: return m.url?.scheme == "mailto" ? Found(kind: .email, url: m.url) : nil
        case .date: return m.date.map { Found(kind: .date, date: $0, duration: m.duration) }
        case .transitInformation: return m.components?[.flight] != nil ? Found(kind: .flight) : nil
        default: return nil
        }
    }
}
