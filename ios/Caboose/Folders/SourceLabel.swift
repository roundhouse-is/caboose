import Foundation

/// One name for a source in every folder page and in chat: a sender name, a paper title or a host, never an email address.
nonisolated enum SourceLabel {
    static let own = "Your mail"
    private static let short: DateFormatter = {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = .gmt; f.dateFormat = "d MMM"; return f
    }()
    private static let long: DateFormatter = {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = .gmt; f.dateFormat = "d MMM yyyy"; return f
    }()
    private static func plain(_ s: String) -> String {
        let named = String(s.split(separator: "<", maxSplits: 1, omittingEmptySubsequences: false).first ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if !named.isEmpty, !named.contains("@") { return MailText.header(named) }
        var address = s.trimmingCharacters(in: .whitespacesAndNewlines)
        if let i = address.firstIndex(of: "<") {
            let rest = address[address.index(after: i)...]
            address = String(rest.split(separator: ">", maxSplits: 1, omittingEmptySubsequences: false).first ?? "")
        }
        if address.contains("@") { address = String(address.split(separator: "@").last ?? "") }
        if address.isEmpty { address = named }
        return MailText.header(address.isEmpty ? "an unknown sender" : address)
    }

    /// The source name alone: sender, paper title, host or "You set this".
    static func name(_ m: FolderMail) -> String {
        if m.isPaper {
            if m.added, m.paper == .camera { return "Your photo" }
            let title = m.subject.trimmingCharacters(in: .whitespacesAndNewlines)
            if !title.isEmpty, !title.contains("@") { return MailText.header(title) }
            return m.added ? "Your photo" : "Paper"
        }
        if m.own, m.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return own }
        if m.name.contains("@") { return plain(m.name) }
        let n = m.name.trimmingCharacters(in: .whitespacesAndNewlines)
        if !n.isEmpty { return MailText.header(n) }
        return plain(m.sender)
    }

    static func date(_ at: Date, _ zone: TimeZone, year: Bool = false) -> String {
        let f = year ? long : short
        f.timeZone = zone
        return f.string(from: at)
    }

    /// Short form for a row, such as "Beispiel Air, 4 Nov".
    static func of(_ m: FolderMail, zone: TimeZone = .current) -> String { "\(name(m)), \(date(m.at, zone))" }
    static func full(_ m: FolderMail, zone: TimeZone = .current) -> String { "\(name(m)), \(date(m.at, zone, year: true))" }
    static func edit(_ at: Date, zone: TimeZone = .current, year: Bool = false) -> String { "You set this, \(date(at, zone, year: year))" }

    static func host(_ url: String) -> String {
        guard let c = URLComponents(string: url.trimmingCharacters(in: .whitespacesAndNewlines)), let h = c.host, !h.isEmpty else {
            let raw = url.trimmingCharacters(in: .whitespacesAndNewlines).split(separator: "://").last.map(String.init) ?? url
            let h = raw.split(whereSeparator: { "/?#".contains($0) }).first.map(String.init) ?? ""
            return h.trimmingCharacters(in: CharacterSet(charactersIn: ".")).lowercased()
        }
        return h.lowercased().trimmingCharacters(in: CharacterSet(charactersIn: "."))
    }

    static func web(_ url: String, read: Day, zone: TimeZone = .current, year: Bool = false) -> String {
        let f = year ? long : short
        var c = Calendar(identifier: .gregorian); c.timeZone = .gmt
        let d = c.date(from: DateComponents(year: read.year, month: read.month, day: read.day, hour: 12)) ?? .distantPast
        f.timeZone = .gmt
        return "\(host(url)), read \(f.string(from: d))"
    }
}
