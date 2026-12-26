import Foundation

/// A mail that somebody forwarded, read by what it was before: its original sender, subject and day. The person who forwarded it is never
/// the sender of what is in it. Shop and folders both use this, the shared cases are in `forwards.json`.
nonisolated enum Forwarded {
    /// `sender` is blank when the forward holds no original part to read. `at` is the time of the original, when its Date line can be read.
    struct Read: Equatable, Sendable {
        var forwarded: Bool, sender = "", name = "", subject = "", at: Date? = nil
    }
    struct Judged: Equatable, Sendable {
        var sender: String, name: String, subject: String, at: Date
    }

    private static func re(_ p: String) -> NSRegularExpression { try! NSRegularExpression(pattern: p, options: [.caseInsensitive, .anchorsMatchLines]) }
    private static let marker = re(#"^\s*(-{2,}\s*(forwarded message|weitergeleitete nachricht|original message|urspr\S* nachricht)\s*-{2,}|begin forwarded message:?|anfang der weitergeleiteten nachricht:?|content-type:\s*message/rfc822.*)\s*$"#)
    private static let prefix = re(#"^\s*(fwd?|wg|tr)\s*:"#)
    private static let fromLine = re(#"^\s*(from|von|de)\s*:\s*(.+)$"#)
    private static let subjectLine = re(#"^\s*(subject|betreff)\s*:\s*(.+)$"#)
    private static let dateLine = re(#"^\s*(date|datum|sent|gesendet)\s*:\s*(.+)$"#)
    private static let address = re(#"([^<>]*?)\s*<([^<>\s]+@[^<>\s]+)>|([^\s<>]+@[^\s<>]+)"#)

    private static func group(_ r: NSRegularExpression, _ s: String, _ i: Int) -> String? {
        guard let m = r.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)), let g = Range(m.range(at: i), in: s) else { return nil }
        return String(s[g]).trimmingCharacters(in: .whitespaces)
    }

    static func read(subject: String, text: String) -> Read {
        let at = marker.firstMatch(in: text, range: NSRange(text.startIndex..., in: text))
        guard at != nil || prefix.firstMatch(in: subject, range: NSRange(subject.startIndex..., in: subject)) != nil else { return Read(forwarded: false) }
        var head = ""
        if let at, let r = Range(at.range, in: text) { head = text[r.upperBound...].split(separator: "\n", omittingEmptySubsequences: false).prefix(14).joined(separator: "\n") }
        let from = group(fromLine, head, 2) ?? ""
        guard let a = address.firstMatch(in: from, range: NSRange(from.startIndex..., in: from)) else { return Read(forwarded: true) }
        let sender = Range(a.range(at: 2), in: from).map { String(from[$0]) } ?? Range(a.range(at: 3), in: from).map { String(from[$0]) } ?? ""
        let name = (Range(a.range(at: 1), in: from).map { String(from[$0]) } ?? "").trimmingCharacters(in: CharacterSet(charactersIn: "\" ").union(.whitespaces))
        let orig = group(subjectLine, head, 2) ?? ""
        return Read(forwarded: true, sender: sender, name: name, subject: orig.isEmpty ? subject : orig, at: time(group(dateLine, head, 2) ?? ""))
    }

    private static let shapes = ["EEE, MMM d, yyyy 'at' h:mm a", "EEE, MMM d, yyyy, h:mm a", "EEEE, d MMMM yyyy HH:mm", "EEE, d MMM yyyy HH:mm"]
    /// The time of a Date line. A line without an offset is taken as UTC.
    static func time(_ s: String) -> Date? {
        let v = s.replacing(#/\s*\(.*\)\s*$/#, with: "").replacingOccurrences(of: "\u{202f}", with: " ").trimmingCharacters(in: .whitespaces)
        if v.isEmpty { return nil }
        if let d = Mime.date(v) { return d }
        if let d = try? Date(v, strategy: .iso8601) { return d }
        for f in shapes {
            let d = DateFormatter()
            d.locale = Locale(identifier: "en_US_POSIX"); d.timeZone = .gmt; d.dateFormat = f
            if let t = d.date(from: v) { return t }
        }
        return nil
    }

    /// What a mail is judged by: the sender, name, subject and time of the original when it is a forward or a relay brought it, else of the
    /// mail itself. `resent` is the Resent-From header, which a relay fills with the original sender.
    static func judge(sender: String, name: String, subject: String, at: Date, text: String, resent: String = "") -> Judged {
        let (by, who) = relayed(name: name, resent: resent) ?? (sender, name)
        let f = read(subject: subject, text: text)
        guard f.forwarded, !f.sender.isEmpty else { return Judged(sender: by, name: who, subject: subject, at: at) }
        return Judged(sender: f.sender, name: f.name, subject: f.subject, at: f.at.map { $0 <= at ? $0 : at } ?? at)
    }

    // MARK: Relays
    // A relay (Firefox Relay and the like) sends a mail on from an alias. Its From is the alias, with the original in the name, as
    // "reply@shop.example [via Relay]", and the original in Resent-From. Its own words stand around the text.

    private static let via = Finder(#"(?i)^\s*"?(.*?)\s*\[via [^\]]+]"?\s*$"#)

    /// The original address and name of a mail that a relay brought, from its From `name` and `resent`, or nil when no relay brought it.
    static func relayed(name: String, resent: String = "") -> (sender: String, name: String)? {
        guard let inner = via.groups(name).first?[1]?.trimmingCharacters(in: .whitespaces) else { return nil }
        let r = Mime.sender(resent), i = Mime.sender(inner)
        let (rName, rAddr) = r.address.contains("@") ? r : ("", ""), (iName, iAddr) = i.address.contains("@") ? i : ("", "")
        let address = rAddr.isEmpty ? iAddr : rAddr
        guard !address.isEmpty else { return nil }
        let given = rName.isEmpty ? iName : rName
        return (address, given.isEmpty ? domainName(address) : given)
    }

    /// A name for an address that came without one: the name of its domain, as rentacar-example.example gives Rentacar Example.
    static func domainName(_ address: String) -> String {
        let labels = (address.split(separator: "@").last.map(String.init) ?? "").lowercased().split(separator: ".")
        guard labels.count > 1, let label = labels.dropLast().last else { return address }
        return label.split(whereSeparator: { $0 == "-" || $0 == "_" }).map { $0.prefix(1).uppercased() + $0.dropFirst() }.joined(separator: " ")
    }

    /// `text` without what a relay wrapped around it, and the lines it took off.
    struct Unwrapped: Equatable { var text: String, removed: [String] }

    private static let begin = Finder(#"(?im)^\s*-{2,}\s*begin email\s*-{2,}\s*$"#), end = Finder(#"(?i)^\s*-{2,}\s*end email\s*-{2,}\s*$"#)
    private static let aliasLine = Finder(#"(?i)^\s*this email was sent to your alias\s+\S+@\S+"#), bannerFrom = Finder(#"(?i)^\s*forwarded from\s+\S+@\S+"#), maskLine = Finder("(?i)manage this mask")
    /// How far from the top or the end a banner may stand, in lines.
    private static let near = 14

    static func unwrap(_ text: String) -> Unwrapped {
        // Swift takes the two signs at the end of a line of mail as one that is not "\n".
        var lines = text.replacingOccurrences(of: "\r\n", with: "\n").split(separator: "\n", omittingEmptySubsequences: false).map(String.init), removed: [String] = []
        func cut(_ from: Int, _ to: Int) { removed += lines[from..<to]; lines.removeSubrange(from..<to) }
        // The text banner: what stands before the begin line is the relay's, and so is all from the end line on.
        if let at = lines.firstIndex(where: begin.hit), at < near { cut(0, at + 1) }
        if let at = lines.firstIndex(where: end.hit), lines.count - at <= near { cut(at, lines.count) }
        if let i = lines.firstIndex(where: { !$0.isBlank }), i < near, aliasLine.hit(lines[i]) { cut(i, lines[i...].firstIndex(where: \.isBlank) ?? lines.count) }
        // The page banner: from "Forwarded from <alias>" to "Manage this mask", near the top or the end.
        for _ in 0..<2 {
            guard let start = lines.indices.first(where: { ($0 < near || lines.count - $0 <= near) && bannerFrom.hit(lines[$0]) }),
                  let stop = (start..<min(lines.count, start + near)).first(where: { maskLine.hit(lines[$0]) }) else { break }
            cut(start, stop + 1)
        }
        return Unwrapped(text: MailText.clean(lines.joined(separator: "\n")), removed: removed.map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty })
    }
}
